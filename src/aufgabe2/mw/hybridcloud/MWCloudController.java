package mw.hybridcloud;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mw.Services;
import mw.client.MWRegistryClient;
import mw.client.MWWebServiceException;

public class MWCloudController {

  private static final String BUCKET_NAME = "gruppe06-bucket";
  private static final String JAR_NAME = "MWTweetService.jar";
  private static final String CLASS_NAME = "mw.hybridcloud.MWTweetService";
  private static final int PORT = 8080;

  private MWCloudPlatform platform = null;
  private MWCloudPlatform aws = null;
  private MWCloudPlatform osc = null;
  private Map<String, MWVirtualMachine> vmsByName;
  private Map<String, MWVirtualMachine> vmsById;

  private MWRegistryClient registry;

  public MWCloudController() throws MWCloudException {
    this.aws = new MWCloudPlatformAWS();
    this.osc = new MWCloudPlatformOpenStack();

    this.registry = new MWRegistryClient();

    this.vmsByName = new HashMap<>();
    this.vmsById = new HashMap<>();
  }

  private String url(String host) {
    return String.format("http://%s:%d/tweetservice", host, PORT);
  }

  private String url() {
    return this.url("0.0.0.0");
  }

  private MWVirtualMachineConfig parseVMConfig(String[] args) {
    if (this.platform != this.aws && this.platform != this.osc) {
      throw new IllegalStateException("Unknown platform " + this.platform);
    }
    boolean isAWS = (this.platform == this.aws);

    String message = "Usage: start-vm <vm> <user-data> <security-group> <flavor-name>";
    if (isAWS) {
      if (args.length != 8) {
        message += " <network-id> <key-name> <image-id>\n";
        message +=
            String.format(
                "Example: start-vm VM_NAME USER_DATA %s %s %s %s %s",
                MWCloudPlatformAWS.SECURITY_GROUP_ID,
                MWCloudPlatformAWS.FLAVOR_NAME,
                MWCloudPlatformAWS.SUBNET_ID,
                MWCloudPlatformAWS.KEY_NAME,
                MWCloudPlatformAWS.AMAZON_LINUX_IMAGE_ID);
        throw new IllegalArgumentException(message);
      }
    } else {
      if (args.length != 7) {
        message += " <network-name> <snapshot-id>\n";
        message +=
            String.format(
                "Example: start-vm VM_NAME USER_DATA %s %s %s %s",
                MWCloudPlatformOpenStack.SECURITY_GROUP_ID,
                MWCloudPlatformOpenStack.FLAVOR_NAME,
                MWCloudPlatformOpenStack.NETWORK_NAME,
                MWCloudPlatformOpenStack.SNAPSHOT_ID);
        throw new IllegalArgumentException(message);
      }
    }

    String vmName = args[1];
    String imageName = null;
    String imageId = null;
    String snapshotName = null;
    String snapshotId = null;
    String flavorName = args[4];
    String flavorId = null;
    String networkName = null;
    String networkId = null;
    String securityGroup = args[3];
    String keyName = null;
    String userData = args[2];

    if (isAWS) {
      networkId = args[5];
      keyName = args[6];
      imageId = args[7];
    } else {
      networkName = args[5];
      snapshotId = args[6];
    }

    return new MWVirtualMachineConfig(
        vmName,
        imageName,
        imageId,
        snapshotName,
        snapshotId,
        flavorName,
        flavorId,
        networkName,
        networkId,
        securityGroup,
        keyName,
        userData);
  }

  private MWVirtualMachine getVM(String nameOrId) {
    MWVirtualMachine vmByName = this.vmsByName.get(nameOrId);
    MWVirtualMachine vmById = this.vmsById.get(nameOrId);
    if (vmByName == null && vmById == null) {
      return null;
    }
    if (vmByName != null && vmById != null) {
      throw new IllegalStateException(
          "Found two VMs with name/id \""
              + nameOrId
              + "\"\nBy name: "
              + vmByName
              + "\nBy ID: "
              + vmsById);
    }
    return vmByName != null ? vmByName : vmById;
  }

