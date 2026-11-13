package mw.hybridcloud;

public class MWCloudController {

  public static void main(String[] args) {
    String mode = args.length >= 1 ? args[0] : "shell";
    if (args.length > 1 || !(mode.equals("auto") || mode.equals("shell"))) {
      System.err.println("Usage: " + MWCloudController.class.getName() + " [auto | shell]");
      System.err.println("default is shell");
      System.exit(1);
    }

    if (mode.equals("shell")) {
      MWCloudControllerShell.run();
    } else {
      MWCloudControllerAuto.run();
    }
  }
}
