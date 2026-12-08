package lotus.pad;

import java.io.File;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Cells;
import lotus.api.Cmd;
import lotus.api.Drag;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.KeyCode;
import lotus.api.Keystroke;
import lotus.api.Modifier;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Style;
import lotus.core.vt.Mode;
import lotus.core.vt.TermCells;
import lotus.core.vt.TermFeed;
import lotus.core.vt.TermFind;
import lotus.core.vt.TermKeys;
import lotus.core.vt.Terminal;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.TermColors;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.pad.lsp.SearchPath;
import lotus.pad.terminal.TermLog;
import lotus.pad.terminal.TermPrefs;
import lotus.process.Exit;
import lotus.process.Launch;
import lotus.process.ProcessEvent;
import lotus.process.ProcessId;
import lotus.process.ProcessPort;
import lotus.process.WindowSize;

/**
 * The terminal panel under the editor (task 4.9): tabs of shells, or of commands the task runner
 * starts, each on a pseudo-terminal ({@link Pad.Env#terminals}). The state and its update are pure:
 * a tab keeps its {@link Terminal} (parser and screen), how far it is scrolled back, its selection
 * and what waits to be written; the view draws the screen as a grid ({@link TermCells}), and keys,
 * typed text, pastes and the mouse come back as messages that become the program's input ({@link
 * TermKeys}).
 *
 * <p>Input is written in order: a tab writes one batch at a time and gathers what comes meanwhile
 * into the next.
 */
final class Terminals {

  private Terminals() {}

  /** The panel's height at first, and its bounds while dragged. */
  static final float HEIGHT = 260;

  static final float MIN = 120;
  static final float MAX = 1200;

  /** What a drag leaves above the panel: the title bar, the tabs and a few lines of the editor. */
  static final float TOP_ROOM = 160;

  /** A tab's first size, until the panel's layout tells the real one. */
  static final int COLUMNS = 80;

  static final int ROWS = 24;

  /** The key held to follow a link with a click: ⌘ on macOS, Ctrl elsewhere. */
  static final Modifier COMMAND =
      Platform.current() == Platform.MAC ? Modifier.META : Modifier.CONTROL;

  /**
   * Whether Alt (Option) with a key sends Escape first: not on macOS, where Option types
   * characters.
   */
  static final boolean ALT_SENDS_ESCAPE = Platform.current() != Platform.MAC;

  /** How a tab's program stands. */
  sealed interface Status permits Running, Ended {}

  /** Running, or starting. */
  record Running() implements Status {}

  /** Ended with {@code exit}. */
  record Ended(Exit exit) implements Status {}

  /**
   * The most hits a find bar counts; past it, it says how many it counted and that there are more.
   */
  static final int COUNTED = 2_000;

  /**
   * A terminal's find bar.
   *
   * @param query what it looks for: with case only when it holds a capital letter
   * @param at the hit it shows, in rows of the whole text
   * @param tally where that hit stands among all of them, as of the last search
   */
  record Find(String query, Optional<TermFind.Hit> at, TermFind.Tally tally) {
    Find {
      Objects.requireNonNull(query, "query");
      Objects.requireNonNull(at, "at");
      Objects.requireNonNull(tally, "tally");
    }

    /** An empty bar. */
    static final Find EMPTY = new Find("", Optional.empty(), TermFind.Tally.NONE);
  }

  /**
   * One terminal.
   *
   * @param id the tab's number, for messages
   * @param title its name: the shell's, the command's, or what the program sets (OSC 0 and 2)
   * @param folder where it started
   * @param shell an interactive shell, which closes its tab when it ends; else a command, whose tab
   *     stays
   * @param term the parser and screen
   * @param scroll rows back into the scrollback, 0 at the bottom
   * @param wheel the part of a wheel line not yet scrolled
   * @param selection what the mouse selected, in rows of the whole text
   * @param status running or ended
   * @param outbox input waiting to be written
   * @param writing whether a write is under way
   * @param asked the size the grid last asked for, which the screen takes from its feed a moment
   *     later
   * @param preedit what an input method is composing, shown at the cursor until it commits
   * @param unseen whether the program printed or rang the bell since the tab was last shown
   * @param focused whether its grid has the keyboard (else its cursor is an outline)
   * @param find its find bar, while it is open
   */
  record Tab(
      int id,
      String title,
      Path folder,
      boolean shell,
      Terminal term,
      int scroll,
      float wheel,
      Optional<TermCells.Selection> selection,
      Status status,
      String outbox,
      boolean writing,
      WindowSize asked,
      String preedit,
      boolean unseen,
      boolean focused,
      Optional<Find> find) {
    Tab {
      Objects.requireNonNull(find, "find");
      Objects.requireNonNull(asked, "asked");
      Objects.requireNonNull(preedit, "preedit");
      Objects.requireNonNull(title, "title");
      Objects.requireNonNull(folder, "folder");
      Objects.requireNonNull(term, "term");
      Objects.requireNonNull(selection, "selection");
      Objects.requireNonNull(status, "status");
      Objects.requireNonNull(outbox, "outbox");
    }

    ProcessId pid() {
      return pid(id);
    }

    static ProcessId pid(int id) {
      return new ProcessId("terminal-" + id);
    }

    Tab term(Terminal t) {
      return new Tab(
          id, title, folder, shell, t, scroll, wheel, selection, status, outbox, writing, asked,
          preedit, unseen, focused, find);
    }

    Tab title(String t) {
      return new Tab(
          id, t, folder, shell, term, scroll, wheel, selection, status, outbox, writing, asked,
          preedit, unseen, focused, find);
    }

    Tab scrolled(int s, float w) {
      int at = Math.max(0, Math.min(s, TermCells.maxScroll(term.screen())));
      return new Tab(
          id, title, folder, shell, term, at, w, selection, status, outbox, writing, asked, preedit,
          unseen, focused, find);
    }

    Tab selection(Optional<TermCells.Selection> s) {
      return new Tab(
          id, title, folder, shell, term, scroll, wheel, s, status, outbox, writing, asked, preedit,
          unseen, focused, find);
    }

    Tab status(Status s) {
      return new Tab(
          id, title, folder, shell, term, scroll, wheel, selection, s, outbox, writing, asked,
          preedit, unseen, focused, find);
    }

    Tab outbox(String o, boolean w) {
      return new Tab(
          id, title, folder, shell, term, scroll, wheel, selection, status, o, w, asked, preedit,
          unseen, focused, find);
    }

    Tab asked(WindowSize size) {
      return new Tab(
          id, title, folder, shell, term, scroll, wheel, selection, status, outbox, writing, size,
          preedit, unseen, focused, find);
    }

    Tab preedit(String text) {
      return new Tab(
          id, title, folder, shell, term, scroll, wheel, selection, status, outbox, writing, asked,
          text, unseen, focused, find);
    }

    Tab unseen(boolean u) {
      return new Tab(
          id, title, folder, shell, term, scroll, wheel, selection, status, outbox, writing, asked,
          preedit, u, focused, find);
    }

    Tab focused(boolean f) {
      return new Tab(
          id, title, folder, shell, term, scroll, wheel, selection, status, outbox, writing, asked,
          preedit, unseen, f, find);
    }

    Tab find(Optional<Find> f) {
      return new Tab(
          id, title, folder, shell, term, scroll, wheel, selection, status, outbox, writing, asked,
          preedit, unseen, focused, f);
    }

    boolean running() {
      return status instanceof Running;
    }
  }

  /**
   * The panel.
   *
   * @param open whether it is shown
   * @param tabs the terminals, in order
   * @param active the shown tab's id
   * @param nextId the id the next tab gets
   * @param height the panel's height
   * @param grab the height when a drag of its edge began
   */
  record State(
      boolean open,
      List<Tab> tabs,
      int active,
      int nextId,
      float height,
      Optional<Float> grab,
      List<Tasks.Task> tasks,
      Optional<Tasks.Task> last) {
    static final State EMPTY = new State(false, List.of(), -1, 1, HEIGHT, Optional.empty());

    State {
      tabs = List.copyOf(tabs);
      Objects.requireNonNull(grab, "grab");
      tasks = List.copyOf(tasks);
      Objects.requireNonNull(last, "last");
    }

    /** The panel without the task runner's memory: no tasks found yet, none run. */
    State(
        boolean open, List<Tab> tabs, int active, int nextId, float height, Optional<Float> grab) {
      this(open, tabs, active, nextId, height, grab, List.of(), Optional.empty());
    }

    /** The project's tasks, as last found. */
    State tasks(List<Tasks.Task> found) {
      return new State(open, tabs, active, nextId, height, grab, found, last);
    }

    /** The task run last, which Rerun Last Task runs. */
    State last(Optional<Tasks.Task> task) {
      return new State(open, tabs, active, nextId, height, grab, tasks, task);
    }

    Optional<Tab> tab(int id) {
      return tabs.stream().filter(t -> t.id() == id).findFirst();
    }

    Optional<Tab> shown() {
      return tab(active);
    }

    State with(Tab tab) {
      var out = new ArrayList<Tab>();
      for (var t : tabs) {
        out.add(t.id() == tab.id() ? tab : t);
      }
      return new State(open, out, active, nextId, height, grab, tasks, last);
    }

    State open(boolean o) {
      return new State(o, tabs, active, nextId, height, grab, tasks, last);
    }

    /** The panel {@code h} tall, within its least and most. */
    State height(float h) {
      return new State(
          open, tabs, active, nextId, Math.max(MIN, Math.min(MAX, h)), grab, tasks, last);
    }
  }

