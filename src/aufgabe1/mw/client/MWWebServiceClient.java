package mw.client;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import javax.ws.rs.client.Client;
import javax.ws.rs.client.WebTarget;
import javax.ws.rs.core.GenericType;
import javax.ws.rs.core.Response;
import mw.Services;
import org.glassfish.jersey.client.JerseyClientBuilder;

public class MWWebServiceClient extends MWShell {

  private final URI webService;
  private final Client client = JerseyClientBuilder.createClient();

  public MWWebServiceClient(URI webService) {
    this.webService = webService;
  }

  public static MWWebServiceClient fromRegistry(MWRegistryClient registry)
      throws MWWebServiceException {
    String address =
        registry.getValue(Services.I4_GROUP, Services.FACEBOOK_SERVICE, Services.ADDRESS_KEY);

    URI uri;
    try {
      uri = new URI(address);
    } catch (URISyntaxException e) {
      String message = String.format(" Address from registry (\"%s\") is not a valid URI", address);
      throw new MWWebServiceException(message, e);
    }

    return new MWWebServiceClient(uri);
  }

  private WebTarget getTarget() {
    return this.client.target(this.webService);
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
        this.getTarget().path("search").queryParam("string", string).request().get()) {
      this.throwForResponseStatus(response);

      GenericType<List<String>> type = new GenericType<List<String>>() {};
      List<String> entity = response.readEntity(type);
      return entity.toArray(new String[0]);
    }
  }

  public String getName(String id) throws MWWebServiceException {
    try (final Response response = this.getTarget().path("names").path(id).request().get()) {
      this.throwForResponseStatus(response);
      return response.readEntity(String.class);
    }
  }

  public String[] getFriends(String id) throws MWWebServiceException {
    try (final Response response = this.getTarget().path("friends").path(id).request().get()) {
      this.throwForResponseStatus(response);

      GenericType<List<String>> type = new GenericType<List<String>>() {};
      List<String> entity = response.readEntity(type);
      return entity.toArray(new String[0]);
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
    for (String id : ids) {
      System.out.println(String.format("%" + idColumnWidth + "s | %s", id, this.getName(id)));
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
