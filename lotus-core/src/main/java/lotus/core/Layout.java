package lotus.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Drawing;
import lotus.api.Insets;
import lotus.api.Key;
import lotus.api.Node;
import lotus.api.ScrollAnchor;
import lotus.api.Style;

/**
 * The layout phase: places a node tree in a viewport. A subset of flexbox driven by available
 * width, so text can wrap.
 *
 * <ul>
 *   <li>The root fills the viewport. Width flows down: a box hands its children its content width
 *       (its width minus padding); text wraps to the width it is given.
 *   <li>A {@link Node.Box} lays its children out along its {@link Axis}, inside its padding, with
 *       its gap between adjacent children.
 *   <li>Each child starts at its natural main-axis size: in a row its unwrapped width, in a column
 *       its height at the width it gets. When there is free space, children with a {@code grow}
 *       (every {@link Node.Spacer}, and any node whose style sets {@code grow}) share it in
 *       proportion to their grow.
 *   <li>When a row's children overflow it, every child without a fixed width shrinks in proportion
 *       to its natural width, as CSS {@code flex-shrink: 1} does, but never below its min-content
 *       width (its longest unbreakable run, see {@link #minWidth}). Text then wraps to the width it
 *       is left. A child that reaches its min-content width stops there and the rest shrink
 *       further; if they all stop, the row overflows. In a column, only growers give space back,
 *       never below zero.
 *   <li>A child with a fixed width and a {@link Style#shrinkTo} gives width back like the others,
 *       down to that width, which is also all it counts for when an enclosing row works out its own
 *       minimum; a fixed width alone never shrinks. In a column, a child with a fixed height and a
 *       {@code shrinkTo} gives height back, down to that height, once the growers have given theirs
 *       and the column still overflows.
 *   <li>Children with a {@link Style#giveUp give-up rank} lose their width before the rest, highest
 *       rank first: each shrinks to its min-content width and, if the row still overflows, to
 *       nothing (so a ranked child adds nothing to its row's own min-content width). A text that
 *       {@link Style#keepEnd keeps its end} is cut at its start, behind an ellipsis, to the width
 *       it is left (see {@link #keepEnd}).
 *   <li>On the cross axis, {@link Align#STRETCH} (the default) gives every child without a fixed
 *       cross size the full content size, capped by its {@code maxWidth}; {@code START}, {@code
 *       CENTER} and {@code END} keep the child's natural size and position it.
 *   <li>A row whose style {@link Style#wraps wraps} flows its children onto further lines when they
 *       do not fit, each child at its natural width (at most the row's), see {@link Style#wraps}.
 *   <li>A fixed {@code width} or {@code height} replaces the natural one (padding included); {@code
 *       maxWidth} caps the width and {@code maxHeight} the height.
 *   <li>A {@link Node.Picture} wants its pixel size, scaled down to the width it gets, and keeps
 *       its proportions when only one of {@code width} and {@code height} is set; {@link #fit} says
 *       where in its box it is drawn.
 * </ul>
 *
 * <p>Pure: the same tree, viewport and measurer always give an equal {@link Measured}.
 */
public final class Layout {

  private static final float UNBOUNDED = Float.POSITIVE_INFINITY;
  private static final float EPSILON = 0.001f;

  /** What a bind that reached layout throws: {@link Binds#resolve} replaces every bind first. */
  static IllegalStateException unresolved() {
    return new IllegalStateException(
        "a bind reached layout: resolve the tree's binds first (Binds.resolve)");
  }

  private Layout() {}

  /** Places {@code root} in {@code viewport}. */
  public static <M> Measured<M> measure(Node<M> root, Size viewport, TextMeasurer text) {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(viewport, "viewport");
    Objects.requireNonNull(text, "text");
    var pass = settled(root, viewport, text, null, Windows.NONE);
    return new Measured<>(viewport, pass.root, null, pass.placed);
  }

  /**
   * Places {@code root} in {@code viewport}, taking from {@code previous} what it found for the
   * nodes both trees share: a node that is the same instance keeps its sizes, and its placed box
   * when it is placed in the same rectangle. A view that hands back the same node for an unchanged
   * part (a memo, {@code Ui.lazy}) has it laid out once. Law ({@code LayoutReuseLawsTest}): equal
   * to {@link #measure(Node, Size, TextMeasurer)} whatever {@code previous} is.
   */
  public static <M> Measured<M> measure(
      Node<M> root, Size viewport, TextMeasurer text, Measured<M> previous) {
    return measure(root, viewport, text, previous, Windows.NONE);
  }

  /**
   * {@link #measure(Node, Size, TextMeasurer, Measured)} with each windowed column ({@link
   * Style#windowed}) giving boxes only to the children near what its scrolling box shows for {@code
   * windows}: those within one height of the scrolling box above and below it, and those on the way
   * from there to a child that asks to be revealed ({@link Style#reveal}), so the runtime can
   * scroll to it. Laws ({@code WindowedLayoutLawsTest}): a child that has a box has the box the
   * column would give it unwindowed; the children with boxes are a run that holds every child the
   * scrolling box shows and the first that asks to be revealed; and the column is as tall as it
   * would be unwindowed.
   */
  public static <M> Measured<M> measure(
      Node<M> root, Size viewport, TextMeasurer text, Measured<M> previous, Windows windows) {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(viewport, "viewport");
    Objects.requireNonNull(text, "text");
    Objects.requireNonNull(windows, "windows");
    var prior = previous == null ? null : previous.answers();
    var pass =
        settled(
            root, viewport, text, prior != null && prior.text() == text ? prior : null, windows);
    return new Measured<>(viewport, pass.root, pass.answers(), pass.placed);
  }

  /** How many times one layout may lay a tree out again while its lazy columns settle. */
  private static final int ROUNDS = 8;

  /**
   * The tree laid out, again from what the last run found while a lazy column ({@link Style#lazy})
   * found its rows taller or shorter than it had told its parent: the rows it drew are measured
   * now, so the next run tells the right height. Two runs, mostly; at most {@link #ROUNDS}.
   */
  private static <M> Pass<M> settled(
      Node<M> root, Size viewport, TextMeasurer text, Answers<M> prior, Windows windows) {
    var before = prior;
    for (int round = 1; ; round++) {
      var pass = new Pass<M>(text, before, windows);
      pass.root = pass.arrange(root, Rect.of(viewport), null, 0);
      if (!pass.unsettled || round == ROUNDS) {
        return pass;
      }
      before = pass.answers();
    }
  }

  /**
   * What one layout run found, kept with its tree for the next run: sizes by width, min-content
   * widths and placed boxes, by node instance, for the nodes that run laid out or took over (not
   * those inside a box it took over whole, which are reached through that box).
   */
  record Answers<M>(
      TextMeasurer text,
      IdentityHashMap<Node<M>, Map<Float, Size>> sizes,
      IdentityHashMap<Node<M>, Float> mins,
      IdentityHashMap<Node<M>, LayoutBox<M>> boxes,
      IdentityHashMap<Node<M>, Boolean> windowing,
      Map<NodeId, LazyRows<M>> lazies) {}

  /** The size {@code node} would like with unlimited width: nothing wraps, nothing grows. */
  public static <M> Size intrinsic(Node<M> node, TextMeasurer text) {
    return size(node, UNBOUNDED, text);
  }

