package lotus.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lotus.api.Inlay;
import lotus.api.Rope;

/**
 * The display map (task 1.7), a value: which part of the text each row on screen shows, for soft
 * wrap and folds. It is a pure function of the line index, the folds and the wrap width; with
 * neither, a row is a line and every question is answered from the line index alone, so an editor
 * that wraps nothing and folds nothing pays nothing for it.
 *
 * <p>A folded line stays as its fold's header row; the lines after it, to the fold's last, have no
 * rows. A wrapped line is cut into rows of at most {@code wrap} display columns (tabs counted as
 * {@link Lines} counts them), after the last space that fits, or where the row is full when no
 * space does (the spaces that indent a line are no place to cut it); a character is never split,
 * nor a row left empty. A caret at the place a line is cut is on the row that begins there. A
 * wrapped line's later rows hang under its first: each is indented by the line's own indentation
 * ({@link #hang}, at most half the wrap), which counts against its width, so a wrapped statement
 * stays inside its block.
 *
 * <p>Rows that are not text ({@link Space}: an {@link lotus.api.InlineBlock}'s) can stand above a
 * line. They are counted apart: {@link #rows()} and everything about a row are the text's rows
 * alone, which the caret moves over, and {@link #top} says where a text row stands on screen once
 * the spaces above it are counted. A space above a hidden line is not shown.
 *
 * <p>Text drawn inside a line that is not the text ({@link lotus.api.Inlay}) is held here too, so a
 * row and a caret's place know it: a wrapped line counts an inlay's columns with the character it
 * stands before, which it goes to the next row with. An inlay past the text is dropped.
 *
 * <p>A character is one column wide, as in a monospaced font, unless the map is given {@link
 * Widths}: then a proportional font's characters count as wide as they are drawn, so its rows fill
 * the width they are wrapped at.
 *
 * <p>Laws ({@code DisplayMapLawsTest}): with no folds and no wrap, row {@code r} is line {@code r};
 * the rows of a shown line, put together, are the line, and no row shows a hidden line; no row is
 * wider than {@code wrap}, its {@link #indent} counted, unless it holds one character; a line's
 * first row has no indent and its later rows the line's {@link #hang}; {@code rowOf} of a row's
 * start is that row, and rows go down as offsets go up; {@code offset(rowOf(o), column(o))} is
 * {@code o}. With spaces ({@code SpacesLawsTest}): the text rows are the same as without; each
 * stands on its own screen row, in order; a screen row is a text row's or a space's, never both;
 * the screen rows are the text rows and the shown spaces' rows; with no spaces a row's top is the
 * row.
 */
public final class DisplayMap {

  /**
   * One row on screen.
   *
   * @param line the text line it shows part of
   * @param start where its part begins, an offset in the text
   * @param end where it ends: the next row's start on the same line, else the line's end
   */
  public record Row(int line, int start, int end) {
    /** Whether it is its line's first row, the one that shows the line number. */
    public boolean first(Lines lines) {
      return start == lines.start(line);
    }
  }

  /**
   * A folded range of lines: {@code header} stays, the lines after it to {@code last} are hidden.
   *
   * @param header the line that stays, with the fold's marker
   * @param last the last hidden line
   */
  public record Fold(int header, int last) {
    public Fold {
      if (header < 0 || last <= header) {
        throw new IllegalArgumentException("bad fold " + header + ".." + last);
      }
    }
  }

  /**
   * Rows that are not text above line {@code line} (the line count: after the last line).
   *
   * @param line the line they stand above
   * @param rows how many
   */
  public record Space(int line, int rows) {
    public Space {
      if (line < 0 || rows < 0) {
        throw new IllegalArgumentException("bad space " + rows + " above " + line);
      }
    }
  }

  /**
   * A space as shown.
   *
   * @param index which of the spaces asked for, in the order given
   * @param top its first screen row
   * @param rows how many screen rows it takes
   */
  public record Placed(int index, int top, int rows) {}

