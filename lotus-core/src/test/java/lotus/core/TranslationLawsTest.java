package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Keystroke;
import lotus.api.Node;
import lotus.api.Platform;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Laws of scrolling as a translation ({@link Offsets}): a frame that keeps the laid-out tree and its offsets answers
 * every question about the screen as the copied tree with screen bounds ({@link Scrolling#copy}) does.
 */
class TranslationLawsTest {

    @Provide
    Arbitrary<Node<String>> trees() {
        return Trees.trees();
    }

    @Provide
    Arbitrary<Size> viewports() {
        return Trees.viewports();
    }

    @Provide
    Arbitrary<List<Interaction.Event>> gestures() {
        var c = Arbitraries.floats().between(-50f, 850f);
        var point = Combinators.combine(c, c).as(Point::new);
        var wheel = Combinators.combine(point, Arbitraries.floats().between(-400f, 400f))
                .as((p, dy) -> (Interaction.Event) new Interaction.Wheel(p, 0, dy));
        var key = Arbitraries.of("down", "pagedown", "end", "tab")
                .map(k -> (Interaction.Event) new Interaction.KeyDown(Keystroke.parse(k, Platform.MAC)));
        return Arbitraries.oneOf(wheel, wheel, wheel, key).list().ofMaxSize(8);
    }

    @Provide
    Arbitrary<List<Point>> points() {
        var c = Arbitraries.floats().between(-20f, 820f);
        return Combinators.combine(c, c).as(Point::new).list().ofMinSize(1).ofMaxSize(12);
    }

    private static Measured<String> placed(Node<String> tree, Size viewport, List<Interaction.Event> events) {
        var m = Layout.measure(tree, viewport, Trees.TEXT);
        Interaction.State<String> s = Interaction.initial(true);
        for (var e : events) {
            s = Interaction.step(s, e, m, Trees.TEXT, Platform.MAC).state();
        }
        return Interaction.placed(s, m);
    }

    /** Law: the boxes under a point are the copy's, and each stands on screen where the copy's box stands. */
    @Property
    void hittingTheTranslatedFrameHitsTheCopy(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport,
                                              @ForAll("gestures") List<Interaction.Event> events,
                                              @ForAll("points") List<Point> points) {
        var placed = placed(tree, viewport, events);
        var copy = Scrolling.copy(placed);
        for (var p : points) {
            var path = HitTest.path(placed, p);
            var copied = HitTest.path(copy, p);
            assertThat(path).hasSameSizeAs(copied);
            for (int i = 0; i < path.size(); i++) {
                assertThat(path.get(i).node()).isSameAs(copied.get(i).node());
                assertThat(placed.screen(path, i)).isEqualTo(copied.get(i).bounds());
            }
        }
    }

    /** Law: a press sends what a press on the copy sends; the pointer's shape and the focus it takes are the copy's. */
    @Property
    void pressesAndPointerShapesAreTheCopys(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport,
                                            @ForAll("gestures") List<Interaction.Event> events,
                                            @ForAll("points") List<Point> points) {
        var placed = placed(tree, viewport, events);
        var copy = Scrolling.copy(placed);
        for (var p : points) {
            assertThat(HitTest.pressAt(placed, p)).isEqualTo(HitTest.pressAt(copy, p));
            assertThat(Cursors.at(placed, p, q -> false)).isEqualTo(Cursors.at(copy, p, q -> false));
            assertThat(FocusTree.at(placed, p).map(FocusTree.Target::id))
                    .isEqualTo(FocusTree.at(copy, p).map(FocusTree.Target::id));
        }
    }

    /** Law: every focusable box stands on screen where its copy stands. */
    @Property
    void everyTargetStandsWhereItsCopyStands(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport,
                                             @ForAll("gestures") List<Interaction.Event> events) {
        var placed = placed(tree, viewport, events);
        var copy = Scrolling.copy(placed);
        var ids = new java.util.ArrayList<NodeId>(Scrolling.boxes(placed).keySet());
        FocusTree.focusables(placed).forEach(t -> ids.add(t.id()));
        for (var id : ids) {
            var target = FocusTree.find(placed, id).orElseThrow();
            var copied = FocusTree.find(copy, id).orElseThrow();
            assertThat(placed.screen(target)).isEqualTo(copied.box().bounds());
        }
    }

    /** Law: the copy of a copy is the copy, so a dump reads the same from either. */
    @Property
    void theCopyIsAFixedPoint(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport,
                              @ForAll("gestures") List<Interaction.Event> events) {
        var placed = placed(tree, viewport, events);
        var copy = Scrolling.copy(placed);
        assertThat(copy.offsets().isEmpty()).isTrue();
        assertThat(TreeDump.of(placed)).isEqualTo(TreeDump.of(copy));
    }
}
