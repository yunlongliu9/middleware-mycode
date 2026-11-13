package mw.hybridcloud;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import javax.ws.rs.client.Client;
import javax.ws.rs.client.WebTarget;
import javax.ws.rs.core.Response;
import org.glassfish.jersey.client.JerseyClientBuilder;
import org.openstack4j.api.Builders;
import org.openstack4j.api.OSClient.OSClientV3;
import org.openstack4j.api.types.Facing;
import org.openstack4j.model.compute.Address;
import org.openstack4j.model.compute.BDMDestType;
import org.openstack4j.model.compute.BDMSourceType;
import org.openstack4j.model.compute.BlockDeviceMappingCreate;
import org.openstack4j.model.compute.Flavor;
import org.openstack4j.model.compute.Server;
import org.openstack4j.model.compute.Server.Status;
import org.openstack4j.model.compute.ServerCreate;
import org.openstack4j.model.identity.v3.Endpoint;
import org.openstack4j.model.identity.v3.Service;
import org.openstack4j.model.network.NetFloatingIP;
import org.openstack4j.model.network.Network;
import org.openstack4j.model.network.Port;
import org.openstack4j.model.network.options.PortListOptions;

public class MWCloudPlatformOpenStack implements MWCloudPlatform {

  public static final String FLAVOR_NAME = "SCS-1V-4";
  public static final String SNAPSHOT_ID =
      "f3433fea-0a62-4d18-961b-393a86e9202b"; // the volume snapshot prepared in task 2.3.2
  public static final String NETWORK_NAME = "default"; // https://cc.rrze.de/project/networks/
  // default from https://cc.rrze.de/project/security_groups/
  public static final String SECURITY_GROUP_ID = "48f6cbac-d682-440b-a3b3-9b0c2991742d";

  private static final String AUTH_URL;
  private static final String APPLICATION_CREDENTIAL_ID;
  private static final String APPLICATION_CREDENTIAL_SECRET;

  static {
    String authUrl = System.getenv("OS_AUTH_URL");
    String appCredId = System.getenv("OS_APPLICATION_CREDENTIAL_ID");
    String appCredSecret = System.getenv("OS_APPLICATION_CREDENTIAL_SECRET");

    if (authUrl == null || appCredId == null || appCredSecret == null) {
      throw new IllegalStateException(
          "Unauthenticated, set OS_AUTH_URL, OS_APPLICATION_CREDENTIAL_ID and OS_APPLICATION_CREDENTIAL_SECRET to the values from app-cred-*-openrc.sh");
    }

    AUTH_URL = authUrl;
    APPLICATION_CREDENTIAL_ID = appCredId;
    APPLICATION_CREDENTIAL_SECRET = appCredSecret;
  }

  private final OSClientV3 client;
  private final Client webClient;

  public MWCloudPlatformOpenStack() throws MWCloudException {
    this.client =
        MWOpenStackAuth.authenticate(
            AUTH_URL, APPLICATION_CREDENTIAL_ID, APPLICATION_CREDENTIAL_SECRET);
    this.webClient = JerseyClientBuilder.createClient();
  }

  private String getAuthToken() {
    return this.client.getToken().getId();
  }

  private URL getMetricsURL() throws MWCloudException {
    Optional<? extends Service> maybeService =
        this.client.identity().tokens().getServiceCatalog(this.getAuthToken()).stream()
            .filter((s) -> s.getType().equals("metric"))
            .findFirst();
    if (maybeService.isEmpty()) {
      throw new MWCloudException("found no service with type=\"metric\" in catalog");
    }
    Service service = maybeService.get();

    Optional<? extends Endpoint> maybeEndpoint =
        service.getEndpoints().stream().filter((e) -> e.getIface() == Facing.PUBLIC).findFirst();
    if (maybeEndpoint.isEmpty()) {
      throw new MWCloudException(
          "found no endpoint with iface=PUBLIC in service " + service.getName());
    }
    Endpoint endpoint = maybeEndpoint.get();
    return endpoint.getUrl();
  }

  private WebTarget getMetricsTarget() throws MWCloudException {
    URI uri;
    try {
      uri = this.getMetricsURL().toURI();
    } catch (URISyntaxException usi) {
      throw new MWCloudException("Invalid URI syntax", usi);
    }
    return this.webClient.target(uri);
  }

  private String getFloatingIpOf(Server server) {
    List<? extends Address> vmAddresses = server.getAddresses().getAddresses("default");
    if (vmAddresses == null) {
      return null;
    }
    for (Address address : vmAddresses) {
      if (address.getType().equals("floating") && address.getVersion() == 4) {
        return address.getAddr();
      }
    }
    return null;
  }

