package lotus.core;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Node;
import lotus.api.Style;

/**
 * The selection of rendered text ({@link Style#selectable}) worked out on a placed frame: which
 * texts can be selected, the character under a point, the text a selection copies, and the
 * rectangles it lights up. Pure.
 *
 * <p>A text is selectable when the nearest node around it (itself included) that sets {@link
 * Style#selectable} says so. Selectable texts are taken in tree order, which is the order they are
 * drawn and read in.
 *
 * <p>Laws (see {@code TextSelectionsLawsTest}): a selection over the whole of one text copies its
 * content; a selection copies the same text whichever end it was dragged from; a selection from the
 * start of the first of a row of word texts to the end of the last copies them joined, on one line
 * or across the lines of a row that wraps; a double click selects the same word, and a triple click
 * the same paragraph, however the paragraph is cut into texts.
 */
final class TextSelections {

  /**
   * How much wider than its box a text is laid out when drawn: the painter's allowance for float
   * error.
   */
  static final float SLACK = 0.5f;

  private static final List<Integer> ONE_LINE = List.of(0);

  private TextSelections() {}

  /**
   * A selectable text as placed.
   *
   * @param id where it is in the tree
   * @param box its node, whose content is a {@link Node.Text}
   * @param dx how far left of its laid-out place it stands on screen (the scroll offsets around it)
   * @param dy how far above its laid-out place it stands on screen
   * @param flow the row that wraps ({@link Style#wraps}) it flows in, or {@code id} when it flows
   *     in none: texts of one flow continue each other across its line breaks
   */
  record Piece(NodeId id, LayoutBox<?> box, float dx, float dy, NodeId flow) {

    Piece {
      if (!(box.content() instanceof Node.Text<?>)) {
        throw new IllegalArgumentException("a piece is a text, got " + box.content());
      }
    }

    /** A piece in no flow. */
    Piece(NodeId id, LayoutBox<?> box, float dx, float dy) {
      this(id, box, dx, dy, id);
    }

    /** A piece at its laid-out place, in no flow. */
    Piece(NodeId id, LayoutBox<?> box) {
      this(id, box, 0, 0);
    }

    String content() {
      return text().content();
    }

    /** The spec it is laid out with: one line when it keeps its end, as layout does. */
    TextSpec spec() {
      var spec = TextSpec.of(text().style());
      return text().style().keepEnd().orElse(false) ? spec.singleLine() : spec;
    }

    /** Where it stands on screen. */
    Rect bounds() {
      var r = box.bounds();
      return dx == 0 && dy == 0 ? r : new Rect(r.x() - dx, r.y() - dy, r.width(), r.height());
    }

    private Node.Text<?> text() {
      return (Node.Text<?>) box.content();
    }
  }

  /**
   * The selected characters {@code [from, to)} of one text, never empty.
   *
   * @param piece the text
   * @param from the first selected index
   * @param to the index after the last
   */
  record Part(Piece piece, int from, int to) {}

  /** Every selectable text of {@code placed}, in tree order. */
  static List<Piece> pieces(Measured<?> placed) {
    var out = new ArrayList<Piece>();
    walk(placed.root(), NodeId.ROOT, false, null, placed.offsets(), 0, 0, out);
    return out;
  }

  private static void walk(
      LayoutBox<?> box,
      NodeId id,
      boolean inherited,
      NodeId flow,
      Offsets offsets,
      float dx,
      float dy,
      List<Piece> out) {
    boolean on = styleOf(box.content()).selectable().orElse(inherited);
    if (on && box.content() instanceof Node.Text<?>) {
      out.add(new Piece(id, box, dx, dy, flow == null ? id : flow));
    }
    var inner =
        box.content() instanceof Node.Box<?> b && b.style().wraps().orElse(false) ? id : flow;
    var children = box.children();
    float innerX = dx + offsets.x(box);
    float innerY = dy + offsets.y(box);
    for (int i = 0; i < children.size(); i++) {
      var child = children.get(i);
      walk(child, id.child(Scrolling.step(child, i)), on, inner, offsets, innerX, innerY, out);
    }
  }

