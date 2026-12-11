package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.agent.AgentEvent;
import lotus.agent.Context;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The laws of what a request is shown to carry ({@link Carried#shown}): every part the backend gave
 * is kept; the session's own conversation is added when the backend counted none, and only what
 * goes with the next request alone when it did; the whole is the backend's count when it counted,
 * never below the parts' sum.
 */
class CarriedLawsTest {

  /** A session of {@code turns} requests, each answered and finished. */
  private static Session session(List<String> turns) {
    var s = Session.start("s1", Session.Mode.ASK);
    int n = 0;
    for (var t : turns) {
      s = s.ask(t);
      s = Session.apply(s, new AgentEvent.Text("b" + n++, "Done: " + t));
      s = Session.apply(s, new AgentEvent.Finished("", false));
    }
    return s;
  }

  /** What of the session's own conversation is added after {@code backend}'s parts. */
  private static List<Context.Part> own(Session s, Context backend) {
    boolean held = backend.parts().stream().anyMatch(p -> p.kind() == Context.Kind.CONVERSATION);
    return Context.conversation(s, false).stream()
        .filter(p -> !held || p.sent() == Context.Sent.NEXT)
        .toList();
  }

  @Provide
  Arbitrary<List<String>> turns() {
    return Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(40).list().ofMaxSize(5);
  }

  @Provide
  Arbitrary<Context> backend() {
    var kinds = Arbitraries.of(Context.Kind.values()).filter(k -> k != Context.Kind.REST);
    var part =
        Combinators.combine(
                kinds,
                Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(6),
                Arbitraries.integers().between(-1, 4000),
                Arbitraries.of(Context.Sent.values()))
            .as((k, name, chars, sent) -> new Context.Part(k, name, "here", chars, sent, ""));
    return Combinators.combine(part.list().ofMaxSize(8), Arbitraries.longs().between(0, 20_000))
        .as((parts, counted) -> new Context(parts, "", counted));
  }

  /** Law: every part the backend gave is shown, once. */
  @Property
  void everyPartTheBackendGaveIsKept(
      @ForAll("turns") List<String> turns, @ForAll("backend") Context backend) {
    var shown = Carried.shown(session(turns), backend);
    assertThat(shown.parts().subList(0, backend.parts().size())).isEqualTo(backend.parts());
  }

  /**
   * Law: the session's conversation is added whole when the backend counted none, and only what
   * goes with the next request alone when it did.
   */
  @Property
  void theConversationIsAddedOnceAndOnlyWhenTheBackendHoldsNone(
      @ForAll("turns") List<String> turns, @ForAll("backend") Context backend) {
    var s = session(turns);
    var shown = Carried.shown(s, backend);
    var own = own(s, backend);
    var added =
        shown.parts().subList(backend.parts().size(), shown.parts().size()).stream()
            .filter(p -> p.kind() != Context.Kind.REST)
            .toList();
    assertThat(added).isEqualTo(own);
  }

  /**
   * Law: the whole is the backend's count when it counted, never below what its parts add, and the
   * parts' sum when nobody counted.
   */
  @Property
  void theWholeIsTheBackendsCountNeverBelowItsParts(
      @ForAll("turns") List<String> turns, @ForAll("backend") Context backend) {
    var s = session(turns);
    var shown = Carried.shown(s, backend);
    long parts = backend.with(own(s, backend)).size();
    if (backend.counted() > 0) {
      assertThat(shown.counted()).isGreaterThanOrEqualTo(backend.counted());
      assertThat(shown.size()).isEqualTo(shown.counted());
    }
    if (backend.counted() == 0 && s.usage().context() == 0) {
      assertThat(shown.size()).isEqualTo(parts);
    }
    assertThat(shown.size())
        .isGreaterThanOrEqualTo(
            shown.parts().stream()
                .filter(p -> p.kind() != Context.Kind.REST)
                .mapToLong(Context.Part::counts)
                .sum());
  }
}
