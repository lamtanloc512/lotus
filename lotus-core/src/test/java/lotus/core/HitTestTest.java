package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Node;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class HitTestTest {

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

    @Property
    void pathIsAChainOfNestedBoxesUnderThePoint(@ForAll("trees") Node<String> tree,
                                               @ForAll("viewports") Size viewport, @ForAll("points") Point p) {
        var measured = Layout.measure(tree, viewport, Trees.TEXT);
        var path = HitTest.path(measured, p);
        if (path.isEmpty()) {
            assertThat(measured.root().bounds().contains(p)).isFalse();
            return;
        }
        assertThat(path.getFirst()).isSameAs(measured.root());
        for (int i = 0; i < path.size(); i++) {
            assertThat(path.get(i).bounds().contains(p)).isTrue();
            if (i > 0) {
                assertThat(path.get(i - 1).children()).contains(path.get(i));
            }
        }
        assertThat(path.getLast().children()).noneMatch(c -> c.bounds().contains(p));
    }

    @Property
    void pressGoesToTheDeepestHandlerOnThePath(@ForAll("trees") Node<String> tree,
                                              @ForAll("viewports") Size viewport, @ForAll("points") Point p) {
        var measured = Layout.measure(tree, viewport, Trees.TEXT);
        var path = HitTest.path(measured, p);
        var hit = HitTest.pressableAt(measured, p);
        if (hit.isEmpty()) {
            assertThat(path).noneMatch(b -> HitTest.pressMessage(b).isPresent());
            return;
        }
        int at = path.indexOf(hit.get());
        assertThat(at).isNotNegative();
        assertThat(path.subList(at + 1, path.size())).noneMatch(b -> HitTest.pressMessage(b).isPresent());
        assertThat(HitTest.pressAt(measured, p)).isEqualTo(HitTest.pressMessage(hit.get()));
    }

    @Example
    void pressingTheCounterButtons() {
        var measured = Layout.measure(Counter.PROGRAM.render(new Counter.Model(0)), Size.of(400, 300), Trees.TEXT);
        assertThat(HitTest.pressAt(measured, Point.of(19, 60))).contains(new Counter.Dec());
        assertThat(HitTest.pressAt(measured, Point.of(34, 60))).contains(new Counter.Inc());
        assertThat(HitTest.pressAt(measured, Point.of(27, 60))).isEmpty(); // the gap between them
        // edges: "-" spans x 16..23 and "+" spans 31..38; left edges are inside, right edges are not
        assertThat(HitTest.pressAt(measured, Point.of(16, 60))).contains(new Counter.Dec());
        assertThat(HitTest.pressAt(measured, Point.of(22.9f, 60))).contains(new Counter.Dec());
        assertThat(HitTest.pressAt(measured, Point.of(23, 60))).isEmpty();
        assertThat(HitTest.pressAt(measured, Point.of(31, 60))).contains(new Counter.Inc());
        assertThat(HitTest.pressAt(measured, Point.of(500, 60))).isEmpty(); // outside the window
    }
}