  /**
   * Whether the deepest node of {@code path} (root first) is in selectable text: the nearest node
   * that says decides.
   */
  static boolean selectable(List<? extends LayoutBox<?>> path) {
    for (int i = path.size() - 1; i >= 0; i--) {
      var own = styleOf(path.get(i).content()).selectable();
      if (own.isPresent()) {
        return own.get();
      }
    }
    return false;
  }

  private static Style styleOf(Node<?> node) {
    return switch (node) {
      case Node.Box<?> b -> b.style();
      case Node.Text<?> t -> t.style();
      default -> Style.empty();
    };
  }

  /**
   * Where a selection pressed at {@code at} begins: the character under the pointer when it is on a
   * selectable text, else, inside a box that makes its text selectable, the nearest place ({@link
   * #markAt}); empty elsewhere.
   */
  static Optional<TextSelection.Mark> pressAt(Measured<?> placed, Point at, TextMeasurer text) {
    var hit = FocusTree.at(placed, at);
    if (hit.isEmpty() || !selectable(hit.get().path())) {
      return Optional.empty();
    }
    if (hit.get().box().content() instanceof Node.Text<?>) {
      var path = hit.get().path();
      var shift = placed.offsets().shift(path, path.size() - 1);
      var piece = new Piece(hit.get().id(), hit.get().box(), shift[0], shift[1]);
      return Optional.of(new TextSelection.Mark(piece.id(), indexIn(piece, at, text)));
    }
    var pieces = pieces(placed);
    return pieces.isEmpty() ? Optional.empty() : Optional.of(markAt(pieces, at, text));
  }

  /**
   * The place in {@code pieces} (not empty) the pointer at {@code at} reaches, as a drag selects:
   * the character under it on a text; else on the row of texts the pointer is level with, the last
   * that starts left of it (the first when the pointer is left of them all), at the pointer's
   * height; else the end of the last text above it; else the start of the first text.
   */
  static TextSelection.Mark markAt(List<Piece> pieces, Point at, TextMeasurer text) {
    Piece inside = null;
    Piece row = null;
    Piece rowFirst = null;
    Piece above = null;
    for (var p : pieces) {
      var r = p.bounds();
      if (r.contains(at)) {
        inside = p; // the last drawn is on top
      } else if (at.y() >= r.y() && at.y() < r.bottom()) {
        if (rowFirst == null) {
          rowFirst = p;
        }
        if (r.x() <= at.x()) {
          row = p;
        }
      } else if (r.bottom() <= at.y()) {
        above = p;
      }
    }
    var level = inside != null ? inside : row != null ? row : rowFirst;
    if (level != null) {
      return new TextSelection.Mark(level.id(), indexIn(level, at, text));
    }
    if (above != null) {
      return new TextSelection.Mark(above.id(), above.content().length());
    }
    return new TextSelection.Mark(pieces.getFirst().id(), 0);
  }

  /**
   * Where each line of {@code p} begins, as it is drawn: one line, without asking the measurer to
   * break it, when it holds no line break and fits its box.
   */
  static List<Integer> lines(Piece p, TextMeasurer text) {
    var content = p.content();
    if (content.indexOf('\n') < 0
        && text.measure(content, p.spec().singleLine(), Float.POSITIVE_INFINITY).width()
            <= p.bounds().width() + SLACK) {
      return ONE_LINE;
    }
    var starts = text.lineStarts(content, p.spec(), p.bounds().width());
    return starts.isEmpty() ? ONE_LINE : starts;
  }

  /** The end of line {@code line} of {@code content}, without its line break. */
  private static int lineEnd(String content, List<Integer> starts, int line) {
    int end = line + 1 < starts.size() ? starts.get(line + 1) : content.length();
    while (end > starts.get(line)
        && (content.charAt(end - 1) == '\n' || content.charAt(end - 1) == '\r')) {
      end--;
    }
    return end;
  }