  private MWVirtualMachine startVM(MWVirtualMachineConfig conf) throws MWCloudException {
    if (this.vmsByName.containsKey(conf.vmName)) {
      throw new IllegalStateException("A VM with name \"" + conf.vmName + "\" exists already");
    }
    if (this.vmsById.containsKey(conf.vmName)) {
      throw new IllegalStateException("A VM with id \"" + conf.vmName + "\" exists already");
    }

    MWVirtualMachine vm = this.platform.startVM(conf);
    if (this.vmsById.containsKey(vm.vmId)) {
      throw new IllegalStateException(
          "The id \"" + vm.vmId + "\" of the started VM exists already");
    }

    this.vmsByName.put(vm.vmName, vm);
    this.vmsById.put(vm.vmId, vm);
    return vm;
  }

  private void startVM(String[] args) throws MWCloudException {
    if (this.platform == null) {
      throw new IllegalStateException("No platform selected");
    }

    MWVirtualMachineConfig conf = this.parseVMConfig(args);
    this.startVM(conf);
  }

  private void deleteVM(String[] args) throws MWCloudException {
    if (this.platform == null) {
      throw new IllegalStateException("No platform selected");
    }

    if (args.length != 2) {
      throw new IllegalArgumentException("Usage: delete-vm <vm>");
    }

    MWVirtualMachine vm = this.getVM(args[1]);
    if (vm == null) {
      throw new IllegalStateException("Unknown VM <vm>");
    }

    this.platform.deleteVM(vm);
    String url = this.unregisterTweetServiceVM(vm);
    if (url != null) {
      System.out.printf("unregistered tweet service %s running at %s\n", vm.vmName, url);
    }
    this.vmsByName.remove(vm.vmName);
    this.vmsById.remove(vm.vmId);
  }

  private void listVMs(String[] args) throws MWCloudException {
    if (this.platform == null) {
      throw new IllegalStateException("No platform selected");
    }

    if (args.length != 1) {
      throw new IllegalArgumentException("Usage: list-vms");
    }

    List<MWVirtualMachine> vms = this.platform.listVMs();
    assert vms.size() == this.vmsByName.size();
    assert vms.size() == this.vmsById.size();
    for (MWVirtualMachine vm : vms) {
      System.out.println(vm);
      assert this.vmsByName.containsKey(vm.vmName);
      assert this.vmsById.containsKey(vm.vmId);
    }
  }

  private void purgeVMs(String[] args) throws MWCloudException {
    if (this.platform == null) {
      throw new IllegalStateException("No platform selected");
    }

    if (args.length != 1) {
      throw new IllegalArgumentException("Usage: purge-vms");
    }

    this.platform.purgeVMs();
    this.unregisterAllTweetServiceVMs();
    this.vmsByName.clear();
    this.vmsById.clear();
  }

  private void startTweetService(String[] args) throws MWCloudException {
    if (this.platform == null) {
      throw new IllegalStateException("No platform selected");
    }

    if (args.length != 2) {
      throw new IllegalArgumentException("Usage: start-tweetservice <vm>");
    }

    String vmName = args[1];
    String imageName = null;
    String imageId = null;
    String snapshotName = null;
    String snapshotId = null;
    String flavorName = null;
    String flavorId = null;
    String networkName = null;
    String networkId = null;
    String securityGroup = null;
    String keyName = null;
    String userData =
        String.format(
            "group=%s;jar=%s;class=%s;parameters=%s",
            BUCKET_NAME, JAR_NAME, CLASS_NAME, this.url());

    if (this.platform == this.aws) {
      flavorName = MWCloudPlatformAWS.FLAVOR_NAME;
      securityGroup = MWCloudPlatformAWS.SECURITY_GROUP_ID;

      networkId = MWCloudPlatformAWS.SUBNET_ID;
      keyName = MWCloudPlatformAWS.KEY_NAME;
      imageId = MWCloudPlatformAWS.AMAZON_LINUX_IMAGE_ID;
    } else {
      flavorName = MWCloudPlatformOpenStack.FLAVOR_NAME;
      securityGroup = MWCloudPlatformOpenStack.SECURITY_GROUP_ID;

      networkName = MWCloudPlatformOpenStack.NETWORK_NAME;
      snapshotId = MWCloudPlatformOpenStack.SNAPSHOT_ID;
    }

    MWVirtualMachineConfig conf =
        new MWVirtualMachineConfig(
            vmName,
            imageName,
            imageId,
            snapshotName,
            snapshotId,
            flavorName,
            flavorId,
            networkName,
            networkId,
            securityGroup,
            keyName,
            userData);
    MWVirtualMachine vm = startVM(conf);
    String url = this.registerTweetServiceVM(vm);
    System.out.printf("registered tweet service %s running at %s\n", vm.vmName, url);
  }

