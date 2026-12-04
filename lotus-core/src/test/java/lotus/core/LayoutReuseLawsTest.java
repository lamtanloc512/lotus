package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Axis;
import lotus.api.Node;
import lotus.api.Style;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * A layout that takes over what the last one found for the nodes both trees share. Law: the result equals a layout
 * from nothing, whatever was laid out before, in whatever viewport; and a tree laid out again in the same viewport
 * is the same placed tree.
 */
class LayoutReuseLawsTest {

    private static Node<String> column(Node<String> first, Node<String> second) {
        return new Node.Box<>(Axis.COLUMN, List.of(first, second), Style.empty(), List.of());
    }

    private static Node<String> row(Node<String> first, Node<String> second) {
        return new Node.Box<>(Axis.ROW, List.of(first, second), Style.empty().gap(4), List.of());
    }

    @Property(tries = 300)
    void reuseNeverChangesTheLayout(@ForAll("trees") Node<String> a, @ForAll("trees") Node<String> b,
                                    @ForAll("trees") Node<String> x, @ForAll("viewports") Size before,
                                    @ForAll("viewports") Size after) {
        var first = Layout.measure(column(a, b), before, Trees.TEXT, null);
        for (var next : List.of(column(a, b), column(x, b), column(a, x), row(b, a), a, column(column(a, b), x))) {
            var fresh = Layout.measure(next, after, Trees.TEXT);
            assertThat(Layout.measure(next, after, Trees.TEXT, first)).isEqualTo(fresh);
            var chained = Layout.measure(next, after, Trees.TEXT, Layout.measure(column(x, a), after, Trees.TEXT, first));
            assertThat(chained).isEqualTo(fresh);
        }
    }

    @Property(tries = 200)
    void theSameTreeInTheSameViewportIsPlacedOnce(@ForAll("trees") Node<String> a, @ForAll("viewports") Size size) {
        var tree = column(a, a);
        var first = Layout.measure(tree, size, Trees.TEXT, null);
        assertThat(Layout.measure(tree, size, Trees.TEXT, first).root()).isSameAs(first.root());
    }

    @Property(tries = 200)
    void anotherMeasurerTakesNothingOver(@ForAll("trees") Node<String> a, @ForAll("viewports") Size size) {
        var other = TextMeasurer.monospace();
        var first = Layout.measure(column(a, a), size, other, null);
        assertThat(Layout.measure(column(a, a), size, Trees.TEXT, first)).isEqualTo(Layout.measure(column(a, a), size, Trees.TEXT));
    }

    @Provide
    Arbitrary<Node<String>> trees() {
        return Trees.trees();
    }

    @Provide
    Arbitrary<Size> viewports() {
        return Trees.viewports();
    }
}
