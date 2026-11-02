package mw.path;

public class MWPath {

  private final String[] path;
  private final int numberOfIDs;
  private final int numberOfCalls;

  public MWPath(String[] path, int numberOfIDs, int numberOfCalls) {
    this.path = path;
    this.numberOfIDs = numberOfIDs;
    this.numberOfCalls = numberOfCalls;
  }

  public String[] getPath() {
    return this.path;
  }

  public int getNumberOfIDs() {
    return this.numberOfIDs;
  }

  public int getNumberOfCalls() {
    return this.numberOfCalls;
  }
}
