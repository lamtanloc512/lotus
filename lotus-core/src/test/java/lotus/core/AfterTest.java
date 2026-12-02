package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Program;
import lotus.api.Ui;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;

/** Delayed messages come when the clock passes their time, in order of time, ties in order of asking. */
class AfterTest {

    @Property(tries = 200)
    void delayedMessagesComeInOrderOfTime(@ForAll @Size(max = 12) List<@IntRange(max = 5000) Integer> delays,
                                          @ForAll @IntRange(min = 1, max = 3000) int step) {
        Cmd<Integer> all = Cmd.none();
        for (int i = 0; i < delays.size(); i++) {
            all = all.combine(Cmd.after(Duration.ofMillis(delays.get(i)), i));
        }
        var program = Program.<List<Integer>, Integer>of(List.of(), all, (s, ui) -> Ui.<Integer>of().column(),
                (s, m) -> {
                    var next = new ArrayList<>(s);
                    next.add(m);
                    return Next.of(next);
                });
        try (var loop = Loop.inline(program, lotus.core.Size.of(10, 10), Trees.TEXT)) {
            long now = 0;
            while (now <= 5000) {
                loop.frame();
                for (int i : loop.state()) {
                    assertThat((long) delays.get(i)).isLessThanOrEqualTo(now); // never early
                }
                loop.advance(Duration.ofMillis(step));
                now += step;
            }
            loop.frame();
            var expected = new ArrayList<Integer>();
            for (int i = 0; i < delays.size(); i++) {
                expected.add(i);
            }
            expected.sort(Comparator.comparing((Integer i) -> delays.get(i)).thenComparing(i -> i));
            assertThat(loop.state()).isEqualTo(expected);
        }
    }
}
