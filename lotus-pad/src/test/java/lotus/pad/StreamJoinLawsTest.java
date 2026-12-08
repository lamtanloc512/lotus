package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Program;
import lotus.kit.Theme;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Pieces of a reply or a thought that come in a row are one step ({@link Harness#join}): Lotuspad
 * ends where applying them one by one ends.
 */
class StreamJoinLawsTest {

  private static final Program<Pad.Model, Pad.Msg> PROGRAM =
      Lotuspad.program(
          Path.of("/tmp/stream-join"),
          Theme.light(),
          Optional.empty(),
          new Pad.Env(() -> {}, Optional::empty, p -> {}, new FrameBench.ReadyAgent()),
          PadView.Chrome.MAC);

  private static Pad.Model start(Session.Phase phase) {
    var m = PROGRAM.init();
    return m.harness(m.harness().put(FrameBench.transcript(12, phase)));
  }

  @Provide
  Arbitrary<List<Pad.Msg>> pieces() {
    var session = Arbitraries.of("s1", "s1", "s1", "other");
    var block = Arbitraries.of("stream", "stream", "b2");
    var text = Arbitraries.strings().withChars("ab \n`").ofMaxLength(4);
    Arbitrary<AgentEvent> event =
        Arbitraries.oneOf(
            Combinators.combine(block, text).as(AgentEvent.Text::new),
            Combinators.combine(block, text).as(AgentEvent.Thinking::new),
            Arbitraries.just(new AgentEvent.Status("working")));
    return Combinators.combine(session, event)
        .as((s, e) -> (Pad.Msg) new Harness.Event(s, e))
        .list()
        .ofMaxSize(30);
  }

  @Property(tries = 300)
  void aJoinedPairEndsWhereThePairDoes(
      @ForAll("pieces") List<Pad.Msg> messages, @ForAll Session.Phase phase) {
    var m = start(phase);
    for (int i = 0; i + 1 < messages.size(); i++) {
      var a = messages.get(i);
      var b = messages.get(i + 1);
      var joined = Harness.join(a, b);
      if (joined.isPresent()) {
        var pair = PROGRAM.step(PROGRAM.step(m, a).state(), b).state();
        assertThat(PROGRAM.step(m, joined.get()).state()).isEqualTo(pair);
      }
      m = PROGRAM.step(m, a).state();
    }
  }

  @Property(tries = 300)
  void aRunJoinedAsTheLoopJoinsItEndsWhereOneByOneDoes(
      @ForAll("pieces") List<Pad.Msg> messages, @ForAll Session.Phase phase) {
    var one = start(phase);
    for (var msg : messages) {
      one = PROGRAM.step(one, msg).state();
    }
    var joined = start(phase);
    for (int i = 0; i < messages.size(); i++) {
      var msg = messages.get(i);
      while (i + 1 < messages.size()) {
        var j = PROGRAM.joined(msg, messages.get(i + 1));
        if (j.isEmpty()) {
          break;
        }
        msg = j.get();
        i++;
      }
      joined = PROGRAM.step(joined, msg).state();
    }
    assertThat(joined).isEqualTo(one);
  }

  @Example
  void onlyPiecesOfOneBlockOfOneSessionJoin() {
    var a = new Harness.Event("s1", new AgentEvent.Text("x", "he"));
    assertThat(Harness.join(a, new Harness.Event("s1", new AgentEvent.Text("x", "llo"))))
        .contains(new Harness.Event("s1", new AgentEvent.Text("x", "hello")));
    assertThat(Harness.join(a, new Harness.Event("s2", new AgentEvent.Text("x", "llo")))).isEmpty();
    assertThat(Harness.join(a, new Harness.Event("s1", new AgentEvent.Text("y", "llo")))).isEmpty();
    assertThat(Harness.join(a, new Harness.Event("s1", new AgentEvent.Thinking("x", "llo"))))
        .isEmpty();
    assertThat(PROGRAM.joined(a, new Harness.Event("s1", new AgentEvent.Text("x", "!"))))
        .isPresent();
  }
}
