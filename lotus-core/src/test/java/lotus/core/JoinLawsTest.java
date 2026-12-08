package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import lotus.api.Fault;
import lotus.api.Next;
import lotus.api.Program;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tuple;

/**
 * Messages a program joins ({@link Program#joins}) are applied as one: a frame ends where applying
 * them one by one ends, in fewer steps, and in order.
 */
class JoinLawsTest {

  sealed interface Msg {}

  /** A piece of text for stream {@code stream}: two in a row for one stream join. */
  record Piece(int stream, String text) implements Msg {}

  /** A message nothing joins. */
  record Mark() implements Msg {}

  private static Optional<Msg> join(Msg a, Msg b) {
    return a instanceof Piece(var s, var x) && b instanceof Piece(var t, var y) && s == t
        ? Optional.of(new Piece(s, x + y))
        : Optional.empty();
  }

  /**
   * The text so far and the stream its last run belongs to (-1 after a mark): a piece goes on the
   * run of its stream, or starts a new run.
   */
  record State(String text, int last) {}

  private static Program<State, Msg> program(AtomicInteger steps) {
    return Program.<State, Msg>of(
        new State("", -1),
        (s, ui) -> ui.text(s.text()),
        (s, m) -> {
          steps.incrementAndGet();
          return Next.of(
              switch (m) {
                case Piece(var stream, var text) ->
                    new State(
                        s.last() == stream ? s.text() + text : s.text() + "|" + stream + ":" + text,
                        stream);
                case Mark() -> new State(s.text() + "#", -1);
              });
        });
  }

  /** The state after {@code messages} one by one, through {@code update}. */
  private static State oneByOne(List<Msg> messages) {
    var p = program(new AtomicInteger());
    var s = p.init();
    for (var m : messages) {
      s = p.step(s, m).state();
    }
    return s;
  }

  @Provide
  Arbitrary<List<Msg>> messages() {
    Arbitrary<Msg> piece =
        Arbitraries.integers()
            .between(0, 1)
            .flatMap(s -> Arbitraries.strings().alpha().ofMaxLength(3).map(t -> new Piece(s, t)));
    return Arbitraries.frequencyOf(Tuple.of(6, piece), Tuple.of(1, Arbitraries.just(new Mark())))
        .list()
        .ofMaxSize(40);
  }

  /** The program's own law for its join, which the loop's law rests on. */
  @Property
  void aJoinedPairEndsWhereThePairDoes(@ForAll("messages") List<Msg> messages) {
    var p = program(new AtomicInteger());
    for (int i = 0; i + 1 < messages.size(); i++) {
      var a = messages.get(i);
      var b = messages.get(i + 1);
      join(a, b)
          .ifPresent(
              j -> assertThat(p.step(p.init(), j).state()).isEqualTo(oneByOne(List.of(a, b))));
    }
  }

  @Property
  void aFrameEndsWhereOneByOneDoes(@ForAll("messages") List<Msg> messages) {
    var steps = new AtomicInteger();
    var loop = Loop.inline(program(steps).withJoins(JoinLawsTest::join), Size.of(100, 100), text());
    messages.forEach(loop::send);
    loop.frame();
    assertThat(loop.state()).isEqualTo(oneByOne(messages));
    assertThat(steps.get()).isEqualTo(runs(messages));
  }

  @Property
  void withoutJoinsEveryMessageIsAStep(@ForAll("messages") List<Msg> messages) {
    var steps = new AtomicInteger();
    var loop = Loop.inline(program(steps), Size.of(100, 100), text());
    messages.forEach(loop::send);
    loop.frame();
    assertThat(loop.state()).isEqualTo(oneByOne(messages));
    assertThat(steps.get()).isEqualTo(messages.size());
  }

  @Example
  void aJoinThatThrowsJoinsNothingAndIsAFault() {
    var steps = new AtomicInteger();
    var loop =
        Loop.inline(
            program(steps)
                .withJoins((a, b) -> {
                  throw new IllegalStateException("no join");
                }),
            Size.of(100, 100),
            text());
    loop.send(new Piece(0, "a"));
    loop.send(new Piece(0, "b"));
    loop.frame();
    assertThat(loop.state()).isEqualTo(new State("|0:ab", 0));
    assertThat(steps.get()).isEqualTo(2);
    assertThat(loop.faults()).extracting(Fault::phase).containsExactly(Fault.Phase.UPDATE);
  }

  @Example
  void messagesOfDifferentFramesAreNotJoined() {
    var steps = new AtomicInteger();
    var loop = Loop.inline(program(steps).withJoins(JoinLawsTest::join), Size.of(100, 100), text());
    loop.send(new Piece(0, "a"));
    loop.frame();
    loop.send(new Piece(0, "b"));
    loop.frame();
    assertThat(loop.state()).isEqualTo(new State("|0:ab", 0));
    assertThat(steps.get()).isEqualTo(2);
  }

  /** How many steps the joined messages take: one per run of pieces of one stream, one per mark. */
  private static int runs(List<Msg> messages) {
    int runs = 0;
    Msg last = null;
    for (var m : messages) {
      if (last == null || join(last, m).isEmpty()) {
        runs++;
      }
      last = m;
    }
    return runs;
  }

  private static TextMeasurer text() {
    return TextMeasurer.monospace();
  }
}