  // ---- messages ---------------------------------------------------------------------------------

  sealed interface Msg extends Pad.Msg
      permits Toggle,
          NewShell,
          Run,
          Pick,
          Close,
          Event,
          Shown,
          Gone,
          Input,
          Typed,
          Pasted,
          Sized,
          SizeRested,
          Mouse,
          Scroll,
          Copy,
          Copied,
          Wrote,
          Resize,
          Clear,
          Focused,
          Composed,
          ToEditor,
          ToPanel,
          NewInEditor,
          Stop,
          DragTerminal,
          FindOpen,
          FindText,
          FindStep,
          FindClose {}

  /**
   * The panel's tab of terminal {@code id} dragged: dropped on another of the panel's terminals it
   * takes that one's place; on a pane, a pane's strip or a pane's edge it becomes a tab of the
   * editor area there, as a file's tab dropped there would. While it moves, the panes show where it
   * would land ({@link Panes.Drop}, the terminal named by {@link Panes#terminalDoc}).
   */
  record DragTerminal(int id, Drag drag) implements Msg {}

  /** Open tab {@code id}'s find bar, holding the selected text when one row of it is selected. */
  record FindOpen(int id) implements Msg {}

  /** Look for {@code text} in tab {@code id}: the newest hit shows. */
  record FindText(int id, String text) implements Msg {}

  /**
   * Show the next hit in tab {@code id}, or the one before when {@code backward}, going round past
   * either end.
   */
  record FindStep(int id, boolean backward) implements Msg {}

  /** Close tab {@code id}'s find bar; the terminal takes the keys again. */
  record FindClose(int id) implements Msg {}

  /** Stop tab {@code id}'s program and keep the tab, with how it ended. */
  record Stop(int id) implements Msg {}

  /**
   * Show terminal {@code id} as a tab of the editor area ({@link Pad.Term}) instead of in the
   * panel.
   */
  record ToEditor(int id) implements Msg {}

  /**
   * Give terminal {@code id}, shown as a tab of the editor area, back to the panel, where it shows.
   */
  record ToPanel(int id) implements Msg {}

  /** Start a shell in a tab of the editor area. */
  record NewInEditor() implements Msg {}

  /**
   * What {@link DragTerminal} does: {@code m} with terminal {@code id}'s tab dragged by {@code
   * drag}.
   */
  private static Next<Pad.Model, Pad.Msg> dragged(Pad.Model m, int id, Drag drag, Pad.Env env) {
    var p = m.panes();
    int doc = Panes.terminalDoc(id);
    var zone = p.zoneAt(drag.over()).filter(z -> p.leaf(z.leaf()).isPresent());
    var strip = zone.isPresent() ? Optional.<Panes.Landing>empty() : p.landing(drag.over());
    var onto =
        zone.isEmpty() && strip.isEmpty()
            ? Panes.dockedAt(drag.over()).flatMap(Panes::terminalOf).filter(t -> t != id)
            : Optional.<Integer>empty();
    if (drag.phase() != Drag.Phase.END) {
      var drop =
          new Panes.Drop(
              Panes.DOCK,
              doc,
              zone,
              strip,
              false,
              onto.map(Panes::terminalDoc),
              drag.x(),
              drag.y());
      var shown = p.dropping(Optional.of(drop));
      return shown == p ? Next.of(m) : Next.of(m.panes(shown));
    }
    var clean = m.panes(p.dropping(Optional.empty()));
    if (onto.isPresent()) { // another of the panel's terminals: this one takes its place
      var s = clean.terminals();
      var order = Panes.moved(s.tabs(), Tab::id, id, onto.get());
      return Next.of(
          clean.terminals(
              new State(
                  s.open(),
                  order,
                  s.active(),
                  s.nextId(),
                  s.height(),
                  s.grab(),
                  s.tasks(),
                  s.last())));
    }
    if (zone.isEmpty() && strip.isEmpty()) {
      return Next.of(clean);
    }
    var moved = update(clean, new ToEditor(id), env);
    var placed = moved.state();
    var term =
        placed.docs().stream()
            .filter(d -> d instanceof Pad.Term t && t.terminal() == id)
            .findFirst();
    if (term.isEmpty()) {
      return moved;
    }
    // the new tab is in the focused pane: dropped there by the same rules as a tab of that pane
    int leaf = placed.panes().focusedLeaf().id();
    var landed = Pad.update(placed, new Panes.DragTab(leaf, term.get().id(), drag), env);
    return Next.of(landed.state(), moved.cmd().combine(landed.cmd()));
  }

  /** The terminals shown as tabs of the editor area: each {@link Pad.Term}'s terminal. */
  static Set<Integer> inEditor(Pad.Model m) {
    var out = new HashSet<Integer>();
    for (var d : m.docs()) {
      if (d instanceof Pad.Term t) {
        out.add(t.terminal());
      }
    }
    return out;
  }

  /** The panel's own terminals: those not shown in the editor area, in order. */
  static List<Tab> inPanel(Pad.Model m) {
    var away = inEditor(m);
    return m.terminals().tabs().stream().filter(t -> !away.contains(t.id())).toList();
  }

  /** The terminal the panel shows: the active one when it is the panel's, else its first. */
  static Optional<Tab> panelShown(Pad.Model m) {
    var own = inPanel(m);
    return own.stream()
        .filter(t -> t.id() == m.terminals().active())
        .findFirst()
        .or(() -> own.stream().findFirst());
  }

  /**
   * {@code next}, the result of {@code msg} on {@code before}, with every terminal whose editor tab
   * was closed ended too, as closing its tab in the panel ends it; one given back to the panel
   * ({@link ToPanel}) is not.
   */
  static Next<Pad.Model, Pad.Msg> follow(
      Pad.Model before, Pad.Msg msg, Next<Pad.Model, Pad.Msg> next, Pad.Env env) {
    if (msg instanceof ToPanel) {
      return next;
    }
    var gone = inEditor(before);
    gone.removeAll(inEditor(next.state()));
    var out = next;
    for (int id : gone) {
      if (out.state().terminals().tab(id).isPresent()) {
        var closed = update(out.state(), new Close(id), env);
        out = Next.of(closed.state(), out.cmd().combine(closed.cmd()));
      }
    }
    return out;
  }

  /** Tab {@code id}'s grid took the keyboard, or lost it. */
  record Focused(int id, boolean focused) implements Msg {}

  /** An input method is composing {@code text} in tab {@code id} ({@code ""}: it stopped). */
  record Composed(int id, String text) implements Msg {}

  /**
   * Clear tab {@code id}'s screen and scrollback, keeping the prompt (⌘K); the program is not told.
   */
  record Clear(int id) implements Msg {}

  /** Show or hide the panel; shown with no tab, it starts a shell. */
  record Toggle() implements Msg {}

  /** A new shell in {@code folder}, or the project's folder. */
  record NewShell(Optional<Path> folder) implements Msg {}

  /** Run a command in a new tab, leaving the panel and active tab alone when {@code background}. */
  record Run(String title, Path folder, List<String> command, boolean background) implements Msg {
    Run {
      command = List.copyOf(command);
    }

    Run(String title, Path folder, List<String> command) {
      this(title, folder, command, false);
    }
  }

  /** Show tab {@code id}. */
  record Pick(int id) implements Msg {}

  /** Close tab {@code id}, ending its program. */
  record Close(int id) implements Msg {}

  /** What tab {@code id}'s program did: started or ended (its output comes as {@link Shown}). */
  record Event(int id, ProcessEvent event) implements Msg {}

  /**
   * Tab {@code id}'s screen now, parsed off the UI thread ({@link Consoles}), and what it owes the
   * program.
   */
  record Shown(int id, TermFeed.Frame frame) implements Msg {}

  /** The port let go of tab {@code id}'s program. */
  record Gone(int id, Result<Void> result) implements Msg {}

  /** Bytes for tab {@code id}'s program, as text: a key's sequence. */
  record Input(int id, String text) implements Msg {}

  /** Text typed into tab {@code id}. */
  record Typed(int id, String text) implements Msg {}

  /** Text pasted into tab {@code id}. */
  record Pasted(int id, String text) implements Msg {}

  /** Tab {@code id}'s grid holds {@code columns} by {@code rows}. */
  record Sized(int id, int columns, int rows) implements Msg {}

  /**
   * Tab {@code id}'s grid has kept the size it asked for {@link #SIZE_REST}: only now is its
   * program told, so a panel that opens or closes with an animation resizes a full-screen program
   * once, not at every frame of it.
   */
  record SizeRested(int id, int columns, int rows) implements Msg {}

  /** How long a grid's new size rests before its program is told. */
  static final Duration SIZE_REST = Duration.ofMillis(120);

