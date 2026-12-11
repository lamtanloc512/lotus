package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** How full a model's window reads: a share in range, monotone in the tokens, a report first. */
class ContextUseLawsTest {

  @Provide
  Arbitrary<String> models() {
    return Arbitraries.of("claude-opus-5-5", "opus", "default", "gpt-5", "", "qwen[1m]");
  }

  private static Session.Usage usage(int context, int window) {
    return new Session.Usage(context, 0, 0, window, 0);
  }

  @Property
  void theShareStaysInRangeAndIsZeroWhileTheWindowIsUnknown(
      @ForAll @IntRange(min = 0, max = 3_000_000) int used,
      @ForAll @IntRange(min = 0, max = 2_000_000) int window,
      @ForAll("models") String model) {
    var use = ContextUse.of(usage(used, window), model);
    assertThat(use.fraction()).isBetween(0.0, 1.0);
    assertThat(use.percent()).isBetween(0, 100);
    if (!use.known()) {
      assertThat(use.fraction()).isZero();
      assertThat(use.source()).isEqualTo(ContextUse.Source.UNKNOWN);
    }
  }

  @Property
  void moreTokensNeverLowerTheShareOrTheLevel(
      @ForAll @IntRange(min = 0, max = 3_000_000) int used,
      @ForAll @IntRange(min = 0, max = 1_000_000) int more,
      @ForAll @IntRange(min = 0, max = 2_000_000) int window,
      @ForAll("models") String model) {
    var less = ContextUse.of(usage(used, window), model);
    var after = ContextUse.of(usage(used + more, window), model);
    assertThat(after.fraction()).isGreaterThanOrEqualTo(less.fraction());
    assertThat(after.level()).isGreaterThanOrEqualTo(less.level());
  }

  @Property
  void aReportedWindowWinsOverTheTable(
      @ForAll @IntRange(min = 1, max = 2_000_000) int window, @ForAll("models") String model) {
    var use = ContextUse.of(usage(10, window), model);
    assertThat(use.window()).isEqualTo(window);
    assertThat(use.source()).isEqualTo(ContextUse.Source.REPORTED);
  }
}
