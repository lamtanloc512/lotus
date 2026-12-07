package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.agent.Diff;
import lotus.api.Color;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The split review's bands: each run of changes joined from its rows on one side to its rows on the other. */
class RibbonsLawsTest {

    @Provide
    Arbitrary<String> source() {
        return Arbitraries.of("a", "b", "c", "d").list().ofMaxSize(16).map(lines -> String.join("\n", lines));
    }

    @Property
    void blocksCountEachChangedLineOnceInOrderWithoutOverlap(@ForAll("source") String before,
                                                             @ForAll("source") String after) {
        for (var hunk : Diff.hunks(Diff.lines(before, after), 3)) {
            var lines = hunk.lines();
            var blocks = Ribbons.blocks(lines);
            var left = lines.stream().filter(l -> l.kind() != Diff.Kind.ADDED).toList();
            var right = lines.stream().filter(l -> l.kind() != Diff.Kind.REMOVED).toList();
            int removed = 0;
            int added = 0;
            int leftEnd = 0;
            int rightEnd = 0;
            for (var b : blocks) {
                assertThat(b.left()).isGreaterThanOrEqualTo(leftEnd);
                assertThat(b.right()).isGreaterThanOrEqualTo(rightEnd);
                assertThat(b.leftCount() + b.rightCount()).isPositive();
                for (int i = 0; i < b.leftCount(); i++) {
                    assertThat(left.get(b.left() + i).kind()).isEqualTo(Diff.Kind.REMOVED);
                }
                for (int i = 0; i < b.rightCount(); i++) {
                    assertThat(right.get(b.right() + i).kind()).isEqualTo(Diff.Kind.ADDED);
                }
                leftEnd = b.left() + b.leftCount();
                rightEnd = b.right() + b.rightCount();
                removed += b.leftCount();
                added += b.rightCount();
            }
            assertThat(removed).isEqualTo(lines.stream().filter(l -> l.kind() == Diff.Kind.REMOVED).count());
            assertThat(added).isEqualTo(lines.stream().filter(l -> l.kind() == Diff.Kind.ADDED).count());
            assertThat(Ribbons.rows(lines)).isEqualTo(Math.max(left.size(), right.size()));
        }
    }

    @Example
    void aReplacementIsOneBandOfThreeShapesAtTheGutterSize() {
        var lines = Diff.lines("a\nold\nb", "a\nnew\nnewer\nb");
        var blocks = Ribbons.blocks(lines);
        assertThat(blocks).containsExactly(new Ribbons.Block(1, 1, 1, 2));
        var inks = new Ribbons.Inks(Color.rgb(255, 0, 0), Color.rgb(0, 255, 0), Color.rgb(128, 128, 128));
        var drawing = Ribbons.drawing(blocks, 56, 18, Ribbons.rows(lines), inks);
        assertThat(drawing.width()).isEqualTo(56);
        assertThat(drawing.height()).isEqualTo(4 * 18);
        assertThat(drawing.shapes()).hasSize(3);
    }

    @Property
    void aSideHasAGapWhereABandMeetsItWithNoRows(@ForAll("source") String before, @ForAll("source") String after) {
        var inks = new Ribbons.Inks(Color.rgb(255, 0, 0), Color.rgb(0, 255, 0), Color.rgb(128, 128, 128));
        for (var hunk : Diff.hunks(Diff.lines(before, after), 3)) {
            var blocks = Ribbons.blocks(hunk.lines());
            var left = Ribbons.gaps(blocks, true, inks);
            var right = Ribbons.gaps(blocks, false, inks);
            assertThat(left).extracting(Ribbons.Gap::row).containsExactlyElementsOf(
                    blocks.stream().filter(b -> b.leftCount() == 0).map(Ribbons.Block::left).toList());
            assertThat(right).extracting(Ribbons.Gap::row).containsExactlyElementsOf(
                    blocks.stream().filter(b -> b.rightCount() == 0).map(Ribbons.Block::right).toList());
        }
    }

    @Example
    void anInsertionIsALineOnTheLeftAboveTheRowAfterIt() {
        var lines = Diff.lines("a\nb", "a\nnew\nb");
        var inks = new Ribbons.Inks(Color.rgb(255, 0, 0), Color.rgb(0, 255, 0), Color.rgb(128, 128, 128));
        var blocks = Ribbons.blocks(lines);
        assertThat(Ribbons.gaps(blocks, true, inks)).containsExactly(new Ribbons.Gap(1, inks.added().withAlpha(0.75)));
        assertThat(Ribbons.gaps(blocks, false, inks)).isEmpty();
    }
}