  /**
   * The size {@code node} would like when it may be at most {@code maxWidth} wide.
   *
   * @throws IllegalArgumentException if {@code maxWidth} is negative or NaN
   */
  public static <M> Size size(Node<M> node, float maxWidth, TextMeasurer text) {
    Objects.requireNonNull(node, "node");
    Objects.requireNonNull(text, "text");
    if (Float.isNaN(maxWidth) || maxWidth < 0) {
      throw new IllegalArgumentException("maxWidth must be >= 0, got " + maxWidth);
    }
    return new Pass<M>(text, null, Windows.NONE).measure(node, maxWidth);
  }

  /**
   * The narrowest {@code node} can be without overflowing: the longest unbreakable run of its text,
   * a row's children side by side, a column's widest child, plus padding. A fixed width is its own
   * minimum.
   */
  public static <M> float minWidth(Node<M> node, TextMeasurer text) {
    return new Pass<M>(Objects.requireNonNull(text, "text"), null, Windows.NONE)
        .minContent(Objects.requireNonNull(node, "node"));
  }

  /**
   * The end of {@code content} that fits in {@code width} behind an ellipsis: the longest suffix,
   * cut at a code point, whose line is at most {@code width} wide. {@code content} itself when it
   * fits, and empty when not even the ellipsis does.
   */
  public static String keepEnd(String content, float width, TextSpec spec, TextMeasurer text) {
    Objects.requireNonNull(content, "content");
    Objects.requireNonNull(spec, "spec");
    Objects.requireNonNull(text, "text");
    var line = spec.singleLine();
    if (text.measure(content, line, UNBOUNDED).width() <= width) {
      return content;
    }
    int[] points = content.codePoints().toArray();
    if (text.measure("…", line, UNBOUNDED).width() > width) {
      return "";
    }
    int low = 0; // code points cut off: the whole content does not fit
    int high = points.length; // and cutting all of them leaves the ellipsis, which does
    while (high - low > 1) {
      int mid = (low + high) >>> 1;
      if (text.measure("…" + new String(points, mid, points.length - mid), line, UNBOUNDED).width()
          <= width) {
        high = mid;
      } else {
        low = mid;
      }
    }
    return "…" + new String(points, high, points.length - high);
  }

  /**
   * Where {@code picture} is drawn in {@code box}: its proportions kept, as large as fits ({@link
   * Node.Picture.Fit#CONTAIN}) or no larger than its natural size either ({@link
   * Node.Picture.Fit#SCALE_DOWN}), centred. Never outside {@code box}.
   */
  public static Rect fit(Node.Picture<?> picture, Rect box) {
    Objects.requireNonNull(picture, "picture");
    Objects.requireNonNull(box, "box");
    float w = picture.image().width();
    float h = picture.image().height();
    float scale = Math.min(box.width() / w, box.height() / h);
    if (picture.fit() == Node.Picture.Fit.SCALE_DOWN) {
      scale = Math.min(scale, 1);
    }
    float width = Math.min(box.width(), w * scale);
    float height = Math.min(box.height(), h * scale);
    return new Rect(
        box.x() + (box.width() - width) / 2, box.y() + (box.height() - height) / 2, width, height);
  }

  /**
   * Where {@code drawing} is drawn in {@code box}: as large as fits, its proportions kept, centred.
   */
  public static Rect fit(Node.Drawing<?> drawing, Rect box) {
    Objects.requireNonNull(drawing, "drawing");
    return fit(drawing.drawing(), box);
  }

  /**
   * Where {@code drawing} is drawn in {@code box}: as large as fits, its proportions kept, centred.
   */
  public static Rect fit(Drawing drawing, Rect box) {
    Objects.requireNonNull(drawing, "drawing");
    Objects.requireNonNull(box, "box");
    float w = drawing.width();
    float h = drawing.height();
    float scale = Math.min(box.width() / w, box.height() / h);
    float width = Math.min(box.width(), w * scale);
    float height = Math.min(box.height(), h * scale);
    return new Rect(
        box.x() + (box.width() - width) / 2, box.y() + (box.height() - height) / 2, width, height);
  }

  /** One layout run. Its memo is local mutation that never escapes the run (Red Book ch.14). */
  private static final class Pass<M> {

    private final TextMeasurer text;
    private final Answers<M> prior;
    private final IdentityHashMap<Node<M>, Map<Float, Size>> memo = new IdentityHashMap<>();
    private final IdentityHashMap<Node<M>, Float> minMemo = new IdentityHashMap<>();
    private final IdentityHashMap<Node<M>, LayoutBox<M>> boxes = new IdentityHashMap<>();

    /**
     * The nodes whose boxes hold a windowed column: laid out again each run, as the windows may
     * have moved.
     */
    private final IdentityHashMap<Node<M>, Boolean> windowing = new IdentityHashMap<>();

    private final Windows windows;
    private final List<Windows.Placed> placed = new ArrayList<>();

    /** The lazy columns this run laid out, by place, handed on to the next run. */
    private final Map<NodeId, LazyRows<M>> lazies = new HashMap<>();

    /** What each lazy column told its parent it measures, this run. */
    private final IdentityHashMap<LazyRows<M>, Told> told = new IdentityHashMap<>();

    /** The widest content width each lazy column was offered, this run. */
    private final IdentityHashMap<LazyRows<M>, Float> offers = new IdentityHashMap<>();

    /** Lazy columns given their split's rows drawn, for a measure that knows no place. */
    private final IdentityHashMap<Node.Box<M>, Node.Box<M>> expanded = new IdentityHashMap<>();

    /** How many lazy columns this run arranged: the boxes around one are laid out each run. */
    private int arrangedLazies;

    /** A lazy column measured its rows otherwise than it had told its parent: run again. */
    boolean unsettled;

    /** The placed root, once arranged. */
    LayoutBox<M> root;

    /** The scrolling column around what is being arranged, or {@code null}. */
    private Scope scope;

    Pass(TextMeasurer text, Answers<M> prior, Windows windows) {
      this.text = text;
      this.prior = prior;
      this.windows = windows;
    }

    /** What this run found, for the next. */
    Answers<M> answers() {
      return new Answers<>(text, memo, minMemo, boxes, windowing, lazies);
    }

    /**
     * A scrolling column being arranged: its id, where it is, how far it can scroll, whether it is
     * anchored at its end, and the part of its content it shows, in layout coordinates.
     */
    private record Scope(
        NodeId id, Rect rect, float max, boolean endAnchored, float viewTop, float viewBottom) {}

    /**
     * The box the last run placed {@code node} in, when that was {@code rect}, taken over as this
     * run's.
     */
    private LayoutBox<M> reused(Node<M> node, Rect rect) {
      if (prior == null) {
        return null;
      }
      var box = prior.boxes().get(node);
      if (box == null || !box.bounds().equals(rect) || prior.windowing().containsKey(node)) {
        return null;
      }
      remember(node, box);
      return box;
    }

    /**
     * Takes over the last run's box and sizes for {@code node}; what is under it is reached through
     * it.
     */
    private void remember(Node<M> node, LayoutBox<M> box) {
      boxes.put(node, box);
      var sizes = prior.sizes().get(node);
      if (sizes != null) {
        memo.putIfAbsent(node, sizes);
      }
      var min = prior.mins().get(node);
      if (min != null) {
        minMemo.putIfAbsent(node, min);
      }
    }

    // ---- measuring: the size a node wants within a width ---------------------------------

