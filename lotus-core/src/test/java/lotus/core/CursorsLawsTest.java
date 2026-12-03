package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Axis;
import lotus.api.Cursor;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Style;
import lotus.api.Ui;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of the mouse pointer's shape: what {@link Cursors} and {@link Interaction#cursor} make of a frame. */
class CursorsLawsTest {

    private static final Ui<String> UI = Ui.of();

    @Provide
    Arbitrary<Node<String>> trees() {
        return Trees.trees();
    }

    @Provide
    Arbitrary<Size> viewports() {
        return Trees.viewports();
    }

    @Provide
    Arbitrary<Point> points() {
        var c = Arbitraries.floats().between(-50f, 850f);
        return Combinators.combine(c, c).as(Point::new);
    }

    @Provide
    Arbitrary<Cursor> shapes() {
        return Arbitraries.of(Cursor.class);
    }

    private static boolean overAnInput(Measured<String> measured, Point p) {
        var path = HitTest.path(measured, p);
        return !path.isEmpty() && path.getLast().content() instanceof Node.Input<String>;
    }

    /** Law: with no style and no drag handler, the I-beam is over text inputs and everything else, buttons too, is the arrow. */
    @Property
    void withoutStylesTheShapeIsTheIBeamOverInputsAndTheArrowElsewhere(@ForAll("trees") Node<String> tree,
                                                                      @ForAll("viewports") Size viewport,
                                                                      @ForAll("points") Point p) {
        var measured = Layout.measure(tree, viewport, Trees.TEXT);
        assertThat(Cursors.at(measured, p, _ -> false))
                .isEqualTo(overAnInput(measured, p) ? Cursor.TEXT : Cursor.ARROW);
    }

    /** Law: a style on a box reaches all that is inside it, except what has a shape of its own (an input's I-beam). */
    @Property
    void aStyleOnABoxReachesWhatIsInsideIt(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport,
                                          @ForAll("points") Point p, @ForAll("shapes") Cursor shape) {
        Node<String> wrapped = new Node.Box<>(Axis.COLUMN, List.of(tree), Style.empty().cursor(shape).grow(1), List.of());
        var measured = Layout.measure(wrapped, viewport, Trees.TEXT);
        if (HitTest.path(measured, p).isEmpty()) {
            return;
        }
        assertThat(Cursors.at(measured, p, _ -> false)).isEqualTo(overAnInput(measured, p) ? Cursor.TEXT : shape);
    }

    /** Law: the nearest style around the pointer decides, even over an input. */
    @Property
    void theNearestStyleDecides(@ForAll("shapes") Cursor outer, @ForAll("shapes") Cursor inner,
                                @ForAll("shapes") Cursor field) {
        Node<String> tree = UI.column(UI.column(UI.row().width(100).height(20), UI.input("", "", s -> s)
                .style(Style.empty().cursor(field).height(20))).cursor(inner)).cursor(outer);
        var measured = Layout.measure(tree, Size.of(400, 300), Trees.TEXT);
        assertThat(Cursors.at(measured, Point.of(10, 10), _ -> false)).isEqualTo(inner);
        assertThat(Cursors.at(measured, Point.of(10, 30), _ -> false)).isEqualTo(field);
    }

    /** Law: the shape depends on the frame and the point, nothing else. */
    @Property
    void theShapeIsAFunctionOfTheFrameAndThePoint(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport,
                                                  @ForAll("points") Point p) {
        var measured = Layout.measure(tree, viewport, Trees.TEXT);
        assertThat(Cursors.at(measured, p, _ -> false)).isEqualTo(Cursors.at(
                Layout.measure(tree, viewport, Trees.TEXT), Point.of(p.x(), p.y()), _ -> false));
    }

    @Example
    void aDraggedBoxShowsResizeArrowsAlongItsAxisUnlessAPressableLiesNearer() {
        Node<String> tree = UI.row(UI.row().width(100).height(50),
                UI.row().width(10).height(50).onDrag(Axis.ROW, d -> "drag"),
                UI.column(UI.row().width(10).height(10).onDrag(Axis.COLUMN, d -> "drag"),
                        UI.button("go", "m").width(30).height(20)).width(50));
        var measured = Layout.measure(tree, Size.of(400, 100), Trees.TEXT);
        assertThat(Cursors.at(measured, Point.of(105, 25), _ -> false)).isEqualTo(Cursor.RESIZE_COLUMN);
        assertThat(Cursors.at(measured, Point.of(115, 5), _ -> false)).isEqualTo(Cursor.RESIZE_ROW);
        assertThat(Cursors.at(measured, Point.of(115, 20), _ -> false)).isEqualTo(Cursor.ARROW);
        assertThat(Cursors.at(measured, Point.of(10, 10), _ -> false)).isEqualTo(Cursor.ARROW);
    }

    @Example
    void anEditorsTextIsAnIBeamAndItsStyleOutranksIt() {
        Node<String> tree = UI.column(UI.editor(lotus.api.Rope.of("hi"), c -> "c").style(Style.empty().height(40)),
                UI.editor(lotus.api.Rope.of("hi"), c -> "c").style(Style.empty().cursor(Cursor.NOT_ALLOWED).height(40)));
        var measured = Layout.measure(tree, Size.of(400, 100), Trees.TEXT);
        assertThat(Cursors.at(measured, Point.of(10, 10), _ -> true)).isEqualTo(Cursor.TEXT);
        assertThat(Cursors.at(measured, Point.of(10, 10), _ -> false)).as("its gutter").isEqualTo(Cursor.ARROW);
        assertThat(Cursors.at(measured, Point.of(10, 50), _ -> true)).isEqualTo(Cursor.NOT_ALLOWED);
    }

