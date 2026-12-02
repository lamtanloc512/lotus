package lotus.process;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

class OutputTailLawsTest {

    @Provide
    Arbitrary<byte[]> chunks() {
        return Generators.chunks(20);
    }

    @Provide
    Arbitrary<List<byte[]>> appends() {
        return Generators.chunks(20).list().ofMaxSize(8);
    }

    @Provide
    Arbitrary<OutputTail> tails() {
        return Combinators.combine(Arbitraries.integers().between(1, 16), appends())
                .as(OutputTailLawsTest::fold);
    }

    private static OutputTail fold(int capacity, List<byte[]> chunks) {
        var tail = OutputTail.empty(capacity);
        for (byte[] chunk : chunks) {
            tail = tail.append(chunk);
        }
        return tail;
    }

    private static byte[] concat(List<byte[]> chunks) {
        var all = new ByteArrayOutputStream();
        chunks.forEach(all::writeBytes);
        return all.toByteArray();
    }

    private static byte[] last(byte[] all, long n) {
        return Arrays.copyOfRange(all, all.length - (int) n, all.length);
    }

    @Property
    void bounded(@ForAll @IntRange(min = 1, max = 16) int capacity, @ForAll("appends") List<byte[]> chunks) {
        var tail = fold(capacity, chunks);
        assertThat(tail.bytes()).hasSize((int) Math.min(capacity, tail.total()));
        assertThat(tail.total()).isEqualTo(concat(chunks).length);
    }

    @Property
    void keepsTheSuffix(@ForAll @IntRange(min = 1, max = 16) int capacity, @ForAll("appends") List<byte[]> chunks) {
        byte[] all = concat(chunks);
        assertThat(fold(capacity, chunks).bytes()).isEqualTo(last(all, Math.min(capacity, all.length)));
    }

    @Property
    void chunkingDoesNotMatter(@ForAll("tails") OutputTail t, @ForAll("chunks") byte[] a, @ForAll("chunks") byte[] b) {
        assertThat(t.append(a).append(b)).isEqualTo(t.append(concat(List.of(a, b))));
    }

    @Property
    void appendingNothingIsIdentity(@ForAll("tails") OutputTail t) {
        assertThat(t.append(new byte[0])).isEqualTo(t);
    }

    @Property
    void offsetsReadTheEnd(@ForAll("tails") OutputTail t, @ForAll @IntRange(min = 0, max = 200) int pick) {
        assertThat(t.since(t.start())).isEqualTo(t.bytes());
        assertThat(t.since(t.total())).isEmpty();
        long kept = t.total() - t.start();
        long o = t.start() + (kept == 0 ? 0 : pick % (kept + 1));
        assertThat(t.since(o)).isEqualTo(last(t.bytes(), t.total() - o));
    }

    @Property
    void olderOffsetsClampAndLaterOnesAreEmpty(@ForAll("tails") OutputTail t,
                                                @ForAll @IntRange(min = 0, max = 400) int o) {
        byte[] since = t.since(o);
        if (o >= t.total()) {
            assertThat(since).isEmpty();
        } else if (o <= t.start()) {
            assertThat(since).isEqualTo(t.bytes());
        }
    }

    @Property
    void appendingCopiesAndBytesIsACopy(@ForAll("tails") OutputTail t, @ForAll("chunks") byte[] chunk) {
        var next = t.append(chunk);
        var before = next.bytes();
        Arrays.fill(chunk, (byte) 7);
        Arrays.fill(next.bytes(), (byte) 9);
        assertThat(next.bytes()).isEqualTo(before);
    }

    @Example
    void validation() {
        assertThatThrownBy(() -> OutputTail.empty(0)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("0");
        assertThatThrownBy(() -> OutputTail.empty(4).since(-1)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("-1");
        assertThat(OutputTail.empty(3).append(new byte[] {1, 2, 3, 4, 5}).toString())
                .isEqualTo("OutputTail[capacity=3, total=5, kept=3]");
    }
}
