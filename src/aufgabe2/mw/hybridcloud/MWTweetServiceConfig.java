package mw.hybridcloud;

public class MWTweetServiceConfig {

  public static enum Platform {
    AWS,
    OSC;
  }

  // For AWS
  private static final String AWS_FLAVOR_NAME = "t2.nano"; // instance type from the exercise sheet
  private static final String AWS_IMAGE_ID =
      "ami-0b557e58176d44c61"; // Amazon Linux prepared for TweetService
  private static final String AWS_SUBNET_ID =
      "subnet-9f4e11f8"; // https://eu-west-1.console.aws.amazon.com/vpcconsole/home?region=eu-west-1#SubnetDetails:subnetId=subnet-9f4e11f8
  private static final String AWS_SECURITY_GROUP_ID =
      "sg-800bd0fb"; // https://eu-west-1.console.aws.amazon.com/ec2/home?region=eu-west-1#SecurityGroup:groupId=sg-800bd0fb
  private static final String AWS_KEY_NAME = "gruppe06"; // ~/.aws/gruppe06.pem

  // for OpenStack
  private static final String OSC_FLAVOR_NAME = "SCS-1V-4";
  private static final String OSC_SNAPSHOT_ID =
      "f3433fea-0a62-4d18-961b-393a86e9202b"; // the volume snapshot prepared in task 2.3.2
  private static final String OSC_NETWORK_NAME = "default"; // https://cc.rrze.de/project/networks/
  // default from https://cc.rrze.de/project/security_groups/
  private static final String OSC_SECURITY_GROUP_ID = "48f6cbac-d682-440b-a3b3-9b0c2991742d";

  // user data
  private static final String BUCKET_NAME = "gruppe06-bucket";
  private static final String JAR_NAME = "MWTweetService.jar";
  private static final String CLASS_NAME = "mw.hybridcloud.MWTweetService";
  private static final int PORT = 8080;

  private MWTweetServiceConfig() {}

  public static String url() {
    return url("0.0.0.0");
  }

  public static String url(String host) {
    return String.format("http://%s:%d/tweetservice", host, PORT);
  }

  public static MWVirtualMachineConfig forPlatform(Platform platform, String name) {
    MWVirtualMachineConfig config = new MWVirtualMachineConfig();
    config.vmName = name;
    config.userData =
        String.format(
            "group=%s;jar=%s;class=%s;parameters=%s", BUCKET_NAME, JAR_NAME, CLASS_NAME, url());

    if (platform == Platform.AWS) {
      config.flavorName = AWS_FLAVOR_NAME;
      config.securityGroup = AWS_SECURITY_GROUP_ID;

      config.networkId = AWS_SUBNET_ID;
      config.keyName = AWS_KEY_NAME;
      config.imageId = AWS_IMAGE_ID;
    } else {
      config.flavorName = OSC_FLAVOR_NAME;
      config.securityGroup = OSC_SECURITY_GROUP_ID;

      config.networkName = OSC_NETWORK_NAME;
      config.snapshotId = OSC_SNAPSHOT_ID;
    }

    return config;
  }
}
