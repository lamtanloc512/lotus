package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of {@link AgentEvent.Call#merge}: a call reported in pieces folds the same way however. */
class CallLawsTest {

  @Provide
  Arbitrary<AgentEvent.Call> call() {
    var tokens = Arbitraries.integers().between(-1, 5);
    var times = Arbitraries.longs().between(0, 3);
    return Combinators.combine(
            Arbitraries.of("", "a", "b"), tokens, tokens, tokens, times, times, times)
        .as(AgentEvent.Call::new);
  }

  @Property
  void mergeIsAssociative(
      @ForAll("call") AgentEvent.Call a,
      @ForAll("call") AgentEvent.Call b,
      @ForAll("call") AgentEvent.Call c) {
    assertThat(a.merge(b).merge(c)).isEqualTo(a.merge(b.merge(c)));
  }

  @Property
  void nothingReportedIsTheIdentity(@ForAll("call") AgentEvent.Call a) {
    var none = AgentEvent.Call.of("");
    assertThat(a.merge(none)).isEqualTo(a);
    assertThat(none.merge(a)).isEqualTo(a);
  }

  /** A figure reported later wins; one not reported keeps what came before. */
  @Property
  void aLaterFigureWins(@ForAll("call") AgentEvent.Call a, @ForAll("call") AgentEvent.Call b) {
    var m = a.merge(b);
    assertThat(m.output()).isEqualTo(b.output() >= 0 ? b.output() : a.output());
    assertThat(m.context()).isEqualTo(b.context() >= 0 ? b.context() : a.context());
    assertThat(m.last()).isEqualTo(b.last() > 0 ? b.last() : a.last());
    assertThat(m.first()).isEqualTo(b.first() > 0 ? b.first() : a.first());
  }
}
