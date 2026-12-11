package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Axis;
import lotus.api.Insets;
import lotus.api.Key;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.ScrollAnchor;
import lotus.api.Style;
import lotus.api.Ui;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.FloatRange;
import net.jqwik.api.constraints.IntRange;

/**
 * A lazy column in a scrolling box ({@link Style#lazy}), ADR 0126. Laws: the rows placed cover the
 * view and one view's height above and below it; scrolling to any key shows that key; once every
 * row was measured, the column is as tall as its rows and gaps; the row at the top of the view
 * stays where it is on screen when rows above it are measured otherwise than estimated; and with
 * every row placed, the lazy column lays out as the eager one.
 */
class LazyLayoutLawsTest {

  private static final Ui<String> UI = Ui.of();
  private static final Size VIEWPORT = Size.of(400, 300);
  private static final NodeId SCROLLER = NodeId.ROOT;

  /** One item: its place and the height its row is drawn at. */
  record Row(int index, float height) {}

  record Case(List<Row> rows, float gap, boolean end, Windows windows) {}

  private static List<Row> rows(List<Float> heights) {
    var out = new ArrayList<Row>(heights.size());
    for (int i = 0; i < heights.size(); i++) {
      out.add(new Row(i, heights.get(i)));
    }
    return List.copyOf(out);
  }

  private static Node<String> draw(Row r, Object context) {
    return UI.column(UI.text("row " + r.index())).height(r.height());
  }

  private static Node.Split<String> split(List<Row> rows) {
    return UI.split(rows, r -> "row-" + r.index(), "", r -> false, LazyLayoutLawsTest::draw);
  }

  /** The list in a scrolling box: its rows drawn as a split in a lazy column, or all of them. */
  static Node<String> tree(List<Row> rows, float gap, boolean end, boolean lazy) {
    var column =
        new Node.Box<>(
            Axis.COLUMN,
            List.<Node<String>>of(split(rows)),
            Style.empty().gap(gap).padding(Insets.all(8)).lazy(lazy),
            List.of());
    return new Node.Box<>(
        Axis.COLUMN,
        List.<Node<String>>of(column),
        Style.empty().scrollY(end ? ScrollAnchor.END : ScrollAnchor.START),
        List.of());
  }

  private static Node<String> resolved(Node<String> tree) {
    return Binds.resolve(tree, Binds.Table.EMPTY).tree();
  }

  private static LayoutBox<String> column(Measured<String> m) {
    return m.root().children().getFirst();
  }

  private static float sum(List<Row> rows, float gap) {
    float total = 0;
    for (var r : rows) {
      total += r.height();
    }
    return total + gap * Math.max(0, rows.size() - 1);
  }

  @Property(tries = 500)
  void theRowsPlacedCoverTheViewAndAMargin(@ForAll("cases") Case c) {
    var m = Layout.measure(resolved(tree(c.rows(), c.gap(), c.end(), true)), VIEWPORT, Trees.TEXT,
        null, c.windows());
    var col = column(m);
    float max = Scrolling.maxOffset(m.root());
    float at = Windows.offset(c.windows().offsets().get(SCROLLER), c.end(), max);
    float top = col.bounds().y() + 8;
    float bottom = col.bounds().bottom() - 8;
    float bandTop = Math.max(top, at - VIEWPORT.height());
    float bandBottom = Math.min(bottom, at + 2 * VIEWPORT.height());
    var placed = new ArrayList<>(col.children());
    placed.sort(Comparator.comparingDouble(b -> b.bounds().y()));
    if (c.rows().isEmpty() || bandBottom <= bandTop) {
      return;
    }
    assertThat(placed).isNotEmpty();
    // a gap is no row's: the band may begin or end in the gap beside the rows placed
    assertThat(placed.getFirst().bounds().y() - c.gap()).isLessThanOrEqualTo(bandTop + 0.01f);
    assertThat(placed.getLast().bounds().bottom() + c.gap())
        .isGreaterThanOrEqualTo(bandBottom - 0.01f);
    for (int i = 1; i < placed.size(); i++) {
      assertThat(placed.get(i).bounds().y())
          .as("the rows placed follow one another")
          .isCloseTo(placed.get(i - 1).bounds().bottom() + c.gap(), offset(0.01f));
    }
    assertThat(m.covers(c.windows())).isTrue();
  }

  @Property(tries = 100)
  void onceEveryRowWasMeasuredTheColumnIsAsTallAsItsRows(
      @ForAll("cases") Case c, @ForAll @FloatRange(min = 0, max = 1) float last) {
    var tree = resolved(tree(c.rows(), c.gap(), c.end(), true));
    Measured<String> m = null;
    float step = VIEWPORT.height();
    for (float at = 0; at < 2 * sum(c.rows(), c.gap()) + step; at += step) {
      m = Layout.measure(tree, VIEWPORT, Trees.TEXT, m, new Windows(Map.of(SCROLLER, at)));
    }
    float max = Scrolling.maxOffset(m.root());
    m = Layout.measure(tree, VIEWPORT, Trees.TEXT, m, new Windows(Map.of(SCROLLER, last * max)));
    assertThat(column(m).bounds().height())
        .isCloseTo(sum(c.rows(), c.gap()) + 16, offset(0.05f));
  }

