package lotus.studio.domain.terminal;

import java.io.File;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Drag;
import lotus.api.KeyCode;
import lotus.api.Keystroke;
import lotus.api.Modifier;
import lotus.api.Platform;
import lotus.core.vt.Screen;
import lotus.core.vt.TermKeys;
import lotus.core.vt.Terminal;
import lotus.process.Exit;
import lotus.studio.domain.commands.Keymap;

/**
 * The terminal panel's pure rules: tabs started, shown and closed, a screen taken from the parser,
 * the panel's edge dragged, keys and the mouse turned into what the program reads.
 *
 * <p>Laws ({@code TerminalRulesTest}): every rule keeps the laws of {@link Terminals}; a tab
 * scrolled back stays on the rows it shows while output goes on below; a frame costs the same
 * whatever the scrollback holds, since the screen keeps at most {@link #SCROLLBACK} rows.
 */
public final class TerminalRules {

  private TerminalRules() {}

  /** The rows a terminal keeps after they scroll off its top. */
  public static final int SCROLLBACK = Screen.DEFAULT_SCROLLBACK;

  /** How long a grid's new size rests before its program is told. */
  public static final Duration SIZE_REST = Duration.ofMillis(120);

  /** What a drag leaves above the panel: the editor's tabs and a few of its lines. */
  public static final float TOP_ROOM = 160;

  /** The panel with a new tab, running, shown and open, and the tab's id. */
  public static Terminals started(
      Terminals s, String title, Optional<Path> folder, Optional<String> line) {
    var tabs = new ArrayList<>(s.tabs());
    var blank =
        Terminal.of(Screen.blank(TermSize.FIRST.columns(), TermSize.FIRST.rows(), SCROLLBACK));
    tabs.add(TermTab.started(s.nextId(), title, folder, line, blank));
    return new Terminals(
        true, tabs, s.nextId(), s.nextId() + 1, s.height(), s.grab(), s.docked(), s.drop());
  }

  /**
   * Where a new shell starts as {@code terminal.working_directory} ({@code how}) says: the
   * project's folder, the shown file's folder (the project's when no file is shown), or the home
   * folder, which is empty.
   *
   * <p>Laws: {@code always_home} is empty; {@code current_project_directory} is {@code root};
   * {@code current_file_directory} is {@code file}'s folder when there is one, else {@code root}.
   */
  public static Optional<Path> startIn(String how, Optional<Path> root, Optional<Path> file) {
    return switch (how) {
      case "always_home" -> Optional.empty();
      case "current_file_directory" -> file.map(Path::getParent).or(() -> root);
      default -> root;
    };
  }

  /**
   * The terminals without tab {@code id}: the panel tab after it shown in its place (the one before
   * when it was last), and the panel closed when none is left.
   */
  public static Terminals without(Terminals s, int id) {
    if (s.tab(id).isEmpty()) {
      return s;
    }
    var tabs = s.tabs().stream().filter(t -> t.id() != id).toList();
    var docked = new java.util.HashSet<>(s.docked());
    docked.remove(id);
    var left =
        new Terminals(
            s.open(), tabs, s.active(), s.nextId(), s.height(), s.grab(), docked, s.drop());
    return s.active() == id ? shownBeside(s, left, id) : closedIfEmpty(left);
  }

  /**
   * {@code after}, which no longer shows {@code id} in its panel, showing the panel tab that stood
   * after {@code id} in {@code before} (the one before it when it was last), closed with none.
   */
  private static Terminals shownBeside(Terminals before, Terminals after, int id) {
    var was = before.panel();
    int index = 0;
    for (int i = 0; i < was.size(); i++) {
      if (was.get(i).id() == id) {
        index = i;
      }
    }
    var now = after.panel();
    int active = now.isEmpty() ? -1 : now.get(Math.min(index, now.size() - 1)).id();
    return closedIfEmpty(after.active(active));
  }

  private static Terminals closedIfEmpty(Terminals s) {
    return s.panel().isEmpty() && s.open() ? s.open(false) : s;
  }

