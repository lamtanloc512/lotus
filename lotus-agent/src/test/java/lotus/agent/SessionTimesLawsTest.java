package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tuple;
import net.jqwik.api.Tuple.Tuple2;

/**
 * The session's times (ADR 0125): {@link Session#apply(Session, AgentEvent, long)} stays pure and
 * takes its times only from what it is given.
 */
class SessionTimesLawsTest {

  @Provide
  Arbitrary<AgentEvent> event() {
    var id = Arbitraries.of("c1", "c2", "c3");
    var block = Arbitraries.of("b1", "b2");
    var text = Arbitraries.of("", "a", "bc");
    return Arbitraries.oneOf(
        Combinators.combine(block, text).as(AgentEvent.Text::new),
        Combinators.combine(block, text).as(AgentEvent.Thinking::new),
        id.map(c -> new AgentEvent.ToolCall(c, "read_file", "{}", "")),
        Combinators.combine(id, Arbitraries.of(AgentEvent.Outcome.class))
            .as((c, o) -> new AgentEvent.ToolResult(c, "out", o)),
        Combinators.combine(
                Arbitraries.of("", "m1", "m2"),
                Arbitraries.integers().between(-1, 9),
                Arbitraries.integers().between(-1, 9),
                Arbitraries.longs().between(0, 50))
            .as((c, ctx, out, at) -> new AgentEvent.Call(c, ctx, 0, out, at, at + 1, at + 2)),
        Arbitraries.just(new AgentEvent.Note("note")),
        Arbitraries.just(new AgentEvent.Todos(List.of(new Todo("x", Todo.State.PENDING)))),
        Arbitraries.just(new AgentEvent.FileChanged("a.txt", "", "x")),
        Combinators.combine(Arbitraries.of("t1", "t2"), Arbitraries.of(Session.AgentState.class))
            .as(AgentEvent.SubAgent::state),
        Combinators.combine(Arbitraries.of("t1", "t2"), block, text)
            .as((a, b, x) -> new AgentEvent.Within(a, new AgentEvent.Text(b, x))),
        Arbitraries.just(new AgentEvent.Usage(10, 5, 3, 0)),
        Arbitraries.just(new AgentEvent.Finished("", false)));
  }

  @Provide
  Arbitrary<List<Tuple2<AgentEvent, Long>>> run() {
    return Combinators.combine(event(), Arbitraries.longs().between(0, 1_000))
        .as(Tuple::of)
        .list()
        .ofMaxSize(30);
  }

  private static Session start() {
    return Session.start("s", Session.Mode.AUTO).ask("go").sent(1);
  }

  /** The same session, event and time give the same session: no clock is read. */
  @Property
  void applyIsAFunctionOfItsArguments(@ForAll("run") List<Tuple2<AgentEvent, Long>> run) {
    var a = start();
    var b = start();
    for (var e : run) {
      a = Session.apply(a, e.get1(), e.get2());
      b = Session.apply(b, e.get1(), e.get2());
      assertThat(a).isEqualTo(b);
    }
  }

  /**
   * Every stamp is one of the times given (or none), there is one per item, and an event given no
   * time stamps nothing.
   */
  @Property
  void theTimeComesOnlyFromTheEnvelope(@ForAll("run") List<Tuple2<AgentEvent, Long>> run) {
    var s = start();
    var given = new HashSet<Long>(List.of(0L, 1L));
    var untimed = start();
    for (var e : run) {
      given.add(e.get2());
      s = Session.apply(s, e.get1(), e.get2());
      untimed = Session.apply(untimed, e.get1());
      assertThat(s.times()).hasSameSizeAs(s.items());
    }
    for (var stamp : s.times()) {
      assertThat(given).contains(stamp.began(), stamp.ended());
    }
    assertThat(untimed.times().subList(1, untimed.times().size()))
        .allMatch(t -> t.equals(Session.Stamp.NONE));
    assertThat(untimed.items().stream().map(Object::getClass).toList())
        .isEqualTo(s.items().stream().map(Object::getClass).toList());
  }

