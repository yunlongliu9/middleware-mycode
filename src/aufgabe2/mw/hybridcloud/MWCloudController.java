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
import mw.hybridcloud.MWTweetServiceConfig.Platform;

public class MWCloudController {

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

  private MWVirtualMachineConfig parseVMConfig(String[] args) {
    if (this.platform != this.aws && this.platform != this.osc) {
      throw new IllegalStateException("Unknown platform " + this.platform);
    }

    MWVirtualMachineConfig config = new MWVirtualMachineConfig();
    config.vmName = args[1];
    config.userData = args[2];
    config.securityGroup = args[3];
    config.flavorName = args[4];

    String message = "Usage: start-vm <vm> <user-data> <security-group> <flavor-name>";
    if (this.platform == this.aws) {
      if (args.length != 8) {
        message += " <network-id> <key-name> <image-id>\n";
        throw new IllegalArgumentException(message);
      }

      config.networkId = args[5];
      config.keyName = args[6];
      config.imageId = args[7];
    } else {
      if (args.length != 7) {
        message += " <network-name> <snapshot-id>\n";
        throw new IllegalArgumentException(message);
      }

      config.networkName = args[5];
      config.snapshotId = args[6];
    }

    return config;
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

  private void deleteVM(String[] args) throws MWCloudException, MWWebServiceException {
    if (this.platform == null) {
      throw new IllegalStateException("No platform selected");
    }

    if (args.length != 2) {
      throw new IllegalArgumentException("Usage: delete-vm <vm>");
    }

    MWVirtualMachine vm = this.getVM(args[1]);
    if (vm == null) {
      throw new IllegalStateException("Unknown VM");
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

  private void purgeVMs(String[] args) throws MWCloudException, MWWebServiceException {
    if (args.length != 1) {
      throw new IllegalArgumentException("Usage: purge-vms");
    }

    this.aws.purgeVMs();
    this.osc.purgeVMs();
    this.unregisterAllTweetServiceVMs();
    this.vmsByName.clear();
    this.vmsById.clear();
  }

  private void startTweetService(String[] args) throws MWCloudException, MWWebServiceException {
    if (this.platform == null) {
      throw new IllegalStateException("No platform selected");
    }

    if (args.length != 2) {
      throw new IllegalArgumentException("Usage: start-tweetservice <vm>");
    }

    MWVirtualMachineConfig conf =
        MWTweetServiceConfig.forPlatform(
            this.platform == this.aws ? Platform.AWS : Platform.OSC, args[1]);
    MWVirtualMachine vm = startVM(conf);
    String url = this.registerTweetServiceVM(vm);
    System.out.printf("registered tweet service %s running at %s\n", vm.vmName, url);
  }

  private String registerTweetServiceVM(MWVirtualMachine vm)
      throws MWCloudException, MWWebServiceException {
    String key = Services.MULTI_ADDRESS_PREFIX + vm.vmId;
    String url = MWTweetServiceConfig.url(vm.address);
    this.registry.putValue(Services.MY_GROUP, Services.TWEET_SERVICE, key, url);
    return url;
  }

  private String unregisterTweetServiceVM(MWVirtualMachine vm)
      throws MWCloudException, MWWebServiceException {
    String key = Services.MULTI_ADDRESS_PREFIX + vm.vmId;
    String[] keys = this.registry.listKeys(Services.MY_GROUP, Services.TWEET_SERVICE);
    if (!Arrays.asList(keys).contains(key)) {
      return null;
    }

    String url = this.registry.getValue(Services.MY_GROUP, Services.TWEET_SERVICE, key);
    this.registry.deleteValue(Services.MY_GROUP, Services.TWEET_SERVICE, key);
    return url;
  }

  private void unregisterAllTweetServiceVMs() throws MWCloudException, MWWebServiceException {
    String[] keys = this.registry.listKeys(Services.MY_GROUP, Services.TWEET_SERVICE);
    for (String key : keys) {
      if (!key.startsWith(Services.MULTI_ADDRESS_PREFIX)) {
        continue;
      }

      this.registry.deleteValue(Services.MY_GROUP, Services.TWEET_SERVICE, key);
    }
  }

  private void getCPUUsage(String[] args) throws MWCloudException, MWWebServiceException {
    if (this.platform == null) {
      throw new IllegalStateException("No platform selected");
    }

    if (args.length != 3) {
      throw new IllegalArgumentException("Usage: get-cpuusage <vm> <seconds>");
    }

    MWVirtualMachine vm = this.getVM(args[1]);
    if (vm == null) {
      throw new IllegalStateException("Unknown VM");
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

    for (MWVirtualMachine vm : this.platform.listVMs()) {
      MWVirtualMachine byName = this.vmsByName.get(vm.vmName);
      if (byName != null && byName != vm) {
        System.out.printf(
            "Found multiple VMs with name \"%s\" (ids %s and %s)\n",
            vm.vmName, vm.vmId, byName.vmId);
      }
      MWVirtualMachine byId = this.vmsById.get(vm.vmId);
      if (byId != null && byId != vm) {
        System.out.printf(
            "Found multiple VMs with id \"%s\" (names %s and %s)\n",
            vm.vmId, vm.vmName, byId.vmName);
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
      } catch (MWWebServiceException wse) {
        System.err.println("Web-service error: " + wse.getMessage());
        wse.printStackTrace();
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

  private boolean processCommand(String[] args) throws MWCloudException, MWWebServiceException {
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
