package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** The pauses between retries and which failures are worth one. */
class ResilientLawsTest {

    @Property
    void theDelayStartsAtTheInitialNeverShrinksAndNeverPassesTheMaximum(@ForAll @IntRange(min = 1, max = 5000) int initial,
                                                                       @ForAll @IntRange(min = 0, max = 100_000) int extra,
                                                                       @ForAll @IntRange(min = 1, max = 60) int n) {
        var b = new Resilient.Backoff(n, Duration.ofMillis(initial), Duration.ofMillis(initial + extra));
        assertThat(b.delay(1)).isEqualTo(Duration.ofMillis(initial));
        for (int i = 1; i < n; i++) {
            assertThat(b.delay(i + 1)).isGreaterThanOrEqualTo(b.delay(i));
        }
        assertThat(b.delay(n)).isLessThanOrEqualTo(Duration.ofMillis(initial + extra));
    }

    @Example
    void theDefaultTotalWaitIsBounded() {
        var b = Resilient.Backoff.DEFAULT;
        Duration total = Duration.ZERO;
        for (int i = 1; i <= b.retries(); i++) {
            total = total.plus(b.delay(i));
        }
        assertThat(total).isLessThanOrEqualTo(Duration.ofMinutes(2));
    }

    @Property
    void aStatusIsRetriedExactlyWhenItIsRateLimitingOrAServiceFailure(@ForAll @IntRange(min = 100, max = 599) int status) {
        var t = Resilient.trouble(new ResilientTest.Http(status, "x"));
        assertThat(t.isPresent()).isEqualTo(status == 429 || status == 408 || status == 409 || status >= 500);
    }

    @Property
    void aRefusalInsideAWrapperIsStillARefusal(@ForAll @IntRange(min = 410, max = 428) int status) {
        var wrapped = new RuntimeException("Failed to stream", new IOException("reset", new ResilientTest.Http(status, "no")));
        assertThat(Resilient.trouble(wrapped)).isEmpty();
    }

    @Example
    void theCommonTroublesAreRecognised() {
        assertThat(Resilient.trouble(new ResilientTest.Http(429, ""))).contains(Resilient.Trouble.RATE_LIMITED);
        assertThat(Resilient.trouble(new ResilientTest.Http(529, ""))).contains(Resilient.Trouble.OVERLOADED);
        assertThat(Resilient.trouble(new ResilientTest.Http(500, ""))).contains(Resilient.Trouble.SERVER);
        assertThat(Resilient.trouble(new RuntimeException("w", new IOException("reset")))).contains(Resilient.Trouble.NETWORK);
        assertThat(Resilient.trouble(new IllegalStateException("overloaded_error: Overloaded")))
                .contains(Resilient.Trouble.OVERLOADED);
        assertThat(Resilient.trouble(new IllegalArgumentException("bad"))).isEqualTo(Optional.empty());
        assertThat(Resilient.trouble(new java.util.concurrent.TimeoutException("t"))).contains(Resilient.Trouble.SILENT);
    }

    @Example
    void aSelfReferencingCauseDoesNotLoop() {
        var e = new RuntimeException("x");
        assertThat(Resilient.trouble(e)).isEmpty();
    }
}
