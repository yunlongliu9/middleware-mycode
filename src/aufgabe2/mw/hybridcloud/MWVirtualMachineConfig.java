package mw.hybridcloud;

public class MWVirtualMachineConfig {

  public String vmName;

  public String imageName;
  public String imageId;

  // OpenStack: boot from a new volume created from this volume snapshot instead of an image
  public String snapshotName;
  public String snapshotId;

  public String flavorName;
  public String flavorId;

  public String networkName;
  public String networkId;

  public String securityGroup;
  public String keyName;

  public String userData;
}
