package mw.path;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import javax.inject.Singleton;
import javax.ws.rs.GET;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.core.Response;
import mw.client.MWRegistryClient;
import mw.client.MWWebServiceClient;
import mw.client.MWWebServiceException;
import org.glassfish.jersey.grizzly2.httpserver.GrizzlyHttpServerFactory;
import org.glassfish.jersey.server.ResourceConfig;

@Singleton
@Path("path")
public class MWPathServer {

  private static final String GROUP_ID = "gruppe6";
  private static final String SERVICE_ID = "path";
  private static final String KEY_ID = "address";

  private final class CircleOfFriendship {
    private Set<String> next;
    private Set<String> seen;
    private final CountedFriendsGetter getter;

    public CircleOfFriendship(String center, CountedFriendsGetter getter) {
      this.next = new HashSet<>(Arrays.asList(center));
      this.seen = new HashSet<>();
      this.getter = getter;
    }

    public Set<String> getFriendsInside() {
      return seen;
    }

    public void expand() throws MWWebServiceException {
      Set<String> next = this.next;
      this.next = new HashSet<>();
      for (String id : next) {
        this.seen.add(id);
        this.next.addAll(this.getter.getFriends(id));
      }
      this.next.removeAll(this.seen);
    }
  }

  private final class CountedFriendsGetter {
    private int numberOfCalls = 0;
    private final Map<String, Collection<String>> friendships = new HashMap<>();

    public int getNumberOfCalls() {
      return this.numberOfCalls;
    }

    public Map<String, Collection<String>> getFriendships() {
      return this.friendships;
    }

    public Collection<String> getFriends(String id) throws MWWebServiceException {
      Collection<String> friends = this.friendships.get(id);
      if (friends == null) {
        this.numberOfCalls++;
        friends = Arrays.asList(MWPathServer.this.client.getFriends(id));
        this.friendships.put(id, friends);
      }
      return friends;
    }
  }

  private static final MWRegistryClient registry = new MWRegistryClient();
  private final MWWebServiceClient client;

  public MWPathServer() throws MWWebServiceException {
    this.client = MWWebServiceClient.fromRegistry(registry);
  }

  @GET
  @Path("{startID}/{endID}")
  public Response getPath(@PathParam("startID") String startID, @PathParam("endID") String endID) {
    CountedFriendsGetter getter = new CountedFriendsGetter();
    CircleOfFriendship start = new CircleOfFriendship(startID, getter);
    CircleOfFriendship end = new CircleOfFriendship(endID, getter);

    boolean expandStart = true;
    while (Collections.disjoint(start.getFriendsInside(), end.getFriendsInside())) {
      try {
        (expandStart ? start : end).expand();
      } catch (MWWebServiceException wse) {
        return Response.serverError().entity(wse.getMessage()).build();
      }
      expandStart = !expandStart;
    }

    Map<String, Collection<String>> friendships = getter.getFriendships();
    String[] path = MWDijkstra.getShortestPath(startID, endID, friendships);

    Collection<String> allIDs = new HashSet<>(friendships.keySet());
    for (Collection<String> ids : friendships.values()) {
      allIDs.addAll(ids);
    }
    int numberOfIDs = allIDs.size();

    MWPath result = new MWPath(path, numberOfIDs, getter.getNumberOfCalls());
    return Response.ok(result).build();
  }

  public static void die(String msg) {
    System.err.println("Error: " + msg);
    System.err.println("Usage: java " + MWPathServer.class.getName() + " <URI>");
    System.exit(1);
  }

  public static void main(String[] args) {
    if (args.length != 1) {
      die("expected 1 argument");
      return;
    }

    URI uri;
    try {
      uri = new URI(args[0]);
    } catch (URISyntaxException use) {
      die("invalid URI");
      return;
    }

    try {
      registry.putValue(GROUP_ID, SERVICE_ID, KEY_ID, uri.toString());
    } catch (MWWebServiceException wse) {
      System.err.println("Failed to register path service: " + wse);
      System.exit(1);
      return;
    }

    ResourceConfig config = new ResourceConfig(MWPathServer.class);
    GrizzlyHttpServerFactory.createHttpServer(uri, config);
  }
}
