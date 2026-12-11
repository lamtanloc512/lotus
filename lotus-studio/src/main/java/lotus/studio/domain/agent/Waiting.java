package lotus.studio.domain.agent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The requests written while each session worked (ADR 0034): those sent with Enter, waiting above
 * the composer until the agent waits on a call and they can go into its turn as steers; those
 * queued with ⌘↩, waiting for the turn to end; the steer each session's backend is being asked to
 * take, one at a time so the backend gets them in the order they were sent; and the summary each
 * session's model is making, or that waits for the turn to end ({@link Compaction}). Value type;
 * every change is pure.
 *
 * <p>Laws ({@code SteerEndLawsTest}): what waits is kept in the order written; taking a request
 * back ({@link #unqueued}) counts those waiting to steer first, then the queue, and leaves the
 * others in order; forgetting a session leaves the others' as they were.
 *
 * @param steers the requests sent with Enter while each session was busy, oldest first, by session
 * @param queued the requests waiting for each session's turn to end, oldest first, by session
 * @param sending the steer each busy session's backend is being asked to take, by session
 * @param summing the summary each session's model is making or that waits to go in, by session
 */
public record Waiting(
    Map<String, List<String>> steers,
    Map<String, List<String>> queued,
    Map<String, String> sending,
    Map<String, Compaction> summing) {

  /** Nothing waits in any session. */
  public static final Waiting EMPTY = new Waiting(Map.of(), Map.of(), Map.of(), Map.of());

  public Waiting {
    steers = copy(Objects.requireNonNull(steers, "steers"));
    queued = copy(Objects.requireNonNull(queued, "queued"));
    sending = Map.copyOf(sending);
    summing = Map.copyOf(summing);
  }

  /** The requests and steers waiting, no summary being made. */
  public Waiting(
      Map<String, List<String>> steers,
      Map<String, List<String>> queued,
      Map<String, String> sending) {
    this(steers, queued, sending, Map.of());
  }

  /** The summary session {@code id}'s model is making, or that waits to go in, if any. */
  public Optional<Compaction> summing(String id) {
    return Optional.ofNullable(summing.get(id));
  }

  /** Session {@code id}'s summary set to {@code c}, or (empty) none. */
  public Waiting summing(String id, Optional<Compaction> c) {
    var map = new HashMap<>(summing);
    c.ifPresentOrElse(x -> map.put(id, x), () -> map.remove(id));
    return new Waiting(steers, queued, sending, map);
  }

  /**
   * The requests sent with Enter while session {@code id} works, oldest first, waiting for a moment
   * its agent can take them into the running turn.
   */
  public List<String> steers(String id) {
    return steers.getOrDefault(id, List.of());
  }

  /** Session {@code id}'s requests waiting to steer set to {@code list}. */
  public Waiting steers(String id, List<String> list) {
    return new Waiting(put(steers, id, list), queued, sending, summing);
  }

  /** The requests waiting for session {@code id}'s turn to end, oldest first. */
  public List<String> queue(String id) {
    return queued.getOrDefault(id, List.of());
  }

  /** Session {@code id}'s requests waiting for its turn's end set to {@code list}. */
  public Waiting queue(String id, List<String> list) {
    return new Waiting(steers, put(queued, id, list), sending, summing);
  }

  /** The steer session {@code id}'s backend is being asked to take, if one is. */
  public Optional<String> sending(String id) {
    return Optional.ofNullable(sending.get(id));
  }

  /**
   * Session {@code id}'s backend asked to take steer {@code steer}, or (empty) asked nothing now.
   */
  public Waiting sending(String id, Optional<String> steer) {
    var map = new HashMap<>(sending);
    steer.ifPresentOrElse(x -> map.put(id, x), () -> map.remove(id));
    return new Waiting(steers, queued, map, summing);
  }

  /**
   * With {@code requests} waiting for session {@code id}'s turn: before those waiting ({@code
   * first}), or after.
   */
  public Waiting queued(String id, List<String> requests, boolean first) {
    if (requests.isEmpty()) {
      return this;
    }
    var list = new ArrayList<>(first ? requests : queue(id));
    list.addAll(first ? queue(id) : requests);
    return queue(id, list);
  }

  /**
   * Request {@code index} waiting in session {@code id}, counted over those waiting to steer, then
   * those waiting for the turn's end, and what waits without it; empty when there is no such
   * request.
   */
  public Optional<Taken> unqueued(String id, int index) {
    var steering = new ArrayList<>(steers(id));
    var list = new ArrayList<>(queue(id));
    if (index < 0 || index >= steering.size() + list.size()) {
      return Optional.empty();
    }
    var text =
        index < steering.size() ? steering.remove(index) : list.remove(index - steering.size());
    return Optional.of(new Taken(text, queue(id, list).steers(id, steering)));
  }

  /** Without anything waiting in session {@code id}, which is closed. */
  public Waiting forgotten(String id) {
    if (!steers.containsKey(id)
        && !queued.containsKey(id)
        && !sending.containsKey(id)
        && !summing.containsKey(id)) {
      return this;
    }
    var s = new HashMap<>(steers);
    s.remove(id);
    var q = new HashMap<>(queued);
    q.remove(id);
    var x = new HashMap<>(sending);
    x.remove(id);
    var c = new HashMap<>(summing);
    c.remove(id);
    return new Waiting(s, q, x, c);
  }

  /**
   * A request taken out of the line, and what waits without it.
   *
   * @param text the request
   * @param rest what waits after it was taken
   */
  public record Taken(String text, Waiting rest) {
    public Taken {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(rest, "rest");
    }
  }

  private static Map<String, List<String>> put(
      Map<String, List<String>> map, String id, List<String> list) {
    var out = new HashMap<>(map);
    if (list.isEmpty()) {
      out.remove(id);
    } else {
      out.put(id, list);
    }
    return out;
  }

  private static Map<String, List<String>> copy(Map<String, List<String>> map) {
    var out = new HashMap<String, List<String>>();
    map.forEach((k, v) -> {
      if (!v.isEmpty()) {
        out.put(k, List.copyOf(v));
      }
    });
    return Map.copyOf(out);
  }
}