  /**
   * How many columns a character takes when lines wrap: a fraction of one for a narrow letter of a
   * proportional font. Tabs still go to the next stop.
   */
  @FunctionalInterface
  public interface Widths {
    /**
     * The columns that {@code s}'s character from {@code start} to {@code end} (one grapheme)
     * takes.
     */
    float of(String s, int start, int end);
  }

  /** Every character one column, as in a monospaced font. */
  public static final Widths CELLS = (s, start, end) -> 1;

  private final Lines lines;
  private final List<Fold> folds;
  private final int wrap;
  private final Widths widths;
  private final List<Space> spaces;
  private final List<Inlay> inlays;

  /**
   * Each text row's screen row, and the screen row count last, when spaces are shown; null when
   * none are.
   */
  private int[] tops;

  private List<Placed> placed = List.of();

  /** Each row's line and start, when the map is not the identity; null when it is. */
  private final int[] rowLine;

  private final int[] rowStart;

  /** Each line's first row (a hidden line: its header's), when not the identity. */
  private final int[] lineRow;

  /**
   * What a map of an earlier version of the text gives a map of this one: lines before {@code
   * first} have the same rows, lines after {@code last} have the rows of the old line {@code
   * lineShift} before them, moved by {@code charShift}.
   */
  private record Reuse(DisplayMap old, int first, int last, int lineShift, int charShift) {}

  private DisplayMap(
      Lines lines,
      List<Fold> folds,
      int wrap,
      List<Space> spaces,
      List<Inlay> inlays,
      Widths widths) {
    this(lines, folds, wrap, spaces, inlays, widths, null);
  }

  private DisplayMap(
      Lines lines,
      List<Fold> folds,
      int wrap,
      List<Space> spaces,
      List<Inlay> inlays,
      Widths widths,
      Reuse reuse) {
    this.lines = lines;
    this.folds = folds;
    this.wrap = wrap;
    this.widths = widths;
    this.spaces = spaces;
    this.inlays = inlays;
    if (folds.isEmpty() && wrap <= 0) {
      rowLine = null;
      rowStart = null;
      lineRow = null;
      place();
      return;
    }
    if (reuse != null && folds.isEmpty()) {
      var edited = edited(reuse);
      rowLine = edited[0];
      rowStart = edited[1];
      lineRow = edited[2];
      place();
      return;
    }
    boolean[] hidden = new boolean[lines.count()];
    for (var f : folds) {
      for (int l = f.header() + 1; l <= Math.min(f.last(), lines.count() - 1); l++) {
        hidden[l] = true;
      }
    }
    var rl = new IntList(lines.count());
    var rs = new IntList(lines.count());
    lineRow = new int[lines.count()];
    for (int l = 0; l < lines.count(); l++) {
      if (hidden[l]) {
        lineRow[l] = rl.size() - 1;
        continue;
      }
      lineRow[l] = rl.size();
      if (reuse != null && (l < reuse.first || l > reuse.last)) {
        boolean before = l < reuse.first;
        var old = reuse.old;
        int was = before ? l : l - reuse.lineShift;
        int shift = before ? 0 : reuse.charShift;
        for (int r = old.lineRow[was]; r < old.rowLine.length && old.rowLine[r] == was; r++) {
          rl.add(l);
          rs.add(old.rowStart[r] + shift);
        }
        continue;
      }
      int start = lines.start(l);
      if (wrap <= 0) {
        rl.add(l);
        rs.add(start);
        continue;
      }
      for (int cut : cuts(lines.line(l), wrap, inlayColumns(l), widths)) {
        rl.add(l);
        rs.add(start + cut);
      }
    }
    rowLine = rl.toArray();
    rowStart = rs.toArray();
    place();
  }

