package mw.hybridcloud;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import mw.Services;
import mw.client.MWRegistryClient;
import mw.client.MWWebServiceException;

public class MWTweetTargetSource {

  private MWRegistryClient registry;

  public MWTweetTargetSource() {
    this.registry = new MWRegistryClient();
  }

  private String[] getKeys() {
    try {
      return this.registry.listKeys(Services.MY_GROUP, Services.TWEET_SERVICE);
    } catch (MWWebServiceException mwse) {
      System.err.printf(
          "failed to list keys %s.%s: %s\n", Services.MY_GROUP, Services.TWEET_SERVICE, mwse);
      return new String[0];
    }
  }

  private String keyToValue(String key) {
    if (!key.startsWith(Services.MULTI_ADDRESS_PREFIX)) {
      return null;
    }
    try {
      return this.registry.getValue(Services.MY_GROUP, Services.TWEET_SERVICE, key);
    } catch (MWWebServiceException mwse) {
      System.err.printf(
          "failed to list keys %s.%s: %s\n", Services.MY_GROUP, Services.TWEET_SERVICE, mwse);
      return null;
    }
  }

  public List<String> queryTweetTargets() {
    return Arrays.stream(this.getKeys())
        .map(this::keyToValue)
        .filter(Objects::nonNull)
        .collect(Collectors.toList());
  }
}
