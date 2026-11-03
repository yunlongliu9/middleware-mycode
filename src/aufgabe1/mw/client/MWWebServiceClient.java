package mw.client;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import javax.ws.rs.client.Client;
import javax.ws.rs.client.Entity;
import javax.ws.rs.client.WebTarget;
import javax.ws.rs.core.GenericType;
import javax.ws.rs.core.Response;
import mw.Services;
import mw.path.MWPath;
import org.glassfish.jersey.client.JerseyClientBuilder;

public class MWWebServiceClient extends MWShell {

  private final MWRegistryClient registry;
  private final URI facebookWebService;
  private final URI pathWebService;
  private final Client client = JerseyClientBuilder.createClient();

  public MWWebServiceClient(MWRegistryClient registry, URI facebookWebService, URI pathWebService) {
    this.registry = registry;
    this.facebookWebService = facebookWebService;
    this.pathWebService = pathWebService;
  }

  private static URI valueToURI(MWRegistryClient registry, String group, String service, String key)
      throws MWWebServiceException {
    String address = registry.getValue(group, service, key);
    try {
      return new URI(address);
    } catch (URISyntaxException e) {
      String message = String.format("Address from registry (\"%s\") is not a valid URI", address);
      throw new MWWebServiceException(message, e);
    }
  }

  public static MWWebServiceClient fromRegistry(MWRegistryClient registry)
      throws MWWebServiceException {
    URI uriFacebook =
        valueToURI(registry, Services.I4_GROUP, Services.FACEBOOK_SERVICE, Services.ADDRESS_KEY);
    URI uriPath =
        valueToURI(registry, Services.MY_GROUP, Services.PATH_SERVICE, Services.ADDRESS_KEY);
    return new MWWebServiceClient(registry, uriFacebook, uriPath);
  }

  private WebTarget getFacebookTarget() {
    return this.client.target(this.facebookWebService);
  }

  private WebTarget getPathTarget() {
    return this.client.target(this.pathWebService);
  }

  private void throwForResponseStatus(Response response) throws MWWebServiceException {
    Response.StatusType status = response.getStatusInfo();
    if (status.getFamily() == Response.Status.Family.SUCCESSFUL) {
      return;
    }

    String message = String.format("%d %s", status.getStatusCode(), status.getReasonPhrase());
    throw new MWWebServiceException(message);
  }

  public String[] search(String string) throws MWWebServiceException {
    try (final Response response =
        this.getFacebookTarget().path("search").queryParam("string", string).request().get()) {
      this.throwForResponseStatus(response);

      GenericType<List<String>> type = new GenericType<List<String>>() {};
      List<String> entity = response.readEntity(type);
      return entity.toArray(new String[0]);
    }
  }

  public String getName(String id) throws MWWebServiceException {
    try (final Response response =
        this.getFacebookTarget().path("names").path(id).request().get()) {
      this.throwForResponseStatus(response);
      return response.readEntity(String.class);
    }
  }

  public String[] getFriends(String id) throws MWWebServiceException {
    try (final Response response =
        this.getFacebookTarget().path("friends").path(id).request().get()) {
      this.throwForResponseStatus(response);

      GenericType<List<String>> type = new GenericType<List<String>>() {};
      List<String> entity = response.readEntity(type);
      return entity.toArray(new String[0]);
    }
  }

  public MWPath getPath(String startID, String endID) throws MWWebServiceException {
    return this.getPath(startID, endID, true);
  }

  public MWPath getPath(String startID, String endID, boolean batched)
      throws MWWebServiceException {
    try (final Response response =
        this.getPathTarget()
            .path("path")
            .path(startID)
            .path(endID)
            .queryParam("batched", batched ? "true" : "false")
            .request()
            .get()) {
      this.throwForResponseStatus(response);
      return response.readEntity(MWPath.class);
    }
  }

  public String[] getNames(String[] ids) throws MWWebServiceException {
    try (final Response response =
        this.getFacebookTarget().path("names").request().post(Entity.json(ids))) {
      this.throwForResponseStatus(response);

      GenericType<List<String>> type = new GenericType<List<String>>() {};
      List<String> entity = response.readEntity(type);
      return entity.toArray(new String[0]);
    }
  }