  private MWVirtualMachine serverToVM(Server server) {
    String floatingIp = this.getFloatingIpOf(server);
    if (floatingIp == null) {
      this.log("failed to find public ip, %s has no floating IPv4 address", server.getId());
    }
    MWVirtualMachine vm = new MWVirtualMachine(server.getId(), server.getName(), floatingIp);
    vm.lastState = server.getStatus().toString();
    return vm;
  }

  private Network getNetworkByName(String networkName) throws MWCloudException {
    for (Network network : this.client.networking().network().list()) {
      if (network.getName().equals(networkName)) {
        return network;
      }
    }
    throw new MWCloudException("no network found with name \"" + networkName + "\"");
  }

  private Flavor getFlavorByName(String flavorName) throws MWCloudException {
    for (Flavor flavor : this.client.compute().flavors().list()) {
      if (flavor.getName().equals(flavorName)) {
        return flavor;
      }
    }
    throw new MWCloudException("no flavor found with name \"" + flavorName + "\"");
  }

  private NetFloatingIP getFloatingIp() throws MWCloudException {
    List<? extends NetFloatingIP> floatingIps = this.client.networking().floatingip().list();
    if (floatingIps.isEmpty()) {
      throw new MWCloudException("No floating IPs available");
    }

    Optional<? extends NetFloatingIP> maybeFloatingIp =
        this.client.networking().floatingip().list().stream()
            .filter((fip) -> fip.getPortId() == null)
            .findFirst();
    if (maybeFloatingIp.isEmpty()) {
      throw new MWCloudException(
          "All " + floatingIps.size() + " floating IPs are already bound to a port");
    }
    NetFloatingIP floatingIp = maybeFloatingIp.get();

    return floatingIp;
  }

  private void log(String format, Object... args) {
    System.err.printf("[OSC] " + format + "\n", args);
  }

  private void waitFor(Duration duration) throws MWCloudException {
    try {
      Thread.sleep(duration);
    } catch (InterruptedException ie) {
      throw new MWCloudException("interrupted while waiting for instance", ie);
    }
  }

  private void terminateServerAndWait(String id) throws MWCloudException {
    Set<String> ports =
        this.client.networking().port().list(PortListOptions.create().deviceId(id)).stream()
            .map((p) -> p.getId())
            .collect(Collectors.toSet());
    this.client.networking().floatingip().list().stream()
        .filter((fip) -> fip.getPortId() != null && ports.contains(fip.getPortId()))
        .forEach((fip) -> this.client.networking().floatingip().disassociateFromPort(fip.getId()));

    this.client.compute().servers().delete(id);

    Server server = this.client.compute().servers().get(id);
    while (server != null && server.getStatus() != Status.DELETED) {
      this.waitFor(Duration.ofSeconds(1));
      server = this.client.compute().servers().get(id);
      if (server != null) {
        this.log("status = %s", server.getStatus());
      }
    }
    if (server == null) {
      this.log("server is null");
    }
  }

  @Override
  public MWVirtualMachine startVM(MWVirtualMachineConfig conf) throws MWCloudException {
    if (conf.vmName == null
        || conf.securityGroup == null
        || conf.userData == null
        || conf.snapshotId == null
        || conf.networkName == null
        || conf.flavorName == null) {
      throw new IllegalArgumentException(
          "OpenStack VMs need config fields: vmName, securityGroup, userData, snapshotId, networkName or networkId, flavorName or flavorId; got config "
              + conf);
    }

    BlockDeviceMappingCreate bdmc =
        Builders.blockDeviceMapping()
            .uuid(conf.snapshotId)
            .sourceType(BDMSourceType.SNAPSHOT)
            .destinationType(BDMDestType.VOLUME)
            .bootIndex(0)
            .deleteOnTermination(true)
            .build();

    String networkId =
        conf.networkId != null ? conf.networkId : this.getNetworkByName(conf.networkName).getId();
    this.log("resolved network name %s to ID %s", conf.networkName, networkId);
    String flavorId =
        conf.flavorId != null ? conf.flavorId : this.getFlavorByName(conf.flavorName).getId();
    this.log("resolved flavor name %s to ID %s", conf.flavorName, flavorId);

    ServerCreate sc =
        Builders.server()
            .name(conf.vmName)
            .networks(Arrays.asList(networkId))
            .flavor(flavorId)
            .addSecurityGroup(conf.securityGroup)
            .blockDevice(bdmc)
            .userData(Base64.getEncoder().encodeToString(conf.userData.getBytes()))
            .build();

    Server server = this.client.compute().servers().bootAndWaitActive(sc, 60 * 1000);
    if (server == null) {
      throw new MWCloudException("failed to create server");
    }
    if (server.getStatus() != Status.ACTIVE) {
      throw new MWCloudException("failed to activate server, status = " + server.getStatus());
    }

    NetFloatingIP floatingIp = this.getFloatingIp();
    this.log("got floating ip %s", floatingIp.getFloatingIpAddress());
    Port port =
        this.client
            .networking()
            .port()
            .list(PortListOptions.create().deviceId(server.getId()))
            .get(0);
    this.log("got port %s in state %s", port.getId(), port.getState());
    NetFloatingIP assocatedIp =
        this.client.networking().floatingip().associateToPort(floatingIp.getId(), port.getId());
    this.log(
        "associated %s to port %s", assocatedIp.getFloatingIpAddress(), assocatedIp.getPortId());

    String ipOfServer;
    do {
      server = this.client.compute().servers().get(server.getId());
      ipOfServer = this.getFloatingIpOf(server);
      assocatedIp = this.client.networking().floatingip().get(assocatedIp.getId());
      this.log(
          "ip association status: %s, %svisible as default address",
          assocatedIp.getStatus(), ipOfServer == null ? "not " : "");
      this.waitFor(Duration.ofSeconds(1));
    } while (!assocatedIp.getStatus().equals("ACTIVE") || ipOfServer == null);
    assert assocatedIp.getFloatingIpAddress() == ipOfServer;

    return this.serverToVM(server);
  }

