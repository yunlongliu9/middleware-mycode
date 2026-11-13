package mw.hybridcloud;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import javax.ws.rs.ProcessingException;
import javax.ws.rs.WebApplicationException;
import javax.ws.rs.client.Client;
import javax.ws.rs.client.ClientBuilder;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.Response.Status.Family;
import mw.hybridcloud.MWTweetServiceConfig.Platform;

public class MWCloudControllerAuto {

  private static final int MAX_INSTANCES_OSC = 0;
  private static final int MAX_INSTANCES_AWS = 4;
  private static final int MAX_INSTANCES = MAX_INSTANCES_OSC + MAX_INSTANCES_AWS;

  private static final int MEASUREMENTS_SECONDS = 3 * 60;
  private static final int UPDATE_WAIT_SECONDS = 10;
  private static final int RESIZE_WAIT_SECONDS = 60;

  private static final float LOAD_THRESHOLD_INC = 0.9f;
  private static final float LOAD_THRESHOLD_DEC = 0.5f;
  private static final float LOAD_THRESHOLD_IDLE = 0.05f;

  private static final int REGISTRATION_PING_RETRIES = 6;
  private static final int REGISTRATION_PING_SECONDS = 10;

  private static final class AutoVM {

    private final MWTweetServiceRegistry registry;
    private final Client client;
    private final MWCloudPlatform platform;
    private final MWVirtualMachineConfig config;

    private MWVirtualMachine vm;
    private String registeredUrl;
    private double cpuUsage;

    public AutoVM(
        MWTweetServiceRegistry registry, MWCloudPlatform platform, MWVirtualMachineConfig config) {
      this.registry = registry;
      this.client = ClientBuilder.newClient();
      this.platform = platform;
      this.config = config;

      this.vm = null;
      this.registeredUrl = null;
      this.cpuUsage = 0;
    }

    public String platform() {
      return this.platform instanceof MWCloudPlatformAWS ? "AWS" : "OSC";
    }

    public String id() {
      return this.vm.vmId;
    }

    public String toString() {
      return this.id() + "@" + this.platform();
    }

    public void start() throws MWCloudException {
      assert this.vm == null;

      this.vm = this.platform.startVM(this.config);
      assert this.vm != null;
    }

    public void delete() throws MWCloudException {
      assert this.vm != null;

      this.platform.deleteVM(this.vm);
      assert this.vm == null;
    }

    public boolean isReachable() {
      String url = MWTweetServiceConfig.url(this.vm.address);
      try (Response response = this.client.target(url).request().get()) {
        if (response.getStatusInfo().getFamily() == Family.SUCCESSFUL) {
          return true;
        }
      } catch (WebApplicationException | ProcessingException e) {
        return false;
      }
      return false;
    }

    public String register() throws MWCloudException {
      assert this.vm != null;
      assert this.registeredUrl == null;

      String url = MWTweetServiceConfig.url(this.vm.address);
      this.registry.register(this.vm, url);
      this.registeredUrl = url;
      assert this.registeredUrl != null;

      return this.registeredUrl;
    }

    public String unregister() throws MWCloudException {
      assert this.vm != null;
      assert this.registeredUrl != null;

      String registeredUrl = this.registry.unregister(this.vm);
      this.registeredUrl = null;
      assert this.registeredUrl == null;

      return registeredUrl;
    }

    public void updateCPUUsage() throws MWCloudException {
      assert this.vm != null;
      this.cpuUsage = this.platform.getCPUUsage(this.vm, MEASUREMENTS_SECONDS);
    }

    public double getCPUUsage() {
      return this.cpuUsage;
    }
  }

  private MWCloudPlatform aws;
  private MWCloudPlatform osc;
  private MWTweetServiceRegistry registry;
  private List<AutoVM> vms;

  public MWCloudControllerAuto() throws MWCloudException {
    this.aws = new MWCloudPlatformAWS();
    this.osc = new MWCloudPlatformOpenStack();
    this.registry = new MWTweetServiceRegistry();
    this.vms = new ArrayList<>();
  }

  private AutoVM createNextVM() {
    int numVMs = this.vms.size();
    String name = "MWTS" + numVMs;

    Platform type;
    MWCloudPlatform platform;
    if (numVMs < MAX_INSTANCES_OSC) {
      type = Platform.OSC;
      platform = this.osc;
    } else if (numVMs < MAX_INSTANCES_AWS) {
      type = Platform.AWS;
      platform = this.aws;
    } else {
      return null;
    }

    MWVirtualMachineConfig config = MWTweetServiceConfig.forPlatform(type, name);
    return new AutoVM(this.registry, platform, config);
  }

  private void updateLoad() throws MWCloudException {
    System.out.println(":: Updating load...");
    for (AutoVM vm : this.vms) {
      vm.updateCPUUsage();
    }
  }

  private double averageLoad() {
    return this.vms.stream().collect(Collectors.averagingDouble(AutoVM::getCPUUsage));
  }