  /**
   * The terminals with tab {@code id} moved onto panel tab {@code onto}'s place (after it when it
   * came from before it, else before it), or after the last tab when {@code onto} is empty. Law:
   * the same tabs, in another order.
   */
  public static Terminals moved(Terminals s, int id, Optional<Integer> onto) {
    var tab = s.tab(id);
    if (tab.isEmpty() || onto.filter(o -> o == id || s.tab(o).isEmpty()).isPresent()) {
      return s;
    }
    var ids = new ArrayList<Integer>();
    for (var t : s.tabs()) {
      ids.add(t.id());
    }
    int from = ids.indexOf(id);
    var rest = new ArrayList<>(ids);
    rest.remove(Integer.valueOf(id));
    int at = onto.map(o -> rest.indexOf(o) + (ids.indexOf(o) > from ? 1 : 0)).orElse(rest.size());
    rest.add(at, id);
    if (rest.equals(ids)) {
      return s;
    }
    var order = new ArrayList<TermTab>();
    for (var i : rest) {
      order.add(s.tab(i).orElseThrow());
    }
    return s.tabs(order);
  }

  /**
   * The terminals with tab {@code id} shown in the editor area instead of the panel: the panel
   * shows the tab beside it, and closes when none is left.
   */
  public static Terminals docked(Terminals s, int id) {
    if (s.tab(id).isEmpty() || s.docked().contains(id)) {
      return s;
    }
    var docked = new java.util.HashSet<>(s.docked());
    docked.add(id);
    var after = s.docked(docked);
    return s.active() == id ? shownBeside(s, after, id) : closedIfEmpty(after);
  }

  /**
   * The terminals with docked tab {@code id} back in the panel, on {@code onto}'s place or last,
   * shown, the panel open.
   */
  public static Terminals undocked(Terminals s, int id, Optional<Integer> onto) {
    if (s.tab(id).isEmpty()) {
      return s;
    }
    var docked = new java.util.HashSet<>(s.docked());
    docked.remove(id);
    var back = moved(s.docked(docked), id, onto);
    return picked(back, id);
  }

  /**
   * The panel showing tab {@code id}, open, the tab marked seen; as it is without that tab, or when
   * the tab is shown in the editor area instead.
   */
  public static Terminals picked(Terminals s, int id) {
    if (s.docked().contains(id)) {
      return s;
    }
    return s.tab(id).map(t -> s.with(t.unseen(false)).active(id).open(true)).orElse(s);
  }

  /**
   * {@code tab} with the program's screen now: a shell takes the title its program sets, and a view
   * scrolled back stays on the rows it shows while output goes on below (until the scrollback drops
   * them). Unseen when not {@code seen}. A screen that comes after its program ended, at another
   * size than the grid asked for, takes the grid's size, as the program can no longer be told it.
   */
  public static TermTab shown(TermTab tab, Terminal term, boolean seen) {
    var asked = tab.asked();
    if (!tab.running()
        && (term.screen().cols() != asked.columns() || term.screen().rows() != asked.rows())) {
      term = term.resize(asked.columns(), asked.rows());
    }
    long pushed = term.screen().scrolledOff() - tab.term().screen().scrolledOff();
    var next = tab.term(term).unseen(tab.unseen() || !seen);
    if (tab.shell() && !term.screen().title().isBlank()) {
      next = next.title(term.screen().title());
    }
    long scroll = tab.scroll() > 0 ? tab.scroll() + pushed : 0;
    return next.scrolled(Math.clamp(scroll, 0, Integer.MAX_VALUE), tab.wheel());
  }

  /**
   * The panel after tab {@code tab}'s program ended with {@code exit}: a shell ended well closes
   * its tab; any other keeps it, saying how it ended.
   */
  public static Terminals ended(Terminals s, TermTab tab, Exit exit) {
    if (tab.shell() && exit.success()) {
      return without(s, tab.id());
    }
    return s.with(tab.status(new TermStatus.Ended(exit)));
  }