  @Override
  public void deleteVM(MWVirtualMachine vmRef) throws MWCloudException {
    this.terminateServerAndWait(vmRef.vmId);
  }

  @Override
  public List<MWVirtualMachine> listVMs() throws MWCloudException {
    return this.client.compute().servers().list().stream()
        .map(this::serverToVM)
        .collect(Collectors.toList());
  }

  @Override
  public void purgeVMs() throws MWCloudException {
    for (Server server : this.client.compute().servers().list()) {
      this.terminateServerAndWait(server.getId());
    }
  }

  @Override
  public Double getCPUUsage(MWVirtualMachine vm, int seconds) throws MWCloudException {
    MWGnocchiInstanceResource instanceResource;
    try (Response response =
        this.getMetricsTarget()
            .path("v1/resource/instance")
            .path(vm.vmId)
            .request()
            .header("X-Auth-Token", this.getAuthToken())
            .get()) {
      instanceResource = response.readEntity(MWGnocchiInstanceResource.class);
    }
    Map<String, String> metrics = instanceResource.getMetrics();
    String cpuUsageMetricId = metrics.get("cpu");
    if (cpuUsageMetricId == null) {
      throw new MWCloudException(
          "No metric \"cpu\" found, available are "
              + metrics.keySet().stream().collect(Collectors.joining(", ")));
    }

    String[][] measurements;
    try (Response response =
        this.getMetricsTarget()
            .path("v1/metric")
            .path(cpuUsageMetricId)
            .path("measures")
            .queryParam("start", String.format("-%dseconds", seconds))
            .queryParam("granularity", 300)
            .queryParam("aggregation", "rate:mean")
            .request()
            .header("X-Auth-Token", this.getAuthToken())
            .get()) {
      measurements = response.readEntity(String[][].class);
    }

    // 1e-9 to get nanoseconds from seconds (m[1] is in seconds, m[2] in nanoseconds)
    Map<String, Double> loadAtTime =
        Arrays.stream(measurements)
            .collect(
                Collectors.toMap(
                    (m) -> m[0],
                    (m) -> Double.parseDouble(m[2]) / Double.parseDouble(m[1]) * 1e-9));

    this.log(
        "got data points: %s",
        loadAtTime.entrySet().stream()
            .map((e) -> String.format("%.2f@%s", e.getValue(), e.getKey()))
            .collect(Collectors.joining(", ")));

    return loadAtTime.values().stream().collect(Collectors.averagingDouble((m) -> m));
  }

  public static void main(String[] args) {
    MWVirtualMachineConfig conf =
        new MWVirtualMachineConfig(
            "VM_NAME",
            null, // imageName
            null, // imageId
            null, // snapshotName
            SNAPSHOT_ID,
            FLAVOR_NAME,
            null, // flavorId
            NETWORK_NAME,
            null, // networkId
            SECURITY_GROUP_ID,
            null, // keyName
            "USER_DATA");

    try {
      MWCloudPlatformOpenStack platform = new MWCloudPlatformOpenStack();

      MWVirtualMachine vm = platform.startVM(conf);
      System.out.println("startVM: " + vm);

      for (MWVirtualMachine vm_ : platform.listVMs()) {
        System.out.println("listVMs: " + vm_);
      }

      platform.deleteVM(vm);
      System.out.println("deleteVM: ok");

      for (MWVirtualMachine vm_ : platform.listVMs()) {
        System.out.println("listVMs: " + vm_);
      }
    } catch (MWCloudException ce) {
      System.out.println("error: " + ce);
    }
  }
}
