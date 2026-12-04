package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** Where the guard against a full window stands. */
class HarnessLawsTest {

    @Property
    void noWindowNoGuard(@ForAll @IntRange(min = -1_000, max = 0) int window, @ForAll @IntRange(max = 100) int share) {
        assertThat(Harness.guardAt(window, share)).isZero();
    }

    /** Never where Lotuspad's own offer at a turn's end does the work, and always before the window is full. */
    @Property
    void theGuardStandsAtTheShareOrAboveAndBelowTheWindow(@ForAll @IntRange(min = 2, max = 2_000_000) int window,
                                                          @ForAll @IntRange(min = 10, max = 95) int share) {
        int at = Harness.guardAt(window, share);
        assertThat(at).isGreaterThanOrEqualTo(Math.min(window - 1, (int) Math.ceil(window * share / 100.0)))
                .isLessThan(window).isPositive().isGreaterThanOrEqualTo(Math.min(window - 1, window - Harness.RESERVE));
    }

    /** The guard sums up exactly when it is on, something was counted, and the count with what joined reaches it. */
    @Property
    void aRequestIsDueExactlyAtTheGuard(@ForAll @IntRange(max = 300_000) int at,
                                        @ForAll @IntRange(max = 300_000) int counted,
                                        @ForAll @IntRange(max = 1_000_000) int added) {
        assertThat(WindowGuard.due(at, counted, added)).isEqualTo(
                at > 0 && counted > 0 && counted + added / WindowGuard.CHARS_PER_TOKEN >= at);
    }

    /** More of the conversation is never less due. */
    @Property
    void growingNeverMakesARequestLessDue(@ForAll @IntRange(max = 300_000) int at,
                                          @ForAll @IntRange(max = 300_000) int counted,
                                          @ForAll @IntRange(max = 1_000_000) int added,
                                          @ForAll @IntRange(max = 1_000_000) int more) {
        if (WindowGuard.due(at, counted, added)) {
            assertThat(WindowGuard.due(at, counted, (long) added + more)).isTrue();
        }
    }
}
