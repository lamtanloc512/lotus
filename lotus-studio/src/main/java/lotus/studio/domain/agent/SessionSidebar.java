package lotus.studio.domain.agent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.agent.Session;

/**
 * What the Agent view's sidebar remembers besides the sessions it lists (ADR 0124): its search, its
 * filter, the pinned sessions, the replies not seen yet, the folded parents, the row under the
 * pointer, and which session started which. Value type; every change is pure.
 *
 * <p>Laws ({@code SessionSidebarLawsTest}): pinning then unpinning a session leaves no pin; folding
 * twice is as before; closing the search forgets what it held; the row under the pointer is only
 * forgotten by the row it names; {@link #observed} marks a session that stopped running while
 * another was shown, never the shown one, and forgets a mark once its session is shown or gone.
 *
 * @param searching the search field is open
 * @param query what the search field holds
 * @param filter the filter menu's choice
 * @param pins the sessions pinned first in their project, by id, which names their file; kept in
 *     the folder's workspace as {@code session-pin <id>} lines
 * @param unseen the sessions whose reply came while another was shown, by id
 * @param folded the sessions whose children are folded away, by id
 * @param hot the row under the pointer, by its key, which shows its pin and menu buttons
 * @param spawned the session that started each session started by another (ADR 0076), by the
 *     started one's id
 */
public record SessionSidebar(
    boolean searching,
    String query,
    SessionRows.Filter filter,
    Set<String> pins,
    Set<String> unseen,
    Set<String> folded,
    Optional<String> hot,
    Map<String, String> spawned) {

  /** Nothing searched, filtered, pinned, seen or folded. */
  public static final SessionSidebar EMPTY =
      new SessionSidebar(
          false,
          "",
          SessionRows.Filter.ALL,
          Set.of(),
          Set.of(),
          Set.of(),
          Optional.empty(),
          Map.of());

  public SessionSidebar {
    Objects.requireNonNull(query, "query");
    Objects.requireNonNull(filter, "filter");
    pins = Set.copyOf(pins);
    unseen = Set.copyOf(unseen);
    folded = Set.copyOf(folded);
    Objects.requireNonNull(hot, "hot");
    spawned = Map.copyOf(spawned);
  }

  /** The search open holding {@code q}, or closed; a closed search holds nothing. */
  public SessionSidebar searching(boolean on, String q) {
    var text = on ? q : "";
    return on == searching && text.equals(query)
        ? this
        : new SessionSidebar(on, text, filter, pins, unseen, folded, hot, spawned);
  }

  /** Listing only what {@code f} keeps. */
  public SessionSidebar filter(SessionRows.Filter f) {
    return f == filter
        ? this
        : new SessionSidebar(searching, query, f, pins, unseen, folded, hot, spawned);
  }

  /** With {@code p} as the pinned sessions. */
  public SessionSidebar pins(Set<String> p) {
    return p.equals(pins)
        ? this
        : new SessionSidebar(searching, query, filter, p, unseen, folded, hot, spawned);
  }

  /** Session {@code id} pinned first, or not. */
  public SessionSidebar pin(String id, boolean on) {
    var set = new HashSet<>(pins);
    if (on) {
      set.add(id);
    } else {
      set.remove(id);
    }
    return pins(set);
  }

  /** With {@code u} as the sessions with a reply not seen. */
  public SessionSidebar unseen(Set<String> u) {
    return u.equals(unseen)
        ? this
        : new SessionSidebar(searching, query, filter, pins, u, folded, hot, spawned);
  }

  /** The children of session {@code id} folded away, or shown again. Twice is as before. */
  public SessionSidebar fold(String id) {
    var set = new HashSet<>(folded);
    if (!set.remove(id)) {
      set.add(id);
    }
    return new SessionSidebar(searching, query, filter, pins, unseen, set, hot, spawned);
  }

  /** The pointer on row {@code key}, or off it: leaving a row forgets only that row. */
  public SessionSidebar hover(String key, boolean over) {
    var h =
        over
            ? Optional.of(key)
            : hot.filter(key::equals).isPresent() ? Optional.<String>empty() : hot;
    return h.equals(hot)
        ? this
        : new SessionSidebar(searching, query, filter, pins, unseen, folded, h, spawned);
  }

  /** Session {@code child} started by session {@code parent}; a session never starts itself. */
  public SessionSidebar spawned(String child, String parent) {
    if (child.equals(parent) || parent.equals(spawned.get(child))) {
      return this;
    }
    var map = new HashMap<>(spawned);
    map.put(child, parent);
    return new SessionSidebar(searching, query, filter, pins, unseen, folded, hot, map);
  }

  /** Without session {@code id}: its pin, its mark and its fold. */
  public SessionSidebar forgotten(String id) {
    if (!pins.contains(id) && !unseen.contains(id) && !folded.contains(id)) {
      return this;
    }
    var p = new HashSet<>(pins);
    p.remove(id);
    var u = new HashSet<>(unseen);
    u.remove(id);
    var f = new HashSet<>(folded);
    f.remove(id);
    return new SessionSidebar(searching, query, filter, p, u, f, hot, spawned);
  }

  /** Whether session {@code id} is pinned. */
  public boolean pinned(String id) {
    return pins.contains(id);
  }

  /** Whether a search or a filter narrows the lists. */
  public boolean narrowed() {
    return filter != SessionRows.Filter.ALL || !query.isBlank();
  }

  /** How session {@code s} stands, as its row's mark shows it. */
  public SessionRows.Status status(Session s) {
    return switch (s.phase()) {
      case RUNNING -> SessionRows.Status.RUNNING;
      case ASKING -> SessionRows.Status.WAITING;
      case IDLE -> unseen.contains(s.id()) ? SessionRows.Status.UNSEEN : SessionRows.Status.IDLE;
    };
  }

  /**
   * This sidebar once the agent went from {@code before} to {@code after}: a session that ran in
   * {@code before} and is idle now has a reply not seen, unless it is the one shown; the one shown
   * is seen; a session that is gone is forgotten. The same sidebar when the sessions did not
   * change.
   */
  public SessionSidebar observed(Agent before, Agent after) {
    var was = before.sessions();
    var now = after.sessions();
    var shown = after.session().id();
    if (was == now && before.current() == after.current()) {
      return this;
    }
    Set<String> out = null;
    if (was != now) {
      for (int i = 0; i < now.size(); i++) {
        var s = now.get(i);
        if (s.phase() != Session.Phase.IDLE || s.id().equals(shown) || unseen.contains(s.id())) {
          continue;
        }
        var then =
            i < was.size() && was.get(i).id().equals(s.id())
                ? was.get(i)
                : before.find(s.id()).orElse(null);
        if (then != null && then.phase() == Session.Phase.RUNNING) {
          if (out == null) {
            out = new HashSet<>(unseen);
          }
          out.add(s.id());
        }
      }
    }
    if (unseen.contains(shown) || !unseen.isEmpty() && was.size() != now.size()) {
      if (out == null) {
        out = new HashSet<>(unseen);
      }
      out.remove(shown);
      out.removeIf(id -> after.find(id).isEmpty());
    }
    return out == null ? this : unseen(out);
  }
}
