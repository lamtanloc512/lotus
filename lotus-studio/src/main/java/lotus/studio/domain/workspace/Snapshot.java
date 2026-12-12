package lotus.studio.domain.workspace;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import lotus.agent.scope.AgentSettings;
import lotus.api.Axis;
import lotus.api.Result;
import lotus.api.Viewport;
import lotus.studio.domain.bots.Bots;
import lotus.studio.domain.editor.Panes;

/**
 * A folder's window as it was left, kept for the next launch on that folder: its tabs with their
 * carets and scroll, the tab shown, the unfolded folders, the panels, the split panes, the
 * terminals' shells, and the agent's side: whether its panel sat beside the editor, its sessions in
 * order, the one shown, what is typed in each and the ones pinned in the Agent view's sidebar, and
 * what the Search page was asked: its query and file filters (ADR 0117). Written as text ({@link
 * #encode}, {@link #decode}).
 *
 * <p>Laws: {@code decode(encode(w))} is {@code w}; decoding any text gives a snapshot or an error,
 * never an exception; a file of version 1, which knew no panes, and of version 2, which knew no
 * shells, and of version 3, which knew no sidebar width, and of version 4, which knew no sessions,
 * and of version 5, which knew no pins and no search asked, and of version 6, which knew no bots,
 * and of version 7, which knew no sessions bots run, still read, with none; a draft kept, a
 * session's bots, and the bot and worktree a session runs with, are about a session the snapshot
 * names. Value type.
 *
 * @param tabs the open files, left to right
 * @param shown the file shown, if any
 * @param unfolded the folders unfolded in the folder panel
 * @param terminal whether the terminal panel was open
 * @param height the terminal panel's height
 * @param search whether the sidebar showed the Search page
 * @param panes how the editor was split, when it was; its panes hold only files of {@code tabs}
 * @param shells the folders the terminal panel's shells ran in, in order, empty for the home
 *     folder; a task's terminal is not kept
 * @param shell the shell the panel showed, a place in {@code shells}, or -1
 * @param sidebar the sidebar's width, or 0 when it was not kept
 * @param agent whether the agent's panel sat beside the editor
 * @param sessions the agent's sessions in the folder, by their ids, oldest first, as its files name
 *     them
 * @param session the session shown, a place in {@code sessions}, or -1
 * @param drafts what is typed in each session and not sent, by its id, without the empty ones
 * @param pins the sessions pinned first in the Agent view's sidebar, by their ids, which name their
 *     files; sorted, each once
 * @param asked what the Search page was asked: its query and the globs of its file filters
 * @param bots each session's own bots (ADR 0076): by its id, then the bot's, those it turned off or
 *     gave another model or effort; none that changes nothing
 * @param spawned the sessions a bot runs, by their ids: the session that started each and its bot
 * @param trees the worktree each session a worktree bot runs works in, by its id
 */
