package mw.path;

public class MWPath {

  private String[] path;
  private int numberOfIDs;
  private int numberOfCalls;

  public MWPath() {
    this.path = new String[0];
    this.numberOfIDs = 0;
    this.numberOfCalls = 0;
  }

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

  public void setPath(String[] path) {
    this.path = path;
  }

  public void setNumberOfIDs(int numberOfIDs) {
    this.numberOfIDs = numberOfIDs;
  }

  public void setNumberOfCalls(int numberOfCalls) {
    this.numberOfCalls = numberOfCalls;
  }
}
