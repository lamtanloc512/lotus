package lotus.studio.domain.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.agent.Session;
import lotus.git.Git;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.markdown.Memo;

/**
 * The Agent view's header over the conversation (ADR 0124), as values and rules: the tabs a session
 * reads as (Chat, Trajectory, Statistics), the sub-agent it shows in its place, the header's
 * popovers, and the order ⌃Tab, ⌃⇧Tab and ⌘1 to ⌘9 go through the sidebar's sessions in ({@link
 * #order}). Each session keeps its tab and the sub-agent it shows ({@link State}, in {@link
 * Agent#header}). Pure functions on values.
 */
public final class SessionHeader {

  private SessionHeader() {}

  /** The three ways to read a session. */
  public enum Tab {
    CHAT("Chat"),
    TRAJECTORY("Trajectory"),
    STATISTICS("Statistics");

    private final String label;

    Tab(String label) {
      this.label = label;
    }

    /** What the tab row calls it. */
    public String label() {
      return label;
    }
  }

  /** The header's popovers, opened as a menu over the window. */
  public enum Pop {
    /** The sub-agents of the session, a row each that shows it. */
    SWITCHER,
    /** The project, branch, local changes and sub-agents at work. */
    ENVIRONMENT,
    /** Rename, Copy Session ID, Delete. */
    MORE
  }

  /**
   * What one session shows under the header. Value type.
   *
   * @param tab the tab shown
   * @param agent the sub-agent shown in the session's place, by id; empty for the session itself
   * @param visited the tabs opened since the session was made, the shown one among them: they stay
   *     laid out under the shown one, so each keeps its scroll
   */
  public record Reading(Tab tab, Optional<String> agent, Set<Tab> visited) {

    /** A session as it starts: its own conversation, in Chat. */
    public static final Reading START = new Reading(Tab.CHAT, Optional.empty(), Set.of(Tab.CHAT));

    public Reading {
      Objects.requireNonNull(tab, "tab");
      Objects.requireNonNull(agent, "agent");
      var all = EnumSet.of(tab);
      all.addAll(visited);
      visited = Set.copyOf(all);
    }

    /** This showing {@code t}. */
    public Reading tab(Tab t) {
      return new Reading(t, agent, visited);
    }

    /** This showing sub-agent {@code a}, or the session itself when empty. */
    public Reading agent(Optional<String> a) {
      return new Reading(tab, a, visited);
    }
  }

  /**
   * What each session shows under the header, by session id; a session that shows what it started
   * with has no entry. Value type.
   *
   * <p>Laws ({@code SessionHeaderLawsTest}): {@code with(id, r).of(id)} is {@code r}; {@code
   * with(a, r).of(b)} is {@code of(b)} for {@code a ≠ b}; {@code with(id, of(id))} equals this;
   * {@code forgotten(id).of(id)} is {@link Reading#START}.
   */
  public record State(Map<String, Reading> sessions) {

    /** No session has left its start. */
    public static final State EMPTY = new State(Map.of());

    public State {
      sessions = Map.copyOf(sessions);
    }

    /** What session {@code id} shows. */
    public Reading of(String id) {
      return sessions.getOrDefault(id, Reading.START);
    }

    /** This with session {@code id} showing {@code r}. */
    public State with(String id, Reading r) {
      if (r.equals(of(id))) {
        return this;
      }
      var map = new HashMap<>(sessions);
      if (r.equals(Reading.START)) {
        map.remove(id);
      } else {
        map.put(id, r);
      }
      return new State(map);
    }

    /** This without session {@code id}: the session is gone. */
    public State forgotten(String id) {
      if (!sessions.containsKey(id)) {
        return this;
      }
      var map = new HashMap<>(sessions);
      map.remove(id);
      return new State(map);
    }
  }

  /** What the session shown in {@code a} shows under the header. */
  public static Reading reading(Agent a) {
    return a.header().of(a.session().id());
  }

  /** The sub-agent session {@code s} shows in its place in {@code a}, if it still has it. */
  public static Optional<Session.SubAgent> shown(Agent a, Session s) {
    return a.header().of(s.id()).agent().flatMap(id -> agent(s, id));
  }

  private record Same(Object of) {
    @Override
    public boolean equals(Object o) {
      return o instanceof Same(var other) && other == of;
    }

    @Override
    public int hashCode() {
      return System.identityHashCode(of);
    }
  }

  private record AgentKey(Same items, String agent) {}

  /** What a session's items hold, worked out once per change of them: never per frame. */
  private static final Memo<AgentKey, Optional<Session.SubAgent>> AGENTS =
      new Memo<>(64, 64, x -> 1);

  private static final Memo<Same, Boolean> STARTED = new Memo<>(64, 64, x -> 1);

  /** Sub-agent {@code id} of {@code s}, at any depth. */
  public static Optional<Session.SubAgent> agent(Session s, String id) {
    return AGENTS.get(new AgentKey(new Same(s.items()), id), x -> s.agent(id));
  }

  /** Whether {@code s} started any sub-agent. */
  public static boolean started(Session s) {
    return STARTED.get(new Same(s.items()), x -> !s.agents().isEmpty());
  }