    Size measure(Node<M> node, float maxWidth) {
      return measure(node, maxWidth, null);
    }

    /**
     * The size {@code node}, at {@code id} when known, wants within {@code maxWidth}. A lazy column
     * is measured afresh each time from what its rows measured so far; the boxes around a windowed
     * or lazy column do not take the last run's sizes, as theirs may have changed since.
     */
    Size measure(Node<M> node, float maxWidth, NodeId id) {
      if (lazyColumn(node) instanceof Node.Box<M> lazy) {
        return measureLazy(node, lazy, maxWidth, id);
      }
      var byWidth = memo.get(node);
      if (byWidth == null) {
        byWidth =
            prior == null || prior.windowing().containsKey(node) ? null : prior.sizes().get(node);
        if (byWidth == null) {
          byWidth = new HashMap<>();
        }
        memo.put(node, byWidth);
      }
      var cached = byWidth.get(maxWidth);
      if (cached != null) {
        return cached;
      }
      var style = style(node);
      float limit = Math.min(maxWidth, (float) style.maxWidth().orElse(UNBOUNDED));
      float fixedWidth = (float) style.width().orElse(-1);
      float available = fixedWidth >= 0 ? Math.min(fixedWidth, limit) : limit;
      Size natural =
          switch (node) {
            case Node.Box<M> box -> measureBox(box, available, id);
            case Node.Text<M> t -> text.measure(t.content(), spec(t), available);
            case Node.Input<M> in -> measureInput(in, available);
            case Node.Editor<M> ed -> measureEditor(ed, available);
            case Node.Graphic<M> g -> new Size(g.size(), g.size());
            case Node.Picture<M> p ->
                natural(p.image().width(), p.image().height(), p.style(), available);
            case Node.Drawing<M> d ->
                natural(d.drawing().width(), d.drawing().height(), d.style(), available);
            case Node.Grid<M> g -> {
              var m = Grids.metrics(g, text);
              var pad = g.style().padding().orElse(Insets.ZERO);
              yield new Size(
                  g.cells().columns() * m.width() + pad.horizontal(),
                  g.cells().rows() * m.height() + pad.vertical());
            }
            case Node.Spacer<M> _ -> Size.ZERO;
            case Node.Keyed<M>(var _, var inner) -> measure(inner, available, id);
            case Node.Bind<M> _, Node.Split<M> _ -> throw unresolved();
          };
      float width = fixedWidth >= 0 ? available : Math.min(natural.width(), limit);
      var size =
          new Size(
              width,
              (float)
                  style
                      .height()
                      .orElse(Math.min(natural.height(), style.maxHeight().orElse(UNBOUNDED))));
      byWidth.put(maxWidth, size);
      return size;
    }

    /**
     * An editor's height: one line, as it is meant to grow, or, when it wraps and has a {@code
     * maxHeight} but no height, as a composer does, its wrapped rows within {@code available} (the
     * caller caps them).
     */
    private Size measureEditor(Node.Editor<M> ed, float available) {
      var lines = Lines.of(ed.text());
      var m = Editors.metrics(ed, lines.count(), text);
      if (!ed.assist().wrap()
          || ed.style().height().isPresent()
          || ed.style().maxHeight().isEmpty()
          || available >= UNBOUNDED) {
        return new Size(0, m.lineHeight());
      }
      var pad = ed.style().padding().orElse(Insets.ZERO);
      int wrap = Editors.wrapColumns(m, new Rect(0, 0, available - pad.horizontal(), 0));
      int rows = 0;
      for (int i = 0; i < lines.count(); i++) {
        rows += DisplayMap.cuts(lines.line(i), wrap, m.widths()).length;
      }
      return new Size(0, rows * m.lineHeight() + pad.vertical());
    }

    /**
     * A picture's or drawing's natural size within {@code available}, being {@code w} by {@code h}:
     * a set width with the height that keeps its proportions, a set height with the width that
     * does, else its size scaled down to fit the width.
     */
    private static Size natural(float w, float h, Style style, float available) {
      if (style
          .width()
          .isPresent()) { // available is already that width, capped by the room there is
        return new Size(available, available * h / w);
      }
      if (style.height().isPresent()) {
        float height = (float) style.height().getAsDouble();
        return new Size(height * w / h, height);
      }
      float width = Math.min(w, available);
      return new Size(width, width * h / w);
    }

    /**
     * One line: as wide as its value (or placeholder) up to {@code available}, as tall as a line.
     */
    private Size measureInput(Node.Input<M> in, float available) {
      var spec = TextSpec.of(in.style()).singleLine();
      float line = text.measure("X", spec, UNBOUNDED).height();
      var shown = in.value().isEmpty() ? in.placeholder() : in.value();
      float width = shown.isEmpty() ? 0 : text.measure(shown, spec, UNBOUNDED).width();
      return new Size(Math.min(width, available), line);
    }

    private Size measureBox(Node.Box<M> box, float available, NodeId id) {
      var pad = box.style().padding().orElse(Insets.ZERO);
      float inner = Math.max(0, available - pad.horizontal());
      var children = box.children();
      float main = gaps(box);
      float cross = 0;
      if (box.axis() == Axis.STACK) { // as large as the largest child
        float w = 0;
        float h = 0;
        for (int i = 0; i < children.size(); i++) {
          var s = measure(children.get(i), inner, childId(id, children.get(i), i));
          w = Math.max(w, s.width());
          h = Math.max(h, s.height());
        }
        return new Size(w + pad.horizontal(), h + pad.vertical());
      }
      if (wraps(box)) {
        var lines = lines(box, inner);
        float widest = 0;
        float tall = (float) box.style().gap().orElse(0) * Math.max(0, lines.size() - 1);
        for (var line : lines) {
          widest = Math.max(widest, line.width());
          tall += line.height();
        }
        return new Size(widest + pad.horizontal(), tall + pad.vertical());
      }
      if (box.axis() == Axis.ROW) {
        float[] widths = rowWidths(box, inner, id);
        for (int i = 0; i < children.size(); i++) {
          main += widths[i];
          cross =
              Math.max(
                  cross, flexedHeight(children.get(i), widths[i], childId(id, children.get(i), i)));
        }
        return new Size(main + pad.horizontal(), cross + pad.vertical());
      }
      for (int i = 0; i < children.size(); i++) {
        var s = measure(children.get(i), inner, childId(id, children.get(i), i));
        main += s.height();
        cross = Math.max(cross, s.width());
      }
      return new Size(cross + pad.horizontal(), main + pad.vertical());
    }

    /** Where child {@code i} of the box at {@code id} is, or {@code null} when that is unknown. */
    private static <M> NodeId childId(NodeId id, Node<M> child, int i) {
      return id == null ? null : id.child(child instanceof Node.Keyed<M> k ? k.key() : (Object) i);
    }

    /**
     * The height of a row's child given {@code width}: its own, except that a child that grows from
     * a set width (CSS {@code width: 0; flex-grow: 1}) is as tall as its content at the width it
     * grew to, not at its set one.
     */
    private float flexedHeight(Node<M> child, float width, NodeId id) {
      var node = child;
      while (node instanceof Node.Keyed<M>(var _, var inner)) {
        node = inner;
      }
      var style = style(node);
      if (grow(node) <= 0
          || style.width().isEmpty()
          || style.width().getAsDouble() == width
          || !(node instanceof Node.Box<M> || node instanceof Node.Text<M>)
          || lazyColumn(node) != null) {
        return measure(child, width, id).height();
      }
      if (style.height().isPresent()) {
        return (float) style.height().getAsDouble();
      }
      float room = Math.min(width, (float) style.maxWidth().orElse(UNBOUNDED));
      var natural =
          node instanceof Node.Box<M> box
              ? measureBox(box, room, id)
              : text.measure(((Node.Text<M>) node).content(), spec((Node.Text<M>) node), room);
      return (float) Math.min(natural.height(), style.maxHeight().orElse(UNBOUNDED));
    }