  /**
   * The index of {@code p} nearest {@code at}: on the line at the pointer's height (the first above
   * the text, the last below it), the caret position nearest the pointer's x.
   */
  static int indexIn(Piece p, Point at, TextMeasurer text) {
    var starts = lines(p, text);
    var r = p.bounds();
    int n = starts.size();
    int line =
        n == 1 || r.height() <= 0
            ? 0
            : Math.clamp((long) Math.floor((at.y() - r.y()) / (r.height() / n)), 0, n - 1);
    int start = starts.get(line);
    int end = lineEnd(p.content(), starts, line);
    return start
        + text.indexAt(p.content().substring(start, end), p.spec().singleLine(), at.x() - r.x());
  }

  /**
   * The parts of {@code pieces} that {@code selection} holds, in order; none when one of its texts
   * is gone.
   */
  static List<Part> parts(List<Piece> pieces, TextSelection selection) {
    int a = indexOf(pieces, selection.anchor().text());
    int f = indexOf(pieces, selection.focus().text());
    if (a < 0 || f < 0) {
      return List.of();
    }
    int ai = Math.min(selection.anchor().index(), pieces.get(a).content().length());
    int fi = Math.min(selection.focus().index(), pieces.get(f).content().length());
    boolean forward = a < f || (a == f && ai <= fi);
    int first = forward ? a : f;
    int last = forward ? f : a;
    int firstIndex = forward ? ai : fi;
    int lastIndex = forward ? fi : ai;
    var out = new ArrayList<Part>();
    for (int i = first; i <= last; i++) {
      var p = pieces.get(i);
      int from = i == first ? firstIndex : 0;
      int to = i == last ? lastIndex : p.content().length();
      if (to > from) {
        out.add(new Part(p, from, to));
      }
    }
    return out;
  }

  private static int indexOf(List<Piece> pieces, NodeId id) {
    for (int i = 0; i < pieces.size(); i++) {
      if (pieces.get(i).id().equals(id)) {
        return i;
      }
    }
    return -1;
  }

  /**
   * The text {@code parts} copy: each part's characters in order; between two, nothing when the
   * first ends in white space, the two flow in one wrapping row (its line breaks are not the
   * text's) or sit on one line (their boxes overlap in height), else a line break.
   */
  static String copied(List<Part> parts) {
    var out = new StringBuilder();
    Part before = null;
    for (var part : parts) {
      var piece = part.piece().content().substring(part.from(), part.to());
      if (before != null
          && !Character.isWhitespace(out.charAt(out.length() - 1))
          && !before.piece().flow().equals(part.piece().flow())
          && !level(before.piece().bounds(), part.piece().bounds())) {
        out.append('\n');
      }
      out.append(piece);
      before = part;
    }
    return out.toString();
  }

  /** Whether {@code a} and {@code b} overlap in height: on one visual line. */
  private static boolean level(Rect a, Rect b) {
    return a.y() < b.bottom() && b.y() < a.bottom();
  }

  /**
   * The rectangles {@code part} lights up: one per line it touches, from its first character to its
   * last.
   */
  static List<Rect> rects(Part part, TextMeasurer text) {
    var p = part.piece();
    var content = p.content();
    var starts = lines(p, text);
    var r = p.bounds();
    int n = starts.size();
    float lineHeight = r.height() / n;
    var spec = p.spec().singleLine();
    var out = new ArrayList<Rect>(n);
    for (int line = 0; line < n; line++) {
      int start = starts.get(line);
      int end = lineEnd(content, starts, line);
      int from = Math.max(part.from(), start);
      int to = Math.min(part.to(), end);
      if (to <= from) {
        continue;
      }
      var shown = content.substring(start, end);
      float left = from == start ? 0 : text.caretX(shown, spec, from - start);
      float right =
          to == end
              ? text.measure(shown, spec, Float.POSITIVE_INFINITY).width()
              : text.caretX(shown, spec, to - start);
      if (right > left) {
        out.add(new Rect(r.x() + left, r.y() + line * lineHeight, right - left, lineHeight));
      }
    }
    return out;
  }