  /**
   * The sessions the sidebar lists, in its order: the open folder's project's, as many as it shows
   * ({@link ProjectSessions#latest}); none without a folder.
   */
  public static List<ProjectSessions.Entry> order(Studio s) {
    var root = s.folder().root();
    if (root.isEmpty()) {
      return List.of();
    }
    var a = s.agent();
    var p = s.pickers();
    var project = ProjectSessions.project(p.projects(), p.owner(), root.get());
    boolean more = a.open(Agent.sessions(project), false);
    return ProjectSessions.latest(a, more ? ProjectSessions.MORE : ProjectSessions.SHOWN).entries();
  }

  /** What opening {@code e} sends: show it when open, read it back when kept on disk only. */
  public static Message open(ProjectSessions.Entry e) {
    return e.live() ? new AgentMessage.Select(e.id()) : new AgentMessage.Reopen(e.id());
  }

  /**
   * Where {@code by} rows on from the shown session's row lands among {@code rows} rows, round the
   * end; from the first row going on and the last going back when the shown session has none
   * ({@code at} negative). Pure.
   */
  public static int step(int at, int by, int rows) {
    if (at < 0) {
      return by > 0 ? 0 : rows - 1;
    }
    return Math.floorMod(at + by, rows);
  }

  /** A sub-agent's title: the first line of its task, else what it is called. */
  public static String title(Session.SubAgent a) {
    var task = firstLine(a.task());
    return task.isEmpty() ? a.label() : task;
  }

  /**
   * What a sub-agent used, in tokens: its context after its last call and what it wrote; empty
   * before it reported any.
   */
  public static String tokens(Session.SubAgent a) {
    var u = a.session().usage();
    int n = u.context() + u.output();
    return n == 0 ? "" : ContextUse.tokens(n) + " tok";
  }

  /** Whether sub-agent {@code a} is still at work: running, waiting on its parent, or behind. */
  public static boolean working(Session.SubAgent a) {
    return switch (a.state()) {
      case RUNNING, WAITING, BACKGROUND -> true;
      case DONE, FAILED, STOPPED -> false;
    };
  }

  /**
   * A sub-agent where the switcher lists it.
   *
   * @param agent the sub-agent
   * @param depth how many sub-agents started it, 0 for one the session started
   * @param path the ids from the session's own down to it, by {@code /}: its key in the list
   */
  public record Placed(Session.SubAgent agent, int depth, String path) {}

  /** Every sub-agent of {@code s}, depth first, each followed by its own. */
  public static List<Placed> all(Session s) {
    var out = new ArrayList<Placed>();
    walk(s, 0, "", out);
    return out;
  }

  private static void walk(Session s, int depth, String above, List<Placed> out) {
    for (var a : s.agents()) {
      var path = above.isEmpty() ? a.id() : above + "/" + a.id();
      out.add(new Placed(a, depth, path));
      walk(a.session(), depth + 1, path, out);
    }
  }

  /**
   * The first line of {@code text} with its Markdown marks taken off, cut to 120 characters: a
   * sub-agent's task as one line.
   */
  public static String firstLine(String text) {
    var line =
        text.strip()
            .lines()
            .findFirst()
            .orElse("")
            .strip()
            .replaceAll("^(#+|[-*+>]|\\d+[.)])\\s+", "")
            .replaceAll("!?\\[([^\\]]*)]\\([^)]*\\)", "$1")
            .replaceAll("(\\*\\*|__|`)", "")
            .replaceAll("(^|\\s)[*_]([^*_\\s][^*_]*)[*_](?=\\s|[.,:;!?]|$)", "$1$2");
    return line.length() > 120 ? line.substring(0, 119) + "…" : line;
  }

  /** The sub-agent of {@code s}, at any depth, whose own conversation holds call {@code call}. */
  public static Optional<Session.SubAgent> owner(Session s, String call) {
    for (var a : s.agents()) {
      var own =
          a.session().items().stream()
              .anyMatch(i -> i instanceof Session.Tool t && t.call().equals(call));
      if (own) {
        return Optional.of(a);
      }
      var deeper = owner(a.session(), call);
      if (deeper.isPresent()) {
        return deeper;
      }
    }
    return Optional.empty();
  }

  /** Whether what session {@code s} asks the user is asked by sub-agent {@code a} or its own. */
  public static boolean asksFor(Session s, Session.SubAgent a) {
    for (var tool : s.asking()) {
      var o = owner(s, tool.call());
      if (o.isPresent() && a.holds(o.get().id())) {
        return true;
      }
    }
    return false;
  }

  /**
   * A file git lists as changed in the open checkout, as the Environment popover counts it.
   *
   * @param path the path git names, from the repository's top
   * @param staged whether it is listed on the staged side
   */
  public record Changed(String path, boolean staged) {}

  /**
   * The files {@code status} lists as changed, conflicts first, then the unstaged, then the staged;
   * ignored files and folders that are not untracked left out.
   */
  public static List<Changed> changed(Git.Status status) {
    var out = new ArrayList<Changed>();
    for (int pass = 0; pass < 3; pass++) {
      for (var e : status.entries()) {
        if (e instanceof Git.Ignored || e.path().endsWith("/") && !(e instanceof Git.Untracked)) {
          continue;
        }
        int kind = e instanceof Git.Unmerged ? 0 : e.unstaged() ? 1 : e.staged() ? 2 : -1;
        if (kind != pass) {
          continue;
        }
        out.add(new Changed(GitRules.pathOf(e), kind == 2));
      }
    }
    return List.copyOf(out);
  }

  /** The folder the session works in, as the Environment popover names it. */
  public static Path project(Studio s) {
    var root = s.folder().root().orElse(s.pickers().home());
    return s.pickers().owner().orElse(root);
  }
}
