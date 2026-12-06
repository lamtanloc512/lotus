package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings.Effort;
import lotus.agent.scope.Catalog;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** What the context ring, popover and compaction say about the window: bounded, honest, and in one order of trust. */
class ContextUseLawsTest {

    private static Session.Usage usage(int context, int window) {
        return new Session.Usage(context, 0, 0, window);
    }

    @Property
    void theShareAndThePercentStayInRangeWhateverIsUsed(@ForAll @IntRange(max = Integer.MAX_VALUE) int context,
                                                       @ForAll @IntRange(max = 2_000_000) int window) {
        var use = ContextUse.of(usage(context, window), "any", List.of());
        assertThat(use.fraction()).isBetween(0.0, 1.0);
        assertThat(use.percent()).isBetween(0, 100);
        if (!use.known()) {
            assertThat(use.fraction()).isZero();
            assertThat(use.due(lotus.agent.CompactAt.DEFAULT, "x")).isFalse();
        }
    }

    /** A made-up window is never shown: a model nothing knows has none, and the share waits for a report. */
    @Example
    void anUnknownModelHasNoWindowUntilOneIsReported() {
        var unknown = ContextUse.of(usage(128_700, 0), "gpt-6.2-sol", List.of());
        assertThat(unknown.known()).isFalse();
        assertThat(unknown.source()).isEqualTo(ContextUse.Source.UNKNOWN);
        assertThat(unknown.due(lotus.agent.CompactAt.DEFAULT, "x")).isFalse();
        var reported = ContextUse.of(usage(128_700, 258_400), "gpt-6.2-sol", List.of());
        assertThat(reported.window()).isEqualTo(258_400);
        assertThat(reported.percent()).isEqualTo(50);
        assertThat(reported.due(lotus.agent.CompactAt.DEFAULT, "x")).isFalse();
    }

    /** What the backend reported beats the service's list, which beats the program's table. */
    @Example
    void theReportBeatsTheListWhichBeatsTheTable() {
        var listed = List.of(new Catalog.Entry("claude-opus-5", "Opus", 500_000, Catalog.Api.MESSAGES, ""));
        assertThat(ContextUse.of(usage(1, 300_000), "claude-opus-5", listed).source()).isEqualTo(ContextUse.Source.REPORTED);
        assertThat(ContextUse.of(usage(1, 0), "claude-opus-5", listed).window()).isEqualTo(500_000);
        assertThat(ContextUse.of(usage(1, 0), "claude-opus-5", listed).source()).isEqualTo(ContextUse.Source.LISTED);
        assertThat(ContextUse.of(usage(1, 0), "claude-opus-5", List.of()).source()).isEqualTo(ContextUse.Source.TABLE);
        assertThat(ContextUse.of(usage(1, 0), "claude-opus-5[1m]", List.of()).window()).isEqualTo(1_000_000);
    }

    /** A Claude Code session mid-turn, before it reports its window: its aliases name models that read a million. */
    @Example
    void claudeCodesAliasesReadAMillionUntilTheWindowIsReported() {
        for (var model : List.of("default", "opus", "sonnet", "haiku", "fable", "opus[1m]")) {
            var use = ContextUse.of(usage(191_300, 0), model, List.of());
            assertThat(use.window()).as(model).isEqualTo(1_000_000);
            assertThat(use.source()).as(model).isEqualTo(ContextUse.Source.TABLE);
        }
    }

    @Property
    void theLevelOnlyRisesWithTheUse(@ForAll @IntRange(max = 300_000) int a, @ForAll @IntRange(max = 300_000) int b) {
        var low = ContextUse.of(usage(Math.min(a, b), 258_400), "x", List.of());
        var high = ContextUse.of(usage(Math.max(a, b), 258_400), "x", List.of());
        assertThat(high.level().compareTo(low.level())).isGreaterThanOrEqualTo(0);
        assertThat(high.due(lotus.agent.CompactAt.DEFAULT, "x") || !low.due(lotus.agent.CompactAt.DEFAULT, "x")).isTrue();
    }

    /** The warning comes before the compaction, and the danger after it. */
    @Example
    void warningPrecedesCompactionAndDangerFollowsIt() {
        int window = 100_000;
        assertThat(ContextUse.of(usage(69_000, window), "x", List.of()).level()).isEqualTo(ContextUse.Level.NORMAL);
        assertThat(ContextUse.of(usage(71_000, window), "x", List.of()).level()).isEqualTo(ContextUse.Level.WARNING);
        assertThat(ContextUse.of(usage(71_000, window), "x", List.of()).due(lotus.agent.CompactAt.DEFAULT, "x")).isFalse();
        assertThat(ContextUse.of(usage(80_000, window), "x", List.of()).due(lotus.agent.CompactAt.DEFAULT, "x")).isTrue();
        assertThat(ContextUse.of(usage(96_000, window), "x", List.of()).level()).isEqualTo(ContextUse.Level.DANGER);
    }

    @Provide
    Arbitrary<List<Effort>> supported() {
        return Arbitraries.of(Effort.values()).list().uniqueElements().ofMinSize(1).map(l -> l.stream().sorted().toList());
    }

    /** A change of model never leaves an effort the model refuses; one it takes is kept. */
    @Property
    void anEffortFitsTheModelsEfforts(@ForAll Effort wanted, @ForAll("supported") List<Effort> supported) {
        var fitted = ModelMenu.fit(wanted, supported);
        assertThat(supported).contains(fitted);
        if (supported.contains(wanted)) {
            assertThat(fitted).isEqualTo(wanted);
        } else if (supported.stream().anyMatch(e -> e.compareTo(wanted) < 0)) {
            assertThat(fitted.compareTo(wanted)).isLessThan(0);
        }
        assertThat(ModelMenu.fit(wanted, List.of())).isEqualTo(wanted);
    }
}