  /**
   * The rows, row lines and line rows of a map with no folds made from {@code reuse}: the rows of
   * the lines before the edit copied whole, the edited lines cut anew, the rows after it copied and
   * moved by the lines and characters the edit added.
   */
  private int[][] edited(Reuse reuse) {
    var old = reuse.old;
    int count = lines.count();
    int head = old.lineRow[reuse.first];
    int lastWas = reuse.last - reuse.lineShift;
    int tail = lastWas + 1 < old.lineRow.length ? old.lineRow[lastWas + 1] : old.rowLine.length;
    var rl = new IntList(reuse.last - reuse.first + 1);
    var rs = new IntList(reuse.last - reuse.first + 1);
    var lineRow = new int[count];
    System.arraycopy(old.lineRow, 0, lineRow, 0, reuse.first);
    for (int l = reuse.first; l <= reuse.last; l++) {
      lineRow[l] = head + rl.size();
      int start = lines.start(l);
      if (wrap <= 0) {
        rl.add(l);
        rs.add(start);
        continue;
      }
      for (int cut : cuts(lines.line(l), wrap, inlayColumns(l), widths)) {
        rl.add(l);
        rs.add(start + cut);
      }
    }
    int middle = rl.size();
    int after = old.rowLine.length - tail;
    var rowLine = new int[head + middle + after];
    var rowStart = new int[rowLine.length];
    System.arraycopy(old.rowLine, 0, rowLine, 0, head);
    System.arraycopy(old.rowStart, 0, rowStart, 0, head);
    System.arraycopy(rl.items, 0, rowLine, head, middle);
    System.arraycopy(rs.items, 0, rowStart, head, middle);
    for (int r = 0; r < after; r++) {
      rowLine[head + middle + r] = old.rowLine[tail + r] + reuse.lineShift;
      rowStart[head + middle + r] = old.rowStart[tail + r] + reuse.charShift;
    }
    int moved = head + middle - tail;
    for (int l = reuse.last + 1; l < count; l++) {
      lineRow[l] = old.lineRow[l - reuse.lineShift] + moved;
    }
    return new int[][] {rowLine, rowStart, lineRow};
  }

  /**
   * Works out where the shown spaces stand: above their line's first row, or after the last row.
   */
  private void place() {
    if (spaces.stream().allMatch(sp -> sp.rows() == 0)) {
      return;
    }
    int n = rows();
    var at = new ArrayList<List<Integer>>(n + 1);
    for (int r = 0; r <= n; r++) {
      at.add(null);
    }
    for (int i = 0; i < spaces.size(); i++) {
      var sp = spaces.get(i);
      if (sp.rows() == 0
          || sp.line() > lines.count()
          || sp.line() < lines.count() && hidden(sp.line())) {
        continue;
      }
      int r = sp.line() == lines.count() ? n : firstRow(sp.line());
      if (at.get(r) == null) {
        at.set(r, new ArrayList<>(1));
      }
      at.get(r).add(i);
    }
    var shown = new ArrayList<Placed>();
    var t = new int[n + 1];
    int offset = 0;
    for (int r = 0; r <= n; r++) {
      if (at.get(r) != null) {
        for (int i : at.get(r)) {
          shown.add(new Placed(i, r + offset, spaces.get(i).rows()));
          offset += spaces.get(i).rows();
        }
      }
      t[r] = r + offset;
    }
    if (!shown.isEmpty()) {
      tops = t;
      placed = List.copyOf(shown);
    }
  }

  /**
   * The display map of {@code lines} with {@code folds} closed, wrapped at {@code wrap} display
   * columns (0 or less: not wrapped). Folds that reach past the last line stop there; a fold on a
   * hidden line hides nothing more than the fold around it.
   */
  public static DisplayMap of(Lines lines, List<Fold> folds, int wrap) {
    return of(lines, folds, wrap, List.of());
  }

  /** As {@link #of(Lines, List, int)}, with {@code spaces} standing above their lines. */
  public static DisplayMap of(Lines lines, List<Fold> folds, int wrap, List<Space> spaces) {
    return of(lines, folds, wrap, spaces, List.of());
  }

  /**
   * As {@link #of(Lines, List, int, List)}, with {@code inlays} (sorted by index) drawn inside the
   * lines.
   */
  public static DisplayMap of(
      Lines lines, List<Fold> folds, int wrap, List<Space> spaces, List<Inlay> inlays) {
    return of(lines, folds, wrap, spaces, inlays, CELLS);
  }

