package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.LongRange;

/** Usage limits as backends report them, merged report by report, and what a session spent. */
class RateLimitsLawsTest {

  @Provide
  Arbitrary<RateLimits> limits() {
    var window =
        Combinators.combine(
                Arbitraries.of("five_hour", "seven_day", "primary", "secondary"),
                Arbitraries.of("", "5h", "Week"),
                Arbitraries.doubles().between(0, 1),
                Arbitraries.longs().between(0, 3))
            .as(RateLimits.Window::new);
    return window.list().ofMaxSize(4).map(RateLimits::new);
  }

  @Property
  void noneIsTheIdentity(@ForAll("limits") RateLimits a) {
    assertThat(RateLimits.NONE.merge(a)).isEqualTo(a.merge(RateLimits.NONE));
    var settled =
        a.merge(RateLimits.NONE); // a report that names a window twice reads as two reports
    assertThat(RateLimits.NONE.merge(settled)).isEqualTo(settled);
    assertThat(settled.merge(RateLimits.NONE)).isEqualTo(settled);
  }

  @Property
  void mergeIsAssociative(
      @ForAll("limits") RateLimits a,
      @ForAll("limits") RateLimits b,
      @ForAll("limits") RateLimits c) {
    assertThat(a.merge(b).merge(c)).isEqualTo(a.merge(b.merge(c)));
  }

  @Property
  void mergeIsIdempotent(@ForAll("limits") RateLimits a, @ForAll("limits") RateLimits b) {
    assertThat(a.merge(b).merge(b)).isEqualTo(a.merge(b));
  }

  @Property
  void aMergeHoldsBothWindowsAndTheLaterShare(
      @ForAll("limits") RateLimits a, @ForAll("limits") RateLimits b) {
    var merged = a.merge(b);
    var keys = new LinkedHashSet<String>();
    a.windows().forEach(w -> keys.add(w.key()));
    b.windows().forEach(w -> keys.add(w.key()));
    assertThat(merged.windows()).extracting(RateLimits.Window::key).containsExactlyElementsOf(keys);
    for (var w : b.windows()) {
      var last =
          b.windows().stream()
              .filter(x -> x.key().equals(w.key()))
              .reduce((x, y) -> y)
              .orElseThrow();
      assertThat(merged.windows())
          .filteredOn(x -> x.key().equals(w.key()))
          .singleElement()
          .extracting(RateLimits.Window::used)
          .isEqualTo(last.used());
    }
  }

  @Example
  void windowsAreNamedByTheirLength() {
    assertThat(List.of(300L, 10_080L, 1_440L, 90L, 0L).stream().map(RateLimits::label))
        .containsExactly("5h", "Week", "1d", "90m", "");
  }

  @Example
  void whatABackendSaysItSpentAddsUpAndLimitsAreNeverKept() {
    var s = Session.start("s", Session.Mode.AUTO).ask("hi");
    s = Session.apply(s, new AgentEvent.Spent(0.25));
    s =
        Session.apply(
            s,
            new AgentEvent.Limits(
                "CODEX", new RateLimits(List.of(new RateLimits.Window("primary", "5h", 0.4, 0)))));
    s = Session.apply(s, new AgentEvent.Usage(100, 0, 5, 0));
    s = Session.apply(s, new AgentEvent.Spent(0.5));
    assertThat(s.usage().spent()).isEqualTo(0.75);
    assertThat(s.items()).hasSize(1);
  }

  @Provide
  Arbitrary<Map<String, RateLimits>> kept() {
    var text =
        Arbitraries.strings()
            .withCharRange(' ', '~')
            .withChars('\t', '\n', '\\', 'é')
            .ofMinLength(1)
            .ofMaxLength(12);
    var window =
        Combinators.combine(
                text,
                Arbitraries.strings().withCharRange(' ', '~').withChars('\t').ofMaxLength(8),
                Arbitraries.doubles().between(0, 1),
                Arbitraries.longs().between(0, 4_000_000_000L))
            .as(RateLimits.Window::new);
    var limits = window.list().ofMinSize(1).ofMaxSize(3).map(RateLimits::new);
    return Arbitraries.maps(text, limits).ofMaxSize(3);
  }

  @Property
  void whatAFileKeepsReadsBack(@ForAll("kept") Map<String, RateLimits> kept) {
    assertThat(RateLimits.parse(RateLimits.render(kept))).isEqualTo(kept);
  }

  @Property
  void aWindowThatStartedAgainIsNoLongerCurrent(
      @ForAll("limits") RateLimits limits, @ForAll @LongRange(min = 0, max = 4) long now) {
    assertThat(limits.current(now).windows())
        .containsExactlyElementsOf(
            limits.windows().stream()
                .filter(w -> w.resetsAt() == 0 || w.resetsAt() > now)
                .toList());
  }

  @Example
  void aLineCutShortIsPassedOver() {
    assertThat(RateLimits.parse("CODEX\tprimary\t5h\t0.4\t0\nCODEX\tsecond\tWeek\t0."))
        .isEqualTo(
            Map.of(
                "CODEX", new RateLimits(List.of(new RateLimits.Window("primary", "5h", 0.4, 0)))));
  }
}