    /** A row that flows its children onto further lines. */
    private static <M> boolean wraps(Node.Box<M> box) {
      return box.axis() == Axis.ROW && box.style().wraps().orElse(false);
    }

    /** One line of a wrapping row: which children, how wide and how tall. */
    private record Line(int from, int to, float width, float height, float[] widths) {}

    /** Fills lines greedily with the children of a wrapping row that may be {@code inner} wide. */
    private List<Line> lines(Node.Box<M> box, float inner) {
      var children = box.children();
      float gap = (float) box.style().gap().orElse(0);
      var out = new ArrayList<Line>();
      int from = 0;
      while (from < children.size()) {
        var widths = new ArrayList<Float>();
        float width = 0;
        float height = 0;
        int to = from;
        while (to < children.size()) {
          float w = Math.min(measure(children.get(to), UNBOUNDED).width(), inner);
          float next = width + (widths.isEmpty() ? 0 : gap) + w;
          if (!widths.isEmpty() && next > inner + 0.01f) {
            break;
          }
          widths.add(w);
          width = next;
          height = Math.max(height, measure(children.get(to), w).height());
          to++;
        }
        var array = new float[widths.size()];
        for (int i = 0; i < array.length; i++) {
          array[i] = widths.get(i);
        }
        out.add(new Line(from, to, width, height, array));
        from = to;
      }
      return out;
    }

    /** The min-content width of {@code node}; see {@link Layout#minWidth}. */
    float minContent(Node<M> node) {
      var cached = minMemo.get(node);
      if (cached == null && prior != null) {
        cached = prior.mins().get(node);
        if (cached != null) {
          minMemo.put(node, cached);
        }
      }
      if (cached != null) {
        return cached;
      }
      var style = style(node);
      float min;
      if (style.width().isPresent()) {
        min =
            (float)
                Math.min(
                    style.width().getAsDouble(),
                    style.shrinkTo().orElse(style.width().getAsDouble()));
      } else {
        min =
            switch (node) {
              case Node.Box<M> box when lazyColumn(box) != null -> {
                float inner = 0;
                for (var child : box.children()) {
                  if (!(child instanceof Node.Split<M>)) {
                    inner = Math.max(inner, minContent(child));
                  }
                }
                yield inner + box.style().padding().orElse(Insets.ZERO).horizontal();
              }
              case Node.Box<M> box -> {
                var pad = box.style().padding().orElse(Insets.ZERO);
                float inner = 0;
                for (var child : box.children()) {
                  float m = givesUpAll(child) ? 0 : minContent(child); // it may go to nothing
                  inner = box.axis() == Axis.ROW && !wraps(box) ? inner + m : Math.max(inner, m);
                }
                yield inner
                    + (box.axis() == Axis.ROW && !wraps(box) ? gaps(box) : 0)
                    + pad.horizontal();
              }
              case Node.Text<M> t ->
                  t.style().noWrap().orElse(false) // its whole line
                      ? text.measure(t.content(), TextSpec.of(t.style()).singleLine(), UNBOUNDED)
                          .width()
                      : text.minWidth(t.content(), spec(t));
              case Node.Graphic<M> g -> (float) g.style().width().orElse(g.size());
              case Node.Picture<M> _, Node.Drawing<M> _ -> 0; // a picture scales down instead
              case Node.Grid<M> _ -> 0; // a grid holds fewer cells instead
              case Node.Input<M> _, Node.Editor<M> _, Node.Spacer<M> _ ->
                  0; // fields scroll their text instead
              case Node.Keyed<M>(var _, var inner) -> minContent(inner);
              case Node.Bind<M> _, Node.Split<M> _ -> throw unresolved();
            };
        min = Math.min(min, (float) style.maxWidth().orElse(UNBOUNDED));
      }
      minMemo.put(node, min);
      return min;
    }

    /**
     * Whether a row may take all of {@code node}'s width back: it has a give-up rank and no fixed
     * width.
     */
    private static <M> boolean givesUpAll(Node<M> node) {
      var style = style(node);
      return style.giveUp().orElse(0) > 0 && style.width().isEmpty();
    }

    /** The spec a text is measured with: on one line when it keeps its end. */
    private static <M> TextSpec spec(Node.Text<M> t) {
      var spec = TextSpec.of(t.style());
      return t.style().keepEnd().orElse(false) ? spec.singleLine() : spec;
    }

    /** The widths of a row's children when its content may be {@code inner} wide. */
    private float[] rowWidths(Node.Box<M> box, float inner, NodeId id) {
      var children = box.children();
      float[] basis = new float[children.size()];
      for (int i = 0; i < basis.length; i++) {
        basis[i] = measure(children.get(i), UNBOUNDED, childId(id, children.get(i), i)).width();
      }
      float free = inner - sum(basis) - gaps(box);
      return free < 0 && Float.isFinite(free)
          ? shrink(children, basis, inner - gaps(box))
          : flex(children, basis, free);
    }

    /**
     * CSS flex-shrink with every factor 1, in the order of the children's give-up ranks. Children
     * without a fixed width shrink in proportion to their basis toward {@code room} in total; one
     * that would go below its min-content width is frozen there and the others share the rest.
     * Ranked children go first, highest rank first, and one that is still in the way at its minimum
     * gives up all of its width; the children without a rank shrink only if that was not enough.
     */
    private float[] shrink(List<Node<M>> children, float[] basis, float room) {
      int n = basis.length;
      float[] out = basis.clone();
      float[] min = new float[n];
      int[] rank = new int[n];
      var ranks = new TreeSet<Integer>(Comparator.reverseOrder());
      boolean[] settled = new boolean[n];
      for (int i = 0; i < n; i++) {
        var style = style(children.get(i));
        min[i] = Math.min(minContent(children.get(i)), basis[i]);
        settled[i] = style.width().isPresent() && style.shrinkTo().isEmpty() || basis[i] <= 0;
        rank[i] = settled[i] ? 0 : style.giveUp().orElse(0);
        if (rank[i] > 0) {
          ranks.add(rank[i]);
        }
      }
      for (int r : ranks) {
        if (sum(out) <= room + EPSILON) {
          return out;
        }
        boolean[] active = new boolean[n];
        for (int i = 0; i < n; i++) {
          active[i] = rank[i] == r;
        }
        squeeze(out, basis, min, active, room);
        if (sum(out) > room + EPSILON) {
          for (int i = 0; i < n; i++) {
            out[i] = active[i] ? 0 : out[i];
          }
        }
      }
      if (sum(out) > room + EPSILON) {
        boolean[] active = new boolean[n];
        for (int i = 0; i < n; i++) {
          active[i] = !settled[i] && rank[i] == 0;
        }
        squeeze(out, basis, min, active, room);
      }
      return out;
    }