  @Property(tries = 200)
  void withEveryRowPlacedTheLazyColumnLaysOutAsTheEagerOne(
      @ForAll("short") List<Float> heights, @ForAll boolean end, @ForAll("gaps") float gap) {
    var rows = rows(heights);
    var lazy = Layout.measure(resolved(tree(rows, gap, end, true)), VIEWPORT, Trees.TEXT);
    var eager = Layout.measure(resolved(tree(rows, gap, end, false)), VIEWPORT, Trees.TEXT);
    assertThat(column(lazy).children()).hasSize(rows.size());
    assertThat(TreeDump.of(lazy)).isEqualTo(TreeDump.of(eager));
    assertThat(column(lazy).children()).isEqualTo(column(eager).children());
    var r = column(lazy).bounds();
    var e = column(eager).bounds();
    assertThat(List.of(r.x(), r.y(), r.width())).isEqualTo(List.of(e.x(), e.y(), e.width()));
    assertThat(r.height()).as("its heights summed in another order").isCloseTo(e.height(), offset(0.001f));
  }

  // ---- through the runtime: scrolling to a key, and the row the view holds still ------------

  /** The list's state: its rows, and the key a mark asked to show. */
  record Model(List<Row> rows, Optional<String> reveal) {}

  private static Node<String> view(Model m, Ui<String> ui) {
    var split =
        ui.split(
            m.rows(),
            r -> "row-" + r.index(),
            "",
            r -> false,
            (Row r, Object c) -> {
              var row = ui.column(ui.text("row " + r.index())).height(r.height());
              return m.reveal().equals(Optional.of("row-" + r.index())) ? row.revealed() : row;
            });
    var shown = m.reveal().map(split::reveal).orElse(split);
    return ui.column(
            new Node.Box<String>(Axis.COLUMN, List.of(shown), Style.empty().gap(4), List.of())
                .lazy())
        .scrollY(ScrollAnchor.START)
        .grow(1)
        .key("list");
  }

  static Headless<Model, String> app(List<Row> rows, boolean reduce) {
    return Headless.start(
            Program.of(
                new Model(rows, Optional.empty()),
                LazyLayoutLawsTest::view,
                (Model m, String key) -> Next.of(new Model(m.rows(), Optional.of(key)))),
            VIEWPORT,
            Trees.TEXT,
            Platform.MAC,
            reduce)
        .settle();
  }

  private static Optional<LayoutBox<String>> rowBox(Headless<Model, String> app, String key) {
    for (var child : app.measured().root().children().getFirst().children()) {
      if (child.node() instanceof Node.Keyed<String> k && k.key().equals(Key.of(key))) {
        return Optional.of(child);
      }
    }
    return Optional.empty();
  }

  @Property(tries = 60)
  void scrollingToAnyKeyShowsIt(
      @ForAll("long") List<Float> heights, @ForAll int pick, @ForAll boolean reduce) {
    var rows = rows(heights);
    int target = Math.floorMod(pick, rows.size());
    var app = app(rows, reduce);
    app.send("row-" + target).settle().idle();
    var box = rowBox(app, "row-" + target);
    assertThat(box).as("row %d is placed", target).isPresent();
    var view = app.measured().root().bounds();
    var r = box.get().bounds();
    assertThat(r.y()).isGreaterThanOrEqualTo(view.y() - 0.5f);
    assertThat(r.bottom()).isLessThanOrEqualTo(view.bottom() + 0.5f);
  }

  @Property(tries = 60)
  void theRowAtTheTopStaysWhereItIsWhenRowsAboveItAreMeasured(
      @ForAll("long") List<Float> heights,
      @ForAll @FloatRange(min = 0.3f, max = 0.7f) float middle,
      @ForAll @IntRange(min = 100, max = 600) int up) {
    var app = app(rows(heights), true);
    float max = Scrolling.maxOffset(app.laidOut().root());
    app.scroll(200, 150, max * middle).settle();
    LayoutBox<String> held = null;
    for (var child : app.measured().root().children().getFirst().children()) {
      if (child.bounds().bottom() > 0) {
        held = child;
        break;
      }
    }
    assertThat(held).isNotNull();
    var key = (String) ((Node.Keyed<String>) held.node()).key().value();
    float expected = held.bounds().y() + up;
    app.scroll(200, 150, -up).settle();
    var after = rowBox(app, key);
    if (after.isEmpty()) {
      return; // scrolled past the rows placed around it
    }
    assertThat(after.get().bounds().y()).isCloseTo(expected, offset(0.05f));
  }

  // ---- generators --------------------------------------------------------------------------

  @Provide
  Arbitrary<Case> cases() {
    var windows =
        Arbitraries.oneOf(
            Arbitraries.just(Windows.NONE),
            Arbitraries.floats().between(-50, 20_000).map(at -> new Windows(Map.of(SCROLLER, at))));
    return Combinators.combine(
            Arbitraries.floats().between(4, 260).list().ofMinSize(0).ofMaxSize(300).map(
                LazyLayoutLawsTest::rows),
            gaps(),
            Arbitraries.of(true, false),
            windows)
        .as(Case::new);
  }

  @Provide
  Arbitrary<Float> gaps() {
    return Arbitraries.of(0f, 4f, 12f);
  }

  @Provide("short")
  Arbitrary<List<Float>> fits() {
    return Arbitraries.floats().between(4, 40).list().ofMinSize(0).ofMaxSize(12);
  }

  @Provide("long")
  Arbitrary<List<Float>> many() {
    return Arbitraries.floats().between(10, 200).list().ofMinSize(60).ofMaxSize(400);
  }
}
