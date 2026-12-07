package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import lotus.api.Cmd;
import lotus.api.Fault;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Program;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * Nothing that throws stops the loop: the state before a failed update stays, the last good tree
 * stays.
 */
class FaultLawsTest {

  /**
   * A step of a script: a message, and whether its update, or the view of the state after it,
   * throws.
   */
  record Step(int value, boolean badUpdate, boolean badView) {}

  sealed interface Msg {}

  record Add(int value, boolean badUpdate, boolean badView) implements Msg {}

  record Told(Fault fault) implements Msg {}

  /**
   * The state: the values added, and how many there were each time the program was told of a fault.
   */
  record State(List<Integer> values, List<Integer> told) {
    State add(int v) {
      var next = new ArrayList<>(values);
      next.add(v);
      return new State(next, told);
    }
  }

  private static Program<State, Msg> program(Set<Integer> badViews) {
    return Program.<State, Msg>of(
            new State(List.of(), List.of()),
            (s, ui) -> {
              if (badViews.contains(s.values().size())) {
                throw new IllegalArgumentException("width must be finite and >= 0");
              }
              return ui.column(ui.text("n=" + s.values().size()));
            },
            (s, m) ->
                switch (m) {
                  case Add(var v, var badUpdate, var badView) -> {
                    if (badUpdate) {
                      throw new IllegalStateException("bad update " + v);
                    }
                    if (badView) {
                      badViews.add(s.values().size() + 1);
                    }
                    yield Next.of(s.add(v));
                  }
                  case Told(var f) -> {
                    var told = new ArrayList<>(s.told());
                    told.add(s.values().size());
                    yield Next.of(new State(s.values(), told));
                  }
                })
        .withFaults(Told::new);
  }

  @Provide
  Arbitrary<List<Step>> scripts() {
    var step =
        Combinators.combine(
                Arbitraries.integers().between(0, 99),
                Arbitraries.of(true, false, false, false),
                Arbitraries.of(true, false, false, false))
            .as(Step::new);
    return step.list().ofMaxSize(40);
  }

  @Property
  void theLoopKeepsAnsweringAndTheStateIsTheLastGoodOne(
      @ForAll("scripts") List<Step> script, @ForAll @IntRange(min = 1, max = 4) int perFrame) {
    var badViews = new HashSet<Integer>();
    var loop = Loop.inline(program(badViews), Size.of(400, 300), TextMeasurer.monospace());
    var expected = new ArrayList<Integer>();
    int faults = 0;
    int sent = 0;
    while (sent < script.size()) {
      for (int i = 0; i < perFrame && sent < script.size(); i++, sent++) {
        var s = script.get(sent);
        loop.send(new Add(s.value(), s.badUpdate(), s.badView()));
        if (!s.badUpdate()) {
          expected.add(s.value());
        } else {
          faults++;
        }
      }
      loop.frame();
      assertThat(loop.state().values()).isEqualTo(expected);
      boolean viewFails = badViews.contains(expected.size());
      if (viewFails) {
        faults++;
      }
      assertThat(loop.stale().isPresent()).as("the tree is an older state's").isEqualTo(viewFails);
      if (!viewFails) {
        assertThat(text(loop.measured())).isEqualTo("n=" + expected.size());
      }
    }
    assertThat(loop.faults()).hasSize(faults);
  }

  @Property
  void aFaultTellsTheProgramAndAFaultInTheTellingIsNotToldAgain(
      @ForAll @IntRange(min = 1, max = 20) int times) {
    var loop =
        Loop.inline(
            Program.<Integer, String>of(
                    0,
                    (s, ui) -> ui.text("" + s),
                    (s, m) -> {
                      if (m.startsWith("bad") || m.startsWith("told")) {
                        throw new IllegalStateException(m);
                      }
                      return Next.of(s + 1);
                    })
                .withFaults(f -> "told " + f.message()),
            Size.of(100, 100),
            TextMeasurer.monospace());
    for (int i = 0; i < times; i++) {
      loop.send("bad " + i);
      loop.frame();
      var faults = loop.faults();
      assertThat(faults).hasSize(1);
      loop.tell(faults.getFirst());
      assertThat(loop.pending()).isEqualTo(1);
      loop.frame(); // the telling message fails too
      var again = loop.faults();
      assertThat(again).hasSize(1);
      loop.tell(again.getFirst());
      assertThat(loop.pending()).as("no fault about telling a fault").isZero();
    }
    loop.send("good");
    loop.frame();
    assertThat(loop.state()).isEqualTo(1);
  }

  @Example
  void aCommandThatThrowsAnErrorIsAFaultAndTheLoopGoesOn() {
    var loop =
        Loop.inline(
            Program.<Integer, Integer>of(
                0,
                (s, ui) -> ui.text("" + s),
                (s, m) ->
                    m == 0
                        ? Next.of(
                            s,
                            Cmd.perform(
                                () -> {
                                  throw new StackOverflowError("deep");
                                },
                                r -> 1))
                        : Next.of(s + m)),
            Size.of(100, 100),
            TextMeasurer.monospace());
    loop.send(0);
    loop.frame();
    assertThat(loop.faults())
        .singleElement()
        .satisfies(f -> {
          assertThat(f.phase()).isEqualTo(Fault.Phase.COMMAND);
          assertThat(f.kind()).isEqualTo("java.lang.StackOverflowError");
        });
    loop.send(5);
    loop.frame();
    assertThat(loop.state()).isEqualTo(5);
  }

