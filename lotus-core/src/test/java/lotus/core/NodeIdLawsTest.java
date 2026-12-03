package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import lotus.api.Key;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** An id is its steps: however it was built, it equals, hashes and reads as the list of its steps. */
class NodeIdLawsTest {

    @Property
    void anIdBuiltStepByStepIsTheIdOfItsSteps(@ForAll("steps") List<Object> steps) {
        var walked = NodeId.ROOT;
        for (var step : steps) {
            walked = walked.child(step);
        }
        var listed = new NodeId(steps);
        assertThat(walked).isEqualTo(listed);
        assertThat(walked.hashCode()).isEqualTo(listed.hashCode()).isEqualTo(steps.hashCode());
        assertThat(walked.steps()).isEqualTo(steps);
        assertThat(walked.toString()).isEqualTo(listed.toString());
    }

    @Property
    void idsAreEqualExactlyWhenTheirStepsAre(@ForAll("steps") List<Object> a, @ForAll("steps") List<Object> b) {
        assertThat(new NodeId(a).equals(new NodeId(b))).isEqualTo(a.equals(b));
    }

    @Example
    void theEmptyPathIsTheRoot() {
        assertThat(new NodeId(List.of())).isEqualTo(NodeId.ROOT).hasToString("/");
        assertThat(NodeId.ROOT.child(Key.of("a")).child(2)).hasToString("/key:a/2");
        assertThatThrownBy(() -> NodeId.ROOT.child("text")).isInstanceOf(IllegalArgumentException.class);
    }

    /** The runtime makes and hashes an id per node it walks, every frame: neither walks the steps above it again. */
    @Example
    void makingAndHashingAnIdLooksAtEachStepOnce() {
        var counted = new int[1];
        record Counting(int n, int[] counted) {
            @Override
            public int hashCode() {
                counted[0]++;
                return n;
            }
        }
        var id = NodeId.ROOT;
        for (int i = 0; i < 1000; i++) {
            id = id.child(Key.of(new Counting(i, counted)));
            id.hashCode();
        }
        assertThat(counted[0]).isEqualTo(1000);
    }

    @Provide
    Arbitrary<List<Object>> steps() {
        Arbitrary<Object> index = Arbitraries.integers().between(0, 3).map(i -> i);
        Arbitrary<Object> key = Arbitraries.of("a", "b", "c").map(Key::of);
        return Arbitraries.oneOf(index, key).list().ofMaxSize(5);
    }
}
