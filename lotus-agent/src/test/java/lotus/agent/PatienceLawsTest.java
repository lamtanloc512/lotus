package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** How long a silent backend is waited for. */
class PatienceLawsTest {

    @Property
    void theVerdictNeverGetsBetterAsTheSilenceGrows(@ForAll @IntRange(min = 0, max = 4000) int a,
                                                    @ForAll @IntRange(min = 0, max = 4000) int b) {
        var low = Math.min(a, b);
        var high = Math.max(a, b);
        assertThat(Patience.DEFAULT.judge(Duration.ofSeconds(low)).ordinal())
                .isLessThanOrEqualTo(Patience.DEFAULT.judge(Duration.ofSeconds(high)).ordinal());
    }

    @Property
    void silenceUnderTheNoticeIsFineAndTheLimitGivesUp(@ForAll @IntRange(min = 1, max = 100) int notice,
                                                       @ForAll @IntRange(min = 0, max = 1000) int extra) {
        var p = new Patience(Duration.ofSeconds(1), Duration.ofSeconds(notice), Duration.ofSeconds(notice + extra));
        assertThat(p.judge(Duration.ofSeconds(notice).minusMillis(1))).isEqualTo(Patience.Verdict.FINE);
        assertThat(p.judge(Duration.ofSeconds(notice + extra))).isEqualTo(Patience.Verdict.GIVE_UP);
    }

    @Example
    void theWordsSayWhoAndHowLong() {
        assertThat(Patience.waiting("Codex", Duration.ofSeconds(45))).isEqualTo("Waiting for Codex… 45 s");
        assertThat(Patience.waiting("Codex", Duration.ofSeconds(185))).isEqualTo("Waiting for Codex… 3 min 05 s");
        assertThat(Patience.DEFAULT.gaveUp("Codex")).startsWith("Codex said nothing for 10 min");
    }
}