    /**
     * Shrinks the {@code active} children in proportion to their basis so that all of {@code out}
     * fits {@code room}; those that reach their minimum stop there and the rest go on. The others
     * stay as they are.
     */
    private static void squeeze(
        float[] out, float[] basis, float[] min, boolean[] active, float room) {
      int n = out.length;
      boolean[] frozen = new boolean[n];
      for (int i = 0; i < n; i++) {
        frozen[i] = !active[i];
      }
      for (int round = 0; round <= n; round++) {
        float taken = 0;
        float shrinkable = 0;
        for (int i = 0; i < n; i++) {
          if (frozen[i]) {
            taken += out[i];
          } else {
            shrinkable += basis[i];
          }
        }
        if (shrinkable <= 0) {
          return;
        }
        float scale = Math.max(0, room - taken) / shrinkable;
        boolean froze = false;
        for (int i = 0; i < n; i++) {
          if (!frozen[i]) {
            out[i] = Math.min(basis[i], basis[i] * scale);
            if (out[i] < min[i]) {
              out[i] = min[i];
              frozen[i] = true;
              froze = true;
            }
          }
        }
        if (!froze) {
          return;
        }
      }
    }

    /**
     * A column that still overflows once its growers gave their room back takes {@code over} from
     * its children with a fixed height and a {@link Style#shrinkTo} floor, in proportion to what
     * each can give, down to their floors (a panel the user sized, which a short window squeezes
     * before the column spills out of it).
     */
    private void giveHeightBack(List<Node<M>> children, float[] main, float over) {
      if (over <= EPSILON) {
        return;
      }
      float room = 0;
      float[] can = new float[main.length];
      for (int i = 0; i < main.length; i++) {
        var s = style(children.get(i));
        if (s.height().isPresent() && s.shrinkTo().isPresent()) {
          can[i] =
              Math.max(
                  0,
                  main[i] - (float) Math.min(s.height().getAsDouble(), s.shrinkTo().getAsDouble()));
          room += can[i];
        }
      }
      if (room <= 0) {
        return;
      }
      float share = Math.min(1, over / room);
      for (int i = 0; i < main.length; i++) {
        main[i] -= can[i] * share;
      }
    }

    /**
     * Distributes {@code free} (negative when overflowing) among the growers; others keep their
     * basis.
     */
    private float[] flex(List<Node<M>> children, float[] basis, float free) {
      float totalGrow = 0;
      for (var child : children) {
        totalGrow += grow(child);
      }
      float[] out = basis.clone();
      if (totalGrow == 0 || !Float.isFinite(free)) {
        return out;
      }
      for (int i = 0; i < out.length; i++) {
        float g = grow(children.get(i));
        if (g > 0) {
          out[i] = Math.max(0, basis[i] + free * g / totalGrow);
        }
      }
      return out;
    }

    // ---- arranging: placing a node in a rectangle -----------------------------------------

    /**
     * Places {@code node}, the {@code index}th child of the box {@code parent} (the root when
     * {@code null}).
     */
    LayoutBox<M> arrange(Node<M> node, Rect rect, NodeId parent, int index) {
      if (node instanceof Node.Box<M> || node instanceof Node.Keyed<M>) {
        var known = reused(node, rect);
        if (known != null) {
          return known;
        }
        var id =
            parent == null
                ? NodeId.ROOT
                : parent.child(node instanceof Node.Keyed<M> k ? k.key() : (Object) index);
        return arrangeAt(node, rect, id);
      }
      return place(node, rect, null);
    }

    private LayoutBox<M> arrangeAt(Node<M> node, Rect rect, NodeId id) {
      var known = reused(node, rect);
      if (known != null) {
        return known;
      }
      int windowsBefore = placed.size();
      int lazyBefore = arrangedLazies;
      var box = place(node, rect, id);
      boxes.put(node, box);
      if (placed.size() != windowsBefore || arrangedLazies != lazyBefore) {
        windowing.put(node, Boolean.TRUE);
      }
      return box;
    }

    private LayoutBox<M> place(Node<M> node, Rect rect, NodeId id) {
      return switch (node) {
        case Node.Box<M> box -> arrangeBox(box, rect, id);
        case Node.Text<M> t ->
            new LayoutBox<>(
                t.style().keepEnd().orElse(false) ? keptEnd(t, rect.width()) : t, rect, List.of());
        case Node.Input<M> _,
            Node.Editor<M> _,
            Node.Graphic<M> _,
            Node.Picture<M> _,
            Node.Drawing<M> _,
            Node.Grid<M> _,
            Node.Spacer<M> _ ->
            new LayoutBox<>(node, rect, List.of());
        case Node.Keyed<M>(var _, var inner) ->
            new LayoutBox<>(
                node,
                rect,
                inner instanceof Node.Box<M> || inner instanceof Node.Keyed<M>
                    ? arrangeAt(inner, rect, id).children()
                    : place(inner, rect, id).children());
        case Node.Bind<M> _, Node.Split<M> _ -> throw unresolved();
      };
    }

    /**
     * {@code t} as it is drawn in {@code width}: one line, its start cut behind an ellipsis if it
     * does not fit.
     */
    private Node.Text<M> keptEnd(Node.Text<M> t, float width) {
      var shown = keepEnd(t.content(), width, TextSpec.of(t.style()), text);
      return new Node.Text<>(shown, t.style().maxLines(1));
    }