  /**
   * As {@link #of(Lines, List, int, List, List)}, its characters as wide as {@code widths} says.
   */
  public static DisplayMap of(
      Lines lines,
      List<Fold> folds,
      int wrap,
      List<Space> spaces,
      List<Inlay> inlays,
      Widths widths) {
    return of(null, lines, folds, wrap, spaces, inlays, widths);
  }

  /**
   * As {@link #of(Lines, List, int, List, List, Widths)}, made from {@code old} when it is a map of
   * an earlier version of the same rope with the same folds and wrap: the lines an edit did not
   * touch keep their rows, so a key typed in a long wrapped file wraps only its line. The result is
   * the one {@code of} makes ({@code DisplayMapLawsTest}).
   */
  static DisplayMap of(
      DisplayMap old,
      Lines lines,
      List<Fold> folds,
      int wrap,
      List<Space> spaces,
      List<Inlay> inlays,
      Widths widths) {
    Objects.requireNonNull(lines, "lines");
    Objects.requireNonNull(widths, "widths");
    var kept =
        folds.stream()
            .filter(f -> f.header() < lines.count() - 1)
            .sorted(Comparator.comparingInt(Fold::header))
            .toList();
    int length = lines.text().length();
    var shown =
        List.copyOf(
            inlays.isEmpty() || inlays.getLast().at() <= length
                ? inlays
                : inlays.stream().filter(i -> i.at() <= length).toList());
    var reuse = old == null ? null : reuse(old, lines, kept, wrap, shown, widths);
    return new DisplayMap(lines, kept, wrap, List.copyOf(spaces), shown, widths, reuse);
  }

  /**
   * What {@code old} gives a map of {@code lines} with these folds, wrap, inlays and widths: the
   * rows of the lines before and after the part where the two texts differ; null when it gives
   * nothing (not a rope, other folds or wrap, a fold whose lines moved, inlays that changed outside
   * the edited lines).
   */
  private static Reuse reuse(
      DisplayMap old, Lines lines, List<Fold> folds, int wrap, List<Inlay> inlays, Widths widths) {
    if (old.rowLine == null
        || old.wrap != wrap
        || old.widths != widths
        || !old.folds.equals(folds)
        || !(old.lines.text() instanceof Rope was)
        || !(lines.text() instanceof Rope now)) {
      return null;
    }
    var changed = Lines.changed(was, now);
    int first = changed.first();
    int last = changed.last();
    int lineShift = changed.shift();
    int charShift = now.length() - was.length();
    if (lineShift != 0 && !folds.isEmpty()) {
      return null;
    }
    int before = now.lineStart(first);
    int after = last + 1 < now.lineCount() ? now.lineStart(last + 1) : now.length() + 1;
    if (!sameInlays(old.inlays, inlays, before, after - charShift, charShift)) {
      return null;
    }
    return new Reuse(old, first, last, lineShift, charShift);
  }

  /**
   * Whether {@code was} and {@code now} have the same inlays before {@code before}, and from {@code
   * after} in {@code was} on the same ones {@code shift} later in {@code now}, by index and
   * columns.
   */
  private static boolean sameInlays(
      List<Inlay> was, List<Inlay> now, int before, int after, int shift) {
    if (was.isEmpty() && now.isEmpty()) {
      return true;
    }
    int i = 0;
    int j = 0;
    while (i < was.size() && was.get(i).at() < before) {
      if (j >= now.size() || !same(was.get(i), now.get(j), 0)) {
        return false;
      }
      i++;
      j++;
    }
    if (j < now.size() && now.get(j).at() < before) {
      return false;
    }
    while (i < was.size() && was.get(i).at() < after) {
      i++;
    }
    while (j < now.size() && now.get(j).at() < after + shift) {
      j++;
    }
    if (was.size() - i != now.size() - j) {
      return false;
    }
    for (; i < was.size(); i++, j++) {
      if (!same(was.get(i), now.get(j), shift)) {
        return false;
      }
    }
    return true;
  }