  @Example
  void aBackgroundCommandThatThrowsAnErrorWakesTheHostWithAFault() throws InterruptedException {
    var woken = new CountDownLatch(1);
    try (var loop =
        Loop.background(
            Program.<Integer, Integer>of(
                0,
                (s, ui) -> ui.text("" + s),
                (s, m) ->
                    Next.of(
                        s,
                        Cmd.perform(
                            () -> {
                              throw new NoClassDefFoundError("gone");
                            },
                            r -> 1))),
            Size.of(100, 100),
            TextMeasurer.monospace(),
            woken::countDown)) {
      loop.send(0);
      loop.frame();
      assertThat(woken.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(loop.faults())
          .singleElement()
          .extracting(Fault::kind)
          .isEqualTo("java.lang.NoClassDefFoundError");
    }
  }

  @Example
  void aStreamWhoseEndThrowsIsAFault() {
    var loop =
        Loop.inline(
            Program.<Integer, Integer>of(
                0,
                (s, ui) -> ui.text("" + s),
                (s, m) ->
                    m == 0
                        ? Next.of(
                            s,
                            Cmd.<Integer>stream(
                                emit -> emit.accept(2),
                                r -> {
                                  throw new IllegalStateException("end");
                                }))
                        : Next.of(s + m)),
            Size.of(100, 100),
            TextMeasurer.monospace());
    loop.send(0);
    loop.frame();
    assertThat(loop.faults())
        .singleElement()
        .extracting(Fault::phase)
        .isEqualTo(Fault.Phase.COMMAND);
    loop.frame();
    assertThat(loop.state()).as("what the stream emitted before arrives").isEqualTo(2);
  }

  @Example
  void aFirstViewThatFailsShowsTheErrorSurface() {
    var loop =
        Loop.inline(
            Program.<Integer, Integer>of(
                0,
                (s, ui) -> {
                  if (s == 0) {
                    throw new IllegalArgumentException("no");
                  }
                  return ui.text("ok " + s);
                },
                (s, m) -> Next.of(s + m)),
            Size.of(400, 300),
            TextMeasurer.monospace());
    assertThat(texts(loop.measured().root())).contains("This window could not be drawn.");
    loop.send(1);
    loop.frame();
    assertThat(text(loop.measured())).isEqualTo("ok 1");
    assertThat(loop.stale()).isEmpty();
  }

  @Example
  void headlessThrowsAFaultAtTheTestButKeepsTheState() {
    var app =
        Headless.start(
            Program.<Integer, Integer>of(
                0,
                (s, ui) -> ui.text("" + s),
                (s, m) -> {
                  if (m < 0) {
                    throw new IllegalStateException("negative");
                  }
                  return Next.of(s + m);
                }),
            Size.of(100, 100));
    app.send(2).settle();
    assertThatThrownBy(() -> app.send(-1).settle()).hasMessageContaining("negative");
    assertThat(app.state()).isEqualTo(2);
    app.send(3).settle();
    assertThat(app.state()).isEqualTo(5);
  }

  @Property
  void aLenientHostTellsTheProgramOncePerFaultWhileItRepeats(
      @ForAll @IntRange(min = 1, max = 30) int repeats) {
    var told = new int[1];
    var app =
        Headless.start(
                Program.<Integer, Integer>of(
                        0,
                        (s, ui) -> ui.text("" + s),
                        (s, m) -> {
                          if (m == -2) {
                            told[0]++;
                            return Next.of(s);
                          }
                          if (m < 0) {
                            throw new IllegalStateException("negative");
                          }
                          return Next.of(s + m);
                        })
                    .withFaults(f -> -2),
                Size.of(100, 100))
            .lenient();
    for (int i = 0; i < repeats; i++) {
      app.send(-1).settle();
    }
    assertThat(app.faults()).hasSize(repeats);
    assertThat(told[0]).isEqualTo(1);
    app.advance(Duration.ofSeconds((long) FaultLog.QUIET)).send(-1).settle();
    assertThat(told[0]).as("told again after a quiet while").isEqualTo(2);
  }

  @Property
  void theLogCountsEveryFaultAndTellsEachOncePerQuietWhile(
      @ForAll @net.jqwik.api.constraints.Size(max = 200)
          List<@IntRange(min = 0, max = 80) Integer> kinds,
      @ForAll @IntRange(min = 0, max = 5) int secondsApart) {
    var log = FaultLog.EMPTY;
    var counts = new HashMap<Integer, Integer>();
    var lastTold = new HashMap<Integer, Double>();
    double now = 0;
    for (int kind : kinds) {
      now += secondsApart;
      var fault =
          new Fault(Fault.Phase.VIEW, "", "K" + kind, "", "x\n\tat k.K" + kind + "(K.java:1)\n");
      var noted = log.note(fault, now);
      log = noted.log();
      int count = noted.count();
      if (count == 1) { // new, or forgotten after MAX others were seen since
        assertThat(noted.tell()).isTrue();
      } else {
        assertThat(count).isEqualTo(counts.get(kind) + 1);
        assertThat(noted.tell()).isEqualTo(now - lastTold.get(kind) >= FaultLog.QUIET);
      }
      counts.put(kind, count);
      if (noted.tell()) {
        lastTold.put(kind, now);
      }
      assertThat(log.seen().size()).isLessThanOrEqualTo(FaultLog.MAX);
    }
  }

  private static String text(Measured<?> measured) {
    return String.join("", texts(measured.root()));
  }

  private static List<String> texts(LayoutBox<?> box) {
    var out = new ArrayList<String>();
    if (box.content() instanceof Node.Text<?> t) {
      out.add(t.content());
    }
    for (var c : box.children()) {
      out.addAll(texts(c));
    }
    return out;
  }
}