    private LayoutBox<M> arrangeBox(Node.Box<M> box, Rect rect, NodeId id) {
      if (box.axis() == Axis.STACK) {
        return arrangeStack(box, rect, id);
      }
      if (lazyColumn(box) != null) {
        return arrangeLazy(box, rect, id);
      }
      boolean row = box.axis() == Axis.ROW;
      var content = rect.inset(box.style().padding().orElse(Insets.ZERO));
      float gap = (float) box.style().gap().orElse(0);
      var align = box.style().align().orElse(Align.STRETCH);
      var children = box.children();
      if (wraps(box)) {
        return arrangeWrapped(box, rect, content, gap, align, id);
      }
      int n = children.size();
      if (!row && box.style().scrollsX()) {
        content = sideways(children, content);
      }

      float[] main;
      float[] cross = new float[n];
      if (row) {
        main = rowWidths(box, content.width(), id);
        for (int i = 0; i < n; i++) {
          var child = children.get(i);
          boolean stretch = align == Align.STRETCH && style(child).height().isEmpty();
          cross[i] =
              stretch ? content.height() : flexedHeight(child, main[i], childId(id, child, i));
        }
      } else {
        float[] basis = new float[n];
        for (int i = 0; i < n; i++) {
          var child = children.get(i);
          var s = style(child);
          var at = childId(id, child, i);
          boolean stretch = align == Align.STRETCH && s.width().isEmpty();
          cross[i] =
              stretch
                  ? Math.min(content.width(), (float) s.maxWidth().orElse(UNBOUNDED))
                  : measure(child, content.width(), at).width();
          basis[i] = measure(child, cross[i], at).height();
        }
        main = flex(children, basis, content.height() - sum(basis) - gaps(box));
        giveHeightBack(children, main, sum(main) + gaps(box) - content.height());
      }

      var outer = scope;
      if (!row && box.style().scrollY().isPresent()) {
        var pad = box.style().padding().orElse(Insets.ZERO);
        float bottom = n == 0 ? rect.y() : content.y() + sum(main) + gap * (n - 1) + pad.bottom();
        float max = Math.max(0, bottom - rect.bottom());
        boolean end = box.style().scrollY().get() == ScrollAnchor.END;
        float at = Windows.offset(windows.offsets().get(id), end, max);
        scope = new Scope(id, rect, max, end, rect.y() + at, rect.y() + at + rect.height());
      }
      var within = scope;
      boolean windowed =
          !row
              && within != null
              && box.style().windowed().orElse(false)
              && !box.style().scrollsX()
              && allKeyed(children);
      float bandTop = windowed ? within.viewTop() - within.rect().height() : 0;
      float bandBottom = windowed ? within.viewBottom() + within.rect().height() : 0;
      int revealing = windowed ? revealing(children) : -1;
      var laid = new ArrayList<LayoutBox<M>>(windowed ? Math.min(n, 64) : n);
      int first = -1;
      int last = -1;
      float above = Float.NEGATIVE_INFINITY;
      float below = Float.POSITIVE_INFINITY;
      float cursor = row ? content.x() : content.y();
      float availCross = row ? content.height() : content.width();
      try {
        for (int i = 0; i < n; i++) {
          float offset =
              switch (align) {
                case START, STRETCH -> 0;
                case CENTER -> (availCross - cross[i]) / 2;
                case END -> availCross - cross[i];
              };
          var r =
              row
                  ? new Rect(cursor, content.y() + offset, main[i], cross[i])
                  : new Rect(content.x() + offset, cursor, cross[i], main[i]);
          cursor += main[i] + gap;
          if (windowed
              && (r.bottom() < bandTop || r.y() > bandBottom)
              && !(revealing >= 0
                  && (i == revealing
                      || (i > revealing ? r.y() <= bandBottom : r.bottom() >= bandTop)))) {
            if (r.y() > bandBottom) {
              below = Math.min(below, r.y());
            } else {
              above = r.bottom();
            }
            continue;
          }
          if (first < 0) {
            first = i;
          }
          last = i;
          laid.add(arrange(children.get(i), r, id, i));
        }
      } finally {
        scope = outer;
      }
      if (windowed) {
        var s = within;
        if (first < 0) {
          first = below == Float.POSITIVE_INFINITY ? n : 0;
          last = first - 1;
        }
        this.placed.add(
            new Windows.Placed(
                s.id(),
                id,
                box,
                first,
                last,
                above - s.rect().y(),
                below - s.rect().y() - s.rect().height(),
                s.endAnchored(),
                s.max()));
      }
      return new LayoutBox<>(box, rect, laid);
    }

    // ---- lazy columns: rows drawn and placed near the view ---------------------------------

    /**
     * {@code node}'s lazy column ({@link Style#lazy}) when it is one, or is one keyed, and holds a
     * split; else {@code null}.
     */
    private static <M> Node.Box<M> lazyColumn(Node<M> node) {
      var inner = node instanceof Node.Keyed<M>(var _, var in) ? in : node;
      if (inner instanceof Node.Box<M> box && Binds.lazy(box)) {
        for (var child : box.children()) {
          if (child instanceof Node.Split<M>) {
            return box;
          }
        }
      }
      return null;
    }

    /** The split whose rows the lazy column {@code box} draws as it places them. */
    private static <M> int splitAt(Node.Box<M> box) {
      var children = box.children();
      for (int i = 0; i < children.size(); i++) {
        if (children.get(i) instanceof Node.Split<M>) {
          return i;
        }
      }
      throw new IllegalStateException("a lazy column without a split");
    }

    /**
     * What the lazy column at {@code id} remembers of its rows: this run's, the last run's, new.
     */
    private LazyRows<M> rows(NodeId id) {
      var rows = lazies.get(id);
      if (rows == null) {
        rows = prior == null ? null : prior.lazies().get(id);
        if (rows == null) {
          rows = new LazyRows<>();
        }
        lazies.put(id, rows);
      }
      return rows;
    }

    /** What a lazy column told its parent: its content's height and the widest of its rows then. */
    private record Told(float content, float widest) {}

    /**
     * The lazy column {@code box} (as {@code node}, keyed or not): as tall as its other children
     * and its rows, measured or estimated, and as wide as its widest child among its other children
     * and the rows measured so far; with no place known, its rows all drawn and measured as a
     * column's children. The rows the last change to the list touched, when it touched few, are
     * drawn and measured now, so a streamed word does not lay the tree out twice.
     */
    private Size measureLazy(Node<M> node, Node.Box<M> box, float maxWidth, NodeId id) {
      var style = box.style();
      float limit = Math.min(maxWidth, (float) style.maxWidth().orElse(UNBOUNDED));
      float fixedWidth = (float) style.width().orElse(-1);
      float available = fixedWidth >= 0 ? Math.min(fixedWidth, limit) : limit;
      if (id == null) {
        return measure(expanded.computeIfAbsent(box, b -> (Node.Box<M>) Binds.expand(b)), maxWidth);
      }
      var pad = style.padding().orElse(Insets.ZERO);
      float inner = Math.max(0, available - pad.horizontal());
      var rows = rows(id);
      int at = splitAt(box);
      var children = box.children();
      float gap = (float) style.gap().orElse(0);
      @SuppressWarnings("unchecked") // a split among a box's children draws that box's messages
      var split = (Node.Split<M>) children.get(at);
      rows.sync(split, gap);
      if (Float.isFinite(inner)) {
        var offered = offers.get(rows);
        if (offered == null || offered < inner) {
          offers.put(rows, inner);
        }
      }
      measureChanged(rows, split, style.align().orElse(Align.STRETCH), id);
      double tall = 0;
      float widest = 0;
      int count = rows.size();
      for (int i = 0; i < children.size(); i++) {
        if (i == at) {
          continue;
        }
        var child = children.get(i);
        var s = measure(child, inner, childId(id, child, i < at ? i : rows.size() + i - 1));
        tall += s.height() + gap;
        widest = Math.max(widest, s.width());
        count++;
      }
      tall += rows.top(rows.size());
      float content = count == 0 ? 0 : (float) (tall - gap);
      told.put(rows, new Told(content, rows.widest()));
      float natural = Math.max(widest, rows.widest()) + pad.horizontal();
      float width = fixedWidth >= 0 ? available : Math.min(natural, limit);
      return new Size(
          width,
          (float)
              style
                  .height()
                  .orElse(Math.min(content + pad.vertical(), style.maxHeight().orElse(UNBOUNDED))));
    }

    /**
     * Draws and measures, at the width the rows were last placed at, the rows the last change to
     * the list touched whose height or natural width is not known: at most a few, as the change
     * touched few places.
     */
    private void measureChanged(LazyRows<M> rows, Node.Split<M> split, Align align, NodeId id) {
      float width = rows.width();
      if (width < 0 || Float.isNaN(rows.offered())) {
        return;
      }
      for (int c = 0; c < rows.changes(); c++) {
        int j = rows.changed(c);
        if (j < rows.size() && !(rows.known(j) && rows.hasWidth(j))) {
          var child = rows.row(j, split);
          var at = id.child(child.key());
          rows.measured(j, measure(child, rowWidth(child, width, align, at), at).height());
          rows.natural(j, measure(child, rows.offered(), at).width());
        }
      }
    }

    /** How wide a row of a lazy column whose content is {@code width} wide is placed. */
    private float rowWidth(Node<M> child, float width, Align align, NodeId at) {
      var s = style(child);
      return align == Align.STRETCH && s.width().isEmpty()
          ? Math.min(width, (float) s.maxWidth().orElse(UNBOUNDED))
          : measure(child, width, at).width();
    }

