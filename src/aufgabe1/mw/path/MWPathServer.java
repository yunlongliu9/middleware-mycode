package mw.path;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.inject.Singleton;
import javax.ws.rs.GET;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.Response;
import mw.Services;
import mw.client.MWRegistryClient;
import mw.client.MWWebServiceClient;
import mw.client.MWWebServiceException;
import org.glassfish.jersey.grizzly2.httpserver.GrizzlyHttpServerFactory;
import org.glassfish.jersey.server.ResourceConfig;

@Singleton
@Path("path")
public class MWPathServer {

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

    public Set<String> getFriendsFull() {
      Set<String> full = new HashSet<>(this.seen.size() + this.next.size());
      full.addAll(this.seen);
      full.addAll(this.next);
      return full;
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

    private void expandBatched(Map<String, Collection<String>> friendships) {
      this.seen.addAll(friendships.keySet());

      this.next = new HashSet<>();
      friendships.values().stream().forEach((n) -> this.next.addAll(n));
      this.next.removeAll(this.seen);
    }

    public void expandBatched() throws MWWebServiceException {
      expandBatched(this.getter.getFriendsBatched(this.next));
    }

    public static void expandBatched(CircleOfFriendship circleA, CircleOfFriendship circleB)
        throws MWWebServiceException {
      Collection<String> combinedNext = new HashSet<>(circleA.next.size() + circleB.next.size());
      combinedNext.addAll(circleA.next);
      combinedNext.addAll(circleB.next);

      assert circleA.getter == circleB.getter;
      Map<String, Collection<String>> combinedFriendships =
          circleA.getter.getFriendsBatched(combinedNext);
      Map<String, Collection<String>> friendshipsA =
          circleA.next.stream().collect(Collectors.toMap((k) -> k, combinedFriendships::get));
      Map<String, Collection<String>> friendshipsB =
          circleB.next.stream().collect(Collectors.toMap((k) -> k, combinedFriendships::get));
      circleA.expandBatched(friendshipsA);
      circleB.expandBatched(friendshipsB);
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

    public Map<String, Collection<String>> getFriendsBatched(Collection<String> ids)
        throws MWWebServiceException {
      Map<String, Collection<String>> requestedFriendships = new HashMap<>();
      List<String> missing = new ArrayList<>();
      for (String id : ids) {
        Collection<String> friends = this.friendships.get(id);
        if (friends != null) {
          requestedFriendships.put(id, friends);
        } else {
          missing.add(id);
        }
      }

      if (!missing.isEmpty()) {
        this.numberOfCalls++;
        Map<String, HashSet<String>> newFriendships =
            MWPathServer.this.client.getFriends(missing.toArray(new String[0]));
        requestedFriendships.putAll(newFriendships);
        this.friendships.putAll(newFriendships);
      }
      return requestedFriendships;
    }
  }

  private static final MWRegistryClient registry = new MWRegistryClient();
  private final MWWebServiceClient client;

  public MWPathServer() throws MWWebServiceException {
    this.client = MWWebServiceClient.fromRegistry(registry);
  }

  private CountedFriendsGetter getFriendships(String startID, String endID, boolean batched)
      throws MWWebServiceException {
    CountedFriendsGetter getter = new CountedFriendsGetter();
    CircleOfFriendship start = new CircleOfFriendship(startID, getter);
    CircleOfFriendship end = new CircleOfFriendship(endID, getter);

    if (batched) {
      while (Collections.disjoint(start.getFriendsFull(), end.getFriendsFull())) {
        CircleOfFriendship.expandBatched(start, end);
      }
    } else {
      boolean expandStart = true;
      while (Collections.disjoint(start.getFriendsFull(), end.getFriendsFull())) {
        (expandStart ? start : end).expand();
        expandStart = !expandStart;
      }
    }

    return getter;
  }

  @GET
  @Path("{startID}/{endID}")
  public Response getPath(
      @PathParam("startID") String startID,
      @PathParam("endID") String endID,
      @QueryParam("batched") boolean batched) {
    CountedFriendsGetter getter;
    try {
      getter = this.getFriendships(startID, endID, batched);
    } catch (MWWebServiceException wse) {
      return Response.serverError().entity(wse.getMessage()).build();
    }

    Map<String, Collection<String>> friendships = getter.getFriendships();
    String[] path = MWDijkstra.getShortestPath(startID, endID, friendships);

    MWPath result = new MWPath(path, friendships.size(), getter.getNumberOfCalls());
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
      registry.putValue(
          Services.MY_GROUP, Services.PATH_SERVICE, Services.ADDRESS_KEY, uri.toString());
    } catch (MWWebServiceException wse) {
      System.err.println("Failed to register path service: " + wse);
      System.exit(1);
      return;
    }

    ResourceConfig config = new ResourceConfig(MWPathServer.class);
    GrizzlyHttpServerFactory.createHttpServer(uri, config);
  }
}
