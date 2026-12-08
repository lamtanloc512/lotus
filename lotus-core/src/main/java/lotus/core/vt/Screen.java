package lotus.core.vt;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * What a terminal shows: a grid of {@link Cell}s, a cursor, a title, the scrollback and the modes a
 * program has set. A value: {@link #apply} and {@link #resize} return a new screen and leave this
 * one alone. Rows are shared between a screen and the next, so the cost of an update is the rows it
 * touches.
 *
 * <p>{@code apply} copies the screen into a private working copy, runs the actions on it with plain
 * mutation, and returns it; no reference to the copy outlives the call (the local mutation of the
 * Red Book's chapter 14).
 *
 * <p>Laws:
 *
 * <ul>
 *   <li>Chunking: for any split of a byte stream, parsing and applying the chunks in order gives
 *       the screen that parsing and applying the whole stream gives.
 *   <li>Totality: any action list applies, with no exception, and the cursor stays inside the grid.
 *   <li>Text: printing plain text into a screen wide enough reads back as that text, and wrapped
 *       text reads back as one line.
 *   <li>Resize: after any resize the grid has the new size and the cursor is inside it.
 *   <li>Alternate screen: leaving the alternate screen restores the rows, scrollback and cursor
 *       position of the primary screen as they were when it was entered (with mode 1049). Modes,
 *       such as the cursor's visibility, and the title belong to the terminal, not to a screen, and
 *       stay as the program left them.
 *   <li>Reset: {@code ESC c} gives {@link #blank} of the same size and scrollback limit.
 * </ul>
 */
public final class Screen {

  /** The scrollback a screen keeps unless told otherwise, in rows. */
  public static final int DEFAULT_SCROLLBACK = 10_000;

  /** DECSC state. */
  record Saved(int row, int col, boolean wrapPending, long pen, int charsets, boolean origin) {}

  int cols;
  int rows;
  Line[] lines;
  int row;
  int col;
  boolean wrapPending;
  long pen;
  Saved saved;
  int top;
  int bottom;
  boolean[] tabs;
  int modes;
  String title;
  int cursorStyle;
  int charsets;
  int lastChar;
  Line[] ring;
  int ringHead;
  int ringSize;
  int limit;
  long scrolledOff;
  Object ringOwner;
  Screen primary;
  boolean restoreCursor;
  String cwd = "";
  long bells;
  long clipboards;
  String clipboard = "";
  String link;

  /**
   * The row the shell's prompt begins on, counted from the first row the screen ever had ({@code
   * scrolledOff + row} when the mark came), or -1 when the cursor is not at a prompt the shell
   * redraws: no OSC 133 A yet, a command's output after OSC 133 C, or a mark with {@code redraw=0}.
   * Erasing the whole screen at a prompt (Ctrl-L) moves it to the cursor's row, where the shell
   * draws it again.
   */
  long prompt = -1;

  /**
   * The shell redraws only the prompt's last row on a resize (OSC 133 A with {@code redraw=last}).
   */
  boolean promptLast;

  /**
   * What the next character joins: 0 nothing, 1 the cell before (a ZWJ came), 2 a flag's first
   * half.
   */
  int join;

  private Screen() {}

  Screen(Screen o) {
    cols = o.cols;
    rows = o.rows;
    lines = o.lines.clone();
    row = o.row;
    col = o.col;
    wrapPending = o.wrapPending;
    pen = o.pen;
    saved = o.saved;
    top = o.top;
    bottom = o.bottom;
    tabs = o.tabs.clone();
    modes = o.modes;
    title = o.title;
    cursorStyle = o.cursorStyle;
    charsets = o.charsets;
    lastChar = o.lastChar;
    ring = o.ring;
    ringHead = o.ringHead;
    ringSize = o.ringSize;
    limit = o.limit;
    scrolledOff = o.scrolledOff;
    ringOwner = o.ringOwner;
    primary = o.primary;
    restoreCursor = o.restoreCursor;
    cwd = o.cwd;
    bells = o.bells;
    clipboards = o.clipboards;
    clipboard = o.clipboard;
    link = o.link;
    prompt = o.prompt;
    promptLast = o.promptLast;
    join = o.join;
  }

  /** An empty screen with the default scrollback. */
  public static Screen blank(int cols, int rows) {
    return blank(cols, rows, DEFAULT_SCROLLBACK);
  }

  /**
   * An empty screen.
   *
   * @param scrollbackLimit how many rows that scroll off the top are kept (0 for none)
   * @throws IllegalArgumentException if {@code cols} or {@code rows} is below 1, or the limit is
   *     negative
   */
  public static Screen blank(int cols, int rows, int scrollbackLimit) {
    if (cols < 1 || rows < 1 || scrollbackLimit < 0) {
      throw new IllegalArgumentException(
          "screen " + cols + "x" + rows + ", scrollback " + scrollbackLimit);
    }
    var s = new Screen();
    s.cols = cols;
    s.rows = rows;
    var empty = new Line(cols, null, 0);
    s.lines = new Line[rows];
    Arrays.fill(s.lines, empty);
    s.bottom = rows - 1;
    s.tabs = defaultTabs(cols, 0, new boolean[cols]);
    s.modes = Mode.DEFAULTS;
    s.title = "";
    s.limit = scrollbackLimit;
    return s;
  }

  static boolean[] defaultTabs(int cols, int from, boolean[] tabs) {
    for (int i = Math.max(from, 1); i < cols; i++) {
      tabs[i] = i % 8 == 0;
    }
    return tabs;
  }

  public int cols() {
    return cols;
  }

  public int rows() {
    return rows;
  }

  /** Row {@code r}, 0 at the top. */
  public Line line(int r) {
    return lines[r];
  }

  /** The visible rows, top first. */
  public List<Line> lines() {
    return Collections.unmodifiableList(Arrays.asList(lines));
  }

  public Cell cell(int r, int c) {
    return lines[r].cell(c);
  }

  public Cursor cursor() {
    var shape =
        switch (cursorStyle) {
          case 3, 4 -> Cursor.Shape.UNDERLINE;
          case 5, 6 -> Cursor.Shape.BAR;
          default -> Cursor.Shape.BLOCK;
        };
    boolean blink = cursorStyle <= 1 || cursorStyle % 2 == 1;
    return new Cursor(row, col, wrapPending, mode(Mode.CURSOR_VISIBLE), shape, blink);
  }

  /**
   * The program's working directory as it last said with OSC 7 ({@code file://host/path}, as the
   * shell's integration sends it); empty if it never did.
   */
  public String cwd() {
    return cwd;
  }

  /**
   * How many times the program rang the bell (BEL); the host compares it with the count it last
   * saw.
   */
  public long bells() {
    return bells;
  }

  /**
   * How many times the program asked to write the clipboard (OSC 52); the host compares it with the
   * count it last saw and, if the user allows it, copies {@link #clipboard()}.
   */
  public long clipboardWrites() {
    return clipboards;
  }

  /** The text of the last clipboard write the program asked for (OSC 52), decoded. */
  public String clipboard() {
    return clipboard;
  }

  /** The window title set by OSC 0 or 2; empty if none. */
  public String title() {
    return title;
  }

  public boolean mode(Mode m) {
    return (modes & m.bit) != 0;
  }

  public Set<Mode> modes() {
    return Mode.of(modes);
  }

  /**
   * {@code true} while the alternate screen is shown (full-screen programs such as vim and less).
   */
  public boolean altScreen() {
    return primary != null;
  }

  /** The first and last row of the scroll region, 0-based. */
  public int scrollTop() {
    return top;
  }

  public int scrollBottom() {
    return bottom;
  }

  public int scrollbackLimit() {
    return limit;
  }

  /** How many rows have scrolled off the top. The alternate screen has none. */
  public int scrollbackSize() {
    return ringSize;
  }

  /**
   * How many rows have ever gone into the scrollback, those it has since dropped included. It only
   * grows (ED 3 keeps it; a reset, which empties the scrollback, starts it again at 0), so {@code
   * scrolledOff() - scrollbackSize() + i} names scrollback row {@code i} for as long as it is kept,
   * wherever later output pushes it: a selection or a view held by that number stays on its text.
   */
  public long scrolledOff() {
    return scrolledOff;
  }

  /** Scrollback row {@code i}, 0 the oldest. */
  public Line scrollbackLine(int i) {
    Objects.checkIndex(i, ringSize);
    return ring[(ringHead + i) % ring.length];
  }

  public List<Line> scrollback() {
    var out = new ArrayList<Line>(ringSize);
    for (int i = 0; i < ringSize; i++) {
      out.add(scrollbackLine(i));
    }
    return Collections.unmodifiableList(out);
  }

  /**
   * The visible text: rows joined by newlines, except where a row wrapped; trailing blank rows
   * dropped.
   */
  public String text() {
    return join(Arrays.asList(lines), new StringBuilder());
  }

  /** The scrollback followed by the visible text. */
  public String transcript() {
    var all = new ArrayList<Line>(scrollback());
    all.addAll(Arrays.asList(lines));
    return join(all, new StringBuilder());
  }

  private static String join(List<Line> ls, StringBuilder sb) {
    for (var l : ls) {
      sb.append(l.wrapped ? l.fullText() : l.text());
      if (!l.wrapped) {
        sb.append('\n');
      }
    }
    int end = sb.length();
    while (end > 0 && sb.charAt(end - 1) == '\n') {
      end--;
    }
    return sb.substring(0, end);
  }

  /** The screen after these actions, and what the terminal owes the program in answer. */
  public Applied apply(List<? extends VtAction> actions) {
    return Interpreter.run(this, actions);
  }

  /**
   * The screen at a new size. The primary screen and its scrollback are wrapped again at the new
   * width (see the package doc); when the cursor is at a shell's prompt (OSC 133 A), the prompt's
   * rows are blanked and keep their count, since the shell redraws them from where it left them.
   * The alternate screen keeps its rows, cut or padded. The scroll region is reset.
   *
   * @throws IllegalArgumentException if {@code cols} or {@code rows} is below 1
   */
  public Screen resize(int cols, int rows) {
    if (cols < 1 || rows < 1) {
      throw new IllegalArgumentException("screen " + cols + "x" + rows);
    }
    return Interpreter.resize(this, cols, rows);
  }

  /**
   * The screen cleared as ⌘K clears a terminal: the scrollback and the rows above the cursor's are
   * gone, and the cursor's row (the prompt) and those below it move to the top. The program is not
   * told; the rest stays.
   */
  public Screen cleared() {
    var out = new Screen(this);
    int from = primary == null ? row : 0;
    var lines = new Line[rows];
    var empty = new Line(cols, null, 0);
    for (int r = 0; r < rows; r++) {
      lines[r] = from + r < rows ? this.lines[from + r] : empty;
    }
    out.lines = lines;
    out.row = row - from;
    out.ring = null;
    out.ringHead = 0;
    out.ringSize = 0;
    out.ringOwner = null;
    if (prompt >= 0) {
      out.prompt = scrolledOff + Math.max(0, prompt - scrolledOff - from);
    }
    if (out.saved != null) {
      out.saved =
          new Saved(
              Math.max(0, out.saved.row() - from),
              out.saved.col(),
              out.saved.wrapPending(),
              out.saved.pen(),
              out.saved.charsets(),
              out.saved.origin());
    }
    return out;
  }

  /**
   * A screen and the bytes (as a string of ASCII) a program is waiting for, such as a cursor
   * position report.
   */
  public record Applied(Screen screen, String reply) {}

  @Override
  public boolean equals(Object o) {
    return o instanceof Screen s
        && cols == s.cols
        && rows == s.rows
        && row == s.row
        && col == s.col
        && wrapPending == s.wrapPending
        && pen == s.pen
        && Objects.equals(saved, s.saved)
        && top == s.top
        && bottom == s.bottom
        && modes == s.modes
        && cursorStyle == s.cursorStyle
        && charsets == s.charsets
        && lastChar == s.lastChar
        && limit == s.limit
        && scrolledOff == s.scrolledOff
        && restoreCursor == s.restoreCursor
        && title.equals(s.title)
        && cwd.equals(s.cwd)
        && bells == s.bells
        && clipboards == s.clipboards
        && clipboard.equals(s.clipboard)
        && Objects.equals(link, s.link)
        && prompt == s.prompt
        && promptLast == s.promptLast
        && join == s.join
        && Arrays.equals(tabs, s.tabs)
        && Arrays.equals(lines, s.lines)
        && ringSize == s.ringSize
        && sameScrollback(s)
        && Objects.equals(primary, s.primary);
  }

  private boolean sameScrollback(Screen s) {
    for (int i = 0; i < ringSize; i++) {
      if (!scrollbackLine(i).equals(s.scrollbackLine(i))) {
        return false;
      }
    }
    return true;
  }

  @Override
  public int hashCode() {
    return Objects.hash(cols, rows, row, col, title, ringSize, Arrays.hashCode(lines));
  }

  @Override
  public String toString() {
    return "Screen["
        + cols
        + "x"
        + rows
        + " cursor "
        + row
        + ","
        + col
        + (altScreen() ? " alt" : "")
        + "]";
  }
}