    /**
     * The lazy column {@code box} placed in {@code rect}: its other children as a column places
     * them, and of its split's rows only those within one height of its scrolling box above and
     * below the view, and around the row the split asks to reveal. Each row placed is drawn (or
     * taken from the last time it was drawn) and measured, and every other row stands where the
     * heights above it put it.
     */
    private LayoutBox<M> arrangeLazy(Node.Box<M> box, Rect rect, NodeId id) {
      arrangedLazies++;
      var style = box.style();
      var content = rect.inset(style.padding().orElse(Insets.ZERO));
      float gap = (float) style.gap().orElse(0);
      var align = style.align().orElse(Align.STRETCH);
      var children = box.children();
      int at = splitAt(box);
      @SuppressWarnings("unchecked") // a split among a box's children draws that box's messages
      var split = (Node.Split<M>) children.get(at);
      var rows = rows(id);
      rows.sync(split, gap);
      rows.width(content.width());
      var offered = offers.get(rows);
      rows.offered(offered == null ? content.width() : offered);
      rows.reveal(split.reveal());
      int n = rows.size();
      var within = scope;
      float margin = within == null ? 0 : within.rect().height();
      double bandTop = within == null ? Double.NEGATIVE_INFINITY : within.viewTop() - margin;
      double bandBottom = within == null ? Double.POSITIVE_INFINITY : within.viewBottom() + margin;
      var laid = new ArrayList<LayoutBox<M>>();
      var run = new Run<M>(rows, split, at, content, gap, align, id, laid);
      float cursor = content.y();
      for (int i = 0; i < at; i++) {
        cursor = placeChild(children.get(i), i, content, cursor, gap, align, id, laid);
      }
      run.top = cursor;
      int reveal =
          split.reveal().isPresent() ? rows.indexOf(Key.of(split.reveal().get()), split) : -1;
      int first = rows.rowAt(bandTop - run.top);
      if (reveal >= 0 && reveal < first) {
        revealRun(run, reveal, margin);
        first = Math.max(rows.rowAt(bandTop - run.top), run.end);
      }
      int viewFirst = first;
      for (int j = first; j < n && run.next(j) <= bandBottom; j++) {
        placeRow(run, j);
      }
      if (reveal >= 0 && reveal >= run.end) {
        revealRun(run, reveal, margin);
      }
      cursor = n == 0 ? run.top : run.end == n ? run.cursor : run.top + (float) rows.top(n);
      for (int i = at + 1; i < children.size(); i++) {
        cursor = placeChild(children.get(i), n + i - 1, content, cursor, gap, align, id, laid);
      }
      int count = n + children.size() - 1;
      float measured = count == 0 ? 0 : cursor - gap - content.y();
      var said = told.get(rows);
      if (said != null
          && (Math.abs(said.content() - measured) > 0.01f || said.widest() != rows.widest())) {
        unsettled = true;
      }
      rows.trim(run.keys);
      if (within != null) {
        float above = Float.NEGATIVE_INFINITY;
        float below = Float.POSITIVE_INFINITY;
        int seg = run.segmentOf(viewFirst);
        if (seg >= 0) {
          int from = run.segFrom.get(seg);
          int to = run.segTo.get(seg);
          above = from > 0 ? run.segTop.get(seg) - gap : above;
          below = to < n ? run.segEnd.get(seg) : below;
        } else {
          above = viewFirst > 0 ? run.top + (float) rows.top(viewFirst) - gap : above;
          below = viewFirst < n ? run.top + (float) rows.top(viewFirst) : below;
        }
        float scrollTop = within.rect().y();
        this.placed.add(
            Windows.Placed.lazy(
                within.id(),
                id,
                box,
                at,
                above - scrollTop,
                below - scrollTop - within.rect().height(),
                within.endAnchored(),
                within.max(),
                rows,
                split,
                run.made(scrollTop)));
      }
      return new LayoutBox<>(box, rect, laid);
    }

    /**
     * Places the rows around {@code reveal}: from one view's height above it down to one view's
     * height below it, or on from the last row placed when that is nearer.
     */
    private void revealRun(Run<M> run, int reveal, float margin) {
      var rows = run.rows;
      int from = Math.max(run.end, Math.min(reveal, rows.rowAt(rows.top(reveal) - margin)));
      double stop = Double.POSITIVE_INFINITY;
      for (int j = from; j < rows.size() && (j <= reveal || run.next(j) <= stop); j++) {
        placeRow(run, j);
        if (j == reveal) {
          stop = run.cursor - run.gap + margin;
        }
      }
    }

    /**
     * One lazy arrangement's rows as they are placed, in order of place: where each run of rows
     * placed one after another starts and ends, and the key, place and edges of each row.
     */
    private static final class Run<M> {
      final LazyRows<M> rows;
      final Node.Split<M> split;
      final int at;
      final Rect content;
      final float gap;
      final Align align;
      final NodeId id;
      final List<LayoutBox<M>> laid;
      float top; // the top of row 0
      int end; // one past the last row placed
      float cursor; // the top of the row after the last one placed
      final Set<Key> keys = new HashSet<>();
      final List<Integer> segFrom = new ArrayList<>();
      final List<Integer> segTo = new ArrayList<>();
      final List<Float> segTop = new ArrayList<>();
      final List<Float> segEnd = new ArrayList<>();
      final List<Key> rowKeys = new ArrayList<>();
      final List<Integer> rowIndex = new ArrayList<>();
      final List<Float> rowTop = new ArrayList<>();
      final List<Float> rowBottom = new ArrayList<>();

      Run(
          LazyRows<M> rows,
          Node.Split<M> split,
          int at,
          Rect content,
          float gap,
          Align align,
          NodeId id,
          List<LayoutBox<M>> laid) {
        this.rows = rows;
        this.split = split;
        this.at = at;
        this.content = content;
        this.gap = gap;
        this.align = align;
        this.id = id;
        this.laid = laid;
      }

      /**
       * Where row {@code j} starts: under the row placed last when it follows that one, else where
       * the heights above it put it.
       */
      float next(int j) {
        if (j == end && !segFrom.isEmpty()) {
          return cursor;
        }
        return j == 0 ? top : top + (float) rows.top(j);
      }

      void placed(int j, Key key, float y, float h) {
        if (j != end || segFrom.isEmpty()) {
          segFrom.add(j);
          segTop.add(y);
          segTo.add(j + 1);
          segEnd.add(y + (h + gap));
        } else {
          segTo.set(segTo.size() - 1, j + 1);
          segEnd.set(segEnd.size() - 1, y + (h + gap));
        }
        keys.add(key);
        rowKeys.add(key);
        rowIndex.add(j);
        rowTop.add(y);
        rowBottom.add(y + h);
        end = j + 1;
        cursor = y + (h + gap);
      }

      /** The run of rows that holds row {@code j}, or -1. */
      int segmentOf(int j) {
        for (int s = 0; s < segFrom.size(); s++) {
          if (segFrom.get(s) <= j && j < segTo.get(s)) {
            return s;
          }
        }
        return -1;
      }