  /**
   * What {@code selection} lights up on the texts of {@code placed} inside the window, by node,
   * where each text was laid out (the painter moves them with the scroll around them).
   */
  static Map<LayoutBox<?>, List<Rect>> highlights(
      Measured<?> placed, TextSelection selection, TextMeasurer text) {
    var window = placed.root().bounds();
    var out = new IdentityHashMap<LayoutBox<?>, List<Rect>>();
    for (var part : parts(pieces(placed), selection)) {
      var r = part.piece().bounds();
      if (r.right() < window.x()
          || r.x() > window.right()
          || r.bottom() < window.y()
          || r.y() > window.bottom()) {
        continue; // off screen: not drawn, so not measured
      }
      var rects = rects(part, text);
      if (!rects.isEmpty()) {
        var p = part.piece();
        out.put(
            p.box(),
            p.dx() == 0 && p.dy() == 0
                ? rects
                : rects.stream()
                    .map(q -> new Rect(q.x() + p.dx(), q.y() + p.dy(), q.width(), q.height()))
                    .toList());
      }
    }
    return out;
  }

  /**
   * The texts of the paragraph {@code hit} is in, in order: those of the nearest row that wraps
   * ({@link Style#wraps}) around it when it sets no gap, as a paragraph of words does (its texts
   * continue each other; a row that wraps with a gap holds chips, each text its own), else {@code
   * hit} alone when it is a text; none when it is neither or is not selectable. Visits that row
   * only.
   */
  static List<Piece> paragraph(Measured<?> placed, FocusTree.Target<?> hit) {
    var path = hit.path();
    if (!selectable(path)) {
      return List.of();
    }
    var id = hit.id();
    for (int i = path.size() - 1; i >= 0; i--, id = id.parent()) {
      if (path.get(i).content() instanceof Node.Box<?> b && b.style().wraps().orElse(false)) {
        if (b.style().gap().orElse(0) > 0) {
          break;
        }
        var shift = placed.offsets().shift(path, i);
        var out = new ArrayList<Piece>();
        walk(
            path.get(i),
            id,
            selectable(path.subList(0, i)),
            null,
            placed.offsets(),
            shift[0],
            shift[1],
            out);
        return out;
      }
    }
    if (!(hit.box().content() instanceof Node.Text<?>)) {
      return List.of();
    }
    var shift = placed.offsets().shift(path, path.size() - 1);
    return List.of(new Piece(hit.id(), hit.box(), shift[0], shift[1]));
  }

  /**
   * What the press at {@code at} on {@code hit} selects when it is the {@code count}th in a row (2
   * or more): the word under the pointer for the second, the whole paragraph from the third on;
   * nothing where no selectable paragraph is ({@link #paragraph}). {@code pressed} is where the
   * press begins ({@link #pressAt}): kept when it is on the paragraph, so its text is measured
   * once; beside the paragraph's texts (a code span's padding, the room after a line's last word)
   * the place is the nearest one of the paragraph, as a drag reaches it ({@link #markAt}).
   */
  static Optional<TextSelection> clicked(
      Measured<?> placed,
      FocusTree.Target<?> hit,
      Point at,
      TextSelection.Mark pressed,
      int count,
      TextMeasurer text) {
    var pieces = paragraph(placed, hit);
    if (pieces.isEmpty()) {
      return Optional.empty();
    }
    if (count > 2) {
      return Optional.of(whole(pieces));
    }
    var mark = indexOf(pieces, pressed.text()) >= 0 ? pressed : markAt(pieces, at, text);
    return Optional.of(word(pieces, mark));
  }