  public Map<String, HashSet<String>> getFriends(String[] ids) throws MWWebServiceException {
    try (final Response response =
        this.getFacebookTarget().path("friends").request().post(Entity.json(ids))) {
      this.throwForResponseStatus(response);

      GenericType<Map<String, HashSet<String>>> type =
          new GenericType<Map<String, HashSet<String>>>() {};
      return response.readEntity(type);
    }
  }

  // #########
  // # SHELL #
  // #########

  private void printNames(String[] ids) throws MWWebServiceException {
    if (ids.length == 0) {
      System.out.println("ID | Username");
      System.out.println("---+---------");
      return;
    }

    int longestID =
        Arrays.stream(ids)
            .map(String::length)
            .collect(Collectors.maxBy(Comparator.naturalOrder()))
            .get();
    int idColumnWidth = Math.max(2, longestID);

    System.out.println(" ".repeat(idColumnWidth - 2) + "ID | Username");
    System.out.println("-".repeat(idColumnWidth) + "-+---------------");

    String[] names = this.getNames(ids);
    assert names.length == ids.length;
    for (int i = 0; i < ids.length; i++) {
      System.out.println(String.format("%" + idColumnWidth + "s | %s", ids[i], names[i]));
    }
  }

  @Override
  protected boolean processCommand(String[] args) throws MWWebServiceException {
    switch (args[0]) {
      case "help":
      case "h":
        System.out.println(
            "The following commands are available:\n"
                + "  help\n"
                + "  search <string>\n"
                + "  friends <id>\n"
                + "  path <start-id> <end-id>\n"
                + "  quit");
        break;
      case "search":
      case "s":
        if (args.length < 2) throw new IllegalArgumentException("Usage: search <string>");
        String[] names = this.search(args[1]);
        this.printNames(names);
        break;
      case "friends":
      case "f":
        if (args.length < 2) throw new IllegalArgumentException("Usage: friends <id>");
        String[] friends = this.getFriends(args[1]);
        this.printNames(friends);
        break;
      case "path":
      case "p":
        if (args.length < 3 || (args.length >= 4 && !args[3].equals("batched")))
          throw new IllegalArgumentException("Usage: path <start-id> <end-id> [ batched ]");
        MWPath path = this.getPath(args[1], args[2], args.length == 4);
        System.out.println("Number of calls: " + path.getNumberOfCalls());
        System.out.println("Number of IDs: " + path.getNumberOfIDs());
        System.out.println("Path:");
        this.printNames(path.getPath());
        break;
      case "bench":
      case "b":
        if (args.length < 1 || (args.length >= 2 && !args[1].equals("batched")))
          throw new IllegalArgumentException("Usage: bench [ batched ]");
        MWPath benchmark = this.getPath("1694452301", "100000859170147", args.length == 2);
        System.out.println("Number of calls: " + benchmark.getNumberOfCalls());
        System.out.println("Number of IDs: " + benchmark.getNumberOfIDs());
        System.out.println("Path:");
        this.printNames(benchmark.getPath());

        System.out.println();
        this.registry.putValue(
            Services.MY_GROUP,
            Services.PATH_SERVICE,
            Services.NUMBER_OF_IDS_KEY,
            "" + benchmark.getNumberOfIDs());
        System.out.printf(
            "Registered %s/%s/%s => %d\n",
            Services.MY_GROUP,
            Services.PATH_SERVICE,
            Services.NUMBER_OF_IDS_KEY,
            benchmark.getNumberOfIDs());
        this.registry.putValue(
            Services.MY_GROUP,
            Services.PATH_SERVICE,
            Services.NUMBER_OF_CALLS_KEY,
            "" + benchmark.getNumberOfCalls());
        System.out.printf(
            "Registered %s/%s/%s => %d\n",
            Services.MY_GROUP,
            Services.PATH_SERVICE,
            Services.NUMBER_OF_CALLS_KEY,
            benchmark.getNumberOfCalls());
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

  // ########
  // # MAIN #
  // ########

  public static void main(String[] args) {
    MWWebServiceClient client;
    try {
      client = MWWebServiceClient.fromRegistry(new MWRegistryClient());
    } catch (MWWebServiceException wse) {
      System.err.println("Web service error while initializing: " + wse.getMessage());
      System.exit(1);
      return;
    }
    client.shell();
  }
}
