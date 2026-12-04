package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Node;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The index a placed tree is read through. Laws: each target it lists is the one found by its id, path and all; a
 * shared path equals the list of its nodes; the grids it lists are the tree's grids that are told their size.
 */
class IndexLawsTest {

    @Property(tries = 300)
    void everyTargetIsTheOneFoundByItsId(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size size) {
        var placed = Layout.measure(tree, size, Trees.TEXT);
        for (var target : FocusTree.focusables(placed)) {
            var found = FocusTree.find(placed, target.id()).orElseThrow();
            assertThat(target.path()).isEqualTo(found.path()).hasSameHashCodeAs(found.path());
            assertThat(List.copyOf(target.path())).isEqualTo(found.path());
            assertThat(target.box()).isSameAs(found.box());
        }
    }

    @Property(tries = 300)
    void theGridsAreThoseThatAreToldTheirSize(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size size) {
        var placed = Layout.measure(tree, size, Trees.TEXT);
        var all = new ArrayList<LayoutBox<String>>();
        collect(placed.root(), all);
        var told = all.stream()
                .filter(b -> b.content() instanceof Node.Grid<String> g && g.on().resize().isPresent())
                .toList();
        assertThat(placed.index().grids()).containsExactlyElementsOf(told);
    }

    private static void collect(LayoutBox<String> box, List<LayoutBox<String>> out) {
        out.add(box);
        box.children().forEach(c -> collect(c, out));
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