  private String registerTweetServiceVM(MWVirtualMachine vm) throws MWCloudException {
    String key = Services.MULTI_ADDRESS_PREFIX + vm.vmId;
    String url = this.url(vm.address);
    try {
      this.registry.putValue(Services.MY_GROUP, Services.TWEET_SERVICE, key, url);
      return url;
    } catch (MWWebServiceException mwse) {
      throw new MWCloudException(
          String.format(
              "failed to put registry key %s.%s.%s",
              Services.MY_GROUP, Services.TWEET_SERVICE, key),
          mwse);
    }
  }

  private String unregisterTweetServiceVM(MWVirtualMachine vm) throws MWCloudException {
    String key = Services.MULTI_ADDRESS_PREFIX + vm.vmId;
    String[] keys;
    try {
      keys = this.registry.listKeys(Services.MY_GROUP, Services.TWEET_SERVICE);
    } catch (MWWebServiceException mwse) {
      throw new MWCloudException(
          String.format(
              "failed to list registry keys %s.%s", Services.MY_GROUP, Services.TWEET_SERVICE),
          mwse);
    }
    if (!Arrays.asList(keys).contains(key)) {
      return null;
    }

    String url;
    try {
      url = this.registry.getValue(Services.MY_GROUP, Services.TWEET_SERVICE, key);
    } catch (MWWebServiceException mwse) {
      throw new MWCloudException(
          String.format(
              "failed to delete registry key %s.%s.%s",
              Services.MY_GROUP, Services.TWEET_SERVICE, key),
          mwse);
    }

    try {
      this.registry.deleteValue(Services.MY_GROUP, Services.TWEET_SERVICE, key);
    } catch (MWWebServiceException mwse) {
      throw new MWCloudException(
          String.format(
              "failed to delete registry key %s.%s.%s",
              Services.MY_GROUP, Services.TWEET_SERVICE, key),
          mwse);
    }
    return url;
  }

  private void unregisterAllTweetServiceVMs() throws MWCloudException {
    String[] keys;
    try {
      keys = this.registry.listKeys(Services.MY_GROUP, Services.TWEET_SERVICE);
    } catch (MWWebServiceException mwse) {
      throw new MWCloudException(
          String.format(
              "failed to list registry keys %s.%s", Services.MY_GROUP, Services.TWEET_SERVICE),
          mwse);
    }

    for (String key : keys) {
      if (!key.startsWith(Services.MULTI_ADDRESS_PREFIX)) {
        continue;
      }

      try {
        this.registry.deleteValue(Services.MY_GROUP, Services.TWEET_SERVICE, key);
      } catch (MWWebServiceException mwse) {
        throw new MWCloudException(
            String.format(
                "failed to delete registry key %s.%s.%s",
                Services.MY_GROUP, Services.TWEET_SERVICE, key),
            mwse);
      }
    }
  }

  private void getCPUUsage(String[] args) throws MWCloudException {
    if (this.platform == null) {
      throw new IllegalStateException("No platform selected");
    }

    if (args.length != 3) {
      throw new IllegalArgumentException("Usage: get-cpuusage <vm> <seconds>");
    }

    MWVirtualMachine vm = this.getVM(args[1]);
    if (vm == null) {
      throw new IllegalStateException("Unknown VM <vm>");
    }

    int seconds;
    try {
      seconds = Integer.parseInt(args[2]);
    } catch (NumberFormatException nfe) {
      throw new IllegalArgumentException("Invalid integer value " + args[2]);
    }

    double usage = this.platform.getCPUUsage(vm, seconds);
    System.out.printf("CPU usage of %s in the last %d s: %.2f\n", vm.vmName, seconds, usage);
  }

