package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Random;
import net.jqwik.api.Example;

/** The benchmark's counting, on a text small enough for a test: nodes built and units copied, never time. */
class RopeBenchTest {

    @Example
    void anEditBuildsAPathOfNodesAndCopiesAFewChunksWhateverTheSize() {
        var rnd = new Random(3);
        int[] nodesBuilt = new int[2];
        int index = 0;
        for (int units : new int[] {200_000, 3_200_000}) {
            var rope = Rope.of(RopeBench.text(units));
            int worstNodes = 0;
            for (int i = 0; i < 40; i++) {
                int at = rnd.nextInt(rope.length());
                var next = rope.replace(at, at, Rope.of("x"));
                var counts = RopeBench.countEdit(rope, next);
                worstNodes = Math.max(worstNodes, counts.nodes());
                assertThat(counts.chars()).isLessThanOrEqualTo(4 * RopeTree.DEFAULT.maxLeaf);
                assertThat(counts.nodes()).isLessThanOrEqualTo(8 * (next.root().height() + 2));
                rope = next;
            }
            nodesBuilt[index++] = worstNodes;
        }
        assertThat(nodesBuilt[1]).as("sixteen times the text, about one more level").isLessThanOrEqualTo(nodesBuilt[0] + 40);
    }
}