  private static boolean same(Inlay was, Inlay now, int shift) {
    return was.at() + shift == now.at() && was.columns() == now.columns();
  }

  /**
   * The maps made last, by text (the same instance), folds and wrap: making one that wraps reads
   * every line.
   */
  private static final Map<Object, DisplayMap> MADE =
      new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Object, DisplayMap> eldest) {
          return size() > 8;
        }
      };

  private record Key(
      Object text,
      List<Fold> folds,
      int wrap,
      List<Space> spaces,
      List<Inlay> inlays,
      Widths widths) {
    @Override
    public boolean equals(Object o) {
      return o instanceof Key k
          && k.text == text
          && k.folds.equals(folds)
          && k.wrap == wrap
          && k.spaces.equals(spaces)
          && (k.inlays == inlays || k.inlays.equals(inlays))
          && k.widths == widths;
    }

    @Override
    public int hashCode() {
      return System.identityHashCode(text) * 31
          + folds.hashCode() * 7
          + wrap
          + spaces.hashCode() * 13
          + inlays.size();
    }
  }

  /**
   * As {@link #of(Lines, List, int, List)}, remembering the last few made, since a frame asks for
   * one many times.
   */
  static DisplayMap cached(Lines lines, List<Fold> folds, int wrap, List<Space> spaces) {
    return cached(lines, folds, wrap, spaces, List.of());
  }

  /** As {@link #of(Lines, List, int, List, List)}, remembering the last few made. */
  static DisplayMap cached(
      Lines lines, List<Fold> folds, int wrap, List<Space> spaces, List<Inlay> inlays) {
    return cached(lines, folds, wrap, spaces, inlays, CELLS);
  }

  /** As {@link #of(Lines, List, int, List, List, Widths)}, remembering the last few made. */
  static DisplayMap cached(
      Lines lines,
      List<Fold> folds,
      int wrap,
      List<Space> spaces,
      List<Inlay> inlays,
      Widths widths) {
    if (folds.isEmpty() && wrap <= 0 && spaces.isEmpty() && inlays.isEmpty()) {
      return of(lines);
    }
    var key = new Key(lines.text(), List.copyOf(folds), wrap, List.copyOf(spaces), inlays, widths);
    synchronized (MADE) {
      var map = MADE.get(key);
      if (map == null) {
        map = of(earlier(key), lines, folds, wrap, spaces, inlays, widths);
        MADE.put(key, map);
      }
      return map;
    }
  }

  /**
   * The map made last of another version of a rope with {@code key}'s folds, wrap and widths, for
   * {@link #of(DisplayMap, Lines, List, int, List, List, Widths)} to start from; null when none
   * was.
   */
  private static DisplayMap earlier(Key key) {
    if (!(key.text instanceof Rope)) {
      return null;
    }
    DisplayMap found = null;
    for (var e : MADE.entrySet()) {
      var k = e.getKey() instanceof Key made ? made : null;
      if (k != null
          && k.text instanceof Rope
          && k.wrap == key.wrap
          && k.widths == key.widths
          && k.folds.equals(key.folds)) {
        found = e.getValue();
      }
    }
    return found;
  }

  /** One row per line. */
  public static DisplayMap of(Lines lines) {
    return new DisplayMap(lines, List.of(), 0, List.of(), List.of(), CELLS);
  }

  /** No inlay in a line: no index, no columns. */
  private static final int[][] NO_INLAYS = {new int[0], new int[0]};

  /**
   * The inlays of line {@code l}: their indices in the line and their columns, an inlay per index
   * summed.
   */
  private int[][] inlayColumns(int l) {
    if (inlays.isEmpty()) {
      return NO_INLAYS;
    }
    int start = lines.start(l);
    int end = lines.end(l);
    int i = firstInlay(start);
    var at = new IntList(2);
    var cols = new IntList(2);
    for (; i < inlays.size() && inlays.get(i).at() <= end; i++) {
      int k = inlays.get(i).at() - start;
      if (at.size() > 0 && at.items[at.size() - 1] == k) {
        cols.items[cols.size() - 1] += inlays.get(i).columns();
      } else {
        at.add(k);
        cols.add(inlays.get(i).columns());
      }
    }
    return new int[][] {at.toArray(), cols.toArray()};
  }

  /** The first inlay at or after index {@code offset}. */
  private int firstInlay(int offset) {
    int lo = 0;
    int hi = inlays.size();
    while (lo < hi) {
      int mid = (lo + hi) >>> 1;
      if (inlays.get(mid).at() < offset) {
        lo = mid + 1;
      } else {
        hi = mid;
      }
    }
    return lo;
  }

  /**
   * Where a line of text {@code s} is cut into rows of at most {@code wrap} columns: the rows'
   * starts, 0 first.
   */
  static int[] cuts(String s, int wrap) {
    return cuts(s, wrap, NO_INLAYS);
  }

  /**
   * As {@link #cuts(String, int)}, with inlays in the line: {@code inlays[0]} their indices,
   * sorted, and {@code inlays[1]} their columns. An inlay's columns count with the character after
   * it; tab stops do not move.
   */
  static int[] cuts(String s, int wrap, int[][] inlays) {
    return cuts(s, wrap, inlays, CELLS);
  }

  /** As {@link #cuts(String, int)}, its characters as wide as {@code widths} says. */
  static int[] cuts(String s, int wrap, Widths widths) {
    return cuts(s, wrap, NO_INLAYS, widths);
  }

  /**
   * How many columns the later rows of a line wrapped at {@code wrap} are indented by: the line's
   * indentation ({@code text} from {@code from} to {@code to}, tabs to their stops), at most half
   * the wrap; none for a blank line or when nothing wraps.
   */
  public static int hang(CharSequence text, int from, int to, int wrap) {
    if (wrap <= 0) {
      return 0;
    }
    int col = 0;
    for (int i = from; i < to; i++) {
      char c = text.charAt(i);
      if (c == ' ') {
        col++;
      } else if (c == '\t') {
        col += Lines.TAB - col % Lines.TAB;
      } else {
        return Math.min(col, wrap / 2);
      }
    }
    return 0;
  }

  /** As {@link #cuts(String, int, int[][])}, its characters as wide as {@code widths} says. */
  static int[] cuts(String s, int wrap, int[][] inlays, Widths widths) {
    int hang = hang(s, 0, s.length(), wrap);
    int indented = 0; // where the line's indentation ends, when it has text after it
    while (indented < s.length() && (s.charAt(indented) == ' ' || s.charAt(indented) == '\t')) {
      indented++;
    }
    if (indented == s.length()) {
      indented = 0;
    }
    float later = wrap - (hang == 0 ? 0 : widths == CELLS ? hang : hang * widths.of(" ", 0, 1));
    var out = new IntList(1);
    out.add(0);
    int rowStart = 0;
    float col = 0; // columns since the line's start, as Lines counts them (tabs to the next stop)
    float rowCol = 0; // the column the row began at
    int extra = 0; // the inlays' columns before the character at prev
    int rowExtra = 0; // those before the row's start
    int space = -1; // the index after the last space in this row
    float spaceCol = 0; // the column at it
    int spaceExtra = 0; // the inlays' columns before it
    int next = 0; // the next inlay
    int prev = 0;
    for (int b : Graphemes.boundaries(s)) {
      if (b == 0) {
        continue;
      }
      float width =
          b - prev == 1 && s.charAt(prev) == '\t'
              ? Lines.TAB - col % Lines.TAB
              : widths == CELLS ? 1 : widths.of(s, prev, b);
      int before = 0;
      while (next < inlays[0].length && inlays[0][next] <= prev) {
        if (inlays[0][next] == prev) {
          before += inlays[1][next];
        }
        next++;
      }
      while (col + width + extra + before - rowCol - rowExtra > (rowStart == 0 ? wrap : later)
          && prev > rowStart) {
        boolean atSpace = space > rowStart && space <= prev; // after a space, else where full
        int cut = atSpace ? space : prev;
        out.add(cut);
        rowStart = cut;
        rowCol = atSpace ? spaceCol : col;
        rowExtra = atSpace ? spaceExtra : extra;
        space = -1;
      }
      col += width;
      extra += before;
      if (Character.isWhitespace(s.charAt(prev)) && b > indented) {
        space = b;
        spaceCol = col;
        spaceExtra = extra;
      }
      prev = b;
    }
    return out.toArray();
  }

  /** The inlays, sorted by index, none past the text. */
  public List<Inlay> inlays() {
    return inlays;
  }

  /**
   * The inlays drawn on row {@code row}: those before its characters, and at its end when it is its
   * line's last row (an inlay at a cut stands before the next row's first character).
   */
  public List<Inlay> inlays(Row row) {
    if (inlays.isEmpty()) {
      return List.of();
    }
    boolean last = row.end() == lines.end(row.line());
    int i = firstInlay(row.start());
    int j = i;
    while (j < inlays.size()
        && (inlays.get(j).at() < row.end() || last && inlays.get(j).at() == row.end())) {
      j++;
    }
    return i == j ? List.of() : inlays.subList(i, j);
  }

  /** The line index it maps. */
  public Lines lines() {
    return lines;
  }

  /** The folds it hides, sorted by header. */
  public List<Fold> folds() {
    return folds;
  }

  /** How wide its characters are when lines wrap. */
  public Widths widths() {
    return widths;
  }

  /** The wrap width in display columns; 0 when it does not wrap. */
  public int wrap() {
    return Math.max(0, wrap);
  }

  /** The spaces asked for, in the order given. */
  public List<Space> spaces() {
    return spaces;
  }

  /** The spaces shown, top to bottom, with where each stands. */
  public List<Placed> placed() {
    return placed;
  }

  /** The screen row text row {@code r} stands on; {@code rows()} gives the screen row count. */
  public int top(int r) {
    return tops == null ? r : tops[r];
  }

  /** How many rows the screen holds: the text's and the shown spaces'. */
  public int screenRows() {
    return top(rows());
  }

  /** The text row on screen row {@code s}, or -1 when a space or nothing stands there. */
  public int rowOnScreen(int s) {
    if (s < 0 || s >= screenRows()) {
      return -1;
    }
    int r = atOrAbove(s);
    return top(r) == s ? r : -1;
  }

  /** The last text row standing on or above screen row {@code s}; the first row when none does. */
  public int atOrAbove(int s) {
    if (tops == null) {
      return Math.clamp(s, 0, rows() - 1);
    }
    int lo = 0;
    int hi = rows() - 1;
    while (lo < hi) {
      int mid = (lo + hi + 1) >>> 1;
      if (tops[mid] <= s) {
        lo = mid;
      } else {
        hi = mid - 1;
      }
    }
    return lo;
  }

  /** The first text row standing on or below screen row {@code s}; the last row when none does. */
  public int atOrBelow(int s) {
    int r = atOrAbove(s);
    return top(r) >= s || r == rows() - 1 ? r : r + 1;
  }

  /** Whether a row is a line. */
  public boolean identity() {
    return rowLine == null;
  }

  /** How many rows. */
  public int rows() {
    return rowLine == null ? lines.count() : rowLine.length;
  }

  /** Row {@code r}. */
  public Row row(int r) {
    if (rowLine == null) {
      return new Row(r, lines.start(r), lines.end(r));
    }
    int line = rowLine[r];
    int end = r + 1 < rowLine.length && rowLine[r + 1] == line ? rowStart[r + 1] : lines.end(line);
    return new Row(line, rowStart[r], end);
  }

  /** Whether line {@code line} is hidden in a fold. */
  public boolean hidden(int line) {
    if (rowLine == null) {
      return false;
    }
    int r = lineRow[line];
    return rowLine[r] != line;
  }

  /** The first row of line {@code line}; for a hidden line, its fold header's row. */
  public int firstRow(int line) {
    return lineRow == null ? line : lineRow[line];
  }

  /**
   * The row a caret at {@code offset} is drawn on; in a hidden line, its fold header's last row.
   */
  public int rowOf(int offset) {
    int line = lines.lineOf(offset);
    if (rowLine == null) {
      return line;
    }
    int r = lineRow[line];
    if (rowLine[r] != line) {
      return r;
    }
    while (r + 1 < rowLine.length && rowLine[r + 1] == line && rowStart[r + 1] <= offset) {
      r++;
    }
    return r;
  }

  /**
   * How many columns row {@code r} is indented by before its text: none for a line's first row, the
   * line's {@link #hang} for the rows it wraps onto.
   */
  public int indent(int r) {
    return rowLine == null || wrap <= 0 ? 0 : indent(row(r));
  }

  /** As {@link #indent(int)}, for a row of this map. */
  public int indent(Row row) {
    int start = lines.start(row.line());
    return wrap <= 0 || row.start() == start
        ? 0
        : hang(lines.text(), start, lines.end(row.line()), wrap);
  }

  /** The display column of {@code offset} on its row: its {@link #indent} at the row's start. */
  public int column(int offset) {
    var row = row(rowOf(offset));
    int line = row.line();
    var s = lines.line(line);
    int at = Math.clamp(offset - lines.start(line), 0, s.length());
    return indent(row) + Lines.column(s, at) - Lines.column(s, row.start() - lines.start(line));
  }

  /**
   * The offset on row {@code r} nearest to display column {@code column} of it, on a character
   * boundary. On a row that is not its line's last it stays before the row's end, which belongs to
   * the next row.
   */
  public int offset(int r, int column) {
    var row = row(r);
    column -= indent(row);
    var s = lines.line(row.line());
    int base = lines.start(row.line());
    int from = row.start() - base;
    int to = row.end() - base;
    boolean last = row.end() == lines.end(row.line());
    int origin = Lines.column(s, from);
    int best = from;
    int distance = Math.abs(column);
    int col = origin;
    int prev = from;
    for (int b : Graphemes.boundaries(s)) {
      if (b <= from) {
        continue;
      }
      if (b > to || (b == to && !last)) {
        break;
      }
      col += b - prev == 1 && s.charAt(prev) == '\t' ? Lines.TAB - col % Lines.TAB : 1;
      prev = b;
      int d = Math.abs(col - origin - column);
      if (d < distance) { // a tie keeps the earlier place
        best = b;
        distance = d;
      } else if (col - origin > column) {
        break;
      }
    }
    return base + best;
  }

  /** The row {@code n} rows below row {@code r} (above when negative), kept on the map. */
  public int move(int r, int n) {
    return Math.clamp((long) r + n, 0, rows() - 1);
  }

  @Override
  public boolean equals(Object o) {
    return o instanceof DisplayMap d
        && d.lines.text().equals(lines.text())
        && d.folds.equals(folds)
        && d.wrap() == wrap()
        && d.spaces.equals(spaces)
        && d.inlays.equals(inlays);
  }

  @Override
  public int hashCode() {
    return Objects.hash(folds, wrap(), spaces, inlays.size());
  }

  @Override
  public String toString() {
    return "DisplayMap[rows="
        + rows()
        + ", folds="
        + folds
        + ", wrap="
        + wrap()
        + ", spaces="
        + spaces
        + "]";
  }

  /** A growing list of ints. */
  private static final class IntList {
    int[] items;
    private int size;

    IntList(int capacity) {
      items = new int[Math.max(4, capacity)];
    }

    void add(int v) {
      if (size == items.length) {
        items = Arrays.copyOf(items, items.length * 2);
      }
      items[size++] = v;
    }

    int size() {
      return size;
    }

    int[] toArray() {
      return Arrays.copyOf(items, size);
    }
  }

  /** For the laws: every row, in order. */
  List<Row> all() {
    var out = new ArrayList<Row>(rows());
    for (int r = 0; r < rows(); r++) {
      out.add(row(r));
    }
    return out;
  }
}