  /**
   * The word (or run of spaces or punctuation) around {@code mark} in the paragraph {@code pieces}
   * (not empty, {@code mark} on one of them), read as one text: a double click. A word cut across
   * texts is selected whole.
   */
  static TextSelection word(List<Piece> pieces, TextSelection.Mark mark) {
    var joined = new StringBuilder();
    int at = -1;
    for (var p : pieces) {
      if (at < 0 && p.id().equals(mark.text())) {
        at = joined.length() + Math.clamp(mark.index(), 0, p.content().length());
      }
      joined.append(p.content());
    }
    if (at < 0) {
      throw new IllegalArgumentException("the mark is on none of the paragraph's texts: " + mark);
    }
    var range = Graphemes.wordAt(joined.toString(), at);
    return new TextSelection(start(pieces, range[0]), end(pieces, range[1]));
  }

  /** All of the paragraph {@code pieces} (not empty): a triple click. */
  static TextSelection whole(List<Piece> pieces) {
    return new TextSelection(
        new TextSelection.Mark(pieces.getFirst().id(), 0),
        new TextSelection.Mark(pieces.getLast().id(), pieces.getLast().content().length()));
  }

  /** Where the character at {@code offset} of the joined {@code pieces} is: a selection's start. */
  private static TextSelection.Mark start(List<Piece> pieces, int offset) {
    int before = 0;
    for (var p : pieces) {
      int length = p.content().length();
      if (offset < before + length) {
        return new TextSelection.Mark(p.id(), offset - before);
      }
      before += length;
    }
    return new TextSelection.Mark(pieces.getLast().id(), pieces.getLast().content().length());
  }

  /** Where the joined {@code pieces} reach {@code offset}: a selection's end. */
  private static TextSelection.Mark end(List<Piece> pieces, int offset) {
    int before = 0;
    for (var p : pieces) {
      int length = p.content().length();
      if (offset <= before + length) {
        return new TextSelection.Mark(p.id(), offset - before);
      }
      before += length;
    }
    return new TextSelection.Mark(pieces.getLast().id(), pieces.getLast().content().length());
  }

  /**
   * {@code sweep} on a new frame: kept while its texts are still there and selectable, with indices
   * past a text's end brought back to it; dropped otherwise. The same instance when nothing
   * changed.
   */
  static Interaction.Sweep kept(Interaction.Sweep sweep, Measured<?> placed) {
    return switch (sweep) {
      case Interaction.Sweep.Still(var selection) when selection.isEmpty() -> sweep;
      case Interaction.Sweep.Still(var selection) ->
          kept(selection.get(), placed)
              .<Interaction.Sweep>map(s ->
                  s.equals(selection.get()) ? sweep : new Interaction.Sweep.Still(Optional.of(s)))
              .orElse(Interaction.Sweep.NONE);
      case Interaction.Sweep.Armed(var origin, var anchor) ->
          kept(anchor, placed)
              .<Interaction.Sweep>map(
                  m -> m.equals(anchor) ? sweep : new Interaction.Sweep.Armed(origin, m))
              .orElse(Interaction.Sweep.NONE);
      case Interaction.Sweep.Sweeping(var range) ->
          kept(range, placed)
              .<Interaction.Sweep>map(
                  s -> s.equals(range) ? sweep : new Interaction.Sweep.Sweeping(s))
              .orElse(Interaction.Sweep.NONE);
    };
  }

  private static Optional<TextSelection> kept(TextSelection selection, Measured<?> placed) {
    var anchor = kept(selection.anchor(), placed);
    var focus = kept(selection.focus(), placed);
    if (anchor.isEmpty() || focus.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(
        anchor.get().equals(selection.anchor()) && focus.get().equals(selection.focus())
            ? selection
            : new TextSelection(anchor.get(), focus.get()));
  }

  private static Optional<TextSelection.Mark> kept(TextSelection.Mark mark, Measured<?> placed) {
    return FocusTree.find(placed, mark.text())
        .filter(t -> t.box().content() instanceof Node.Text<?> && selectable(t.path()))
        .map(t -> {
          int length = ((Node.Text<?>) t.box().content()).content().length();
          return mark.index() <= length ? mark : new TextSelection.Mark(mark.text(), length);
        });
  }
}
