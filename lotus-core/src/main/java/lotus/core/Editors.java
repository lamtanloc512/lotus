package lotus.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.ConcurrentHashMap;
import lotus.api.Color;
import lotus.api.EditorOptions;
import lotus.api.Ghost;
import lotus.api.GutterButton;
import lotus.api.GutterMark;
import lotus.api.Highlighter;
import lotus.api.Inlay;
import lotus.api.InlineBlock;
import lotus.api.Node;
import lotus.api.Paints;
import lotus.api.Position;
import lotus.api.Rope;
import lotus.api.TextRange;
import lotus.api.Tint;

/**
 * An editor's geometry, pure: rows, gutter, where the caret and selection are drawn, which index a
 * point falls on, and how far to scroll to show the caret. What each row on screen shows is the
 * {@link DisplayMap}'s to say (task 1.7): a line, or part of one when lines wrap (1.8), with the
 * lines a fold hides left out (1.9). Tabs stop every {@link Lines#TAB} columns; columns are
 * measured on the line with tabs expanded.
 */
final class Editors {

  private Editors() {}

  /**
   * Sizes that follow from the editor's font, and how it lays out its rows.
   *
   * @param spec the text's font, one line
   * @param lineHeight one row's height
   * @param advance the width of one character of a monospaced font (used for the gutter and
   *     scrolling)
   * @param textLeft where text starts, from the editor's left edge: after the gutter and a margin
   * @param gutter the gutter's width (0 without line numbers)
   * @param wrap whether long lines wrap
   * @param folding whether lines fold, and the gutter has room for the fold markers
   * @param minimap whether the editor asks for a minimap
   * @param blocks its {@link lotus.api.InlineBlock}s
   * @param options its {@link lotus.api.EditorOptions}
   * @param inlays its {@link lotus.api.Inlay}s, sorted by index
   * @param widths how many columns of {@code advance} each character takes when lines wrap
   */
  record Metrics(
      TextSpec spec,
      float lineHeight,
      float advance,
      float textLeft,
      float gutter,
      boolean wrap,
      boolean folding,
      boolean minimap,
      List<? extends InlineBlock<?>> blocks,
      EditorOptions options,
      List<Inlay> inlays,
      DisplayMap.Widths widths) {
    /**
     * The rows the blocks take above their lines, in the order given, their lines wrapped at {@code
     * wrap}.
     */
    List<DisplayMap.Space> spaces(int wrap) {
      if (blocks.isEmpty()) {
        return List.of();
      }
      var out = new ArrayList<DisplayMap.Space>(blocks.size());
      for (var block : blocks) {
        int rows = 0;
        for (var line : block.lines()) {
          rows += wrap > 0 ? DisplayMap.cuts(line, wrap, widths).length : 1;
        }
        out.add(
            new DisplayMap.Space(block.line(), Math.max(rows, block.actions().isEmpty() ? 0 : 1)));
      }
      return out;
    }

    /** The width of the fold column, between the numbers and the text; 0 when lines do not fold. */
    float foldColumn() {
      return folding && options.foldMarkers() && gutter > 0 ? FOLD_COLUMN * advance : 0;
    }

    /**
     * Where the line numbers end, from the editor's left edge: right-aligned, the fold column after
     * them.
     */
    float numbersRight() {
      return gutter - foldColumn() - NUMBERS_AFTER * advance;
    }
  }

  /**
   * The gutter, left to right, in characters: {@link #NUMBERS_BEFORE} (where the diff bar sits),
   * the numbers, {@link #NUMBERS_AFTER}, then, when lines fold, the fold column of {@link
   * #FOLD_COLUMN}.
   */
  static final float NUMBERS_BEFORE = 1, NUMBERS_AFTER = 1, FOLD_COLUMN = 1;

  static Metrics metrics(Node.Editor<?> ed, int lineCount, TextMeasurer text) {
    var spec = TextSpec.of(ed.style()).singleLine();
    float lineHeight = Math.max(1, text.measure("X", spec, Float.POSITIVE_INFINITY).height());
    float advance =
        Math.max(1, text.measure("0000000000", spec, Float.POSITIVE_INFINITY).width() / 10);
    boolean folding = ed.assist().folding() && ed.lineNumbers();
    var options = ed.assist().options();
    float gutter = 0;
    if (ed.lineNumbers()) {
      int digits = Math.max(options.minDigits(), String.valueOf(lineCount).length());
      gutter =
          (digits
                  + NUMBERS_BEFORE
                  + NUMBERS_AFTER
                  + (folding && options.foldMarkers() ? FOLD_COLUMN : 0))
              * advance;
    }
    return new Metrics(
        spec,
        lineHeight,
        advance,
        gutter + advance,
        gutter,
        ed.assist().wrap(),
        folding,
        ed.assist().minimap(),
        ed.assist().inline().blocks(),
        options,
        ed.assist().inline().inlays(),
        ed.assist().wrap() ? widths(text, spec, advance) : DisplayMap.CELLS);
  }