  /** The mouse on tab {@code id}'s grid. */
  record Mouse(int id, Cells.Mouse mouse) implements Msg {}

  /** Scroll tab {@code id} {@code rows} back (negative: forward). */
  record Scroll(int id, int rows) implements Msg {}

  /** Copy the shown tab's selection. */
  record Copy() implements Msg {}

  /** The selection went to the clipboard, or did not. */
  record Copied(Result<Boolean> result) implements Msg {}

  /** A write to tab {@code id} finished. */
  record Wrote(int id, Result<Boolean> result) implements Msg {}

  /** The panel's top edge was dragged. */
  record Resize(Drag drag) implements Msg {}

  /** Whether {@code msg} comes from work in the background. */
  static boolean background(Pad.Msg msg) {
    return msg instanceof Event
        || msg instanceof Shown
        || msg instanceof Gone
        || msg instanceof Wrote
        || msg instanceof Copied;
  }

  // ---- the shell --------------------------------------------------------------------------------

  /** The user's shell, as a login shell: {@code $SHELL}, else zsh on macOS and bash elsewhere. */
  static List<String> shell(Map<String, String> env, Platform platform) {
    var shell =
        Optional.ofNullable(env.get("SHELL"))
            .filter(s -> !s.isBlank())
            .orElse(
                platform == Platform.MAC
                    ? "/bin/zsh"
                    : platform == Platform.WINDOWS ? "cmd.exe" : "/bin/bash");
    return platform == Platform.WINDOWS ? List.of(shell) : List.of(shell, "-l");
  }

  /**
   * The shell new terminals run: {@code setting} split into words (quotes keep spaces in one), or
   * the user's login shell ({@link #shell(Map, Platform)}) when it is empty or {@code system}.
   * Pure.
   */
  static List<String> shell(String setting, Map<String, String> env, Platform platform) {
    var words = words(setting);
    return words.isEmpty() || words.equals(List.of("system")) ? shell(env, platform) : words;
  }

  /** The shell {@code m}'s settings name for new terminals. */
  static List<String> shell(Pad.Model m) {
    return shell(m.prefs().options().text(TermPrefs.SHELL), System.getenv(), Platform.current());
  }

  /**
   * {@code line} split at blanks, a part in single or double quotes kept whole without its quotes.
   * Pure.
   */
  static List<String> words(String line) {
    var out = new ArrayList<String>();
    var word = new StringBuilder();
    boolean any = false;
    char quote = 0;
    for (int i = 0; i < line.length(); i++) {
      char c = line.charAt(i);
      if (quote != 0) {
        if (c == quote) {
          quote = 0;
        } else {
          word.append(c);
        }
      } else if (c == '"' || c == '\'') {
        quote = c;
        any = true;
      } else if (Character.isWhitespace(c)) {
        if (any) {
          out.add(word.toString());
          word.setLength(0);
          any = false;
        }
      } else {
        word.append(c);
        any = true;
      }
    }
    if (any) {
      out.add(word.toString());
    }
    return List.copyOf(out);
  }

  /**
   * Where a new terminal starts as {@code m}'s settings say: the project's folder, the shown file's
   * folder (the project's when no file is shown), or the home folder.
   */
  static Path startIn(Pad.Model m) {
    return switch (m.prefs()
        .options()
        .choice(TerminalSettings.WORKING_DIRECTORY, TerminalSettings.Folder.class)) {
      case CURRENT_PROJECT_DIRECTORY -> m.root();
      case CURRENT_FILE_DIRECTORY ->
          m.tab().flatMap(Pad.Tab::path).map(Path::getParent).orElse(m.root());
      case ALWAYS_HOME -> Path.of(System.getProperty("user.home"));
    };
  }

  /**
   * The variables of a {@code NAME=value, …} list; an item with no name or no {@code =} is left
   * out. Pure.
   */
  static Map<String, String> variables(String list) {
    var out = new LinkedHashMap<String, String>();
    for (var item : list.split(",")) {
      int eq = item.indexOf('=');
      var name = eq < 0 ? "" : item.substring(0, eq).strip();
      if (!name.isEmpty()) {
        out.put(name, item.substring(eq + 1).strip());
      }
    }
    return out;
  }

  /**
   * The virtual environments a shell activates, by folder name, in the order they are looked for.
   */
  static final List<String> VENVS = List.of(".venv", "venv", ".env", "env");

  /**
   * The line that activates the virtual environment {@code venv} in {@code shell}'s language:
   * {@code activate.fish} for fish, {@code activate.csh} for csh and tcsh, {@code activate.nu} for
   * Nushell, else {@code activate}; with a line break. Pure.
   */
  static String activation(Path venv, List<String> shell) {
    var name = name(shell);
    var quoted = "'" + script(venv, shell).toString().replace("'", "'\\''") + "'";
    return (name.equals("nu")
            ? "overlay use "
            : name.equals("sh") || name.equals("dash") ? ". " : "source ")
        + quoted
        + "\r";
  }

  private static Path script(Path venv, List<String> shell) {
    return venv.resolve("bin")
        .resolve(
            switch (name(shell)) {
              case "fish" -> "activate.fish";
              case "csh", "tcsh" -> "activate.csh";
              case "nu" -> "activate.nu";
              default -> "activate";
            });
  }

  /**
   * The first of {@link #VENVS} in {@code folder} with an activation script for {@code shell}.
   * Reads the disk.
   */
  static Optional<String> venv(Path folder, List<String> shell) {
    return VENVS.stream()
        .map(folder::resolve)
        .filter(v -> Files.isRegularFile(script(v, shell)))
        .findFirst()
        .map(v -> activation(v, shell));
  }

  /** What every terminal's program finds in its environment. */
  static final Map<String, String> ENVIRONMENT =
      Map.of("TERM", "xterm-256color", "COLORTERM", "truecolor", "TERM_PROGRAM", "Lotuspad");

  /**
   * What a terminal's program finds in its environment over {@code inherited}: {@link
   * #ENVIRONMENT}, and a UTF-8 locale when none is set (an app opened from the Finder has no {@code
   * LANG}, and programs would then print accents as {@code ?}). Pure.
   */
  static Map<String, String> environment(Map<String, String> inherited) {
    var out = new HashMap<>(ENVIRONMENT);
    boolean locale =
        Stream.of("LC_ALL", "LC_CTYPE", "LANG")
            .anyMatch(k -> inherited.getOrDefault(k, "").strip().length() > 0);
    if (!locale) {
      out.put("LANG", "en_US.UTF-8");
    }
    return Map.copyOf(out);
  }

  /**
   * {@link #environment(Map)} with {@code extra} over it: the variables the user adds win. Pure.
   */
  static Map<String, String> environment(Map<String, String> inherited, Map<String, String> extra) {
    return environment(inherited, Map.of(), extra);
  }

  /**
   * What a program finds in its environment over {@code inherited}: {@code login}, the variables
   * the user's interactive login shell set ({@link SearchPath#loginEnvironment}), under {@link
   * #environment(Map)}, under {@code extra}, the variables the user adds. A task runs in a shell
   * that is not interactive ({@code zsh -lc}), which does not read {@code ~/.zshrc}; {@code login}
   * gives it the {@code JAVA_HOME} and {@code PATH} set there. Pure.
   */
  static Map<String, String> environment(
      Map<String, String> inherited, Map<String, String> login, Map<String, String> extra) {
    var out = new HashMap<>(login);
    var merged = new HashMap<>(inherited);
    merged.putAll(login);
    out.putAll(environment(merged));
    out.putAll(extra);
    return Map.copyOf(out);
  }

  private static final Pattern FILE_AT = Pattern.compile("^(.+?)(?::(\\d+)(?::\\d+)?)?$");

  /**
   * Where a link in a terminal goes, as {@link Code.OpenLink} reads it: an address as it is, a file
   * reference ({@code src/A.java:12:5}) as the file's address under {@code here} (the terminal's
   * folder) with {@code #L12}. Pure.
   */
  static String target(Path here, String link) {
    if (link.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")) {
      return link;
    }
    var m = FILE_AT.matcher(link);
    if (!m.matches()) {
      return link;
    }
    try {
      var file = here.resolve(m.group(1)).toAbsolutePath().normalize();
      return file.toUri() + (m.group(2) == null ? "" : "#L" + m.group(2));
    } catch (InvalidPathException e) {
      return link;
    }
  }

  /**
   * The folder a program last said it is in (OSC 7, {@code file://host/path}, percent-encoded), as
   * a path. Pure; a malformed or foreign address gives none.
   */
  static Optional<Path> folder(String cwd) {
    if (!cwd.startsWith("file://")) {
      return Optional.empty();
    }
    int slash = cwd.indexOf('/', "file://".length());
    if (slash < 0) {
      return Optional.empty();
    }
    try {
      var path =
          URLDecoder.decode(cwd.substring(slash).replace("+", "%2B"), StandardCharsets.UTF_8);
      return Optional.of(Path.of(path));
    } catch (IllegalArgumentException e) { // a bad escape, or a path this system cannot name
      return Optional.empty();
    }
  }

