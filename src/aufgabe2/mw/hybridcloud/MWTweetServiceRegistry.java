package mw.hybridcloud;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import mw.Services;
import mw.client.MWRegistryClient;
import mw.client.MWWebServiceException;

public class MWTweetServiceRegistry {

  private MWRegistryClient registry = new MWRegistryClient();
  private Map<MWVirtualMachine, String> registrations = new HashMap<>();

  public Map<MWVirtualMachine, String> list() throws MWCloudException {
    return Collections.unmodifiableMap(this.registrations);
  }

  public String register(MWVirtualMachine vm) throws MWCloudException {
    String key = Services.MULTI_ADDRESS_PREFIX + vm.vmId;
    String url = MWTweetServiceConfig.url(vm.address);

    try {
      this.registry.putValue(Services.MY_GROUP, Services.TWEET_SERVICE, key, url);
    } catch (MWWebServiceException wse) {
      throw new MWCloudException("failed to register VM " + vm.vmName, wse);
    }

    this.registrations.put(vm, url);
    return url;
  }

  public String unregister(MWVirtualMachine vm) throws MWCloudException {
    String key = Services.MULTI_ADDRESS_PREFIX + vm.vmId;

    String[] keys;
    try {
      keys = this.registry.listKeys(Services.MY_GROUP, Services.TWEET_SERVICE);
    } catch (MWWebServiceException wse) {
      throw new MWCloudException("failed to list keys", wse);
    }
    if (!Arrays.asList(keys).contains(key)) {
      return null;
    }

    String url;
    try {
      url = this.registry.getValue(Services.MY_GROUP, Services.TWEET_SERVICE, key);
      ;
    } catch (MWWebServiceException wse) {
      throw new MWCloudException("failed to get url for VM " + vm.vmName, wse);
    }

    try {
      this.registry.deleteValue(Services.MY_GROUP, Services.TWEET_SERVICE, key);
    } catch (MWWebServiceException wse) {
      throw new MWCloudException("failed to unregister VM " + vm.vmName, wse);
    }

    assert this.registrations.get(vm).equals(url);
    this.registrations.remove(vm);

    return url;
  }

  public void unregisterAll() throws MWCloudException {
    String[] keys;
    try {
      keys = this.registry.listKeys(Services.MY_GROUP, Services.TWEET_SERVICE);
    } catch (MWWebServiceException wse) {
      throw new MWCloudException("failed to list keys", wse);
    }

    for (String key : keys) {
      if (!key.startsWith(Services.MULTI_ADDRESS_PREFIX)) {
        continue;
      }

      try {
        this.registry.deleteValue(Services.MY_GROUP, Services.TWEET_SERVICE, key);
      } catch (MWWebServiceException wse) {
        throw new MWCloudException("failed to unregister VM (key=" + key + ")", wse);
      }
    }
    this.registrations.clear();
  }
}