public record Snapshot(
    List<FileTab> tabs,
    Optional<Path> shown,
    Set<Path> unfolded,
    boolean terminal,
    float height,
    boolean search,
    Optional<Panes> panes,
    List<Optional<Path>> shells,
    int shell,
    int sidebar,
    boolean agent,
    List<String> sessions,
    int session,
    Map<String, String> drafts,
    List<String> pins,
    Searched asked,
    Map<String, Map<String, Bots.Override>> bots,
    Map<String, Bots.Spawned> spawned,
    Map<String, Path> trees) {

  /** The first line of a workspace file: its format and version. */
  public static final String HEADER = "lotus-studio-workspace 8";

  /** The first line of a workspace file written before the sessions bots run were kept. */
  public static final String HEADER_7 = "lotus-studio-workspace 7";

  /** The first line of a workspace file written before each session's bots were kept. */
  public static final String HEADER_6 = "lotus-studio-workspace 6";

  /**
   * The first line of a workspace file written before the sidebar's pins and the Search page's
   * query were kept.
   */
  public static final String HEADER_5 = "lotus-studio-workspace 5";

  /** The first line of a workspace file written before the agent's sessions were kept. */
  public static final String HEADER_4 = "lotus-studio-workspace 4";

  /** The first line of a workspace file written before the sidebar's width was kept. */
  public static final String HEADER_3 = "lotus-studio-workspace 3";

  /** The first line of a workspace file written before the shells were kept. */
  public static final String HEADER_2 = "lotus-studio-workspace 2";

  /** The first line of a workspace file written before the panes were kept. */
  public static final String HEADER_1 = "lotus-studio-workspace 1";

  public Snapshot {
    tabs = List.copyOf(tabs);
    Objects.requireNonNull(shown, "shown");
    unfolded = Set.copyOf(new LinkedHashSet<>(unfolded));
    if (!Float.isFinite(height) || height < 0) {
      throw new IllegalArgumentException("not a height: " + height);
    }
    Objects.requireNonNull(panes, "panes");
    panes = panes.map(p -> p.dropping(Optional.empty()));
    shells = List.copyOf(shells);
    shell = Math.clamp(shell, shells.isEmpty() ? -1 : 0, shells.size() - 1);
    sidebar = Math.max(0, sidebar);
    Objects.requireNonNull(sessions, "sessions");
    sessions = List.copyOf(sessions);
    session = Math.clamp(session, sessions.isEmpty() ? -1 : 0, sessions.size() - 1);
    sessions.forEach(id -> Objects.requireNonNull(id, "a session's id"));
    drafts = keptDrafts(sessions, drafts);
    pins = pins.stream().sorted().distinct().toList();
    Objects.requireNonNull(asked, "asked");
    bots = keptBots(sessions, bots);
    spawned = only(sessions, spawned);
    trees = only(sessions, trees);
  }

  /** The entries of {@code map} about a session of {@code sessions}. */
  private static <V> Map<String, V> only(List<String> sessions, Map<String, V> map) {
    var out = new HashMap<String, V>();
    map.forEach((id, v) -> {
      if (sessions.contains(id)) {
        out.put(id, Objects.requireNonNull(v, "a session's entry"));
      }
    });
    return Map.copyOf(out);
  }

  /** A window that kept no session a bot runs. */
  public Snapshot(
      List<FileTab> tabs,
      Optional<Path> shown,
      Set<Path> unfolded,
      boolean terminal,
      float height,
      boolean search,
      Optional<Panes> panes,
      List<Optional<Path>> shells,
      int shell,
      int sidebar,
      boolean agent,
      List<String> sessions,
      int session,
      Map<String, String> drafts,
      List<String> pins,
      Searched asked,
      Map<String, Map<String, Bots.Override>> bots) {
    this(
        tabs, shown, unfolded, terminal, height, search, panes, shells, shell, sidebar, agent,
        sessions, session, drafts, pins, asked, bots, Map.of(), Map.of());
  }

  /** A window that kept no session's bots. */
  public Snapshot(
      List<FileTab> tabs,
      Optional<Path> shown,
      Set<Path> unfolded,
      boolean terminal,
      float height,
      boolean search,
      Optional<Panes> panes,
      List<Optional<Path>> shells,
      int shell,
      int sidebar,
      boolean agent,
      List<String> sessions,
      int session,
      Map<String, String> drafts,
      List<String> pins,
      Searched asked) {
    this(
        tabs, shown, unfolded, terminal, height, search, panes, shells, shell, sidebar, agent,
        sessions, session, drafts, pins, asked, Map.of());
  }

  /** The bots of the sessions in {@code sessions} that change something, each map copied. */
  private static Map<String, Map<String, Bots.Override>> keptBots(
      List<String> sessions, Map<String, Map<String, Bots.Override>> bots) {
    var out = new HashMap<String, Map<String, Bots.Override>>();
    bots.forEach((id, mine) -> {
      if (sessions.contains(id)) {
        var changed = new HashMap<String, Bots.Override>();
        mine.forEach((bot, o) -> {
          if (!o.none()) {
            changed.put(bot, o);
          }
        });
        if (!changed.isEmpty()) {
          out.put(id, Map.copyOf(changed));
        }
      }
    });
    return Map.copyOf(out);
  }

  /** A window that kept no pinned sessions and whose Search page was asked nothing. */
  public Snapshot(
      List<FileTab> tabs,
      Optional<Path> shown,
      Set<Path> unfolded,
      boolean terminal,
      float height,
      boolean search,
      Optional<Panes> panes,
      List<Optional<Path>> shells,
      int shell,
      int sidebar,
      boolean agent,
      List<String> sessions,
      int session,
      Map<String, String> drafts) {
    this(
        tabs,
        shown,
        unfolded,
        terminal,
        height,
        search,
        panes,
        shells,
        shell,
        sidebar,
        agent,
        sessions,
        session,
        drafts,
        List.of(),
        Searched.NONE,
        Map.of());
  }

  /**
   * What the sidebar's Search page was asked (ADR 0117): the query, and the globs of the files to
   * include and to exclude, each kept on one line ({@link Lines}). Value type.
   */
  public record Searched(String query, String include, String exclude) {

    /** Nothing asked. */
    public static final Searched NONE = new Searched("", "", "");

    public Searched {
      Objects.requireNonNull(query, "query");
      Objects.requireNonNull(include, "include");
      Objects.requireNonNull(exclude, "exclude");
    }
  }

  /** A window that kept no sessions with the agent and did not show its panel. */
  public Snapshot(
      List<FileTab> tabs,
      Optional<Path> shown,
      Set<Path> unfolded,
      boolean terminal,
      float height,
      boolean search,
      Optional<Panes> panes,
      List<Optional<Path>> shells,
      int shell,
      int sidebar) {
    this(
        tabs, shown, unfolded, terminal, height, search, panes, shells, shell, sidebar, false,
        List.of(), -1, Map.of());
  }

  /** A window that kept no sidebar width. */
  public Snapshot(
      List<FileTab> tabs,
      Optional<Path> shown,
      Set<Path> unfolded,
      boolean terminal,
      float height,
      boolean search,
      Optional<Panes> panes,
      List<Optional<Path>> shells,
      int shell) {
    this(tabs, shown, unfolded, terminal, height, search, panes, shells, shell, 0);
  }

  /** A window that kept no shells. */
  public Snapshot(
      List<FileTab> tabs,
      Optional<Path> shown,
      Set<Path> unfolded,
      boolean terminal,
      float height,
      boolean search,
      Optional<Panes> panes) {
    this(tabs, shown, unfolded, terminal, height, search, panes, List.of(), -1);
  }

  /** A window whose editor was not split. */
  public Snapshot(
      List<FileTab> tabs,
      Optional<Path> shown,
      Set<Path> unfolded,
      boolean terminal,
      float height,
      boolean search) {
    this(tabs, shown, unfolded, terminal, height, search, Optional.empty());
  }

  /**
   * The drafts of {@code drafts} that belong to the sessions {@code sessions}, without the empty
   * ones.
   */
  private static Map<String, String> keptDrafts(List<String> sessions, Map<String, String> drafts) {
    Objects.requireNonNull(drafts, "drafts");
    var kept = new HashMap<String, String>();
    for (var id : sessions) {
      var typed = drafts.get(id);
      if (typed != null && !typed.isEmpty()) {
        kept.put(id, typed);
      }
    }
    return Map.copyOf(kept);
  }

  /**
   * This window with only the shells whose folder {@code there} holds (the home folder always), the
   * one shown kept when it stays, else the first.
   */
  public Snapshot shellsIn(Predicate<Path> there) {
    var kept = new ArrayList<Optional<Path>>();
    int shown = -1;
    for (int i = 0; i < shells.size(); i++) {
      var f = shells.get(i);
      if (f.isEmpty() || there.test(f.get())) {
        if (i == shell) {
          shown = kept.size();
        }
        kept.add(f);
      }
    }
    return kept.size() == shells.size()
        ? this
        : new Snapshot(
            tabs,
            shown(),
            unfolded,
            terminal,
            height,
            search,
            panes,
            kept,
            Math.max(shown, 0),
            sidebar,
            agent,
            sessions,
            session,
            drafts,
            pins,
            asked,
            bots,
            spawned,
            trees);
  }

  /**
   * An open file: where its selection was and what of it was on screen. Value type.
   *
   * @param file the file
   * @param anchor where the selection started, an index into the text
   * @param caret where the caret was, an index into the text
   * @param view the line at its top and its closed folds
   */
  public record FileTab(Path file, int anchor, int caret, Viewport view) {
    public FileTab {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(view, "view");
      anchor = Math.max(0, anchor);
      caret = Math.max(0, caret);
    }
  }

  /**
   * {@code w} as text: the header, then a line per fact: {@code tab <anchor> <caret> <top> <folds,
   * or ->} then the path; {@code shown}, {@code unfolded} then a path; {@code terminal <open>
   * <height>}; {@code search <shown>}; then, when the editor was split, its panes, children before
   * their split: {@code pane <id> <shown> <tabs>} (the tabs by their place among the {@code tab}
   * lines, {@code -} for none), {@code split <id> <ROW|COLUMN> <ratio> <first> <second>}, and
   * {@code focus <id>}; the last pane or split written is the root; then a {@code shell} line per
   * shell, its folder or nothing for the home folder, and {@code shell-shown <place>} when there
   * are any; then {@code sidebar <width>} when it was kept; then a {@code session} line per
   * session, its id escaped, and {@code session-shown <place>} when there are any, and {@code
   * session-draft <place> <text>} for each draft, its text the rest of the line; then {@code
   * session-pin <id>} for each pinned session, its id escaped, then {@code session-bot <place>
   * <bot> <off> <effort|-> <model|->} for each bot a session changed, the model escaped, {@code
   * session-by <place> <bot> <parent>} for each session a bot runs and {@code session-tree <place>
   * <folder>} for its worktree, escaped, and {@code search-query}, {@code search-include} and
   * {@code search-exclude}, each with its text, escaped, when it is not empty. A path is the rest
   * of its line, escaped ({@link Lines}). Pure.
   */
  public static String encode(Snapshot w) {
    var out = new StringBuilder(HEADER).append('\n');
    for (var t : w.tabs()) {
      var folds = new StringBuilder();
      for (var f : t.view().folds()) {
        folds.append(folds.isEmpty() ? "" : ",").append(f);
      }
      out.append("tab ")
          .append(t.anchor())
          .append(' ')
          .append(t.caret())
          .append(' ')
          .append(t.view().top())
          .append(' ')
          .append(folds.isEmpty() ? "-" : folds)
          .append(' ')
          .append(Lines.escape(t.file().toString()))
          .append('\n');
    }
    w.shown().ifPresent(p -> out.append("shown ").append(Lines.escape(p.toString())).append('\n'));
    for (var p : w.unfolded()) {
      out.append("unfolded ").append(Lines.escape(p.toString())).append('\n');
    }
    out.append("terminal ").append(w.terminal()).append(' ').append(w.height()).append('\n');
    out.append("search ").append(w.search()).append('\n');
    w.panes()
        .ifPresent(p -> {
          var files = new ArrayList<Path>();
          for (var t : w.tabs()) {
            files.add(t.file());
          }
          write(p.root(), files, out);
          out.append("focus ").append(p.focused()).append('\n');
        });
    for (var f : w.shells()) {
      out.append("shell")
          .append(f.map(p -> " " + Lines.escape(p.toString())).orElse(""))
          .append('\n');
    }
    if (!w.shells().isEmpty()) {
      out.append("shell-shown ").append(w.shell()).append('\n');
    }
    if (w.sidebar() > 0) {
      out.append("sidebar ").append(w.sidebar()).append('\n');
    }
    if (w.agent()) {
      out.append("agent\n");
    }
    for (var id : w.sessions()) {
      out.append("session ").append(Lines.escape(id)).append('\n');
    }
    if (!w.sessions().isEmpty()) {
      out.append("session-shown ").append(w.session()).append('\n');
    }
    for (int i = 0; i < w.sessions().size(); i++) {
      var typed = w.drafts().get(w.sessions().get(i));
      if (typed != null) {
        out.append("session-draft ").append(i).append(' ').append(Lines.escape(typed)).append('\n');
      }
    }
    for (var pin : w.pins()) {
      out.append("session-pin ").append(Lines.escape(pin)).append('\n');
    }
    for (int i = 0; i < w.sessions().size(); i++) {
      var mine = w.bots().getOrDefault(w.sessions().get(i), Map.of());
      for (var bot : mine.keySet().stream().sorted().toList()) {
        var o = mine.get(bot);
        out.append("session-bot ")
            .append(i)
            .append(' ')
            .append(bot)
            .append(' ')
            .append(o.off() ? 1 : 0)
            .append(' ')
            .append(o.effort().map(Enum::name).orElse("-"))
            .append(' ')
            .append(o.model().map(Lines::escape).orElse("-"))
            .append('\n');
      }
    }
    for (int i = 0; i < w.sessions().size(); i++) {
      var by = w.spawned().get(w.sessions().get(i));
      if (by != null) {
        out.append("session-by ")
            .append(i)
            .append(' ')
            .append(Lines.escape(by.bot()))
            .append(' ')
            .append(Lines.escape(by.parent()))
            .append('\n');
      }
      var tree = w.trees().get(w.sessions().get(i));
      if (tree != null) {
        out.append("session-tree ")
            .append(i)
            .append(' ')
            .append(Lines.escape(tree.toString()))
            .append('\n');
      }
    }
    var asked = w.asked();
    if (!asked.query().isEmpty()) {
      out.append("search-query ").append(Lines.escape(asked.query())).append('\n');
    }
    if (!asked.include().isEmpty()) {
      out.append("search-include ").append(Lines.escape(asked.include())).append('\n');
    }
    if (!asked.exclude().isEmpty()) {
      out.append("search-exclude ").append(Lines.escape(asked.exclude())).append('\n');
    }
    return out.toString();
  }

  private static void write(Panes.Pane p, List<Path> files, StringBuilder out) {
    switch (p) {
      case Panes.Leaf l -> {
        var held = new StringBuilder();
        for (var f : l.tabs()) {
          int i = files.indexOf(f);
          if (i >= 0) {
            held.append(held.isEmpty() ? "" : ",").append(i);
          }
        }
        out.append("pane ")
            .append(l.id())
            .append(' ')
            .append(
                l.shown().map(files::indexOf).filter(i -> i >= 0).map(String::valueOf).orElse("-"))
            .append(' ')
            .append(held.isEmpty() ? "-" : held)
            .append('\n');
      }
      case Panes.Split sp -> {
        write(sp.first(), files, out);
        write(sp.second(), files, out);
        out.append("split ")
            .append(sp.id())
            .append(' ')
            .append(sp.axis().name())
            .append(' ')
            .append(sp.ratio())
            .append(' ')
            .append(sp.first().id())
            .append(' ')
            .append(sp.second().id())
            .append('\n');
      }
    }
  }

  /** The snapshot {@code text} holds; an error, never an exception, for text that is not one. */
  public static Result<Snapshot> decode(String text) {
    var header = headerOf(text);
    if (header.isEmpty()) {
      return Result.err("not a workspace file");
    }
    int version = versionOf(header);
    var nodes = new HashMap<Integer, Panes.Pane>();
    Panes.Pane root = null;
    Integer focus = null;
    var tabs = new ArrayList<FileTab>();
    Optional<Path> shown = Optional.empty();
    var unfolded = new LinkedHashSet<Path>();
    boolean terminal = false;
    float height = 0;
    boolean search = false;
    var shells = new ArrayList<Optional<Path>>();
    int shell = -1;
    int sidebar = 0;
    boolean agent = false;
    var sessions = new ArrayList<String>();
    int session = -1;
    var drafts = new HashMap<String, String>();
    var pins = new ArrayList<String>();
    var bots = new HashMap<String, Map<String, Bots.Override>>();
    var spawned = new HashMap<String, Bots.Spawned>();
    var trees = new HashMap<String, Path>();
    var query = "";
    var include = "";
    var exclude = "";
    var lines = text.substring(header.length() + 1).split("\n", -1);
    try {
      for (var line : lines) {
        if (line.isEmpty()) {
          continue;
        }
        int space = line.indexOf(' ');
        var kind = space < 0 ? line : line.substring(0, space);
        var rest = space < 0 ? "" : line.substring(space + 1);
        switch (kind) {
          case "tab" -> {
            var w = rest.split(" ", 5);
            if (w.length != 5) {
              return Result.err("not a tab's line: " + line);
            }
            var folds = new ArrayList<Integer>();
            if (!w[3].equals("-")) {
              for (var f : w[3].split(",")) {
                folds.add(Integer.parseInt(f));
              }
            }
            tabs.add(
                new FileTab(
                    path(w[4]),
                    Integer.parseInt(w[0]),
                    Integer.parseInt(w[1]),
                    new Viewport(Integer.parseInt(w[2]), folds)));
          }
          case "shown" -> shown = Optional.of(path(rest));
          case "unfolded" -> unfolded.add(path(rest));
          case "terminal" -> {
            var w = rest.split(" ");
            if (w.length != 2) {
              return Result.err("not a terminal's line: " + line);
            }
            terminal = Boolean.parseBoolean(w[0]);
            height = Float.parseFloat(w[1]);
          }
          case "search" -> search = Boolean.parseBoolean(rest);
          case "pane" -> {
            var w = rest.split(" ");
            if (w.length != 3 || version < 2) {
              return Result.err("not a pane's line: " + line);
            }
            int id = Integer.parseInt(w[0]);
            var held = new ArrayList<Path>();
            if (!w[2].equals("-")) {
              for (var i : w[2].split(",")) {
                held.add(tabs.get(Integer.parseInt(i)).file());
              }
            }
            Optional<Path> paneShown =
                w[1].equals("-")
                    ? Optional.empty()
                    : Optional.of(tabs.get(Integer.parseInt(w[1])).file());
            root = new Panes.Leaf(id, held, paneShown);
            if (nodes.put(id, root) != null) {
              return Result.err("two panes with one id: " + line);
            }
          }
          case "split" -> {
            var w = rest.split(" ");
            if (w.length != 5 || version < 2) {
              return Result.err("not a split's line: " + line);
            }
            int id = Integer.parseInt(w[0]);
            var first = nodes.remove(Integer.parseInt(w[3]));
            var second = nodes.remove(Integer.parseInt(w[4]));
            if (first == null || second == null || nodes.containsKey(id)) {
              return Result.err("not a split of two panes: " + line);
            }
            root = new Panes.Split(id, Axis.valueOf(w[1]), Float.parseFloat(w[2]), first, second);
            nodes.put(id, root);
          }
          case "focus" -> focus = Integer.parseInt(rest);
          case "shell" -> {
            if (version < 3) {
              return Result.err("not a line of a workspace: " + line);
            }
            shells.add(rest.isEmpty() ? Optional.empty() : Optional.of(path(rest)));
          }
          case "shell-shown" -> {
            if (version < 3) {
              return Result.err("not a line of a workspace: " + line);
            }
            shell = Integer.parseInt(rest);
          }
          case "sidebar" -> {
            if (version < 4) {
              return Result.err("not a line of a workspace: " + line);
            }
            sidebar = Integer.parseInt(rest);
          }
          case "agent" -> {
            if (version < 5) {
              return Result.err("not a line of a workspace: " + line);
            }
            agent = true;
          }
          case "session" -> {
            if (version < 5) {
              return Result.err("not a line of a workspace: " + line);
            }
            sessions.add(Lines.unescape(rest));
          }
          case "session-shown" -> {
            if (version < 5) {
              return Result.err("not a line of a workspace: " + line);
            }
            session = Integer.parseInt(rest);
          }
          case "session-draft" -> {
            if (version < 5) {
              return Result.err("not a line of a workspace: " + line);
            }
            var w = rest.split(" ", 2);
            if (w.length != 2) {
              return Result.err("not a draft's line: " + line);
            }
            drafts.put(sessions.get(Integer.parseInt(w[0])), Lines.unescape(w[1]));
          }
          case "session-pin" -> {
            if (version < 6 || rest.isBlank()) {
              return Result.err("not a line of a workspace: " + line);
            }
            pins.add(Lines.unescape(rest));
          }
          case "session-bot" -> {
            var w = rest.split(" ", 5);
            if (version < 7 || w.length != 5) {
              return Result.err("not a session's bot: " + line);
            }
            var o =
                new Bots.Override(
                    w[2].equals("1"),
                    w[4].equals("-") ? Optional.empty() : Optional.of(Lines.unescape(w[4])),
                    w[3].equals("-")
                        ? Optional.empty()
                        : Optional.of(AgentSettings.Effort.valueOf(w[3])));
            bots.computeIfAbsent(sessions.get(Integer.parseInt(w[0])), x -> new HashMap<>())
                .put(w[1], o);
          }
          case "session-by" -> {
            var w = rest.split(" ", 3);
            if (version < 8 || w.length != 3) {
              return Result.err("not a session's bot: " + line);
            }
            spawned.put(
                sessions.get(Integer.parseInt(w[0])),
                new Bots.Spawned(Lines.unescape(w[2]), Lines.unescape(w[1])));
          }
          case "session-tree" -> {
            var w = rest.split(" ", 2);
            if (version < 8 || w.length != 2) {
              return Result.err("not a session's worktree: " + line);
            }
            trees.put(sessions.get(Integer.parseInt(w[0])), Path.of(Lines.unescape(w[1])));
          }
          case "search-query", "search-include", "search-exclude" -> {
            if (version < 6) {
              return Result.err("not a line of a workspace: " + line);
            }
            var typed = Lines.unescape(rest);
            switch (kind) {
              case "search-query" -> query = typed;
              case "search-include" -> include = typed;
              default -> exclude = typed;
            }
          }
          default -> {
            return Result.err("not a line of a workspace: " + line);
          }
        }
      }
      Optional<Panes> panes = Optional.empty();
      if (root != null) {
        if (nodes.size() != 1 || focus == null) {
          return Result.err("not a tree of panes");
        }
        panes = Optional.of(new Panes(root, focus));
      }
      return Result.ok(
          new Snapshot(
              tabs,
              shown,
              unfolded,
              terminal,
              height,
              search,
              panes,
              shells,
              shell,
              sidebar,
              agent,
              sessions,
              session,
              drafts,
              pins,
              new Searched(query, include, exclude),
              bots,
              spawned,
              trees));
    } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
      return Result.err("not a workspace file: " + e.getMessage());
    }
  }

  /**
   * The header line {@code text} starts with, or {@code ""} when it starts with none this code
   * reads.
   */
  private static String headerOf(String text) {
    for (var header :
        List.of(HEADER, HEADER_7, HEADER_6, HEADER_5, HEADER_4, HEADER_3, HEADER_2, HEADER_1)) {
      if (text.startsWith(header + "\n")) {
        return header;
      }
    }
    return "";
  }

  /** The format version {@code header} names. */
  private static int versionOf(String header) {
    return Integer.parseInt(header.substring(header.lastIndexOf(' ') + 1));
  }

  private static Path path(String escaped) {
    var p = Lines.unescape(escaped);
    if (p.isEmpty()) {
      throw new IllegalArgumentException("an empty path");
    }
    return Path.of(p);
  }
}