  private void setPlatform(String[] args) throws MWCloudException {
    if (args.length < 2)
      throw new IllegalArgumentException(
          "Usage: set-platform <platform (i.e., AWS|(OPENSTACK|OSC)>");

    String reqPlatform = args[1].toLowerCase();

    switch (reqPlatform) {
      case "osc":
      case "openstack":
        platform = osc;
        break;
      case "aws":
        platform = aws;
        break;
      default:
        throw new IllegalArgumentException("Invalid cloud platform (must be AWS or OSC)");
    }

    this.vmsByName.clear();
    this.vmsById.clear();
    for (MWVirtualMachine vm : this.platform.listVMs()) {
      if (this.vmsByName.containsKey(vm.vmName)) {
        System.out.printf("Found multiple VMs with name \"%s\"\n", vm.vmName);
      }
      if (this.vmsById.containsKey(vm.vmId)) {
        System.out.printf("Found multiple VMs with id \"%s\"\n", vm.vmId);
      }
      this.vmsByName.put(vm.vmName, vm);
      this.vmsById.put(vm.vmId, vm);
    }

    if (platform != null)
      System.out.println("Cloud platform \"" + reqPlatform + "\" successfully set.");
  }

  public void shell() {
    // Create input reader and process commands
    BufferedReader commandLine = new BufferedReader(new InputStreamReader(System.in));
    while (true) {
      // Print prompt
      if (platform instanceof MWCloudPlatformOpenStack) System.out.print("[OSC]> ");
      else if (platform instanceof MWCloudPlatformAWS) System.out.print("[AWS]> ");
      else System.out.print("[?]> ");

      System.out.flush();

      // Read next line
      String command;
      try {
        command = commandLine.readLine();
      } catch (IOException ioe) {
        break;
      }
      if (command == null) break;
      if (command.isEmpty()) continue;

      // Prepare command
      String[] args = command.split(" ");
      if (args.length == 0) continue;
      args[0] = args[0].toLowerCase();

      // Process command
      try {
        boolean loop = processCommand(args);
        if (!loop) break;
      } catch (IllegalStateException | IllegalArgumentException e) {
        System.err.println(e.getMessage());
      } catch (MWCloudException ce) {
        System.err.println("Cloud-platform error: " + ce.getMessage());
        ce.printStackTrace();
      }
    }

    // Close input reader
    try {
      commandLine.close();
    } catch (IOException ioe) {
      // Ignore
    }
  }

  private boolean processCommand(String[] args) throws MWCloudException {
    switch (args[0]) {
      case "help":
      case "h":
        System.out.println(
            "The following commands are available:\n"
                + "  help                     Print this text\n"
                + "  set-platform <aws|osc>   Set active cloud platform, can either be aws or osc (OpenStack)\n"
                + "  start-vm <arguments>     Start vm on the active platform with given arguments\n"
                + "  delete-vm <vm>           Delete vm\n"
                + "  list-vms                 List vms\n"
                + "  get-cpu <vm> <timespan>  Query cpu usage of vm\n"
                + "  quit                     Exit this program");
        break;
      case "set-platform":
      case "sp":
        setPlatform(args);
        break;
      case "start-vm":
      case "start":
        startVM(args);
        break;
      case "delete-vm":
      case "delete-vms":
      case "delete":
      case "del":
        deleteVM(args);
        break;
      case "purge-vm":
      case "purge-vms":
      case "purge":
        purgeVMs(args);
        break;
      case "list-vms":
      case "list":
      case "lv":
      case "ls":
        listVMs(args);
        break;
      case "get-cpu":
      case "get-cpuu":
      case "get-cpuusage":
      case "gc":
        getCPUUsage(args);
        break;
      case "start-tweetservice":
      case "start-ts":
        startTweetService(args);
        break;
      case "exit":
      case "quit":
      case "x":
      case "q":
        return false;
      default:
        throw new IllegalArgumentException(
            "Unknown command: " + args[0] + "\nUse \"help\" to list available commands");
    }
    return true;
  }

  public static void main(String[] args) {
    MWCloudController cloudController;
    try {
      cloudController = new MWCloudController();
    } catch (MWCloudException ce) {
      System.err.println("failed to initialize cloud controller: " + ce);
      System.exit(1);
      return;
    }
    cloudController.shell();
  }
}