    /** A point on a random frame to move the pointer to, or out of the window. */
    @Provide
    Arbitrary<List<Pointer.Event>> events() {
        var at = points();
        return Arbitraries.oneOf(
                at.map(p -> (Pointer.Event) new Pointer.Move(p)),
                at.map(p -> (Pointer.Event) new Pointer.Down(p)),
                at.map(p -> (Pointer.Event) new Pointer.Up(p)),
                Arbitraries.just((Pointer.Event) new Pointer.Leave())).list().ofMaxSize(12);
    }

    /**
     * Law: after every event the shape the host was last told is the shape {@link Interaction#cursor} gives, and
     * the host is told exactly when that changed, once.
     */
    @Property
    void theHostIsToldTheShapeOfTheStateAfterEveryEventAndOnlyWhenItChanged(@ForAll("trees") Node<String> tree,
                                                                           @ForAll("viewports") Size viewport,
                                                                           @ForAll("events") List<Pointer.Event> events) {
        var measured = Layout.measure(tree, viewport, Trees.TEXT);
        var state = Interaction.<String>initial();
        for (var e : events) {
            var before = state.reach().shown();
            var step = Interaction.step(state, new Interaction.PointerInput(e), measured, Trees.TEXT, Platform.MAC);
            state = step.state();
            var told = new ArrayList<Cursor>();
            for (var effect : step.effects()) {
                if (effect instanceof Interaction.SetCursor<String>(var shape)) {
                    told.add(shape);
                }
            }
            var now = Interaction.cursor(state, Interaction.placed(state, measured), Trees.TEXT);
            assertThat(state.reach().shown()).isEqualTo(now);
            assertThat(told).isEqualTo(now == before ? List.of() : List.of(now));
        }
    }

    /** Law: as above, in a frame whose text is selectable, so drags over it select (and keep the I-beam). */
    @Property
    void theHostIsToldTheShapeOverSelectableTextToo(@ForAll("trees") Node<String> tree,
                                                    @ForAll("viewports") Size viewport,
                                                    @ForAll("events") List<Pointer.Event> events) {
        theHostIsToldTheShapeOfTheStateAfterEveryEventAndOnlyWhenItChanged(selectable(tree), viewport, events);
    }

    private static Node<String> selectable(Node<String> tree) {
        return new Node.Box<>(Axis.COLUMN, List.of(tree), Style.empty().selectable(true).grow(1), List.of());
    }

    private static boolean overText(Measured<String> measured, Point p) {
        var path = HitTest.path(measured, p);
        return path.stream().anyMatch(b -> b.content() instanceof Node.Text<String>);
    }

    /** Law: making text selectable changes the shape over text only. */
    @Property
    void selectableTextChangesNothingAwayFromText(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport,
                                                  @ForAll("points") Point p) {
        var plain = Layout.measure(new Node.Box<>(Axis.COLUMN, List.of(tree), Style.empty().grow(1), List.of()), viewport,
                Trees.TEXT);
        var measured = Layout.measure(selectable(tree), viewport, Trees.TEXT);
        if (!overText(measured, p)) {
            assertThat(Cursors.at(measured, p, _ -> false)).isEqualTo(Cursors.at(plain, p, _ -> false));
        }
    }

    /** Law: over a selectable text the nearest of a cursor style, a pressable box and the box making it selectable decides. */
    @Example
    void selectableTextIsAnIBeamUnlessSomethingNearerSaysOtherwise() {
        Node<String> tree = UI.column(
                UI.text("plain"),
                UI.row(UI.text("link")).cursor(Cursor.HAND),
                UI.button("button", "m"),
                UI.column(UI.text("off")).style(Style.empty().selectable(false)),
                UI.text("own").cursor(Cursor.CROSSHAIR)).selectable();
        var measured = Layout.measure(tree, Size.of(400, 300), Trees.TEXT);
        var shapes = new ArrayList<Cursor>();
        for (var label : List.of("plain", "link", "button", "off", "own")) {
            shapes.add(Cursors.at(measured, textBounds(measured.root(), label).center(), _ -> false));
        }
        assertThat(shapes).containsExactly(Cursor.TEXT, Cursor.HAND, Cursor.ARROW, Cursor.ARROW, Cursor.CROSSHAIR);
    }

    private static Rect textBounds(LayoutBox<String> box, String label) {
        if (box.content() instanceof Node.Text<String> t && t.content().equals(label)) {
            return box.bounds();
        }
        return box.children().stream().map(c -> textBounds(c, label)).filter(java.util.Objects::nonNull).findFirst()
                .orElse(null);
    }

    @Example
    void aDragKeepsItsShapeWhereverThePointerGoes() {
        Node<String> tree = UI.row(UI.row().width(200).height(100), UI.row().width(6).height(100)
                .onDrag(Axis.ROW, d -> "drag"), UI.row().grow(1));
        var measured = Layout.measure(tree, Size.of(600, 300), Trees.TEXT);
        var s = Interaction.<String>initial();
        var seen = new ArrayList<Cursor>();
        for (Pointer.Event e : List.<Pointer.Event>of(new Pointer.Move(Point.of(203, 50)),
                new Pointer.Down(Point.of(203, 50)), new Pointer.Move(Point.of(400, 50)),
                new Pointer.Move(Point.of(50, 50)), new Pointer.Up(Point.of(50, 50)))) {
            s = Interaction.step(s, new Interaction.PointerInput(e), measured, Trees.TEXT, Platform.MAC).state();
            seen.add(s.reach().shown());
        }
        assertThat(seen).containsExactly(Cursor.RESIZE_COLUMN, Cursor.RESIZE_COLUMN, Cursor.RESIZE_COLUMN,
                Cursor.RESIZE_COLUMN, Cursor.ARROW);
    }
}