  private void waitFor(Duration duration) throws MWCloudException {
    try {
      Thread.sleep(duration);
    } catch (InterruptedException ie) {
      throw new MWCloudException("interrupted while waiting for instance", ie);
    }
  }

  private void inc() throws MWCloudException {
    System.out.println("++ Scaling up...");

    AutoVM nextVM = this.createNextVM();
    if (nextVM == null) {
      throw new MWCloudException("Failed to create new VM");
    }
    this.vms.add(nextVM);

    System.out.printf(" + Starting VM...");
    System.out.flush();
    nextVM.start();
    System.out.printf("\r + Started VM %s\n", nextVM.id());

    System.out.printf(" + Waiting for VM to be reachable...");
    System.out.flush();
    int tries = 0;
    while (!nextVM.isReachable()) {
      System.out.printf(
          "\r + Waiting for VM to be reachable... (retry %d/%d)",
          tries + 1, REGISTRATION_PING_RETRIES);
      System.out.flush();
      this.waitFor(Duration.ofSeconds(REGISTRATION_PING_SECONDS));
      if (++tries >= REGISTRATION_PING_RETRIES) {
        throw new MWCloudException(
            "Failed reaching VM after " + REGISTRATION_PING_RETRIES + " retries");
      }
    }
    System.out.printf("\r + Reached VM after %d tries\n", tries);

    System.out.printf(" + Registering tweet service...");
    System.out.flush();
    String url = nextVM.register();
    System.out.printf("\r + Registered tweet service on %s\n", url);

    System.out.println("== Scaled up!");
    System.out.println();
  }

  private void dec() throws MWCloudException {
    System.out.println("-- Scaling down...");

    if (this.vms.size() == 1) {
      throw new MWCloudException("Cannot remove last VM");
    }

    AutoVM vm = this.vms.remove(this.vms.size() - 1);

    System.out.println(" - Unregistering...");
    vm.unregister();

    System.out.println(" - Waiting for VM to finish its work...");
    do {
      this.waitFor(Duration.ofSeconds(60));
      vm.updateCPUUsage();
      System.out.printf("\r   Current load: %.1f%%", vm.getCPUUsage() * 100.f);
      System.out.flush();
    } while (vm.getCPUUsage() > LOAD_THRESHOLD_IDLE);
    System.out.printf("\r   Current load: %.1f%% - idle!\n", vm.getCPUUsage() * 100.f);

    System.out.println(" - Deleting VM...");
    vm.delete();

    System.out.println("== Scaled down!");
    System.out.println();
  }

  private void printStatus() {
    System.out.println("       | Instance                             | Load");
    System.out.println("   ----+--------------------------------------+-----");
    for (AutoVM vm : this.vms) {
      System.out.printf(
          "   %3s | %36s | %3.0f%%\n", vm.platform(), vm.id(), vm.getCPUUsage() * 100);
    }
  }

  private void loop() throws MWCloudException {
    this.inc();
    Instant nextResizePossible = Instant.now().plusSeconds(RESIZE_WAIT_SECONDS);

    while (true) {
      for (int i = 0; i < UPDATE_WAIT_SECONDS; i++) {
        System.out.printf("\r:: Waiting... (%d/%d s)", i, UPDATE_WAIT_SECONDS);
        System.out.flush();
        this.waitFor(Duration.ofSeconds(1));
      }
      System.out.printf("\r:: Waiting...          \n");
      this.updateLoad();
      this.printStatus();
      System.out.println();

      double averageLoad = this.averageLoad();
      System.out.printf(":: Average load is %f\n", averageLoad);

      Instant now = Instant.now();
      boolean resizePossible = nextResizePossible.isBefore(now);
      if (resizePossible && averageLoad > LOAD_THRESHOLD_INC && this.vms.size() < MAX_INSTANCES) {
        this.inc();
        nextResizePossible = now.plusSeconds(RESIZE_WAIT_SECONDS);
      } else if (resizePossible && averageLoad < LOAD_THRESHOLD_DEC && this.vms.size() > 1) {
        this.dec();
        nextResizePossible = now.plusSeconds(RESIZE_WAIT_SECONDS);
      }
    }
  }

  private void shutdown() {
    System.out.println("!! Shutting down...");
    for (AutoVM vm : this.vms) {
      try {
        System.out.println(" ! Shuting down VM " + vm);
        vm.delete();
      } catch (MWCloudException ce) {
        System.err.println("Failed to delete VM " + vm + ": " + ce.getMessage());
      }
    }
    this.vms.clear();
  }

  public static void run() {
    MWCloudControllerAuto auto;
    try {
      auto = new MWCloudControllerAuto();
    } catch (MWCloudException ce) {
      System.err.println("Failed instantiate auto controller: " + ce.getMessage());
      System.exit(1);
      return;
    }

    Runtime.getRuntime().addShutdownHook(new Thread(() -> auto.shutdown()));

    try {
      auto.loop();
    } catch (MWCloudException ce) {
      System.err.println("Failed run auto controller loop: " + ce.getMessage());
    }

    auto.shutdown();
  }
}
