package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import lotus.api.Axis;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** Laws of the editor's pane layouts: one, two or three panes of equal size. */
class PaneLayoutLawsTest {

    private static void shares(Panes.Pane p, double share, List<Double> out) {
        switch (p) {
            case Panes.Leaf l -> out.add(share);
            case Panes.Split s -> {
                shares(s.first(), share * s.ratio(), out);
                shares(s.second(), share * (1 - s.ratio()), out);
            }
        }
    }

    @Property
    void aLayoutHasThatManyPanesOfEqualSizeAlongOneAxis(@ForAll @IntRange(min = 1, max = 4) int count,
                                                         @ForAll @IntRange(min = 1, max = 6) int tabs,
                                                         @ForAll boolean row) {
        var open = IntStream.range(0, tabs).map(i -> i * 3 + 1).boxed().toList();
        var axis = row ? Axis.ROW : Axis.COLUMN;
        var p = Panes.layout(count, axis, open, open.getLast());
        assertThat(p.leaves()).hasSize(count);
        var out = new ArrayList<Double>();
        shares(p.root(), 1, out);
        out.forEach(s -> assertThat(s).isCloseTo(1.0 / count, within(1e-5)));
        assertSplits(p.root(), axis);
    }

    private static void assertSplits(Panes.Pane p, Axis axis) {
        if (p instanceof Panes.Split s) {
            assertThat(s.axis()).isEqualTo(axis);
            assertSplits(s.first(), axis);
            assertSplits(s.second(), axis);
        }
    }

    @Property
    void everyTabIsInAPaneTheFirstShowsTheShownOneAndEveryPaneShowsAnOpenTab(
            @ForAll @IntRange(min = 1, max = 4) int count, @ForAll @IntRange(min = 1, max = 6) int tabs,
            @ForAll @IntRange(min = 0, max = 5) int pick) {
        var open = IntStream.range(0, tabs).boxed().toList();
        int shown = open.get(pick % tabs);
        var p = Panes.layout(count, Axis.ROW, open, shown);
        var first = p.leaves().getFirst();
        var held = p.leaves().stream().flatMap(l -> l.tabs().stream()).toList();
        assertThat(held).containsAll(open);
        assertThat(first.tabs()).contains(shown);
        assertThat(first.shown()).isEqualTo(shown);
        assertThat(p.focusedLeaf().id()).isEqualTo(first.id());
        p.leaves().forEach(l -> assertThat(open).contains(l.shown()));
        var others = p.leaves().stream().skip(1).map(Panes.Leaf::shown).toList();
        if (tabs >= count) { // enough tabs: each pane shows another file
            assertThat(others).doesNotHaveDuplicates().doesNotContain(shown);
            assertThat(held).as("each tab in one pane").doesNotHaveDuplicates();
        }
    }

    @Property
    void theIdsOfTheTreeAreDistinct(@ForAll @IntRange(min = 1, max = 4) int count) {
        var p = Panes.layout(count, Axis.ROW, List.of(1, 2), 1);
        var ids = new ArrayList<Integer>();
        collect(p.root(), ids);
        assertThat(ids).doesNotHaveDuplicates();
    }

    private static void collect(Panes.Pane p, List<Integer> ids) {
        ids.add(p.id());
        if (p instanceof Panes.Split s) {
            collect(s.first(), ids);
            collect(s.second(), ids);
        }
    }
}