  /**
   * The panel after a drag of its top edge: one to one with the pointer from the height shown,
   * never leaving less than {@link #TOP_ROOM} above it, within {@code [MIN, MAX]}.
   */
  public static Terminals dragged(Terminals s, Drag drag) {
    var room = drag.within();
    float shown = room.height() > 0 ? Math.min(s.height(), room.height()) : s.height();
    float base = s.grab().orElse(shown);
    float most =
        room.height() > 0 ? Math.max(base, room.y() + room.height() - TOP_ROOM) : Terminals.MAX;
    float to = Math.min(most, base - drag.dy());
    var grab = drag.phase() == Drag.Phase.END ? Optional.<Float>empty() : Optional.of(base);
    return s.height(to, grab);
  }

  /** {@code text} after what waits for {@code tab}; typed by the user, it goes to the bottom. */
  public static TermTab queued(TermTab tab, String text, boolean user) {
    var next = tab.outbox(tab.outbox() + text, tab.writing());
    return user ? next.scrolled(0, 0) : next;
  }

  /**
   * What a key in {@code tab} sends its program, if the terminal takes the key: not a key {@code
   * keymap} binds (or starts a sequence of) in the app, so the app's commands work from a terminal;
   * Shift+Page Up and Down scroll back and forth.
   */
  public static Optional<TerminalMessage> key(
      TermTab tab, Keystroke k, Platform platform, Keymap keymap) {
    return key(tab, k, platform, keymap, platform != Platform.MAC);
  }

  /**
   * As {@link #key(TermTab, Keystroke, Platform, Keymap)}, Option (Alt) as Meta when {@code meta}.
   */
  public static Optional<TerminalMessage> key(
      TermTab tab, Keystroke k, Platform platform, Keymap keymap, boolean meta) {
    if (!(keymap.match(platform, List.of(Keymap.Context.APP), List.of(k)) instanceof Keymap.None)) {
      return Optional.empty();
    }
    if (k.has(Modifier.SHIFT) && (k.key() == KeyCode.PAGE_UP || k.key() == KeyCode.PAGE_DOWN)) {
      int page = Math.max(1, tab.term().screen().rows() - 1);
      return Optional.of(
          new TerminalMessage.Scroll(tab.id(), k.key() == KeyCode.PAGE_UP ? page : -page));
    }
    return TermKeys.key(k, tab.term().screen().modes(), meta)
        .map(text -> new TerminalMessage.Input(tab.id(), text));
  }

  /** The name a program shows: its file's name. */
  public static String name(String program) {
    var at = Math.max(program.lastIndexOf('/'), program.lastIndexOf('\\'));
    return program.substring(at + 1);
  }

  /**
   * The lines a task's screen starts with: the folder it runs in, {@code home} as {@code ~},
   * dimmed, then the command line after a {@code $}, bold.
   */
  public static String header(Path folder, String line, String home) {
    var where = folder.toString();
    if (!home.isEmpty() && (where.equals(home) || where.startsWith(home + File.separator))) {
      where = "~" + where.substring(home.length());
    }
    return "\u001b[2m" + where + "\u001b[0m\r\n\u001b[1m$ " + line + "\u001b[0m\r\n";
  }

  /** The line a task's screen ends with: how it ended, dimmed, after a blank line. */
  public static String footer(Exit exit) {
    var said =
        exit instanceof Exit.Exited(var code)
            ? "Process finished with exit code " + code
            : ended(exit);
    return "\r\n\u001b[2m" + said + "\u001b[0m\r\n";
  }

  /** How a program ended, for the tab's bar. */
  public static String ended(Exit exit) {
    return switch (exit) {
      case Exit.Exited(var code) -> code == 0 ? "Done" : "Exited with code " + code;
      case Exit.Killed(var signal) -> "Stopped (signal " + signal + ")";
      case Exit.NotStarted(var reason) -> "Could not start: " + reason;
    };
  }
}
