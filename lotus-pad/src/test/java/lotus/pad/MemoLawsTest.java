package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;

/** A memo answers as its function does, works out a lately asked input once, and stays within its bounds. */
class MemoLawsTest {

    @Property
    void itAnswersAsTheFunctionDoes(@ForAll @Size(max = 200) List<@IntRange(min = 0, max = 40) Integer> asked,
                                    @ForAll @IntRange(min = 1, max = 20) int entries) {
        var memo = new Memo<Integer, String>(entries, 1_000, k -> 1);
        for (var k : asked) {
            assertThat(memo.get(k, x -> "v" + x * x)).isEqualTo("v" + k * k);
        }
    }

    @Property
    void aLatelyAskedInputIsWorkedOutOnce(@ForAll @IntRange(min = 0, max = 1000) int key,
                                          @ForAll @IntRange(min = 2, max = 50) int times) {
        var memo = new Memo<Integer, Integer>(8, 1_000, k -> 1);
        var calls = new AtomicInteger();
        for (int i = 0; i < times; i++) {
            memo.get(key, k -> calls.incrementAndGet());
        }
        assertThat(calls).hasValue(1);
    }

    @Property
    void theLeastLatelyUsedGoFirst(@ForAll @IntRange(min = 2, max = 10) int entries) {
        var memo = new Memo<Integer, Integer>(entries, 1_000, k -> 1);
        var calls = new AtomicInteger();
        for (int k = 0; k <= entries; k++) {
            memo.get(k, x -> calls.incrementAndGet());
        }
        memo.get(0, x -> calls.incrementAndGet()); // pushed out by the last one
        memo.get(entries, x -> calls.incrementAndGet()); // still kept
        assertThat(calls).hasValue(entries + 2);
    }
}