  /**
   * The widths kept by measurer and font: the same instance each frame, so the wrapped map stays
   * cached.
   */
  private static final Map<List<Object>, DisplayMap.Widths> WIDTHS =
      new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<List<Object>, DisplayMap.Widths> eldest) {
          return size() > 16;
        }
      };

  /**
   * How wide {@code spec}'s characters are in columns of {@code advance}: each one column for a
   * monospaced font, else as wide as each is drawn, so a proportional font's narrow letters fill a
   * wrapped row (the composer's).
   */
  static DisplayMap.Widths widths(TextMeasurer text, TextSpec spec, float advance) {
    float narrow = text.measure("iiiiiiiiii", spec, Float.POSITIVE_INFINITY).width() / 10;
    if (Math.abs(narrow - advance) <= advance * 0.01f) {
      return DisplayMap.CELLS;
    }
    synchronized (WIDTHS) {
      return WIDTHS.computeIfAbsent(
          List.of(text, spec), k -> new Proportional(text, spec, advance));
    }
  }

  /**
   * A proportional font's widths: ASCII in an array, other graphemes in a map of at most {@link
   * #KNOWN}.
   */
  private static final class Proportional implements DisplayMap.Widths {
    private static final int KNOWN = 4096;
    private final TextMeasurer text;
    private final TextSpec spec;
    private final float advance;
    private final float[] ascii = new float[128];
    private final ConcurrentHashMap<String, Float> known = new ConcurrentHashMap<>();

    Proportional(TextMeasurer text, TextSpec spec, float advance) {
      this.text = text;
      this.spec = spec;
      this.advance = advance;
      Arrays.fill(ascii, Float.NaN);
    }

    @Override
    public float of(String s, int start, int end) {
      char c = s.charAt(start);
      if (end - start == 1 && c < 128) {
        float w = ascii[c];
        if (Float.isNaN(w)) {
          w = width(String.valueOf(c));
          ascii[c] = w;
        }
        return w;
      }
      var g = s.substring(start, end);
      var w = known.get(g);
      if (w != null) {
        return w;
      }
      float measured = width(g);
      if (known.size() < KNOWN) {
        known.put(g, measured);
      }
      return measured;
    }

    private float width(String g) {
      return text.measure(g, spec, Float.POSITIVE_INFINITY).width() / advance;
    }
  }

  /** The display columns a row holds when lines wrap in box {@code b}; 0 when they do not. */
  static int wrapColumns(Metrics m, Rect b) {
    if (!m.wrap()) {
      return 0;
    }
    int fits = fits(m, b);
    int column = m.options().wrapColumn();
    if (column <= 0) {
      return fits;
    }
    return Math.max(8, m.options().bounded() ? Math.min(fits, column) : column);
  }

  /** The display columns that fit in box {@code b}'s text area. */
  private static int fits(Metrics m, Rect b) {
    float right = m.minimap() && b.width() >= MINI_WIDTH * 4 ? MINI_WIDTH : 0;
    return Math.max(8, (int) ((b.width() - m.textLeft() - right - m.advance()) / m.advance()));
  }

  /**
   * The rows of {@code area}'s text in box {@code b}: its folds closed, wrapped as the editor asks.
   */
  static DisplayMap map(Interaction.Area area, Metrics m, Rect b) {
    int wrap = wrapColumns(m, b);
    return DisplayMap.cached(
        Lines.of(area.edit().shown()),
        m.folding() ? area.folds() : List.of(),
        wrap,
        m.spaces(wrap),
        area.edit().composing() ? List.of() : m.inlays(),
        m.widths());
  }

  /**
   * How far the text can scroll up: until its last row sits at the bottom, or as far past it as
   * {@link lotus.api.EditorOptions#beyond} says: the last row at the top, or a margin's rows past
   * the bottom.
   */
  static float maxY(DisplayMap map, Metrics m, Rect box) {
    float rows = map.screenRows() * m.lineHeight();
    float far =
        switch (m.options().beyond()) {
          case OFF -> rows - box.height();
          case ONE_PAGE -> rows - m.lineHeight();
          case MARGIN -> rows - box.height() + m.options().verticalMargin() * m.lineHeight();
        };
    return Math.max(0, far);
  }

  /**
   * How far the text can scroll left: until its longest line's end shows, with a little room; not
   * when wrapping.
   */
  static float maxX(DisplayMap map, Metrics m, Rect box) {
    if (map.wrap() > 0) { // wider than the editor only when lines wrap at a column past its width
      return map.wrap() <= fits(m, box)
          ? 0
          : Math.max(0, (map.wrap() + 2) * m.advance() + m.textLeft() - box.width());
    }
    int inlays = 0;
    for (var i : map.inlays()) {
      inlays += i.columns();
    }
    return Math.max(
        0,
        (longest(map.lines()) + Math.min(inlays, LONG_ROW) + 2) * m.advance()
            + m.textLeft()
            - box.width());
  }

  /**
   * The line lengths found last, by text (the same instance): finding them anew reads every line of
   * the text, and a new version of a rope here is counted from them by the lines its edit changed.
   */
  private static final Map<Same, LineLengths> LONGEST =
      new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Same, LineLengths> eldest) {
          return size() > 8;
        }
      };

  /**
   * A text, told apart from others by identity: texts are immutable, and comparing two would read
   * them.
   */
  private record Same(CharSequence text) {
    @Override
    public boolean equals(Object o) {
      return o instanceof Same s && s.text == text;
    }

    @Override
    public int hashCode() {
      return System.identityHashCode(text);
    }
  }

  /**
   * The length of the longest line of {@code lines}, tabs expanded; remembered for the last few
   * texts, and worked out from the remembered version of the same rope that shares the most with
   * it, so a key typed in a long file reads the lines it changed.
   */
  static int longest(Lines lines) {
    var text = lines.text();
    var key = new Same(text);
    LineLengths from = null;
    synchronized (LONGEST) {
      var known = LONGEST.get(key);
      if (known != null) {
        return known.longest();
      }
      if (text instanceof Rope now) {
        long shared = 0;
        for (var kept : LONGEST.values()) {
          if (kept.text() instanceof Rope was) {
            long common = (long) now.commonPrefix(was) + now.commonSuffix(was);
            if (from == null || common > shared) {
              from = kept;
              shared = common;
            }
          }
        }
      }
    }
    var found = from == null ? LineLengths.of(text) : from.edited(text);
    synchronized (LONGEST) {
      LONGEST.put(key, found);
      if (from == null) {
        longestScans++;
      }
    }
    return found.longest();
  }

  /** How many times {@link #longest} read every line of a text. For tests. */
  static int longestScans;

  /**
   * Row {@code row}'s part of its line, tabs expanded as on the whole line.
   *
   * @param raw the whole line, as in the text
   * @param base where the line starts in the text
   * @param from where the row begins in the expanded line
   * @param shown the row's text, expanded
   * @param tabs whether the line has a tab: without one, indices in the line and the expanded line
   *     are the same
   * @param lead how many spaces {@code shown} begins with that are not the text: the hanging indent
   *     of a wrapped line's later row ({@link DisplayMap#indent}), which no offset falls inside
   */
  record Segment(
      String raw,
      int base,
      int from,
      String shown,
      boolean tabs,
      int[] marks,
      int[] sizes,
      List<Inlay> inlays,
      int lead) {
    private static final int[] NONE = new int[0];

    /** A row with no inlay and no indent. */
    Segment(String raw, int base, int from, String shown, boolean tabs) {
      this(raw, base, from, shown, tabs, NONE, NONE, List.of(), 0);
    }

    /** A row with inlays and no indent. */
    Segment(
        String raw,
        int base,
        int from,
        String shown,
        boolean tabs,
        int[] marks,
        int[] sizes,
        List<Inlay> inlays) {
      this(raw, base, from, shown, tabs, marks, sizes, inlays, 0);
    }

    /** The index in {@code shown} of text offset {@code i}: before the inlays that stand there. */
    int at(int i) {
      return spliced(expanded(i - base) - from);
    }

    /**
     * The text offset of index {@code k} of {@code shown}; inside an inlay or at either side of it,
     * its index.
     */
    int offset(int k) {
      int plain = plain(k);
      return base
          + (tabs ? Lines.rawIndex(raw, from + plain) : Math.clamp(from + plain, 0, raw.length()));
    }

    /** Index {@code k} of the row's text without inlays as an index of {@code shown}. */
    int spliced(int k) {
      int out = k + lead;
      for (int j = 0; j < marks.length && marks[j] < k; j++) {
        out += sizes[j];
      }
      return out;
    }

    /**
     * Index {@code k} of {@code shown} as an index of the row's text without inlays; in the lead,
     * the row's start.
     */
    int plain(int k) {
      k = Math.max(0, k - lead);
      int before = 0;
      for (int j = 0; j < marks.length; j++) {
        int start = marks[j] + before;
        if (k <= start) {
          break;
        }
        if (k < start + sizes[j]) {
          return marks[j];
        }
        before += sizes[j];
      }
      return k - before;
    }

    /** Where inlay {@code j} begins in {@code shown}, the room kept before it included. */
    int place(int j) {
      int before = lead;
      for (int i = 0; i < j; i++) {
        before += sizes[i];
      }
      return marks[j] + before;
    }

    /** Where inlay {@code j}'s own text begins in {@code shown}, after the room kept before it. */
    int inlayStart(int j) {
      return place(j) + (inlays.get(j).left() ? 1 : 0);
    }

    /**
     * The index in the expanded line of index {@code i} of the line: the same when it has no tab.
     */
    int expanded(int i) {
      int at = Math.clamp(i, 0, raw.length());
      return tabs ? Lines.expandedIndex(raw, at) : at;
    }

    /** Whether the row is laid out in cells rather than shaped whole ({@link #LONG_ROW}). */
    boolean inCells() {
      return shown.length() > LONG_ROW;
    }
  }

  /**
   * Rows longer than this many characters (a minified file's line, with wrapping off) are laid out
   * in cells of the font's advance and drawn only where the editor shows them, as VS Code stops
   * rendering a line after 10,000 characters: shaping all of such a row to place a caret or draw
   * the part on screen cost seconds a frame. The cells are exact for a monospaced font; a character
   * drawn wider than its cell (a wide CJK one) pushes what follows it on the row a little to the
   * right of its caret positions.
   */
  static final int LONG_ROW = 1000;

  /**
   * Characters drawn on each side of the shown part of a long row, so a glyph cut by the edge still
   * shows.
   */
  private static final int LONG_ROW_MARGIN = 8;

  /**
   * A line and its expansion, kept from the last call: a frame asks for the same line's rows again
   * and again.
   */
  private record Expanded(CharSequence text, int line, String raw, String full, boolean tabs) {}

  private static volatile Expanded lastLine;

  static Segment segment(DisplayMap map, DisplayMap.Row row) {
    var lines = map.lines();
    var known = lastLine;
    if (known == null || known.text() != lines.text() || known.line() != row.line()) {
      var raw = lines.line(row.line());
      boolean tabs = raw.indexOf('\t') >= 0;
      known = new Expanded(lines.text(), row.line(), raw, tabs ? Lines.expand(raw) : raw, tabs);
      lastLine = known;
    }
    var raw = known.raw();
    int base = lines.start(row.line());
    int e0 = known.tabs() ? Lines.expandedIndex(raw, row.start() - base) : row.start() - base;
    int e1 = known.tabs() ? Lines.expandedIndex(raw, row.end() - base) : row.end() - base;
    int lead = map.indent(row);
    var own = known.full().substring(e0, e1);
    var plain =
        lead == 0
            ? new Segment(raw, base, e0, own, known.tabs())
            : new Segment(
                raw,
                base,
                e0,
                " ".repeat(lead) + own,
                known.tabs(),
                Segment.NONE,
                Segment.NONE,
                List.of(),
                lead);
    var inlays = map.inlays(row);
    if (inlays.isEmpty() || plain.inCells()) {
      return plain;
    }
    var shown = new StringBuilder(plain.shown().length() + 16).append(plain.shown(), 0, lead);
    var marks = new int[inlays.size()];
    var sizes = new int[inlays.size()];
    int done = 0;
    for (int j = 0; j < inlays.size(); j++) {
      var inlay = inlays.get(j);
      int k = Math.clamp(plain.expanded(inlay.at() - base) - e0, 0, own.length());
      shown.append(own, done, k);
      done = k;
      if (inlay.left()) {
        shown.append(' ');
      }
      shown.append(inlay.text());
      if (inlay.right()) {
        shown.append(' ');
      }
      marks[j] = k;
      sizes[j] = inlay.columns();
    }
    shown.append(own, done, own.length());
    return new Segment(raw, base, e0, shown.toString(), known.tabs(), marks, sizes, inlays, lead);
  }

  /** Row {@code row}'s part of its line without its inlays, as the minimap shows it. */
  static Segment plain(DisplayMap map, DisplayMap.Row row) {
    var seg = segment(map, row);
    if (seg.marks().length == 0) {
      return seg;
    }
    return new Segment(
        seg.raw(),
        seg.base(),
        seg.from(),
        seg.raw().isEmpty() ? "" : plainText(seg),
        seg.tabs(),
        Segment.NONE,
        Segment.NONE,
        List.of(),
        seg.lead());
  }

  /** The row's shown text without its inlays, its lead kept. */
  private static String plainText(Segment seg) {
    var out = new StringBuilder(seg.shown().length());
    int k = 0;
    for (int j = 0; j < seg.marks().length; j++) {
      int start = seg.place(j);
      out.append(seg.shown(), k, start);
      k = start + seg.sizes()[j];
    }
    out.append(seg.shown(), k, seg.shown().length());
    return out.toString();
  }

  /**
   * The runs a row is drawn with: its highlighter's, the paints laid over them, and its inlays'
   * text in their own looks.
   */
  static List<Highlighter.Token> drawn(
      List<Highlighter.Token> runs, Segment seg, DisplayMap.Row row, Paints paints) {
    var painted = paints.between(row.start(), row.end());
    if (!painted.isEmpty()) {
      var top = new ArrayList<Highlighter.Token>(painted.size());
      for (var p : painted) {
        int a = seg.at(Math.max(p.start(), row.start()));
        int z = seg.at(Math.min(p.end(), row.end()));
        if (z > a) {
          top.add(new Highlighter.Token(a, z, p.style()));
        }
      }
      runs = Runs.over(runs, top, true);
    }
    if (seg.marks().length == 0) {
      return runs;
    }
    var own = new ArrayList<Highlighter.Token>(seg.marks().length);
    for (int j = 0; j < seg.marks().length; j++) {
      int a = seg.place(j);
      own.add(new Highlighter.Token(a, a + seg.sizes()[j], seg.inlays().get(j).look()));
    }
    return Runs.over(runs, own, false);
  }

  /** The width of one cell of a long row: the font's own advance, unrounded. */
  private static float cell(Metrics m, TextMeasurer text) {
    return text.caretX("0000000000", m.spec(), 10) / 10;
  }

  /** The x of index {@code k} of the row's text, from the row's start. */
  static float caretX(Segment seg, int k, Metrics m, TextMeasurer text) {
    return seg.inCells() ? k * cell(m, text) : text.caretX(seg.shown(), m.spec(), k);
  }

  /** The index of the row's text nearest to {@code x}, from the row's start. */
  static int indexOf(Segment seg, float x, Metrics m, TextMeasurer text) {
    if (!seg.inCells()) {
      return text.indexAt(seg.shown(), m.spec(), x);
    }
    int k = Math.clamp(Math.round(x / cell(m, text)), 0, seg.shown().length());
    return k > 0 && k < seg.shown().length() && Character.isLowSurrogate(seg.shown().charAt(k))
        ? k - 1
        : k;
  }

  /**
   * The x of offset {@code i} on row {@code row}, unscrolled (0 at the row's start), clamped to the
   * row.
   */
  static float x(DisplayMap map, int row, int i, Metrics m, TextMeasurer text) {
    var r = map.row(row);
    var seg = segment(map, r);
    return caretX(seg, seg.at(Math.clamp(i, r.start(), r.end())), m, text);
  }

  /**
   * The syntax colours of a row, in indices of its shown text (inlays spliced in): the tokens of
   * its line that reach into it (found by halving, since a line's tokens are in order), cut to it.
   */
  static List<Highlighter.Token> rowRuns(List<Highlighter.Token> line, Segment seg) {
    int rawFrom = seg.offset(0) - seg.base();
    int lo = 0;
    int hi = line.size();
    while (lo < hi) { // the first token that ends after the row's start
      int mid = (lo + hi) >>> 1;
      if (line.get(mid).end() <= rawFrom) {
        lo = mid + 1;
      } else {
        hi = mid;
      }
    }
    var runs = new ArrayList<Highlighter.Token>();
    for (int i = lo; i < line.size(); i++) {
      var t = line.get(i);
      int a = seg.spliced(Math.max(0, seg.expanded(t.start()) - seg.from()));
      if (a >= seg.shown().length()) {
        break;
      }
      int z = Math.min(seg.shown().length(), seg.spliced(seg.expanded(t.end()) - seg.from()));
      if (z > a) {
        runs.add(new Highlighter.Token(a, z, t.style()));
      }
    }
    return runs;
  }

  /** The x of offset {@code i} on the row it is drawn on. */
  static float x(DisplayMap map, int i, Metrics m, TextMeasurer text) {
    return x(map, map.rowOf(i), i, m, text);
  }

  /** The screen row under {@code p}: a text row's or a block's, or past either end. */
  static int screenRow(Interaction.Area area, Metrics m, Rect box, Point p) {
    return (int) Math.floor((p.y() - box.y() + area.scrollY()) / m.lineHeight());
  }

  /**
   * The text row under {@code p}, kept on the map; over a block's rows, the text row below them.
   */
  private static int rowAt(DisplayMap map, Interaction.Area area, Metrics m, Rect box, Point p) {
    int s = screenRow(area, m, box, p);
    return s < 0 ? 0 : map.atOrBelow(s);
  }

  /** Where text row {@code row} stands, its top from the text's top. */
  static float top(DisplayMap map, int row, Metrics m) {
    return map.top(row) * m.lineHeight();
  }

  /** The index under {@code p}: the nearest caret position on the row under it. */
  static int indexAt(
      DisplayMap map, Interaction.Area area, Metrics m, Rect box, Point p, TextMeasurer text) {
    int row = rowAt(map, area, m, box, p);
    var r = map.row(row);
    var seg = segment(map, r);
    int at = seg.offset(indexOf(seg, p.x() - box.x() - m.textLeft() + area.scrollX(), m, text));
    if (at >= r.end() && r.end() < map.lines().end(r.line())) {
      return map.offset(row, Integer.MAX_VALUE / 2); // the row's end belongs to the next row
    }
    return Math.clamp(at, r.start(), r.end());
  }

  /**
   * The index of the character under {@code p}, if there is one: not in the gutter, not above the
   * first row or below the last, not past the end of a row's last character. Unlike {@link
   * #indexAt}, which gives the nearest caret position, the character is the one whose cell holds
   * the point. It is always inside the text.
   */
  static OptionalInt charAt(
      DisplayMap map, Interaction.Area area, Metrics m, Rect box, Point p, TextMeasurer text) {
    float y = p.y() - box.y() + area.scrollY();
    float x = p.x() - box.x() - m.textLeft() + area.scrollX();
    int row = y < 0 ? -1 : map.rowOnScreen((int) Math.floor(y / m.lineHeight()));
    if (x < 0 || row < 0) {
      return OptionalInt.empty();
    }
    var r = map.row(row);
    var seg = segment(map, r);
    int nearest = Math.clamp(seg.offset(indexOf(seg, x, m, text)), r.start(), r.end());
    float edge = caretX(seg, seg.at(nearest), m, text);
    if (x >= edge) {
      return nearest < r.end() ? OptionalInt.of(nearest) : OptionalInt.empty();
    }
    int before = r.start();
    for (int b : Graphemes.boundaries(seg.raw())) {
      if (seg.base() + b >= nearest) {
        break;
      }
      if (seg.base() + b >= r.start()) {
        before = seg.base() + b;
      }
    }
    return OptionalInt.of(before);
  }

  /**
   * {@code area} scrolled just enough to show its caret with {@link
   * lotus.api.EditorOptions#verticalMargin} rows above and below it (fewer when the editor is too
   * short for them), and kept in range.
   */
  static Interaction.Area reveal(Interaction.Area area, Metrics m, Rect box, TextMeasurer text) {
    var map = map(area, m, box);
    int caret = area.edit().shownCaret();
    int row = map.rowOf(caret);
    float top = top(map, row, m);
    float margin = margin(m, box) * m.lineHeight();
    float y = area.scrollY();
    if (top - margin < y) {
      y = top - margin;
    } else if (top + m.lineHeight() + margin > y + box.height()) {
      y = top + m.lineHeight() + margin - box.height();
    }
    float cx = x(map, row, caret, m, text);
    float width = box.width() - m.textLeft() - m.advance();
    float x = area.scrollX();
    float side = m.options().horizontalMargin() * m.advance();
    if (cx < x) {
      x = Math.max(0, cx - side);
    } else if (cx > x + width) {
      x = cx - width + side;
    }
    return area.scrolled(scrollX(x, map, m, box), Math.clamp(y, 0, maxY(map, m, box)));
  }

  /**
   * The rows kept above and below the caret: the margin asked for, at most what leaves the caret's
   * row room.
   */
  static int margin(Metrics m, Rect box) {
    int fits = (int) (box.height() / m.lineHeight());
    return Math.clamp(m.options().verticalMargin(), 0, Math.max(0, (fits - 1) / 2));
  }

  /**
   * {@code area} scrolled to show its caret, centring its row when it was off screen: what a find
   * or "go to line" should do, so the match has context above and below.
   */
  static Interaction.Area centre(Interaction.Area area, Metrics m, Rect box, TextMeasurer text) {
    var map = map(area, m, box);
    float top = top(map, map.rowOf(area.edit().shownCaret()), m);
    boolean visible =
        top >= area.scrollY() && top + m.lineHeight() <= area.scrollY() + box.height();
    var moved =
        visible ? area : area.scrolled(area.scrollX(), top - (box.height() - m.lineHeight()) / 2);
    return reveal(clamp(moved, m, box), m, box, text);
  }

  /** {@code area} with its scroll kept in range for its text and box. */
  static Interaction.Area clamp(Interaction.Area area, Metrics m, Rect box) {
    var map = map(area, m, box);
    return area.scrolled(
        scrollX(area.scrollX(), map, m, box), Math.clamp(area.scrollY(), 0, maxY(map, m, box)));
  }

  /**
   * {@code x} kept between 0 and {@link #maxX}. Finding the longest line reads every line, so it is
   * not asked when {@code x} is 0 or less: the text is not scrolled sideways, and 0 is in range
   * whatever it is.
   */
  private static float scrollX(float x, DisplayMap map, Metrics m, Rect box) {
    return x <= 0 ? 0 : Math.clamp(x, 0, maxX(map, m, box));
  }

  /** Where the caret is, as people count: line and column from 1. */
  static Position position(TextEdit edit) {
    var lines = Lines.of(edit.text());
    return new Position(
        lines.lineOf(edit.caret()) + 1,
        lines.column(edit.caret()) + 1,
        edit.caret(),
        edit.selectionEnd() - edit.selectionStart(),
        edit.anchor());
  }

  /** How many rows one page moves: the rows that fit, less one kept for context. */
  static int page(Metrics m, Rect box) {
    return Math.max(1, (int) (box.height() / m.lineHeight()) - 1);
  }

  /**
   * Where a caret at {@code caret} goes {@code n} rows down (up when negative) aiming for display
   * column {@code goal} of the row, or the start or end of the text past the first or last row.
   */
  static int moveRows(DisplayMap map, int caret, int n, int goal) {
    int row = map.rowOf(caret);
    long to = (long) row + n;
    if (to < 0) {
      return 0;
    }
    if (to >= map.rows()) {
      return map.lines().text().length();
    }
    return map.offset((int) to, goal);
  }

  // ---- what to draw ---------------------------------------------------------------------------

  /**
   * What an editor was last drawn from, and what it drew. Its box, node, area and measurer are
   * compared by identity: the same instances draw the same view.
   */
  private record Drawn(
      LayoutBox<?> box,
      Node.Editor<?> ed,
      Interaction.Area area,
      float mini,
      boolean focused,
      boolean caretOn,
      Optional<Point> pointer,
      TextMeasurer text,
      Interaction.EditorView view) {

    boolean from(
        LayoutBox<?> box,
        Node.Editor<?> ed,
        Interaction.Area area,
        float mini,
        boolean focused,
        boolean caretOn,
        Optional<Point> pointer,
        TextMeasurer text) {
      return this.box == box
          && this.ed == ed
          && drawsAs(this.area, area)
          && this.text == text
          && this.mini == mini
          && this.focused == focused
          && this.caretOn == caretOn
          && this.pointer.equals(pointer);
    }
  }

  /**
   * Whether {@code a} and {@code b} draw the same: equal in everything but when they were last on
   * screen.
   */
  static boolean drawsAs(Interaction.Area a, Interaction.Area b) {
    return a == b
        || a.edit().equals(b.edit())
            && a.history().equals(b.history())
            && a.goal() == b.goal()
            && a.scrollX() == b.scrollX()
            && a.scrollY() == b.scrollY()
            && a.applied().equals(b.applied())
            && a.grab().equals(b.grab())
            && a.extra().equals(b.extra())
            && a.box().equals(b.box())
            && a.folds().equals(b.folds())
            && a.told().equals(b.told());
  }

  /** How many editors' last views are kept: more than a window shows at once. */
  static final int DRAWN = 32;

  private static final LinkedHashMap<NodeId, Drawn> DRAWN_VIEWS =
      new LinkedHashMap<>(16, 0.75f, true);

  /**
   * The editor as drawn: visible rows, caret, selection, marks, matched brackets and composition,
   * in window coordinates. An editor whose inputs are the instances it was last drawn from gives
   * back the view it drew then, so a frame in which only something else changed (a reply streaming
   * beside it) works out none of its lines again. Law: equal to {@link #draw}.
   */
  static Interaction.EditorView view(
      NodeId id,
      LayoutBox<?> box,
      Node.Editor<?> ed,
      Interaction.Area area,
      float mini,
      boolean focused,
      boolean caretOn,
      Optional<Point> pointer,
      TextMeasurer text) {
    synchronized (DRAWN_VIEWS) {
      var last = DRAWN_VIEWS.get(id);
      if (last != null && last.from(box, ed, area, mini, focused, caretOn, pointer, text)) {
        return last.view();
      }
    }
    var view = draw(id, box, ed, area, mini, focused, caretOn, pointer, text);
    synchronized (DRAWN_VIEWS) {
      DRAWN_VIEWS.put(id, new Drawn(box, ed, area, mini, focused, caretOn, pointer, text, view));
      if (DRAWN_VIEWS.size() > DRAWN) {
        DRAWN_VIEWS.pollFirstEntry();
      }
    }
    return view;
  }

  /** Forgets every view kept. For tests. */
  static void forget() {
    synchronized (DRAWN_VIEWS) {
      DRAWN_VIEWS.clear();
    }
  }

  /** The editor as drawn, worked out afresh; see {@link #view}. */
  static Interaction.EditorView draw(
      NodeId id,
      LayoutBox<?> box,
      Node.Editor<?> ed,
      Interaction.Area area,
      float mini,
      boolean focused,
      boolean caretOn,
      Optional<Point> pointer,
      TextMeasurer text) {
    var edit = area.edit();
    var lines = Lines.of(edit.shown());
    var m = metrics(ed, lines.count(), text);
    var options = m.options();
    caretOn = caretOn || !options.blink();
    var b = box.bounds();
    var map = map(area, m, b);
    float left = b.x() + m.textLeft() - area.scrollX();
    int first = map.atOrAbove((int) Math.floor(area.scrollY() / m.lineHeight()));
    int last = map.atOrAbove((int) Math.floor((area.scrollY() + b.height()) / m.lineHeight()));
    var rows = new ArrayList<Interaction.Row>();
    int firstLine = map.row(first).line();
    var colours = Highlights.rows(id, ed.highlighter(), lines, firstLine, map.row(last).line());
    var closed = new HashSet<Integer>();
    map.folds().forEach(f -> closed.add(f.header()));
    var given = ed.assist().structure().folds();
    var ellipses = new ArrayList<Rect>();
    var pills = new ArrayList<Interaction.Band>();
    var paints = ed.assist().inline().paints();
    for (int i = first; i <= last; i++) {
      var r = map.row(i);
      var seg = segment(map, r);
      var runs =
          colours.isEmpty()
              ? List.<Highlighter.Token>of()
              : rowRuns(colours.get(r.line() - firstLine).tokens(), seg);
      runs = drawn(runs, seg, r, paints);
      boolean firstRow = r.first(lines);
      var fold =
          !m.folding() || !firstRow
              ? Interaction.FoldMark.NONE
              : closed.contains(r.line())
                  ? Interaction.FoldMark.FOLDED
                  : Folds.foldable(given, lines, r.line())
                      ? Interaction.FoldMark.OPEN
                      : Interaction.FoldMark.NONE;
      float y = b.y() + top(map, i, m) - area.scrollY();
      if (seg.inCells()) { // only the part on screen, from its column
        float cell = cell(m, text);
        int c0 =
            Math.min(
                seg.shown().length(),
                Math.max(0, (int) Math.floor(area.scrollX() / cell) - LONG_ROW_MARGIN));
        int c1 =
            Math.min(
                seg.shown().length(),
                (int) Math.ceil((area.scrollX() + b.width()) / cell) + LONG_ROW_MARGIN);
        if (c0 > 0
            && c0 < seg.shown().length()
            && Character.isLowSurrogate(seg.shown().charAt(c0))) {
          c0--;
        }
        c1 = Math.max(c0, c1);
        var cut = new ArrayList<Highlighter.Token>();
        for (var t : runs) {
          int a = Math.max(t.start(), c0);
          int z = Math.min(t.end(), c1);
          if (z > a) {
            cut.add(new Highlighter.Token(a - c0, z - c0, t.style()));
          }
        }
        rows.add(
            new Interaction.Row(
                r.line() + 1, seg.shown().substring(c0, c1), y, cut, !firstRow, fold, c0 * cell));
      } else {
        rows.add(new Interaction.Row(r.line() + 1, seg.shown(), y, runs, !firstRow, fold, 0));
        for (int j = 0; j < seg.marks().length; j++) {
          var inlay = seg.inlays().get(j);
          if (inlay.look().background().isEmpty() || inlay.text().isEmpty()) {
            continue;
          }
          int a = seg.inlayStart(j);
          float x0 = caretX(seg, a, m, text);
          float x1 = caretX(seg, a + inlay.text().length(), m, text);
          pills.add(
              new Interaction.Band(
                  new Rect(
                      left + x0 - PILL_PAD,
                      y + m.lineHeight() * 0.1f,
                      x1 - x0 + 2 * PILL_PAD,
                      m.lineHeight() * 0.8f),
                  inlay.look().background().get()));
        }
        for (var p : paints.between(r.start(), r.end())) {
          var fill = p.style().background();
          int a = seg.at(Math.max(p.start(), r.start()));
          int z = seg.at(Math.min(p.end(), r.end()));
          if (fill.isEmpty() || z <= a) {
            continue;
          }
          float x0 = caretX(seg, a, m, text);
          float x1 = caretX(seg, z, m, text);
          pills.add(
              new Interaction.Band(
                  new Rect(
                      left + x0 - PILL_PAD,
                      y + m.lineHeight() * 0.1f,
                      x1 - x0 + 2 * PILL_PAD,
                      m.lineHeight() * 0.8f),
                  fill.get()));
        }
      }
      if (closed.contains(r.line())
          && r.end() == lines.end(r.line())) { // a folded line ends in a marker
        ellipses.add(ellipsis(b, m, area, map, i, text));
      }
    }
    var selection = new ArrayList<Rect>();
    if (edit.hasSelection() && !edit.composing()) {
      spans(
          map,
          edit.selectionStart(),
          edit.selectionEnd(),
          first,
          last,
          m,
          b,
          area,
          text,
          selection,
          true);
    }
    var carets = new ArrayList<Rect>();
    for (var r : area.extra()) { // the other selections (task 1.6)
      if (r.end() > edit.shown().length()) {
        continue;
      }
      if (!r.empty()) {
        spans(map, r.start(), r.end(), first, last, m, b, area, text, selection, true);
      } else if (focused && caretOn) {
        int row = map.rowOf(r.head());
        if (row >= first && row <= last) {
          carets.add(shaped(map, row, r.head(), m, b, area, text));
        }
      }
    }
    var marks = new ArrayList<Rect>();
    for (var r : ed.marks()) {
      if (r.end() <= edit.shown().length()) {
        spans(map, r.start(), r.end(), first, last, m, b, area, text, marks, false);
      }
    }
    var brackets = new ArrayList<Rect>();
    if (focused && !edit.hasSelection() && !edit.composing() && !ed.syntax().brackets().isEmpty()) {
      Brackets.at(edit.text(), edit.caret(), ed.syntax())
          .ifPresent(match -> {
            spans(
                map,
                match.bracket(),
                match.bracket() + 1,
                first,
                last,
                m,
                b,
                area,
                text,
                brackets,
                false);
            spans(
                map,
                match.partner(),
                match.partner() + 1,
                first,
                last,
                m,
                b,
                area,
                text,
                brackets,
                false);
          });
    }
    Optional<Rect> caret = Optional.empty();
    if (focused && caretOn && !edit.hasSelection()) {
      int at = edit.shownCaret();
      caret = Optional.of(shaped(map, map.rowOf(at), at, m, b, area, text));
    }
    Optional<Rect> composition =
        edit.composition()
            .map(c -> {
              int start = c.start();
              int end = c.start() + c.text().length();
              int row = map.rowOf(start);
              float x0 = x(map, row, start, m, text);
              float x1 = x(map, row, end, m, text);
              return new Rect(
                  left + x0,
                  b.y() + top(map, row, m) + m.lineHeight() - area.scrollY() - 1,
                  Math.max(0, x1 - x0),
                  1);
            });
    var guides = new ArrayList<Rect>();
    if (ed.indent().guides().isPresent()) {
      int step = ed.indent().columns();
      var at = new float[8];
      int known = 0;
      for (int i = first; i <= last; i++) {
        var r = map.row(i);
        float y = b.y() + top(map, i, m) - area.scrollY();
        int depth =
            r.first(lines)
                ? guideDepth(lines, r.line())
                : Math.min(guideDepth(lines, r.line()), map.indent(r)); // under its own indent
        for (int c = 0, level = 0; c < depth; c += step, level++) {
          if (level >= known) {
            if (level >= at.length) {
              at = Arrays.copyOf(at, Math.max(at.length * 2, level + 1));
            }
            at[level] = text.caretX(" ".repeat(c), m.spec(), c);
            known = level + 1;
          }
          guides.add(new Rect(left + at[level], y, 1, m.lineHeight()));
        }
      }
    }
    var waves = new ArrayList<Interaction.Wave>();
    for (var q : ed.assist().squiggles()) {
      int end = Math.min(q.range().end(), edit.shown().length());
      int start = Math.min(q.range().start(), end);
      if (end == start && end < edit.shown().length()) {
        end++; // an empty range still underlines the character after it
      }
      var spans = new ArrayList<Rect>();
      spans(map, start, end, first, last, m, b, area, text, spans, false);
      for (var r : spans) {
        waves.add(new Interaction.Wave(r, q.color()));
      }
    }
    var tints = new ArrayList<Rect>();
    ed.assist()
        .tint()
        .map(Tint::range)
        .filter(r -> r.end() <= edit.shown().length() && r.end() > r.start())
        .ifPresent(
            r -> spans(map, r.start(), r.end(), first, last, m, b, area, text, tints, false));
    var bars = toolbars(ed, map, m, b, area, pointer, text);
    var links = new ArrayList<Rect>();
    ed.assist()
        .links()
        .shown()
        .filter(r -> r.end() <= edit.shown().length() && r.end() > r.start())
        .ifPresent(
            r -> spans(map, r.start(), r.end(), first, last, m, b, area, text, links, false));
    return new Interaction.EditorView(
        box,
        m.spec(),
        m.lineHeight(),
        m.gutter(),
        left,
        rows,
        selection,
        marks,
        brackets,
        caret,
        carets,
        composition,
        guides,
        waves,
        links,
        minimap(id, ed, map, area, mini, m, b),
        bars(ed, map, first, last, m, b, area, pointer),
        ghost(ed, edit, map, first, last, m, b, left, area, text),
        ellipses,
        gutterView(ed, map, first, last, m, b, area, rows, pointer),
        tints,
        bands(ed, map, first, last, m, b, area),
        blockRows(ed, map, m, b, area, left, bars),
        bars,
        decorations(ed, area, map, first, last, m, b, left, text),
        m.gutter() > 0 ? lane(ed, map, b) : List.of(),
        pills);
  }

  /** How far an inlay's pill reaches past its text on each side, in pixels. */
  static final float PILL_PAD = 2;

  /**
   * The caret at offset {@code at} on row {@code row} in the shape the options ask for: a bar, or
   * the cell of the character after it (half the font's advance wide at a line's end), whole or as
   * a line under it.
   */
  private static Rect shaped(
      DisplayMap map,
      int row,
      int at,
      Metrics m,
      Rect b,
      Interaction.Area area,
      TextMeasurer text) {
    float x = b.x() + m.textLeft() - area.scrollX() + x(map, row, at, m, text);
    float y = b.y() + top(map, row, m) - area.scrollY();
    var shape = m.options().caret();
    if (shape == EditorOptions.Caret.BAR) {
      return new Rect(x, y, Interaction.CARET_WIDTH, m.lineHeight());
    }
    var r = map.row(row);
    int next = at < r.end() ? Graphemes.next(map.lines().text(), at) : at;
    float width =
        next > at && next <= r.end() ? x(map, row, next, m, text) - x(map, row, at, m, text) : 0;
    if (width <= 0) {
      width = m.advance();
    }
    float under = Math.max(2, m.lineHeight() / 12);
    return shape == EditorOptions.Caret.UNDERLINE
        ? new Rect(x, y + m.lineHeight() - under, width, under)
        : new Rect(x, y, width, m.lineHeight());
  }

  /**
   * What the editor's options add to the rows on screen: the caret's line, the labels, white space,
   * rulers.
   */
  private static Interaction.Decorations decorations(
      Node.Editor<?> ed,
      Interaction.Area area,
      DisplayMap map,
      int first,
      int last,
      Metrics m,
      Rect b,
      float left,
      TextMeasurer text) {
    var options = m.options();
    var edit = area.edit();
    boolean single = !edit.hasSelection() && area.extra().isEmpty();
    int caretRow = map.rowOf(edit.shownCaret());
    Optional<Rect> line = Optional.empty();
    Optional<Rect> gutterLine = Optional.empty();
    int active = -1;
    if (caretRow >= first && caretRow <= last) {
      active = caretRow - first;
      float y = b.y() + top(map, caretRow, m) - area.scrollY();
      var how = options.currentLine();
      if (single
          && (how == EditorOptions.LineHighlight.LINE || how == EditorOptions.LineHighlight.ALL)) {
        line =
            Optional.of(
                new Rect(
                    b.x() + m.gutter(),
                    y,
                    Math.max(0, textRight(ed, b) - b.x() - m.gutter()),
                    m.lineHeight()));
      }
      if (single
          && m.gutter() > 0
          && (how == EditorOptions.LineHighlight.GUTTER
              || how == EditorOptions.LineHighlight.ALL)) {
        gutterLine = Optional.of(new Rect(b.x(), y, m.gutter(), m.lineHeight()));
      }
    }
    var labels =
        m.gutter() > 0 && options.numbers() != EditorOptions.Numbers.ABSOLUTE
            ? Decor.labels(map, first, last, edit.shownCaret(), options.numbers())
            : List.<String>of();
    var spaces = new ArrayList<Rect>();
    var tabs = new ArrayList<Rect>();
    if (options.whitespace() != EditorOptions.Whitespace.NONE) {
      var selected = new ArrayList<TextRange>();
      if (edit.hasSelection() && !edit.composing()) {
        selected.add(new TextRange(edit.selectionStart(), edit.selectionEnd()));
      }
      for (var r : area.extra()) {
        if (!r.empty() && r.end() <= edit.shown().length()) {
          selected.add(new TextRange(r.start(), r.end()));
        }
      }
      var lines = map.lines();
      var shown = lines.text();
      for (int i = first; i <= last; i++) {
        var r = map.row(i);
        if (r.end() - r.start() > LONG_ROW) {
          continue;
        }
        float y = b.y() + top(map, i, m) - area.scrollY();
        for (int k :
            Decor.whitespace(
                shown,
                lines.start(r.line()),
                lines.end(r.line()),
                r.start(),
                r.end(),
                options.whitespace(),
                selected)) {
          float x0 = x(map, i, k, m, text);
          float x1 = x(map, i, k + 1, m, text);
          var cell = new Rect(left + x0, y, Math.max(0, x1 - x0), m.lineHeight());
          (shown.charAt(k) == '\t' ? tabs : spaces).add(cell);
        }
      }
    }
    var rulers = new ArrayList<Rect>();
    for (int column : options.rulers()) {
      float x = left + column * cell(m, text);
      if (x >= b.x() + m.gutter() && x < textRight(ed, b)) {
        rulers.add(new Rect(x, b.y(), 1, b.height()));
      }
    }
    return new Interaction.Decorations(
        line,
        gutterLine,
        active,
        labels,
        spaces,
        tabs,
        rulers,
        options.caret(),
        notes(ed, map, first, last, m, b, left, area, text));
  }

  /**
   * The notes of the lines whose last row shows, after their text; the first note of a line wins.
   */
  private static List<Interaction.GhostText> notes(
      Node.Editor<?> ed,
      DisplayMap map,
      int first,
      int last,
      Metrics m,
      Rect b,
      float left,
      Interaction.Area area,
      TextMeasurer text) {
    var notes = ed.assist().notes();
    if (notes.isEmpty()) {
      return List.of();
    }
    var lines = map.lines();
    int length = lines.text().length();
    var byLine = new HashMap<Integer, Ghost>();
    for (var n : notes) {
      if (n.at() <= length && !n.text().isEmpty()) {
        byLine.putIfAbsent(lines.lineOf(n.at()), n);
      }
    }
    var out = new ArrayList<Interaction.GhostText>();
    for (int i = first; i <= last; i++) {
      var r = map.row(i);
      var note = byLine.get(r.line());
      if (note == null || r.end() != lines.end(r.line()) || r.end() - r.start() > LONG_ROW) {
        continue;
      }
      var seg = segment(map, r);
      float x = left + caretX(seg, seg.shown().length(), m, text) + 3 * m.advance();
      out.add(
          new Interaction.GhostText(
              x, b.y() + top(map, i, m) - area.scrollY(), note.text(), note.color()));
    }
    return out;
  }

  // ---- inline blocks and tinted lines
  // ------------------------------------------------------------

  /** The first and last screen rows the editor shows. */
  private static int[] screenSpan(Interaction.Area area, Metrics m, Rect b) {
    return new int[] {
      (int) Math.floor(area.scrollY() / m.lineHeight()),
      (int) Math.floor((area.scrollY() + b.height()) / m.lineHeight())
    };
  }

  /** Where the text area ends on the right: before the minimap, if any. */
  private static float textRight(Node.Editor<?> ed, Rect b) {
    return b.x() + b.width() - miniArea(ed, b).map(Rect::width).orElse(0f);
  }

  /**
   * The blocks' rows and the tinted lines that show, as backgrounds from the gutter's edge to the
   * text's right.
   */
  private static List<Interaction.Band> bands(
      Node.Editor<?> ed,
      DisplayMap map,
      int first,
      int last,
      Metrics m,
      Rect b,
      Interaction.Area area) {
    var inline = ed.assist().inline();
    if (inline.blocks().isEmpty() && inline.lineTints().isEmpty()) {
      return List.of();
    }
    var out = new ArrayList<Interaction.Band>();
    float x = b.x() + m.gutter();
    float width = Math.max(0, textRight(ed, b) - x);
    var span = screenSpan(area, m, b);
    for (var p : map.placed()) {
      var block = inline.blocks().get(p.index());
      var color = block.style().background();
      if (color.isEmpty() || p.top() + p.rows() <= span[0] || p.top() > span[1]) {
        continue;
      }
      out.add(
          new Interaction.Band(
              new Rect(
                  x,
                  b.y() + p.top() * m.lineHeight() - area.scrollY(),
                  width,
                  p.rows() * m.lineHeight()),
              color.get()));
    }
    var lines = map.lines();
    for (var tint : inline.lineTints()) {
      int to = Math.min(tint.to(), lines.count());
      for (int i = first; i <= last; i++) {
        int line = map.row(i).line();
        if (line >= tint.from() && line < to && !map.hidden(line)) {
          out.add(
              new Interaction.Band(
                  new Rect(x, b.y() + top(map, i, m) - area.scrollY(), width, m.lineHeight()),
                  tint.color()));
        }
      }
    }
    return out;
  }

  /**
   * The blocks' rows that show, their text coloured by the block's colour or the editor's
   * highlighter, wrapped as the editor wraps; a row a block's buttons are drawn over stops before
   * them.
   */
  private static List<Interaction.BlockRow> blockRows(
      Node.Editor<?> ed,
      DisplayMap map,
      Metrics m,
      Rect b,
      Interaction.Area area,
      float left,
      List<Interaction.Toolbar> toolbars) {
    var blocks = ed.assist().inline().blocks();
    if (blocks.isEmpty()) {
      return List.of();
    }
    var out = new ArrayList<Interaction.BlockRow>();
    var span = screenSpan(area, m, b);
    for (var p : map.placed()) {
      var block = blocks.get(p.index());
      if (p.top() + p.rows() <= span[0] || p.top() > span[1]) {
        continue;
      }
      float firstY = b.y() + p.top() * m.lineHeight() - area.scrollY();
      float stop =
          toolbars.stream()
              .filter(t -> t.rect().y() <= firstY + m.lineHeight() && t.rect().bottom() > firstY)
              .map(t -> t.rect().x() - TOOLBAR_MARGIN / 2)
              .findFirst()
              .orElse(Float.POSITIVE_INFINITY);
      var color = block.style().color();
      int state = Highlighter.START;
      int screen = p.top();
      for (var raw : block.lines()) {
        var line = raw.length() > LONG_ROW ? raw.substring(0, LONG_ROW) : raw;
        var tokens = List.<Highlighter.Token>of();
        if (color.isEmpty()) {
          var lit = ed.highlighter().line(line, state);
          state = lit.end();
          tokens = lit.tokens();
        }
        boolean tabs = line.indexOf('\t') >= 0;
        var full = tabs ? Lines.expand(line) : line;
        var cuts = map.wrap() > 0 ? DisplayMap.cuts(line, map.wrap(), map.widths()) : new int[] {0};
        for (int k = 0; k < cuts.length; k++, screen++) {
          if (screen < span[0] || screen > span[1]) {
            continue;
          }
          int e0 = tabs ? Lines.expandedIndex(line, cuts[k]) : cuts[k];
          int e1 =
              k + 1 < cuts.length
                  ? (tabs ? Lines.expandedIndex(line, cuts[k + 1]) : cuts[k + 1])
                  : full.length();
          int lead = k == 0 ? 0 : DisplayMap.hang(line, 0, line.length(), map.wrap());
          var seg =
              new Segment(
                  line,
                  0,
                  e0,
                  " ".repeat(lead) + full.substring(e0, e1),
                  tabs,
                  Segment.NONE,
                  Segment.NONE,
                  List.of(),
                  lead);
          var runs = tokens.isEmpty() ? tokens : rowRuns(tokens, seg);
          float y = b.y() + screen * m.lineHeight() - area.scrollY();
          out.add(
              new Interaction.BlockRow(
                  y, seg.shown(), runs, color, screen == p.top() ? stop : Float.POSITIVE_INFINITY));
        }
      }
    }
    return out;
  }

  /**
   * How far a block's buttons sit inside its first row, and from the text area's right edge, in
   * pixels.
   */
  static final float TOOLBAR_INSET = 2, TOOLBAR_MARGIN = 8;

  /** The blocks' buttons whose row shows, laid out from the right end of the block's first row. */
  static List<Interaction.Toolbar> toolbars(
      Node.Editor<?> ed,
      DisplayMap map,
      Metrics m,
      Rect b,
      Interaction.Area area,
      Optional<Point> pointer,
      TextMeasurer text) {
    var blocks = ed.assist().inline().blocks();
    if (blocks.isEmpty()) {
      return List.of();
    }
    var out = new ArrayList<Interaction.Toolbar>();
    var span = screenSpan(area, m, b);
    for (var p : map.placed()) {
      var block = blocks.get(p.index());
      if (block.actions().isEmpty()
          || p.top() < span[0] - 1
          || p.top() > span[1]
          || !block.always()
              && pointer.filter(at -> over(map, p, block, m, b, area, at)).isEmpty()) {
        continue;
      }
      var spec = TextSpec.of(ed.style().combine(block.actionStyle())).singleLine();
      float height = m.lineHeight() - 2 * TOOLBAR_INSET;
      float pad = Math.max(4, height / 3);
      var widths = new float[block.actions().size()];
      float total = TOOLBAR_INSET;
      for (int k = 0; k < widths.length; k++) {
        var a = block.actions().get(k);
        widths[k] =
            a.icon().isPresent()
                ? height
                : text.measure(a.label(), spec, Float.POSITIVE_INFINITY).width() + 2 * pad;
        total += widths[k] + TOOLBAR_INSET;
      }
      float y = b.y() + p.top() * m.lineHeight() - area.scrollY();
      float x = Math.max(b.x() + m.gutter(), textRight(ed, b) - TOOLBAR_MARGIN - total);
      var bar = new Rect(x, y + 1, total, m.lineHeight() - 2);
      var buttons = new ArrayList<Interaction.Button>();
      float at = x + TOOLBAR_INSET;
      for (int k = 0; k < widths.length; k++) {
        var a = block.actions().get(k);
        var r = new Rect(at, y + TOOLBAR_INSET, widths[k], height);
        buttons.add(
            new Interaction.Button(
                r, a.icon(), a.label(), pointer.filter(r::contains).isPresent()));
        at += widths[k] + TOOLBAR_INSET;
      }
      out.add(new Interaction.Toolbar(bar, block.actionStyle(), spec, buttons, block));
    }
    return out;
  }

  /**
   * Whether {@code at} is on block {@code p}'s rows or on the lines it is about, inside the editor.
   */
  private static boolean over(
      DisplayMap map,
      DisplayMap.Placed p,
      InlineBlock<?> block,
      Metrics m,
      Rect b,
      Interaction.Area area,
      Point at) {
    if (!b.contains(at)) {
      return false;
    }
    int end = block.line() + block.follows();
    int bottom =
        end >= map.lines().count()
            ? map.screenRows()
            : map.top(map.hidden(end) ? map.firstRow(end) + 1 : map.firstRow(end));
    float y = at.y() - b.y() + area.scrollY();
    return y >= p.top() * m.lineHeight() && y < bottom * m.lineHeight();
  }

  /** The message of the block's button under {@code at}, if a button is there. */
  static <M> Optional<M> actionAt(
      Node.Editor<M> ed, Interaction.Area area, Metrics m, Rect b, Point at, TextMeasurer text) {
    var blocks = ed.assist().inline().blocks();
    if (blocks.isEmpty()) {
      return Optional.empty();
    }
    var map = map(area, m, b);
    for (var bar : toolbars(ed, map, m, b, area, Optional.of(at), text)) {
      var buttons = bar.buttons();
      for (int k = 0; k < buttons.size(); k++) {
        if (buttons.get(k).rect().contains(at)) {
          int index = k;
          return blocks.stream()
              .filter(block -> block == bar.block())
              .findFirst()
              .map(block -> block.actions().get(index).message());
        }
      }
    }
    return Optional.empty();
  }

  /** Whether {@code at} is on a block's row (not on the gutter beside it). */
  static boolean onBlock(Node.Editor<?> ed, Interaction.Area area, Metrics m, Rect b, Point at) {
    if (ed.assist().inline().blocks().isEmpty()) {
      return false;
    }
    var map = map(area, m, b);
    int s = screenRow(area, m, b, at);
    return s >= 0 && s < map.screenRows() && map.rowOnScreen(s) < 0;
  }

  /**
   * The gutter's columns as drawn: where the numbers end, the fold column, whether the pointer is
   * over the gutter (the open folds' chevrons show then, faintly) and the chevron it is on.
   */
  private static Interaction.GutterView gutterView(
      Node.Editor<?> ed,
      DisplayMap map,
      int first,
      int last,
      Metrics m,
      Rect b,
      Interaction.Area area,
      List<Interaction.Row> rows,
      Optional<Point> pointer) {
    var column = new Rect(b.x() + m.gutter() - m.foldColumn(), b.y(), m.foldColumn(), b.height());
    boolean over =
        m.gutter() > 0
            && pointer
                .filter(p ->
                    p.x() >= b.x()
                        && p.x() < b.x() + m.gutter()
                        && p.y() >= b.y()
                        && p.y() < b.bottom())
                .isPresent();
    Optional<Rect> hot = Optional.empty();
    if (over && m.foldColumn() > 0) {
      for (var row : rows) {
        var cell = new Rect(column.x(), row.y(), column.width(), m.lineHeight());
        if (row.fold() != Interaction.FoldMark.NONE && cell.contains(pointer.get())) {
          hot = Optional.of(cell);
        }
      }
    }
    var buttons = new ArrayList<Interaction.GutterIcon>();
    for (var p : placedButtons(ed, map, first, last, m, b, area)) {
      var button = ed.assist().inline().buttons().get(p.index());
      buttons.add(
          new Interaction.GutterIcon(
              p.cell(),
              button.icon(),
              button.color(),
              pointer.filter(p.cell()::contains).isPresent()));
    }
    return new Interaction.GutterView(b.x() + m.numbersRight(), column, over, hot, buttons);
  }

  /** A gutter button's place: its index among the editor's buttons and the cell it covers. */
  private record PlacedButton(int index, Rect cell) {}

  /**
   * The gutter buttons on rows {@code first} to {@code last}: each over its line's number,
   * right-aligned where the numbers end, as wide as two digits or a line's height, whichever is
   * more.
   */
  private static List<PlacedButton> placedButtons(
      Node.Editor<?> ed,
      DisplayMap map,
      int first,
      int last,
      Metrics m,
      Rect b,
      Interaction.Area area) {
    var buttons = ed.assist().inline().buttons();
    if (buttons.isEmpty() || m.gutter() <= 0) {
      return List.of();
    }
    float width = Math.max(m.lineHeight(), 2 * m.advance());
    float right = b.x() + m.numbersRight();
    var out = new ArrayList<PlacedButton>();
    for (int i = 0; i < buttons.size(); i++) {
      int line = buttons.get(i).line();
      if (line >= map.lines().count() || map.hidden(line)) {
        continue;
      }
      int row = map.firstRow(line);
      if (row < first || row > last) {
        continue;
      }
      out.add(
          new PlacedButton(
              i,
              new Rect(
                  right - width,
                  b.y() + top(map, row, m) - area.scrollY(),
                  width,
                  m.lineHeight())));
    }
    return out;
  }

  /** The gutter button under {@code at}, if any. */
  static <M> Optional<GutterButton<M>> buttonAt(
      Node.Editor<M> ed, Interaction.Area area, Metrics m, Rect b, Point at) {
    if (ed.assist().inline().buttons().isEmpty()
        || m.gutter() <= 0
        || at.x() >= b.x() + m.gutter()) {
      return Optional.empty();
    }
    var map = map(area, m, b);
    int first = map.atOrAbove((int) Math.floor(area.scrollY() / m.lineHeight()));
    int last = map.atOrAbove((int) Math.floor((area.scrollY() + b.height()) / m.lineHeight()));
    return placedButtons(ed, map, first, last, m, b, area).stream()
        .filter(p -> p.cell().contains(at))
        .findFirst()
        .map(p -> ed.assist().inline().buttons().get(p.index()));
  }

  /**
   * The marker after the closed fold's header shown on row {@code row}: a pill, three characters
   * wide.
   */
  static Rect ellipsis(
      Rect b, Metrics m, Interaction.Area area, DisplayMap map, int row, TextMeasurer text) {
    var seg = segment(map, map.row(row));
    float left = b.x() + m.textLeft() - area.scrollX();
    float y = b.y() + top(map, row, m) - area.scrollY();
    float x0 = left + caretX(seg, seg.shown().length(), m, text) + m.advance() / 2;
    return new Rect(x0, y + m.lineHeight() * 0.2f, 3 * m.advance(), m.lineHeight() * 0.6f);
  }

  /**
   * Where the editor's {@link lotus.api.Ghost} is drawn: at its index, or after its line's text
   * when text that is not blank follows the index there; nothing while an input method composes,
   * past the text, or off screen.
   */
  private static Optional<Interaction.GhostText> ghost(
      Node.Editor<?> ed,
      TextEdit edit,
      DisplayMap map,
      int first,
      int last,
      Metrics m,
      Rect b,
      float left,
      Interaction.Area area,
      TextMeasurer text) {
    var g = ed.assist().ghost();
    if (g.isEmpty()
        || g.get().text().isEmpty()
        || edit.composing()
        || g.get().at() > edit.shown().length()) {
      return Optional.empty();
    }
    int at = g.get().at();
    var lines = map.lines();
    int end = lines.end(lines.lineOf(at));
    int from = edit.shown().subSequence(at, end).toString().isBlank() ? at : end;
    int row = map.rowOf(from);
    if (row < first || row > last || map.hidden(lines.lineOf(at))) {
      return Optional.empty();
    }
    float gx =
        from == end
            ? caretX(
                segment(map, map.row(row)), segment(map, map.row(row)).shown().length(), m, text)
            : x(map, row, from, m, text);
    return Optional.of(
        new Interaction.GhostText(
            left + gx, b.y() + top(map, row, m) - area.scrollY(), g.get().text(), g.get().color()));
  }

  // ---- diff bars --------------------------------------------------------------------------------

  /**
   * How wide a diff bar is and how far it sits from the gutter's left edge, and how wide and tall a
   * removal's triangle is.
   */
  static final float BAR_WIDTH = 4, BAR_INSET = 1, POINT_WIDTH = 6, POINT_HEIGHT = 9;

  /**
   * Whether {@code mark} lies beyond the text: a removal may sit just below the last line, a bar
   * may not.
   */
  private static boolean past(GutterMark mark, Lines lines) {
    return mark.point() ? mark.from() > lines.count() : mark.from() >= lines.count();
  }

  /**
   * A {@link lotus.api.GutterMark} as placed: where it is drawn and where a press counts as on it.
   *
   * @param index which mark of the editor's
   * @param drawn the bar, or for a point the small zone around the boundary
   * @param hit where a press or the pointer counts as on it: the gutter's room before the numbers,
   *     the bar's height
   * @param point lines were removed here and no block shows them: a triangle
   */
  record PlacedMark(int index, Rect drawn, Rect hit, boolean point) {}

  /**
   * The gutter's diff bars for text rows {@code first} to {@code last}: each {@link
   * lotus.api.GutterMark} as a bar at the gutter's left edge, from its first line's top to its last
   * line's bottom, taking in the rows of blocks that stand just above its first line (what it
   * removed, shown). It sits in the room the numbers leave ({@link #NUMBERS_BEFORE}), so the text
   * does not move when marks come and go. A mark past the text is dropped.
   */
  static List<PlacedMark> placedMarks(
      Node.Editor<?> ed,
      DisplayMap map,
      int first,
      int last,
      Metrics m,
      Rect b,
      Interaction.Area area) {
    var out = new ArrayList<PlacedMark>();
    if (m.gutter() <= 0) {
      return out;
    }
    var lines = map.lines();
    float x = b.x() + BAR_INSET;
    float reach = Math.max(BAR_INSET + POINT_WIDTH, NUMBERS_BEFORE * m.advance());
    var marks = ed.assist().gutterMarks();
    for (int k = 0; k < marks.size(); k++) {
      var mark = marks.get(k);
      if (past(mark, lines)) {
        continue;
      }
      int from = rowAbove(map, mark.from());
      int to =
          mark.point()
              ? from
              : Math.max(from + 1, rowAbove(map, Math.min(mark.to(), lines.count())));
      if (to < first || from > last + 1) {
        continue;
      }
      int above = map.top(from);
      for (var p : map.placed()) {
        if (map.spaces().get(p.index()).line() == mark.from()
            && p.top() + p.rows() == map.top(from)) {
          above = Math.min(above, p.top());
        }
      }
      float top = b.y() + above * m.lineHeight() - area.scrollY();
      boolean point = mark.point() && above == map.top(from);
      if (point) {
        float mid = b.y() + top(map, from, m) - area.scrollY();
        out.add(
            new PlacedMark(
                k,
                new Rect(x, mid - POINT_HEIGHT / 2, POINT_WIDTH, POINT_HEIGHT),
                new Rect(b.x(), mid - m.lineHeight() / 3, reach, m.lineHeight() * 2 / 3),
                true));
      } else {
        int bottom = mark.point() ? map.top(from) : map.top(to - 1) + 1;
        float height = (bottom - above) * m.lineHeight();
        out.add(
            new PlacedMark(
                k,
                new Rect(x, top, BAR_WIDTH, height),
                new Rect(b.x(), top, reach, height),
                false));
      }
    }
    return out;
  }

  /** The width of a mark in the minimap and in the lane at the editor's right edge. */
  static final float TICK = 4;

  /**
   * Without a minimap, the marks of the whole file in a lane at the editor's right edge, each where
   * its lines are in the file scaled to the editor's height, at least {@link #TICK} high: a change
   * shows before it is scrolled to.
   */
  static List<Interaction.Bar> lane(Node.Editor<?> ed, DisplayMap map, Rect b) {
    var marks = ed.assist().gutterMarks();
    if (marks.isEmpty()
        || miniArea(ed, b).isPresent()
        || map.screenRows() <= 0
        || b.height() <= 0) {
      return List.of();
    }
    var lines = map.lines();
    float scale = b.height() / Math.max(map.screenRows(), 1);
    var out = new ArrayList<Interaction.Bar>();
    for (var mark : marks) {
      if (past(mark, lines)) {
        continue;
      }
      int from = rowAbove(map, mark.from());
      int to = Math.max(from + 1, rowAbove(map, Math.min(mark.to(), lines.count())));
      float y = b.y() + map.top(from) * scale;
      float height =
          mark.point() ? TICK / 2 : Math.max(TICK, (map.top(to - 1) + 1 - map.top(from)) * scale);
      out.add(
          new Interaction.Bar(
              new Rect(b.right() - TICK - 1, Math.min(y, b.bottom() - height), TICK, height),
              mark.color(),
              false,
              false));
    }
    return out;
  }

  /** How much wider a bar is drawn under the pointer, when a press on it does something. */
  static final float BAR_HOT = 2;

  /** The bars as drawn: the one under the pointer wider, when the editor takes presses on them. */
  private static List<Interaction.Bar> bars(
      Node.Editor<?> ed,
      DisplayMap map,
      int first,
      int last,
      Metrics m,
      Rect b,
      Interaction.Area area,
      Optional<Point> pointer) {
    var out = new ArrayList<Interaction.Bar>();
    boolean pressable = ed.assist().inline().onGutterMark().isPresent();
    for (var p : placedMarks(ed, map, first, last, m, b, area)) {
      boolean hot = pressable && pointer.filter(p.hit()::contains).isPresent();
      var r = p.drawn();
      var drawn = hot && !p.point() ? new Rect(r.x(), r.y(), r.width() + BAR_HOT, r.height()) : r;
      out.add(
          new Interaction.Bar(
              drawn, ed.assist().gutterMarks().get(p.index()).color(), p.point(), hot));
    }
    return out;
  }

  /** The mark whose bar is under {@code at}, when the editor takes presses on its bars. */
  static Optional<GutterMark> markAt(
      Node.Editor<?> ed, Interaction.Area area, Metrics m, Rect b, Point at) {
    if (ed.assist().inline().onGutterMark().isEmpty()
        || m.gutter() <= 0
        || at.x() >= b.x() + m.gutter()) {
      return Optional.empty();
    }
    var map = map(area, m, b);
    int first = map.atOrAbove((int) Math.floor(area.scrollY() / m.lineHeight()));
    int last = map.atOrAbove((int) Math.floor((area.scrollY() + b.height()) / m.lineHeight()));
    return placedMarks(ed, map, first, last, m, b, area).stream()
        .filter(p -> p.hit().contains(at))
        .findFirst()
        .map(p -> ed.assist().gutterMarks().get(p.index()));
  }

  /**
   * The row whose top is line {@code line}'s top: its first row; past the last line, the row count.
   */
  private static int rowAbove(DisplayMap map, int line) {
    if (line >= map.lines().count()) {
      return map.rows();
    }
    return map.hidden(line) ? map.firstRow(line) + 1 : map.firstRow(line);
  }

  // ---- the minimap ------------------------------------------------------------------------------

  /** How wide the minimap is, how tall one of its lines, and how wide one character. */
  static final float MINI_WIDTH = 96, MINI_LINE = 2, MINI_CHAR = 1.25f;

  /** How many editors' miniatures are remembered, and the characters of the texts they keep. */
  static final int MINI_EDITORS = 32;

  static final long MINI_CHARS = 16_000_000;

  /**
   * How many rows of one editor's miniature are remembered: screens of it, and the scrolling
   * around.
   */
  static final int MINI_ROWS = 4096;

  /** A run of non-blank characters in a miniature row: its columns, and the colour of its text. */
  private record MiniRun(int start, int end, Optional<Color> color) {}

  /** A gutter mark as the miniature draws it: the rows it covers, its colour, whether a point. */
  private record MiniTick(int from, int to, Color color, boolean point) {}

  /**
   * A miniature row as it was worked out: its top among the file's rows, and its coloured words.
   */
  private record MiniRow(float top, List<MiniRun> runs) {}

  /**
   * What an editor's miniature showed: the rows worked out so far, and the gutter's marks as bars.
   * Kept while the {@link DisplayMap} it was made from is the same instance, which ties it to the
   * text, the folds, the wrap, the inline blocks and the inlays that made that map, and while the
   * highlighter and the strip's width are the same too; an edit or a resize makes a new map and
   * drops all of it.
   *
   * <p>The rows are bounded: {@link #MINI_ROWS} of them, the least recently shown dropped first, so
   * scrolling works a row out once and a long file costs a screen's rows, not the file's.
   */
  private static final class Mini {
    final DisplayMap map;
    final Highlighter highlighter;
    final int maxCols;
    final List<?> marks;
    final CharSequence text;
    final LinkedHashMap<Integer, MiniRow> rows = new LinkedHashMap<>(256, 0.75f, true);
    List<MiniTick> ticks;

    Mini(DisplayMap map, Highlighter highlighter, int maxCols, List<?> marks, CharSequence text) {
      this.map = map;
      this.highlighter = highlighter;
      this.maxCols = maxCols;
      this.marks = marks;
      this.text = text;
    }
  }

  /** The miniatures remembered, by editor, the least recently shown dropped past the bounds. */
  private static final LinkedHashMap<Object, Mini> MINIS = new LinkedHashMap<>(16, 0.75f, true);

  /** The minimap's strip, inside the editor's box, when the editor has one. */
  static Optional<Rect> miniArea(Node.Editor<?> ed, Rect b) {
    if (!ed.assist().minimap() || b.width() < MINI_WIDTH * 4) {
      return Optional.empty();
    }
    return Optional.of(new Rect(b.x() + b.width() - MINI_WIDTH, b.y(), MINI_WIDTH, b.height()));
  }

  /** The minimap's scale for a text of {@code map}'s rows in an editor of box {@code b}. */
  static MiniScale miniScale(DisplayMap map, Metrics m, Rect b) {
    return new MiniScale(map.screenRows(), b.height(), m.lineHeight());
  }

  /**
   * The minimap of {@code ed}, its miniature drawn {@code mini} further up than the scroll puts it
   * ({@link Interaction#miniOffset}).
   */
  private static Optional<Interaction.Minimap> minimap(
      NodeId id,
      Node.Editor<?> ed,
      DisplayMap map,
      Interaction.Area area,
      float mini,
      Metrics m,
      Rect b) {
    var strip = miniArea(ed, b);
    if (strip.isEmpty()) {
      return Optional.empty();
    }
    var a = strip.get();
    var scale = miniScale(map, m, b);
    float scroll = scale.shift(area.scrollY()) + mini;
    int first = map.atOrAbove((int) Math.floor(scroll / MINI_LINE));
    int last = map.atOrAbove((int) Math.ceil((scroll + a.height()) / MINI_LINE));
    int maxCols = (int) ((a.width() - 8) / MINI_CHAR);
    var worked = miniOf(id, ed, map, maxCols);
    var colours = miniColours(id, worked, map, first, last);
    var blocks = new ArrayList<Interaction.Block>();
    for (int i = first; i <= last; i++) {
      var row = miniRow(worked, map, i, maxCols, colours);
      float y = a.y() + row.top() * MINI_LINE - scroll;
      for (var run : row.runs()) {
        blocks.add(
            new Interaction.Block(
                new Rect(
                    a.x() + 4 + run.start() * MINI_CHAR,
                    y,
                    (run.end() - run.start()) * MINI_CHAR,
                    MINI_LINE * 0.75f),
                run.color()));
      }
    }
    var ticks = new ArrayList<Interaction.Bar>();
    for (var tick : miniTicks(worked, map, ed)) {
      float y = a.y() + map.top(tick.from()) * MINI_LINE - scroll;
      float height =
          tick.point() ? 1.5f : (map.top(tick.to() - 1) + 1 - map.top(tick.from())) * MINI_LINE;
      ticks.add(
          new Interaction.Bar(
              new Rect(a.x() + 1, y, TICK, Math.max(height, 2)),
              tick.color(),
              tick.point(),
              false));
    }
    return Optional.of(
        new Interaction.Minimap(
            a,
            blocks,
            new Rect(
                a.x(), a.y() + scale.bandTop(area.scrollY()) - mini, a.width(), scale.bandHeight()),
            ticks));
  }

  /**
   * The miniature of {@code ed} as {@code map} makes it {@code maxCols} columns wide: the one
   * remembered when nothing it was made from changed, else a new, empty one.
   */
  private static Mini miniOf(Object editor, Node.Editor<?> ed, DisplayMap map, int maxCols) {
    var marks = ed.assist().gutterMarks();
    synchronized (MINIS) {
      var kept = MINIS.get(editor);
      if (kept != null
          && kept.map == map
          && kept.highlighter == ed.highlighter()
          && kept.maxCols == maxCols
          && kept.marks.equals(marks)) {
        return kept;
      }
      var made = new Mini(map, ed.highlighter(), maxCols, List.copyOf(marks), ed.text());
      MINIS.put(editor, made);
      long chars = 0;
      for (var m : MINIS.values()) {
        chars += m.text.length();
      }
      var it = MINIS.values().iterator();
      while ((MINIS.size() > MINI_EDITORS || chars > MINI_CHARS) && MINIS.size() > 1) {
        chars -= it.next().text.length();
        it.remove();
      }
      return made;
    }
  }

  /**
   * Forgets every remembered miniature: what a frame keeps must change its cost, not its picture.
   */
  static void forgetMinis() {
    synchronized (MINIS) {
      MINIS.clear();
    }
  }

  /** How many miniatures are remembered now. For tests. */
  static int rememberedMinis() {
    synchronized (MINIS) {
      return MINIS.size();
    }
  }

  /**
   * The key of an editor's miniature in {@link Highlights}: one for the editor, not for the
   * miniature an edit replaces, so the line states above an edit are kept and a key typed far down
   * a long file colours from the edited line, not from the top.
   */
  private record MiniLines(Object editor) {}

  /**
   * The colours of the lines of rows {@code first..last} that {@code mini} has not worked out yet,
   * asked of {@link Highlights} at once.
   */
  private static MiniColours miniColours(
      Object editor, Mini mini, DisplayMap map, int first, int last) {
    var key = new MiniLines(editor);
    if (mini.highlighter == Highlighter.NONE) {
      return new MiniColours(key, mini.highlighter, map.lines(), 0, List.of());
    }
    int from = -1;
    int to = -1;
    synchronized (mini) {
      for (int i = first; i <= last; i++) {
        if (!mini.rows.containsKey(i)) {
          from = from < 0 ? i : from;
          to = i;
        }
      }
    }
    if (from < 0) {
      return new MiniColours(key, mini.highlighter, map.lines(), 0, List.of());
    }
    int line = map.row(from).line();
    return new MiniColours(
        key,
        mini.highlighter,
        map.lines(),
        line,
        Highlights.rows(key, mini.highlighter, map.lines(), line, map.row(to).line()));
  }

  /**
   * The colours of lines {@code first} on, as {@link Highlights#rows} gave them for an editor's
   * miniature ({@code key}); a line outside them is asked for alone.
   */
  private record MiniColours(
      MiniLines key, Highlighter highlighter, Lines text, int first, List<Highlighter.Line> lines) {
    List<Highlighter.Token> of(int line) {
      int at = line - first;
      if (at >= 0 && at < lines.size()) {
        return lines.get(at).tokens();
      }
      var alone = Highlights.rows(key, highlighter, text, line, line);
      return alone.isEmpty() ? List.of() : alone.getFirst().tokens();
    }
  }

  /**
   * Row {@code i} of {@code mini}: the one it kept, else the row worked out now, coloured from
   * {@code colours}, and kept, dropping the least recently shown past {@link #MINI_ROWS}.
   */
  private static MiniRow miniRow(
      Mini mini, DisplayMap map, int i, int maxCols, MiniColours colours) {
    synchronized (mini) {
      var kept = mini.rows.get(i);
      if (kept != null) {
        return kept;
      }
      var row = map.row(i);
      var seg = plain(map, row);
      var raw = seg.shown();
      var cut =
          new Segment(
              seg.raw(),
              seg.base(),
              seg.from(),
              raw.substring(0, Math.min(raw.length(), maxCols)),
              seg.tabs());
      var made = new MiniRow(map.top(i), miniRuns(colours.of(row.line()), cut, raw, maxCols));
      mini.rows.put(i, made);
      if (mini.rows.size() > MINI_ROWS) {
        var it = mini.rows.values().iterator();
        it.next();
        it.remove();
      }
      return made;
    }
  }

  /**
   * The runs of non-blank characters of {@code raw}'s first {@code maxCols} columns, each with the
   * colour {@code tokens} give the column it starts at: one block per word, as the miniature draws
   * it. The tokens are sorted, so one walk answers every word.
   */
  private static List<MiniRun> miniRuns(
      List<Highlighter.Token> tokens, Segment seg, String raw, int maxCols) {
    var runs = rowRuns(tokens, seg);
    var out = new ArrayList<MiniRun>();
    int col = 0;
    int k = 0;
    while (col < raw.length() && col < maxCols) {
      while (col < raw.length() && Character.isWhitespace(raw.charAt(col))) {
        col++;
      }
      int start = col;
      while (col < raw.length() && !Character.isWhitespace(raw.charAt(col))) {
        col++;
      }
      if (col > start && start < maxCols) {
        while (k < runs.size() && runs.get(k).end() <= start) {
          k++;
        }
        var color =
            k < runs.size() && runs.get(k).start() <= start
                ? runs.get(k).style().color()
                : Optional.<Color>empty();
        out.add(new MiniRun(start, Math.min(col, maxCols), color));
      }
    }
    return out;
  }

  /** The gutter's marks as the miniature draws them, worked out once per miniature. */
  private static List<MiniTick> miniTicks(Mini mini, DisplayMap map, Node.Editor<?> ed) {
    synchronized (mini) {
      if (mini.ticks == null) {
        var lines = map.lines();
        var out = new ArrayList<MiniTick>();
        for (var mark : ed.assist().gutterMarks()) {
          if (past(mark, lines)) {
            continue;
          }
          int from = rowAbove(map, mark.from());
          int to = Math.max(from + 1, rowAbove(map, Math.min(mark.to(), lines.count())));
          out.add(new MiniTick(from, to, mark.color(), mark.point()));
        }
        mini.ticks = List.copyOf(out);
      }
      return mini.ticks;
    }
  }

  /** Where the caret of {@code area} is drawn in {@code box}, whether or not it blinks on now. */
  static Rect caretRect(
      LayoutBox<?> box, Node.Editor<?> ed, Interaction.Area area, TextMeasurer text) {
    var edit = area.edit();
    var m = metrics(ed, Lines.of(edit.shown()).count(), text);
    var b = box.bounds();
    var map = map(area, m, b);
    int at = edit.shownCaret();
    int row = map.rowOf(at);
    return new Rect(
        b.x() + m.textLeft() - area.scrollX() + x(map, row, at, m, text),
        b.y() + top(map, row, m) - area.scrollY(),
        Interaction.CARET_WIDTH,
        m.lineHeight());
  }

  /** The fold marker's place in the gutter of row {@code row}, when the editor folds. */
  static Optional<Rect> foldMarker(
      DisplayMap map, Metrics m, Rect b, Interaction.Area area, int row) {
    if (m.foldColumn() <= 0) {
      return Optional.empty();
    }
    return Optional.of(
        new Rect(
            b.x() + m.gutter() - m.foldColumn(),
            b.y() + top(map, row, m) - area.scrollY(),
            m.foldColumn(),
            m.lineHeight()));
  }

  /** How far to look for a non-blank line around a blank one, for its guides. */
  private static final int GUIDE_REACH = 200;

  /**
   * The display columns of line {@code i}'s indent; a blank line takes the lesser indent of the
   * nearest non-blank lines around it, so guides run on through the gaps inside a block.
   */
  static int guideDepth(Lines lines, int i) {
    int own = indentColumns(lines.line(i));
    if (own >= 0) {
      return own;
    }
    int up = 0;
    for (int j = i - 1; j >= Math.max(0, i - GUIDE_REACH); j--) {
      int d = indentColumns(lines.line(j));
      if (d >= 0) {
        up = d;
        break;
      }
    }
    int down = 0;
    for (int j = i + 1; j < Math.min(lines.count(), i + GUIDE_REACH); j++) {
      int d = indentColumns(lines.line(j));
      if (d >= 0) {
        down = d;
        break;
      }
    }
    return Math.min(up, down);
  }

  /** The display columns of {@code line}'s leading spaces and tabs, or -1 when it is blank. */
  private static int indentColumns(String line) {
    var expanded = Lines.expand(line);
    int n = 0;
    while (n < expanded.length() && expanded.charAt(n) == ' ') {
      n++;
    }
    return n == expanded.length() ? -1 : n;
  }

  /**
   * Rectangles covering {@code [from, to)} on the visible rows; selections reach past line ends.
   */
  private static void spans(
      DisplayMap map,
      int from,
      int to,
      int first,
      int last,
      Metrics m,
      Rect b,
      Interaction.Area area,
      TextMeasurer text,
      List<Rect> out,
      boolean pastEnd) {
    int a = Math.max(map.rowOf(from), first);
    int z = Math.min(map.rowOf(to), last);
    float left = b.x() + m.textLeft() - area.scrollX();
    var lines = map.lines();
    for (int row = a; row <= z; row++) {
      var r = map.row(row);
      int s = Math.max(from, r.start());
      int e = Math.min(to, r.end());
      if (e < s) {
        continue;
      }
      float x0 = x(map, row, s, m, text);
      float x1 = x(map, row, e, m, text);
      if (pastEnd && to > r.end() && r.end() == lines.end(r.line())) {
        x1 += m.advance() / 2; // a selected line break shows as a sliver past the line's end
      }
      if (x1 > x0) {
        out.add(
            new Rect(
                left + x0, b.y() + top(map, row, m) - area.scrollY(), x1 - x0, m.lineHeight()));
      }
    }
  }
}
