package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lotus.api.Node;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * A laid-out tree remembers its scrolling boxes and its last scrolled form. Law: what it remembers is what a tree
 * laid out afresh works out, for any tree and any offsets asked in any order; and asking again does not walk it again.
 */
class MeasuredMemoLawsTest {

    @Property
    void rememberedScrollingIsScrollingWorkedOutAfresh(@ForAll("trees") Node<String> tree,
                                                        @ForAll("viewports") Size viewport,
                                                        @ForAll("offsets") List<Float> asked) {
        var kept = Layout.measure(tree, viewport, Trees.TEXT);
        var ids = List.copyOf(Scrolling.boxes(kept).keySet());
        for (var offset : asked) {
            Map<NodeId, Float> offsets = new HashMap<>();
            for (var id : ids) {
                offsets.put(id, offset);
            }
            var fresh = Layout.measure(tree, viewport, Trees.TEXT);
            assertThat(Scrolling.boxes(kept)).isEqualTo(Scrolling.boxes(fresh));
            assertThat(Scrolling.apply(kept, offsets)).isEqualTo(Scrolling.apply(fresh, offsets));
            assertThat(Scrolling.apply(kept, offsets).root()).isEqualTo(Scrolling.apply(fresh, offsets).root());
        }
    }

    @Property
    void askingAgainDoesNotWalkTheTreeAgain(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport,
                                            @ForAll("offsets") List<Float> asked) {
        var m = Layout.measure(tree, viewport, Trees.TEXT);
        assertThat(Scrolling.boxes(m)).isSameAs(Scrolling.boxes(m));
        for (var offset : asked) {
            var offsets = new HashMap<NodeId, Float>();
            Scrolling.boxes(m).keySet().forEach(id -> offsets.put(id, offset));
            assertThat(Scrolling.apply(m, offsets)).isSameAs(Scrolling.apply(m, new HashMap<>(offsets)));
        }
    }

    @Provide
    Arbitrary<Node<String>> trees() {
        return Trees.trees();
    }

    @Provide
    Arbitrary<Size> viewports() {
        return Trees.viewports();
    }

    @Provide
    Arbitrary<List<Float>> offsets() {
        return Arbitraries.of(0f, 10f, 35.5f, 200f).list().ofMinSize(1).ofMaxSize(4);
    }
}