  /** An event given no time is the event given time 0. */
  @Property
  void noTimeIsTimeZero(@ForAll("run") List<Tuple2<AgentEvent, Long>> run) {
    var a = start();
    var b = start();
    for (var e : run) {
      a = Session.apply(a, e.get1());
      b = Session.apply(b, e.get1(), 0);
    }
    assertThat(a).isEqualTo(b);
  }

  /** A stamp never changes while its item stays the same instance. */
  @Property
  void aStampChangesOnlyWithItsItem(@ForAll("run") List<Tuple2<AgentEvent, Long>> run) {
    var s = start();
    for (var e : run) {
      var next = Session.apply(s, e.get1(), e.get2());
      int n = Math.min(s.items().size(), next.items().size());
      for (int i = 0; i < n; i++) {
        if (s.items().get(i) == next.items().get(i)) {
          assertThat(next.stamp(i)).isEqualTo(s.stamp(i));
        }
      }
      s = next;
    }
  }

  @Example
  void anItemBeginsWhenItsEventCameAndACallEndsAtItsResult() {
    var s = start();
    s = Session.apply(s, new AgentEvent.Text("b", "hi"), 100);
    s = Session.apply(s, new AgentEvent.Text("b", " there"), 150);
    s = Session.apply(s, new AgentEvent.ToolCall("c", "execute", "{}", ""), 200);
    s = Session.apply(s, new AgentEvent.ToolResult("c", "ok", AgentEvent.Outcome.DONE), 900);
    assertThat(s.stamp(0)).isEqualTo(new Session.Stamp(1, 0));
    assertThat(s.stamp(1)).isEqualTo(new Session.Stamp(100, 0));
    assertThat(s.stamp(2)).isEqualTo(new Session.Stamp(200, 900));
  }

  @Example
  void aCallReportedInPiecesIsOneItem() {
    var s = start();
    s = Session.apply(s, AgentEvent.Call.of("m").tokens(100, 80, -1), 10);
    s = Session.apply(s, new AgentEvent.Text("b", "x"), 11);
    s = Session.apply(s, AgentEvent.Call.of("m").tokens(-1, -1, 7).times(0, 12, 20), 20);
    s = Session.apply(s, AgentEvent.Call.of("").tokens(1, 1, 1), 30);
    var calls =
        s.items().stream().filter(i -> i instanceof Session.Call).map(i -> (Session.Call) i);
    assertThat(calls.map(Session.Call::call).toList())
        .containsExactly(
            new AgentEvent.Call("m", 100, 80, 7, 0, 12, 20),
            new AgentEvent.Call("", 1, 1, 1, 0, 0, 0));
    assertThat(s.stamp(1)).isEqualTo(new Session.Stamp(10, 0));
  }

  @Example
  void aSteerTakesTheTimeTheModelReadIt() {
    var s = start().steer("also this");
    var id = s.waiting().getFirst().id();
    s = Session.apply(s, new AgentEvent.Text("b", "ok"), 40);
    s = Session.apply(s, new AgentEvent.Steered(id), 50);
    assertThat(s.items().getLast()).isEqualTo(new Session.Steer(id, "also this", true));
    assertThat(s.stamp(s.items().size() - 1)).isEqualTo(new Session.Stamp(50, 0));
    assertThat(s.stamp(s.items().size() - 2)).isEqualTo(new Session.Stamp(40, 0));
  }

  @Example
  void sentStampsTheRequestOnce() {
    var s = Session.start("s", Session.Mode.AUTO).ask("go");
    var sent = s.sent(5);
    assertThat(sent.stamp(0)).isEqualTo(new Session.Stamp(5, 0));
    assertThat(sent.items().getFirst()).isNotSameAs(s.items().getFirst());
    assertThat(sent.sent(9)).isSameAs(sent);
    assertThat(s.sent(0)).isSameAs(s);
  }
}