      Windows.Rows made(float scrollTop) {
        int m = rowKeys.size();
        var index = new int[m];
        var tops = new float[m];
        var bottoms = new float[m];
        for (int i = 0; i < m; i++) {
          index[i] = rowIndex.get(i);
          tops[i] = rowTop.get(i) - scrollTop;
          bottoms[i] = rowBottom.get(i) - scrollTop;
        }
        return new Windows.Rows(rowKeys.toArray(new Key[0]), index, tops, bottoms, top - scrollTop);
      }
    }

    /** Draws, measures and places row {@code j} where {@link Run#next} says it starts. */
    private void placeRow(Run<M> run, int j) {
      float y = run.next(j);
      var child = run.rows.row(j, run.split);
      var key = child.key();
      var childAt = run.id.child(key);
      var content = run.content;
      float w = rowWidth(child, content.width(), run.align, childAt);
      float h = measure(child, w, childAt).height();
      run.rows.measured(j, h);
      if (!run.rows.hasWidth(j)) {
        run.rows.natural(j, measure(child, run.rows.offered(), childAt).width());
      }
      float offset =
          switch (run.align) {
            case START, STRETCH -> 0;
            case CENTER -> (content.width() - w) / 2;
            case END -> content.width() - w;
          };
      run.laid.add(arrange(child, new Rect(content.x() + offset, y, w, h), run.id, run.at + j));
      run.placed(j, key, y, h);
    }

    /**
     * Places one of a lazy column's other children, the {@code index}th of its children as drawn,
     * at {@code y} as a column does; where the next child starts.
     */
    private float placeChild(
        Node<M> child,
        int index,
        Rect content,
        float y,
        float gap,
        Align align,
        NodeId id,
        List<LayoutBox<M>> laid) {
      var at = childId(id, child, index);
      var s = style(child);
      boolean stretch = align == Align.STRETCH && s.width().isEmpty();
      float w =
          stretch
              ? Math.min(content.width(), (float) s.maxWidth().orElse(UNBOUNDED))
              : measure(child, content.width(), at).width();
      float h = measure(child, w, at).height();
      float offset =
          switch (align) {
            case START, STRETCH -> 0;
            case CENTER -> (content.width() - w) / 2;
            case END -> content.width() - w;
          };
      laid.add(arrange(child, new Rect(content.x() + offset, y, w, h), id, index));
      return y + (h + gap);
    }

    /** The first child that asks to be revealed ({@link Style#reveal}), or -1. */
    private static <M> int revealing(List<Node<M>> children) {
      for (int i = 0; i < children.size(); i++) {
        if (children.get(i) instanceof Node.Keyed<M>(var _, Node.Box<M> b)
            && b.style().reveal().orElse(false)) {
          return i;
        }
      }
      return -1;
    }

    private static <M> boolean allKeyed(List<Node<M>> children) {
      for (var child : children) {
        if (!(child instanceof Node.Keyed<M>)) {
          return false;
        }
      }
      return true;
    }

    /**
     * {@code content} widened to the widest child at its natural width, for a column that scrolls
     * sideways.
     */
    private Rect sideways(List<Node<M>> children, Rect content) {
      float widest = content.width();
      for (var child : children) {
        widest = Math.max(widest, measure(child, UNBOUNDED).width());
      }
      return new Rect(content.x(), content.y(), widest, content.height());
    }

    /**
     * The lines of a wrapping row, one under the other and {@code gap} apart, each child at its
     * natural size placed by {@code align}.
     */
    private LayoutBox<M> arrangeWrapped(
        Node.Box<M> box, Rect rect, Rect content, float gap, Align align, NodeId id) {
      var children = box.children();
      var placed = new ArrayList<LayoutBox<M>>(children.size());
      float top = content.y();
      for (var line : lines(box, content.width())) {
        float left = content.x();
        for (int i = line.from(); i < line.to(); i++) {
          float w = line.widths()[i - line.from()];
          float h = measure(children.get(i), w).height();
          float dy =
              switch (align) {
                case START, STRETCH -> 0;
                case CENTER -> (line.height() - h) / 2;
                case END -> line.height() - h;
              };
          placed.add(arrange(children.get(i), new Rect(left, top + dy, w, h), id, i));
          left += w + gap;
        }
        top += line.height() + gap;
      }
      return new LayoutBox<>(box, rect, placed);
    }

    /**
     * Each child in the whole content rectangle: stretched, or its own size placed by the
     * alignment.
     */
    private LayoutBox<M> arrangeStack(Node.Box<M> box, Rect rect, NodeId id) {
      var content = rect.inset(box.style().padding().orElse(Insets.ZERO));
      var align = box.style().align().orElse(Align.STRETCH);
      var placed = new ArrayList<LayoutBox<M>>(box.children().size());
      var children = box.children();
      for (int i = 0; i < children.size(); i++) {
        var child = children.get(i);
        var s = style(child);
        var at = childId(id, child, i);
        float w =
            align == Align.STRETCH && s.width().isEmpty()
                ? Math.min(content.width(), (float) s.maxWidth().orElse(UNBOUNDED))
                : Math.min(content.width(), measure(child, content.width(), at).width());
        float h =
            align == Align.STRETCH && s.height().isEmpty()
                ? content.height()
                : measure(child, w, at).height();
        float dx =
            switch (align) {
              case START, STRETCH -> 0;
              case CENTER -> (content.width() - w) / 2;
              case END -> content.width() - w;
            };
        float dy =
            switch (align) {
              case START, STRETCH -> 0;
              case CENTER -> (content.height() - h) / 2;
              case END -> content.height() - h;
            };
        placed.add(arrange(child, new Rect(content.x() + dx, content.y() + dy, w, h), id, i));
      }
      return new LayoutBox<>(box, rect, placed);
    }

    // ---- helpers ---------------------------------------------------------------------------

    private static float sum(float[] values) {
      float s = 0;
      for (float v : values) {
        s += v;
      }
      return s;
    }

    private static <M> float gaps(Node.Box<M> box) {
      if (box.axis() == Axis.STACK) {
        return 0;
      }
      int n = box.children().size();
      return n > 1 ? (float) box.style().gap().orElse(0) * (n - 1) : 0;
    }

    /** The node's style; a spacer has none. */
    private static <M> Style style(Node<M> node) {
      return switch (node) {
        case Node.Box<M> b -> b.style();
        case Node.Text<M> t -> t.style();
        case Node.Input<M> in -> in.style();
        case Node.Editor<M> ed -> ed.style();
        case Node.Graphic<M> g -> g.style();
        case Node.Picture<M> p -> p.style();
        case Node.Drawing<M> d -> d.style();
        case Node.Grid<M> g -> g.style();
        case Node.Spacer<M> _ -> Style.empty();
        case Node.Keyed<M>(var _, var inner) -> style(inner);
        case Node.Bind<M> _, Node.Split<M> _ -> throw unresolved();
      };
    }

    /** The node's share of free space: a spacer's grow, or the style's, else 0. */
    private static <M> float grow(Node<M> node) {
      return switch (node) {
        case Node.Spacer<M>(var g) -> g;
        case Node.Keyed<M>(var _, var inner) -> grow(inner);
        case Node.Bind<M> _, Node.Split<M> _ -> throw unresolved();
        case Node.Box<M> _,
            Node.Text<M> _,
            Node.Input<M> _,
            Node.Editor<M> _,
            Node.Graphic<M> _,
            Node.Picture<M> _,
            Node.Drawing<M> _,
            Node.Grid<M> _ ->
            (float) style(node).grow().orElse(0);
      };
    }
  }
}