  /** The name a command shows: its program's file name. */
  static String name(List<String> command) {
    var first = command.isEmpty() ? "terminal" : command.getFirst();
    var name = Path.of(first).getFileName();
    return name == null ? first : name.toString();
  }

  /**
   * What opens the panel on a window with nothing to bring back: a shell, when {@code m}'s settings
   * say the panel starts open and there are terminals to run, and the panel has no tab yet.
   */
  static Cmd<Pad.Msg> startOpen(Pad.Model m, Pad.Env env) {
    boolean open =
        m.prefs().options().bool(TerminalSettings.STARTS_OPEN)
            && m.terminals().tabs().isEmpty()
            && env.terminals() != ProcessPort.NONE;
    return open ? Cmd.perform(() -> true, r -> new NewShell(Optional.empty())) : Cmd.none();
  }

  // ---- update -----------------------------------------------------------------------------------

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var s = m.terminals();
    return switch (msg) {
      case Toggle() -> {
        if (s.open()) {
          yield Next.of(m.terminals(s.open(false)));
        }
        if (inPanel(m).isEmpty() && m.panes().dock().tabs().isEmpty()) {
          var command = shell(m);
          yield start(m, env, name(command), startIn(m), command, true, false);
        }
        yield Next.of(m.terminals(s.open(true)));
      }
      case NewShell(
              var folder) -> { // in the shown terminal's folder when its shell says where it is
        var command = shell(m);
        var here = folder.or(() -> s.shown().flatMap(t -> folder(t.term().screen().cwd())));
        yield start(m, env, name(command), here.orElseGet(() -> startIn(m)), command, true, false);
      }
      case Run(var title, var folder, var command, var background) ->
          start(m, env, title, folder, command, false, background);
      case ToEditor(var id) -> {
        var tab = s.tab(id);
        if (tab.isEmpty() || inEditor(m).contains(id)) {
          yield Next.of(m);
        }
        var shown =
            m.harness().view() == Harness.View.EDITOR
                ? m
                : m.harness(m.harness().view(Harness.View.EDITOR));
        var moved = shown.added(new Pad.Term(shown.nextId(), id, tab.get().title(), false, false));
        yield Next.of(
            inPanel(moved).isEmpty() ? moved.terminals(moved.terminals().open(false)) : moved);
      }
      case ToPanel(var id) -> {
        for (int i = 0; i < m.docs().size(); i++) {
          if (m.docs().get(i) instanceof Pad.Term t && t.terminal() == id) {
            var back = Pad.drop(m, i);
            var st = back.terminals();
            yield Next.of(
                back.terminals(
                    new State(
                        true,
                        st.tabs(),
                        id,
                        st.nextId(),
                        st.height(),
                        st.grab(),
                        st.tasks(),
                        st.last())));
          }
        }
        yield Next.of(m);
      }
      case DragTerminal(var id, var drag) -> dragged(m, id, drag, env);
      case NewInEditor() -> {
        var command = shell(m);
        var started = start(m, env, name(command), startIn(m), command, true, false);
        var made = started.state().terminals().tabs();
        if (made.isEmpty()) {
          yield started;
        }
        var moved = update(started.state(), new ToEditor(made.getLast().id()), env);
        yield Next.of(moved.state(), started.cmd().combine(moved.cmd()));
      }
      case Pick(var id) ->
          s.tab(id).isEmpty()
              ? Next.of(m)
              // the panel's terminal shows: a file of the panel is no longer the active tab
              : Next.of(
                  Panes.focused(
                      m.terminals(
                          new State(
                                  true,
                                  s.tabs(),
                                  id,
                                  s.nextId(),
                                  s.height(),
                                  s.grab(),
                                  s.tasks(),
                                  s.last())
                              .with(s.tab(id).get().unseen(false))),
                      m.panes().dock(new Panes.Dock(m.panes().dock().tabs(), -1))));
      case Clear(var id) -> {
        var tab = s.tab(id);
        if (tab.isEmpty()) {
          yield Next.of(m);
        }
        var consoles = env.consoles();
        var cleared =
            tab.get()
                .term(
                    new Terminal(
                        tab.get().term().parser(),
                        tab.get().term().screen().cleared(),
                        "",
                        List.of()))
                .selection(Optional.empty());
        yield Next.of(
            m.terminals(s.with(cleared.scrolled(0, 0))),
            tab.get().running()
                ? Cmd.perform(
                    () -> {
                      consoles.clear(Tab.pid(id));
                      return true;
                    },
                    r -> new Wrote(-1, r))
                : Cmd.none());
      }
      case Close(var id) -> {
        var tab = s.tab(id);
        if (tab.isEmpty()) {
          yield Next.of(m);
        }
        var port = env.terminals();
        var stop =
            tab.get().running()
                ? Cmd.<Boolean, Pad.Msg>perform(
                    () -> {
                      port.stop(Tab.pid(id));
                      return true;
                    },
                    r -> new Wrote(id, r))
                : Cmd.<Pad.Msg>none();
        yield Next.of(m.terminals(without(s, id)), stop);
      }
      case Stop(var id) -> {
        var tab = s.tab(id);
        if (tab.isEmpty() || !tab.get().running()) {
          yield Next.of(m);
        }
        var port = env.terminals();
        yield Next.of(
            m,
            Cmd.perform(
                () -> {
                  port.stop(Tab.pid(id));
                  return true;
                },
                r -> new Wrote(id, r)));
      }
      case Event(var id, var event) -> {
        var tab = s.tab(id);
        if (tab.isEmpty()) {
          yield Next.of(m);
        }
        yield switch (event) {
          case ProcessEvent.Started
                  _ -> { // the grid's size may have come before the program was there
            var size = tab.get().asked();
            yield Next.of(m, resize(env, id, size.columns(), size.rows()));
          }
          case ProcessEvent.Output _ -> Next.of(m); // output reaches the model parsed, as Shown
          case ProcessEvent.Ended(var pid, var exit) -> ended(m, tab.get(), exit, env);
        };
      }
      case Shown(var id, var frame) ->
          s.tab(id).map(t -> shown(m, env, t, frame)).orElseGet(() -> Next.of(m));
      case Gone(var id, var result) -> {
        var tab = s.tab(id);
        if (tab.isEmpty() || !tab.get().running() || result.isOk()) {
          yield Next.of(m); // a port ends a run with Ended; only a failure is news here
        }
        yield ended(m, tab.get(), new Exit.NotStarted(result.fold(v -> "", e -> e)), env);
      }
      case Input(var id, var text) -> send(m, env, id, text, true);
      case Typed(var id, var text) ->
          send(
              s.tab(id).map(t -> m.terminals(s.with(t.preedit("")))).orElse(m),
              env,
              id,
              text,
              true);
      case Composed(var id, var text) ->
          s.tab(id)
              .map(t -> {
                TermLog.compose(t.pid(), text);
                return Next.<Pad.Model, Pad.Msg>of(m.terminals(s.with(t.preedit(text))));
              })
              .orElseGet(() -> Next.of(m));
      case Focused(var id, var focused) -> { // a program that asked (mode 1004) hears it too
        var tab = s.tab(id);
        if (tab.isEmpty() || tab.get().focused() == focused) {
          yield Next.of(m);
        }
        var model = m.terminals(s.with(tab.get().focused(focused)));
        yield tab.get().term().screen().mode(Mode.FOCUS_EVENTS)
            ? send(model, env, id, focused ? "\u001b[I" : "\u001b[O", false)
            : Next.of(model);
      }
      case Pasted(var id, var text) -> {
        var tab = s.tab(id);
        yield tab.isEmpty()
            ? Next.of(m)
            : send(m, env, id, TermKeys.paste(text, tab.get().term().screen().modes()), true);
      }
      case Sized(var id, var columns, var rows) -> {
        var tab = s.tab(id);
        var size = new WindowSize(columns, rows);
        if (tab.isEmpty() || tab.get().asked().equals(size)) {
          yield Next.of(m);
        }
        // the feed wraps the screen again off this thread (a full scrollback takes milliseconds)
        // and hands
        // it over at once; a program that ended keeps its screen, wrapped here
        var asked = tab.get().asked(size).selection(Optional.empty());
        if (!asked.running()) {
          asked = asked.term(asked.term().resize(columns, rows));
        }
        var tell =
            asked.running()
                ? Cmd.<Pad.Msg>after(SIZE_REST, new SizeRested(id, columns, rows))
                : Cmd.<Pad.Msg>none();
        yield Next.of(m.terminals(s.with(asked.scrolled(asked.scroll(), 0))), tell);
      }
      case SizeRested(var id, var columns, var rows) ->
          s.tab(id)
              .filter(t -> t.running() && t.asked().equals(new WindowSize(columns, rows)))
              .map(t -> Next.of(m, resize(env, id, columns, rows)))
              .orElseGet(() -> Next.of(m));
      case Mouse(var id, var mouse) ->
          s.tab(id).map(t -> mouse(m, env, t, mouse)).orElseGet(() -> Next.of(m));
      case Scroll(var id, var rows) ->
          s.tab(id)
              .map(t ->
                  Next.<Pad.Model, Pad.Msg>of(
                      m.terminals(s.with(t.scrolled(t.scroll() + rows, 0)))))
              .orElseGet(() -> Next.of(m));
      case FindOpen(var id) ->
          s.tab(id)
              .filter(t -> t.find().isEmpty())
              .map(t -> {
                var open = t.find(Optional.of(Find.EMPTY));
                return Next.<Pad.Model, Pad.Msg>of(seeded(m.terminals(s.with(open)), open));
              })
              .orElseGet(() -> Next.of(m));
      case FindText(var id, var text) ->
          s.tab(id)
              .filter(t -> t.find().isPresent())
              .map(t ->
                  Next.<Pad.Model, Pad.Msg>of(
                      m.terminals(s.with(found(t, text, Optional.empty(), true)))))
              .orElseGet(() -> Next.of(m));
      case FindStep(var id, var backward) ->
          s.tab(id)
              .filter(t -> t.find().isPresent())
              .map(t ->
                  Next.<Pad.Model, Pad.Msg>of(
                      m.terminals(
                          s.with(found(t, t.find().get().query(), t.find().get().at(), backward)))))
              .orElseGet(() -> Next.of(m));
      case FindClose(var id) ->
          s.tab(id)
              .filter(t -> t.find().isPresent())
              .map(t -> Next.<Pad.Model, Pad.Msg>of(m.terminals(s.with(t.find(Optional.empty())))))
              .orElseGet(() -> Next.of(m));
      case Copy() -> {
        var tab = s.shown().filter(t -> t.selection().filter(x -> !x.empty()).isPresent());
        if (tab.isEmpty()) {
          yield Next.of(m);
        }
        var kept =
            m.prefs().options().bool(TerminalSettings.KEEP_SELECTION_ON_COPY)
                ? m
                : m.terminals(s.with(tab.get().selection(Optional.empty())));
        yield Next.of(kept, copy(env, tab.get()));
      }
      case Copied _ -> Next.of(m);
      case Wrote(var id, var result) -> {
        var tab = s.tab(id);
        if (tab.isEmpty() || !tab.get().writing()) {
          yield Next.of(m);
        }
        var done = tab.get().outbox(tab.get().outbox(), false);
        yield flush(m.terminals(s.with(done)), env, done);
      }
      case Resize(var drag) -> { // 1:1 with the pointer, from the height shown, never above the
        // window's top room
        var room = drag.within();
        float shown = room.height() > 0 ? Math.min(s.height(), room.height()) : s.height();
        float base = s.grab().orElse(shown);
        float most = room.height() > 0 ? Math.max(base, room.y() + room.height() - TOP_ROOM) : MAX;
        float to = Math.max(MIN, Math.min(Math.min(MAX, most), base - drag.dy()));
        var grab = drag.phase() == Drag.Phase.END ? Optional.<Float>empty() : Optional.of(base);
        yield Next.of(
            m.terminals(
                new State(
                    s.open(), s.tabs(), s.active(), s.nextId(), to, grab, s.tasks(), s.last())));
      }
    };
  }

  private static State without(State s, int id) {
    var tabs = s.tabs().stream().filter(t -> t.id() != id).toList();
    int index = 0;
    for (int i = 0; i < s.tabs().size(); i++) {
      if (s.tabs().get(i).id() == id) {
        index = i;
      }
    }
    int active = s.active();
    if (active == id) {
      active = tabs.isEmpty() ? -1 : tabs.get(Math.min(index, tabs.size() - 1)).id();
    }
    return new State(
        !tabs.isEmpty() && s.open(),
        tabs,
        active,
        s.nextId(),
        s.height(),
        s.grab(),
        s.tasks(),
        s.last());
  }

  /**
   * {@code m} with tab {@code tab}'s new find bar holding its selected text, when one row of it is
   * selected, and showing that text's newest hit.
   */
  private static Pad.Model seeded(Pad.Model m, Tab tab) {
    var picked =
        tab.selection()
            .filter(x -> !x.empty())
            .map(x -> TermCells.text(tab.term().screen(), x))
            .filter(x -> !x.isBlank() && x.indexOf('\n') < 0);
    return picked
        .map(text -> m.terminals(m.terminals().with(found(tab, text, Optional.empty(), true))))
        .orElse(m);
  }

  /**
   * {@code tab} looking for {@code query}: the hit after {@code from} (before it when {@code
   * backward}; the newest when there is none), counted among all of them and scrolled into the
   * middle of the view when it is out of it.
   */
  static Tab found(Tab tab, String query, Optional<TermFind.Hit> from, boolean backward) {
    var screen = tab.term().screen();
    var at = TermFind.step(screen, query, from, backward);
    var tally = TermFind.tally(screen, query, at, COUNTED);
    var shown = tab.find(Optional.of(new Find(query, at, tally)));
    if (at.isEmpty()) {
      return shown;
    }
    long top = TermCells.absolute(screen, tab.scroll(), 0);
    long row = at.get().row();
    if (row >= top && row < top + screen.rows()) {
      return shown;
    }
    long scroll = screen.scrolledOff() - (row - screen.rows() / 2);
    return shown.scrolled((int) Math.max(0, Math.min(Integer.MAX_VALUE, scroll)), 0);
  }

  /** Start a program in a terminal tab and show it when it is a foreground launch. */
  private static Next<Pad.Model, Pad.Msg> start(
      Pad.Model m,
      Pad.Env env,
      String title,
      Path folder,
      List<String> command,
      boolean shell,
      boolean background) {
    var s = m.terminals();
    int id = s.nextId();
    var tab =
        new Tab(
            id,
            title,
            folder,
            shell,
            Terminal.of(COLUMNS, ROWS),
            0,
            0,
            Optional.empty(),
            new Running(),
            "",
            false,
            new WindowSize(COLUMNS, ROWS),
            "",
            false,
            true,
            Optional.empty());
    var tabs = new ArrayList<>(s.tabs());
    tabs.add(tab);
    var consoles = env.consoles();
    var options = m.prefs().options();
    var launch =
        Launch.terminal(command, folder, new WindowSize(COLUMNS, ROWS))
            .withEnvironment(
                environment(
                    System.getenv(),
                    shell ? Map.of() : SearchPath.loginEnvironment(),
                    variables(options.text(TermPrefs.ENV))));
    int scrollback = m.prefs().terminal().scrollback();
    var header = shell ? "" : header(folder, command);
    Cmd<Pad.Msg> run =
        Cmd.stream(
            emit ->
                consoles.run(
                    Tab.pid(id),
                    launch,
                    scrollback,
                    header,
                    e -> emit.accept(new Event(id, e)),
                    f -> emit.accept(new Shown(id, f))),
            r -> new Gone(id, r));
    if (shell
        && options.text(TermPrefs.DETECT_VENV).equals("on")
        && Platform.current() != Platform.WINDOWS) {
      run =
          run.combine(
              Cmd.perform(
                  () -> venv(folder, command).orElse(""),
                  r -> new Input(id, r.fold(line -> line, e -> ""))));
    }
    float height =
        s.tabs().isEmpty() ? options.integer(TerminalSettings.DEFAULT_HEIGHT) : s.height();
    boolean open = s.open() || !background;
    int active = background && s.active() >= 0 ? s.active() : id;
    return Next.of(
        m.terminals(new State(open, tabs, active, id + 1, height, s.grab(), s.tasks(), s.last())),
        run);
  }

  /** Resizes tab {@code id}'s screen in its feed and its pseudo-terminal. */
  private static Cmd<Pad.Msg> resize(Pad.Env env, int id, int columns, int rows) {
    var consoles = env.consoles();
    return Cmd.perform(
        () -> {
          consoles.resize(Tab.pid(id), columns, rows);
          return true;
        },
        r -> new Wrote(-1, r));
  }

  /**
   * The program's screen now: shown, the terminal's replies written back, the title followed, its
   * clipboard writes and bell heard as Settings allow. A view scrolled back stays on the rows it
   * shows while output goes on below (until the scrollback drops them).
   */
  private static Next<Pad.Model, Pad.Msg> shown(
      Pad.Model m, Pad.Env env, Tab tab, TermFeed.Frame frame) {
    var term = frame.terminal();
    long pushed = term.screen().scrolledOff() - tab.term().screen().scrolledOff();
    var s = m.terminals();
    boolean seen = s.open() && s.active() == tab.id();
    var next = tab.term(term).unseen(tab.unseen() || !seen);
    if (tab.shell()
        && !term.screen().title().isBlank()) { // a command's tab keeps the name it was run by
      next = next.title(term.screen().title());
    }
    if (tab.scroll() > 0) {
      next =
          next.scrolled(
              (int) Math.min(Integer.MAX_VALUE, Math.max(0, tab.scroll() + pushed)), tab.wheel());
    } else {
      next = next.scrolled(0, tab.wheel());
    }
    var model = m.terminals(m.terminals().with(next));
    Cmd<Pad.Msg> asked = Cmd.none();
    if (m.prefs().terminal().clipboard()
        && term.screen().clipboardWrites() > tab.term().screen().clipboardWrites()) {
      var text =
          term.screen().clipboard(); // OSC 52, allowed in Settings: what tmux and vim copy over ssh
      var shell = env.shell();
      asked =
          Cmd.perform(
              () -> {
                shell.copy(text);
                return true;
              },
              Copied::new);
    }
    if (term.screen().bells() > tab.term().screen().bells()
        && m.prefs().options().text(TerminalSettings.BELL).equals("system")) {
      var shell = env.shell();
      asked =
          asked.combine(
              Cmd.perform(
                  () -> {
                    shell.beep();
                    return true;
                  },
                  r -> new Wrote(-1, r)));
    }
    var replied =
        frame.replies().isEmpty()
            ? Next.<Pad.Model, Pad.Msg>of(model)
            : send(model, env, tab.id(), frame.replies(), false);
    return Next.of(replied.state(), replied.cmd().combine(asked));
  }

  /**
   * The program ended: a shell's tab closes, a command's stays with how it ended and says so to
   * screen readers ({@link #said}). A command that ended well may have installed a language server,
   * so the files no server served are looked at again.
   */
  private static Next<Pad.Model, Pad.Msg> ended(Pad.Model m, Tab tab, Exit exit, Pad.Env env) {
    var s = m.terminals();
    if (tab.shell() && exit.success()) {
      return Next.of(m.terminals(without(s, tab.id())));
    }
    var kept = m.terminals(s.with(tab.status(new Ended(exit))));
    Next<Pad.Model, Pad.Msg> next =
        exit.success() ? Code.update(kept, new Code.Recheck(), env) : Next.of(kept);
    return tab.shell() ? next : Next.of(next.state(), next.cmd().combine(said(tab.title(), exit)));
  }

  /**
   * What a screen reader says when a command ({@code title}, a task, a run button's) ends: its name
   * and how it ended, at once when it failed or could not start; a command ended well or stopped is
   * said when the reader has finished what it is saying.
   */
  static Cmd<Pad.Msg> said(String title, Exit exit) {
    var how = ended(exit);
    var head = title.strip();
    var text =
        head.isEmpty()
            ? how
            : head + ", " + Character.toLowerCase(how.charAt(0)) + how.substring(1);
    var failed =
        switch (exit) {
          case Exit.Exited(var code) -> code != 0;
          case Exit.Killed _ -> false;
          case Exit.NotStarted _ -> true;
        };
    return Cmd.announce(text, failed ? Access.Politeness.ASSERTIVE : Access.Politeness.POLITE);
  }

  /**
   * {@code text} for tab {@code id}'s program, after what waits; {@code user}: typed, so the view
   * goes to the bottom.
   */
  private static Next<Pad.Model, Pad.Msg> send(
      Pad.Model m, Pad.Env env, int id, String text, boolean user) {
    var s = m.terminals();
    var tab = s.tab(id);
    if (tab.isEmpty() || !tab.get().running() || text.isEmpty()) {
      return Next.of(m);
    }
    var next = tab.get().outbox(tab.get().outbox() + text, tab.get().writing());
    if (user) {
      next = next.scrolled(0, 0).selection(Optional.empty());
    }
    return flush(m.terminals(s.with(next)), env, next);
  }

  /**
   * Starts writing what waits for {@code tab}, unless a write is under way (its end writes the
   * rest).
   */
  private static Next<Pad.Model, Pad.Msg> flush(Pad.Model m, Pad.Env env, Tab tab) {
    if (tab.writing() || tab.outbox().isEmpty() || !tab.running()) {
      return Next.of(m);
    }
    var bytes = tab.outbox().getBytes(StandardCharsets.UTF_8);
    var port = env.terminals();
    var pid = tab.pid();
    int id = tab.id();
    return Next.of(
        m.terminals(m.terminals().with(tab.outbox("", true))),
        Cmd.perform(
            () -> {
              TermLog.input(pid, bytes);
              port.write(pid, bytes);
              return true;
            },
            r -> new Wrote(id, r)));
  }

  /** Puts {@code tab}'s selection on the clipboard. */
  private static Cmd<Pad.Msg> copy(Pad.Env env, Tab tab) {
    var text = TermCells.text(tab.term().screen(), tab.selection().orElseThrow());
    var shell = env.shell();
    return Cmd.perform(
        () -> {
          shell.copy(text);
          return true;
        },
        Copied::new);
  }

  /**
   * The mouse: the program's when it asked for it (Shift keeps it the panel's), else selecting and
   * scrolling; a selection goes to the clipboard as the button comes up when Settings say so.
   */
  private static Next<Pad.Model, Pad.Msg> mouse(
      Pad.Model m, Pad.Env env, Tab tab, Cells.Mouse mouse) {
    var s = m.terminals();
    var screen = tab.term().screen();
    var options = m.prefs().options();
    boolean links =
        options.bool(TerminalSettings.OPEN_LINKS_IN_MOUSE_MODE)
            || !TermKeys.mouseWanted(screen.modes());
    if (links
        && mouse instanceof Cells.Mouse.Press p
        && p.clicks() == 1
        && p.modifiers().contains(COMMAND)) {
      var at = new TermCells.Spot(TermCells.absolute(screen, tab.scroll(), p.row()), p.column());
      var link = TermCells.linkAt(screen, at);
      if (link
          .isPresent()) { // ⌘-click: an address in the browser, a file at its line in the editor
        var here = folder(screen.cwd()).orElse(tab.folder());
        return Code.update(m, new Code.OpenLink(target(here, link.get())), env);
      }
    }
    var modes = screen.modes();
    boolean shift = mouse instanceof Cells.Mouse.Press p && p.modifiers().contains(Modifier.SHIFT);
    if (mouse instanceof Cells.Mouse.Wheel w) {
      float total = tab.wheel() + w.lines() * options.number(TerminalSettings.SCROLL_MULTIPLIER);
      int lines = (int) total;
      float rest = total - lines;
      var scrolling = modes;
      if (options.text(TerminalSettings.ALTERNATE_SCROLL).equals("on")) {
        var more = EnumSet.of(Mode.ALTERNATE_SCROLL);
        more.addAll(modes);
        scrolling = more;
      }
      var report =
          TermKeys.mouseWanted(modes)
              ? TermKeys.mouse(w, modes, lines)
              : TermKeys.wheelAsKeys(scrolling, screen.altScreen(), lines);
      if (TermKeys.mouseWanted(modes) || report.isPresent()) {
        var kept = m.terminals(s.with(tab.scrolled(tab.scroll(), rest)));
        return report.map(r -> send(kept, env, tab.id(), r, false)).orElseGet(() -> Next.of(kept));
      }
      return Next.of(m.terminals(s.with(tab.scrolled(tab.scroll() - lines, rest))));
    }
    if (TermKeys.mouseWanted(modes) && !shift && tab.scroll() == 0) {
      return TermKeys.mouse(mouse, modes, 0)
          .map(r -> send(m, env, tab.id(), r, false))
          .orElseGet(() -> Next.of(m));
    }
    var at =
        new TermCells.Spot(TermCells.absolute(screen, tab.scroll(), mouse.row()), mouse.column());
    return switch (mouse) {
      case Cells.Mouse.Press p -> {
        var sel =
            switch (p.clicks()) {
              case 2 -> TermCells.word(screen, at);
              case 3 -> TermCells.row(screen, at);
              default -> new TermCells.Selection(at, at);
            };
        yield Next.of(m.terminals(s.with(tab.selection(Optional.of(sel)))));
      }
      case Cells.Mouse.Drag _ -> {
        var from = tab.selection().map(TermCells.Selection::from).orElse(at);
        // the cell under the pointer is in the selection when dragging forward
        var to = at.compareTo(from) >= 0 ? new TermCells.Spot(at.row(), at.column() + 1) : at;
        yield Next.of(
            m.terminals(s.with(tab.selection(Optional.of(new TermCells.Selection(from, to))))));
      }
      case Cells.Mouse.Release _ ->
          options.bool(TerminalSettings.COPY_ON_SELECT)
                  && tab.selection().filter(x -> !x.empty()).isPresent()
              ? Next.of(m, copy(env, tab))
              : Next.of(m);
      case Cells.Mouse.Wheel _ -> Next.of(m);
    };
  }

  // ---- view -------------------------------------------------------------------------------------

  /**
   * The colours of terminals in {@code t}: its page and text, VS Code's ANSI colours for a dark or
   * light page.
   */
  static TermCells.Palette palette(Theme t) {
    return palette(TermColors.of(t));
  }

  /**
   * The colours of terminals in a look ({@code terminal.*} keys), keeping VS Code's least contrast.
   */
  static TermCells.Palette palette(TermColors c) {
    return new TermCells.Palette(
        c.foreground(), c.background(), c.ansi(), c.cursor(), c.selection());
  }

  /** What a key in tab {@code tab} sends its program, if the terminal takes the key. */
  static Optional<Pad.Msg> key(Tab tab, Keystroke k, Platform platform) {
    return key(tab, k, platform, ALT_SENDS_ESCAPE);
  }

  /** What a key sends, with Option (Alt) as Meta when {@code meta} (Escape, then the key). */
  static Optional<Pad.Msg> key(Tab tab, Keystroke k, Platform platform, boolean meta) {
    if (k.equals(Keystroke.parse("mod-f", platform))) {
      return Optional.of(new FindOpen(tab.id()));
    }
    if (platform != Platform.MAC && k.has(Modifier.CONTROL) && k.has(Modifier.SHIFT)) {
      return Optional
          .empty(); // Ctrl+Shift is the app's on Windows and Linux (copy, paste, the palette)
    }
    if (k.has(Modifier.SHIFT) && (k.key() == KeyCode.PAGE_UP || k.key() == KeyCode.PAGE_DOWN)) {
      int page = Math.max(1, tab.term().screen().rows() - 1);
      return Optional.of(new Scroll(tab.id(), k.key() == KeyCode.PAGE_UP ? page : -page));
    }
    return TermKeys.key(k, tab.term().screen().modes(), meta)
        .map(text -> (Pad.Msg) new Input(tab.id(), text));
  }

  /**
   * The panel, when it is open: tab pills over the shown terminal, under an edge that drags its
   * height.
   */
  static Optional<Node<Pad.Msg>> view(Pad.Model m, Kit<Pad.Msg> k, TermColors colours) {
    var s = m.terminals();
    var dock = m.panes().dock();
    var docked = m.docs().stream().filter(d -> dock.tabs().contains(d.id())).toList();
    var showing = panelShown(m);
    if (!s.open() || showing.isEmpty() && docked.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var doc =
        docked.stream()
            .filter(d -> d.id() == dock.shown())
            .findFirst()
            .or(() -> showing.isEmpty() ? docked.stream().findFirst() : Optional.empty());
    var pills = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var tab : inPanel(m)) {
      boolean shown = doc.isEmpty() && tab.id() == showing.get().id();
      Node<Pad.Msg> lead =
          !tab.running()
              ? k.tabDot(((Ended) tab.status()).exit().success() ? t.success() : t.destructive())
              : !tab.shell()
                  ? k.tabSpinner()
                  : tab.unseen() && !shown ? k.tabDot(t.info()) : k.tabIcon(Icons.TERMINAL, shown);
      var title = tab.title().length() > 24 ? tab.title().substring(0, 23) + "…" : tab.title();
      var pill =
          k.tab(
                  lead,
                  title,
                  shown,
                  false,
                  k.iconButton(Icons.X, new Close(tab.id()), Kit.Size.XS),
                  new Pick(tab.id()))
              .onMiddlePress(new Close(tab.id()))
              .onContextMenu(a -> new Menus.ShowMenu(new Menus.TerminalTab(tab.id(), false), a))
              .onDrag(Axis.ROW, drag -> new DragTerminal(tab.id(), drag));
      int self = Panes.terminalDoc(tab.id());
      var dragging = m.panes().drop();
      if (dragging.filter(x -> x.doc() == self).isPresent()) {
        pill = pill.opacity(0.45f); // the tab being dragged, faded where it was
      }
      boolean lands = dragging.flatMap(Panes.Drop::dockBefore).filter(b -> b == self).isPresent();
      // the dragged terminal takes this one's place: after it when it comes from before it, else
      // before it
      boolean after =
          lands
              && Panes.after(
                  inPanel(m), Tab::id, Panes.terminalOf(dragging.get().doc()).orElse(-1), tab.id());
      if (lands && !after) {
        pills.add(PadView.dropBar(k).key("terminal-drop-bar"));
      }
      pills.add(pill.key("terminal-" + tab.id()));
      if (after) {
        pills.add(PadView.dropBar(k).key("terminal-drop-bar"));
      }
    }
    // where a dragged tab would land among the panel's tabs: a bar before the tab it goes before,
    // or after the last
    var drop = m.panes().drop();
    var landsBefore = drop.flatMap(Panes.Drop::dockBefore);
    boolean landsAtEnd = drop.filter(x -> x.dock() && x.dockBefore().isEmpty()).isPresent();
    for (var d : docked) {
      boolean shown = doc.filter(x -> x.id() == d.id()).isPresent();
      int index = m.docs().indexOf(d);
      var pill =
          k.tab(
                  PadView.fileGlyph(k, d.name(), PadView.GLYPH),
                  d.title(),
                  shown,
                  d.preview(),
                  k.iconButton(Icons.X, new Pad.Close(index), Kit.Size.XS),
                  new Panes.DockShow(d.id()))
              .onMiddlePress(new Pad.Close(index))
              .onContextMenu(a -> new Menus.ShowMenu(new Menus.Tab(index), a))
              .onDrag(Axis.ROW, drag -> new Panes.DragTab(Panes.DOCK, d.id(), drag));
      if (drop.filter(x -> x.from() == Panes.DOCK && x.doc() == d.id()).isPresent()) {
        pill =
            pill.opacity(
                0.45f); // the tab being dragged, faded where it was: its pill is at the pointer
      }
      boolean onto = landsBefore.filter(b -> b == d.id()).isPresent();
      // the dragged tab takes this one's place: after it when it comes from before it, else before
      // it
      boolean after = onto && Panes.after(m.docs(), Pad.Tab::id, drop.get().doc(), d.id());
      if (onto && !after) {
        pills.add(PadView.dropBar(k).key("dock-drop-bar"));
      }
      pills.add(pill.key(Panes.dockedKey(d.id())));
      if (after) {
        pills.add(PadView.dropBar(k).key("dock-drop-bar"));
      }
    }
    if (landsAtEnd) {
      pills.add(PadView.dropBar(k).key("dock-drop-bar"));
    }
    Node<Pad.Msg> note = ui.row();
    Node<Pad.Msg> crumbs = ui.row();
    Node<Pad.Msg> body;
    if (doc.isPresent()) {
      body = ui.column(PadView.docked(m, doc.get(), k)).grow(1);
    } else {
      var tab = showing.get();
      note = note(k, tab);
      crumbs =
          m.prefs().options().bool(TerminalSettings.BREADCRUMBS)
              ? k.text(tab.title(), Type.XS).color(t.mutedForeground()).maxLines(1).giveUp(1)
              : ui.row();
      body = withFind(k, tab, grid(m, k, tab, colours));
    }
    var bar =
        ui.row(
                ui.row(pills).gap(t.space(1)).align(Align.CENTER),
                k.iconButton(Icons.PLUS, new NewShell(Optional.empty()), Kit.Size.XS),
                crumbs,
                ui.spacer(),
                note,
                k.iconButton(Icons.X, new Toggle(), Kit.Size.XS))
            .gap(t.space(2))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(1), t.space(2)));
    var edge = ui.row().height(Pad.SPLITTER / 2).onDrag(Axis.COLUMN, Resize::new);
    var panel =
        ui.column(
                edge,
                k.separator(),
                ui.stack(ui.column(bar, body).grow(1), dropHere(m, k)).grow(1).key(Panes.DOCK_KEY))
            .height(s.height())
            .shrinkTo(MIN);
    // a terminal's copy keys; a tab of the editor area keeps its own
    return Optional.of(
        doc.isPresent()
            ? panel
            : panel.onKey("mod-c", new Copy()).onKey("ctrl-shift-c", new Copy()));
  }

  /**
   * Over the panel, while a tab of the editor area is dragged onto it: the panel tinted as a pane's
   * editor is where a dropped tab would land (`PadView.droppable`), so the drop shows before the
   * button comes up. Takes no input.
   */
  private static Node<Pad.Msg> dropHere(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    if (m.panes().drop().filter(Panes.Drop::dock).isEmpty()) {
      return ui.column().passThrough(true);
    }
    return ui.column(
            ui.column()
                .grow(1)
                .background(t.primary().withAlpha(0.16))
                .border(2, t.primary().withAlpha(0.6))
                .radius(t.radius())
                .key("dock-drop"))
        .grow(1)
        .passThrough(true);
  }

  /**
   * A terminal shown as a tab of the editor area: its screen filling the pane, with what the
   * panel's bar says of it (scrolled back, how it ended) above when there is something to say; a
   * quiet note when it has ended and gone.
   */
  static Node<Pad.Msg> inEditor(Pad.Model m, Pad.Term term, Kit<Pad.Msg> k) {
    return inEditor(m, term, k, true);
  }

  /**
   * {@link #inEditor(Pad.Model, Pad.Term, Kit)}; the grid tells the terminal its size only when
   * {@code sizes}.
   */
  static Node<Pad.Msg> inEditor(Pad.Model m, Pad.Term term, Kit<Pad.Msg> k, boolean sizes) {
    var ui = k.ui();
    var t = k.theme();
    var tab = m.terminals().tab(term.terminal());
    if (tab.isEmpty()) {
      return ui.column(
              ui.spacer(),
              ui.row(ui.spacer(), k.muted("The terminal has ended."), ui.spacer()),
              ui.spacer())
          .grow(1);
    }
    var grid = withFind(k, tab.get(), grid(m, k, tab.get(), TermColors.of(t), sizes));
    var note = note(k, tab.get());
    return ui.column(ui.row(ui.spacer(), note).padding(Insets.symmetric(0, t.space(2))), grid)
        .grow(1)
        .onKey("mod-c", new Copy())
        .onKey("ctrl-shift-c", new Copy());
  }

  /**
   * What a tab's bar says of it: how far back it is scrolled; for a command, that it runs, with
   * Stop, or how it ended.
   */
  private static Node<Pad.Msg> note(Kit<Pad.Msg> k, Tab tab) {
    var ui = k.ui();
    var t = k.theme();
    return switch (tab.status()) {
      case Running _ -> {
        var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
        if (tab.scroll() > 0) {
          parts.add(
              HarnessView.quiet(
                      k,
                      Icons.ARROW_DOWN,
                      tab.scroll() + " lines back",
                      new Scroll(tab.id(), -tab.scroll()))
                  .key("back"));
        }
        if (!tab.shell()) {
          parts.add(
              ui.row(
                      k.spinner(12, t.info()),
                      k.text("Running", Type.XS).color(t.mutedForeground()).noWrap())
                  .gap(t.space(1))
                  .align(Align.CENTER)
                  .key("running"));
          parts.add(HarnessView.quiet(k, Icons.SQUARE, "Stop", new Stop(tab.id())).key("stop"));
        }
        yield ui.row(parts).gap(t.space(2)).align(Align.CENTER);
      }
      case Ended(var exit) ->
          k.text(ended(exit), Type.XS)
              .color(exit.success() ? t.mutedForeground() : t.destructive());
    };
  }

  /**
   * Terminal {@code tab}'s screen as a grid that takes its keys, text, mouse and size, in {@code
   * colours}.
   */
  private static Node.Grid<Pad.Msg> grid(Pad.Model m, Kit<Pad.Msg> k, Tab tab, TermColors colours) {
    return grid(m, k, tab, colours, true);
  }

  /**
   * {@link #grid(Pad.Model, Kit, Tab, lotus.kit.TermColors)}, telling its size only when {@code
   * sizes}.
   */
  private static Node.Grid<Pad.Msg> grid(
      Pad.Model m, Kit<Pad.Msg> k, Tab tab, TermColors colours, boolean sizes) {
    var ui = k.ui();
    var t = k.theme();
    var options = m.prefs().options();
    var palette =
        palette(colours)
            .contrast(options.integer(TerminalSettings.MINIMUM_CONTRAST), TermCells.Measure.APCA);
    var shape =
        switch (options.choice(TerminalSettings.CURSOR_SHAPE, TerminalSettings.CursorShape.class)) {
          case BLOCK -> Cells.Cursor.Shape.BLOCK;
          case BAR -> Cells.Cursor.Shape.BAR;
          case UNDERLINE -> Cells.Cursor.Shape.UNDERLINE;
          case HOLLOW -> Cells.Cursor.Shape.HOLLOW;
        };
    var cells =
        TermCells.composing(
            found(
                TermCells.of(
                    tab.term().screen(),
                    palette,
                    tab.scroll(),
                    tab.selection(),
                    tab.focused(),
                    shape),
                tab,
                palette,
                t),
            tab.preedit(),
            palette);
    int id = tab.id();
    var platform = Platform.current();
    var grid =
        ui.grid(cells)
            .style(
                font(m, t)
                    .background(colours.background())
                    .padding(Insets.symmetric(t.space(1), t.space(3))))
            .onKey(key -> key(tab, key, platform, m.prefs().terminal().optionAsMeta()))
            .onText(text -> new Typed(id, text))
            .onPaste(text -> new Pasted(id, text));
    return (sizes ? grid.onResize((columns, rows) -> new Sized(id, columns, rows)) : grid)
        .onMouse(mouse -> Optional.of(new Mouse(id, mouse)))
        .onFocus(on -> new Focused(id, on))
        .onCompose(text -> new Composed(id, text))
        .autofocus()
        .grow(1);
  }

  /**
   * {@code cells} with the hits of {@code tab}'s find bar on view laid on the theme's warning
   * colour, the one it shows stronger; the cells as they are while the bar is closed or empty.
   */
  private static Cells found(Cells cells, Tab tab, TermCells.Palette palette, Theme t) {
    var find = tab.find().filter(f -> !f.query().isEmpty());
    if (find.isEmpty()) {
      return cells;
    }
    var screen = tab.term().screen();
    long top = TermCells.absolute(screen, tab.scroll(), 0);
    var marks = new ArrayList<TermCells.Mark>();
    for (var hit : TermFind.shown(screen, find.get().query(), tab.scroll())) {
      boolean current = find.get().at().filter(hit::equals).isPresent();
      marks.add(
          new TermCells.Mark(
              (int) (hit.row() - top),
              hit.from(),
              hit.to(),
              t.warning().withAlpha(current ? 0.75 : 0.3)));
    }
    return TermCells.marked(cells, marks, palette);
  }

  /**
   * A terminal's find bar: the query, where the shown hit stands, Previous, Next and Close. Enter
   * shows the next hit, Shift+Enter the one before, Escape closes it.
   */
  private static Node<Pad.Msg> findBar(Kit<Pad.Msg> k, Tab tab, Find find) {
    var ui = k.ui();
    var t = k.theme();
    int id = tab.id();
    var tally = find.tally();
    var said =
        find.query().isEmpty()
            ? ""
            : tally.total() == 0
                ? "No results"
                : (tally.index() > 0 ? tally.index() + " of " : "")
                    + tally.total()
                    + (tally.more() ? "+" : "");
    var input =
        k.input(find.query(), "Find", text -> new FindText(id, text), true, Kit.Size.SM)
            .width(240)
            .shrinkTo(120);
    return ui.row(
            input,
            k.text(said, Type.XS)
                .color(
                    tally.total() == 0 && !find.query().isEmpty()
                        ? t.destructive()
                        : t.mutedForeground())
                .noWrap(),
            ui.spacer(),
            k.iconButton(Icons.ARROW_UP, new FindStep(id, true), Kit.Size.XS),
            k.iconButton(Icons.ARROW_DOWN, new FindStep(id, false), Kit.Size.XS),
            k.iconButton(Icons.X, new FindClose(id), Kit.Size.XS))
        .gap(t.space(2))
        .align(Align.CENTER)
        .padding(Insets.symmetric(t.space(1), t.space(2)))
        .onKey("enter", new FindStep(id, false))
        .onKey("shift-enter", new FindStep(id, true))
        .onKey("escape", new FindClose(id))
        .onKey("mod-f", new FindOpen(id));
  }

  /** {@code grid} under {@code tab}'s find bar while it is open. */
  private static Node<Pad.Msg> withFind(Kit<Pad.Msg> k, Tab tab, Node<Pad.Msg> grid) {
    return tab.find()
        .<Node<Pad.Msg>>map(f -> k.ui().column(findBar(k, tab, f), grid).grow(1))
        .orElse(grid);
  }

  /**
   * The font terminals are drawn in as {@code m}'s settings say: their family or the theme's
   * monospace face, their size or the code size, their weight to the nearest hundred, their line
   * height.
   */
  static Style font(Pad.Model m, Theme t) {
    var o = m.prefs().options();
    var family = o.text(TerminalSettings.FONT_FAMILY);
    int size = o.integer(TerminalSettings.FONT_SIZE);
    var weights = FontWeight.values();
    var weight =
        weights[
            Math.clamp(
                Math.round(o.integer(TerminalSettings.FONT_WEIGHT) / 100f) - 1,
                0,
                weights.length - 1)];
    return Style.empty()
        .fontFamily(family.isBlank() ? t.fonts().mono() : family)
        .fontSize(size > 0 ? size : m.prefs().codeSize())
        .fontWeight(weight)
        .lineHeight(
            o.choice(TerminalSettings.LINE_HEIGHT, TerminalSettings.LineHeight.class).factor);
  }

  /**
   * The lines a command's screen starts with: the folder it runs in, home as {@code ~}, dimmed,
   * then the command line after a {@code $}, bold. A shell's {@code -lc} or {@code cmd /c} wrapper
   * is left out.
   */
  static String header(Path folder, List<String> command) {
    var line =
        command.size() == 3
                && (command.get(1).equals("-lc") || command.get(1).equalsIgnoreCase("/c"))
            ? command.get(2)
            : String.join(" ", command);
    var home = System.getProperty("user.home", "");
    var where = folder.toString();
    if (!home.isEmpty() && (where.equals(home) || where.startsWith(home + File.separator))) {
      where = "~" + where.substring(home.length());
    }
    return "\u001b[2m" + where + "\u001b[0m\r\n\u001b[1m$ " + line + "\u001b[0m\r\n";
  }

  /** The line a command's screen ends with: how it ended, dimmed, after a blank line. */
  static String footer(Exit exit) {
    var said =
        switch (exit) {
          case Exit.Exited(var code) -> "Process finished with exit code " + code;
          default -> ended(exit);
        };
    return "\r\n\u001b[2m" + said + "\u001b[0m\r\n";
  }

  /** How a program ended, for the tab's bar. */
  static String ended(Exit exit) {
    return switch (exit) {
      case Exit.Exited(var code) -> code == 0 ? "Done" : "Exited with code " + code;
      case Exit.Killed(var signal) -> "Stopped (signal " + signal + ")";
      case Exit.NotStarted(var reason) -> "Could not start: " + reason;
    };
  }
}
