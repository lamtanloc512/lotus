package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.agent.Session;
import lotus.studio.domain.agent.Statistics.Span;
import lotus.studio.domain.agent.Statistics.Tally;
import lotus.studio.ui.agent.StatisticsView;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.assertj.core.data.Offset;

/** How a session becomes the Statistics tab's turns and steps, and the algebra of their sums. */
class StatisticsLawsTest {

  @Provide
  Arbitrary<List<Session.Item>> transcripts() {
    return TrajectoryFixtures.transcripts();
  }

  @Provide
  Arbitrary<Span> spans() {
    return Arbitraries.oneOf(
        Arbitraries.just(Span.NONE),
        Arbitraries.just(Span.UNKNOWN),
        Arbitraries.longs().between(0, 100_000).map(ms -> Span.of(Duration.ofMillis(ms))));
  }

  @Provide
  Arbitrary<Tally> tallies() {
    var one =
        Combinators.combine(
                Arbitraries.of("execute", "read_file", "edit_file", "subagent"),
                Arbitraries.of(true, false),
                Arbitraries.longs().between(0, 5_000))
            .as(Tally::call);
    return one.list().ofMaxSize(6).map(l -> l.stream().reduce(Tally.NONE, Tally::plus));
  }

  @Property
  void span_is_a_monoid(@ForAll("spans") Span a, @ForAll("spans") Span b, @ForAll("spans") Span c) {
    assertThat(Span.NONE.plus(a)).isEqualTo(a);
    assertThat(a.plus(Span.NONE)).isEqualTo(a);
    assertThat(a.plus(b).plus(c)).isEqualTo(a.plus(b.plus(c)));
  }

  @Property
  void an_unrecorded_part_leaves_the_sum_unrecorded(@ForAll("spans") Span a) {
    assertThat(a.plus(Span.UNKNOWN).known()).isEmpty();
    assertThat(Span.UNKNOWN.plus(a).known()).isEmpty();
  }

  @Property
  void tally_is_a_monoid(
      @ForAll("tallies") Tally a, @ForAll("tallies") Tally b, @ForAll("tallies") Tally c) {
    assertThat(Tally.NONE.plus(a)).isEqualTo(a);
    assertThat(a.plus(Tally.NONE)).isEqualTo(a);
    assertThat(a.plus(b).plus(c)).isEqualTo(a.plus(b.plus(c)));
    assertThat(a.plus(b)).isEqualTo(b.plus(a));
  }

  @Property
  void a_tallys_tool_counts_add_up_to_its_calls(@ForAll("tallies") Tally a) {
    assertThat(a.tools().stream().mapToInt(Statistics.Count::count).sum()).isEqualTo(a.calls());
    assertThat(a.failed()).isBetween(0, a.calls());
  }

  @Property
  void a_turns_sums_are_the_sums_of_its_steps(
      @ForAll("transcripts") List<Session.Item> items, @ForAll boolean busy) {
    for (var turn : Statistics.fresh(TrajectoryFixtures.session(items, busy, 9_000, 4_000))) {
      var tally = turn.steps().stream().map(Statistics.Step::tally).reduce(Tally.NONE, Tally::plus);
      assertThat(turn.tally()).isEqualTo(tally);
      var tools = turn.steps().stream().map(s -> s.figures().tools()).reduce(Span.NONE, Span::plus);
      assertThat(turn.figures().tools()).isEqualTo(tools);
      if (turn.figures().output().isPresent()) {
        assertThat(turn.figures().output().get())
            .isEqualTo(
                turn.steps().stream().mapToInt(s -> s.figures().output().orElseThrow()).sum());
      }
      assertThat(turn.tally().tools().stream().mapToInt(Statistics.Count::count).sum())
          .isEqualTo(turn.tally().calls());
    }
  }

  @Property
  void a_turns_calls_are_the_calls_in_its_items(@ForAll("transcripts") List<Session.Item> items) {
    var turns = Statistics.fresh(TrajectoryFixtures.session(items, false, 0, 0));
    int calls = turns.stream().mapToInt(t -> t.tally().calls()).sum();
    long recorded =
        items.stream()
            .filter(i -> i instanceof Session.Tool || i instanceof Session.SubAgent)
            .count();
    assertThat(calls).isEqualTo((int) recorded);
  }

  @Property
  void the_cache_hit_is_a_share(
      @ForAll("transcripts") List<Session.Item> items, @ForAll int context, @ForAll int cached) {
    for (var turn : Statistics.fresh(TrajectoryFixtures.session(items, false, context, cached))) {
      turn.figures().cacheHit().ifPresent(h -> assertThat(h).isBetween(0.0, 1.0));
      for (var step : turn.steps()) {
        step.figures().cacheHit().ifPresent(h -> assertThat(h).isBetween(0.0, 1.0));
      }
    }
  }

  @Property
  void only_an_idle_sessions_last_step_has_counts(
      @ForAll("transcripts") List<Session.Item> items, @ForAll boolean busy) {
    var turns = Statistics.fresh(TrajectoryFixtures.session(items, busy, 9_000, 4_000));
    for (int t = 0; t < turns.size(); t++) {
      var steps = turns.get(t).steps();
      for (int k = 0; k < steps.size(); k++) {
        boolean last = t == turns.size() - 1 && k == steps.size() - 1;
        assertThat(steps.get(k).figures().context())
            .isEqualTo(last && !busy ? Optional.of(9_000) : Optional.empty());
        assertThat(steps.get(k).figures().output()).isEmpty();
        assertThat(steps.get(k).figures().model()).isEmpty();
        assertThat(steps.get(k).figures().firstToken()).isEmpty();
      }
    }
  }

  @Property
  void the_steps_are_the_trajectorys_steps(@ForAll("transcripts") List<Session.Item> items) {
    var rows = Trajectory.fresh(items);
    var turns = Statistics.fresh(TrajectoryFixtures.session(items, false, 0, 0));
    for (var turn : turns) {
      for (var step : turn.steps()) {
        for (var r : rows) {
          if (r.item() >= step.first() && r.item() <= step.last() && !r.key().contains("/")) {
            assertThat(r.turn()).isEqualTo(step.turn());
            assertThat(r.step()).isEqualTo(step.number());
          }
        }
      }
    }
  }

  @Property
  void a_session_that_grows_is_derived_as_from_nothing(
      @ForAll("transcripts") List<Session.Item> items,
      @ForAll("transcripts") List<Session.Item> more) {
    var before = TrajectoryFixtures.session(List.copyOf(items), false, 1_000, 500);
    var turnsBefore = Statistics.of(before);
    var grown = new ArrayList<>(items);
    grown.addAll(more);
    var after = TrajectoryFixtures.session(List.copyOf(grown), false, 1_000, 500);
    assertThat(Statistics.of(after)).isEqualTo(Statistics.fresh(after));
    assertThat(turnsBefore).isEqualTo(Statistics.fresh(before));
    var cut = new ArrayList<>(grown.subList(0, grown.size() / 2));
    cut.addAll(items);
    var changed = TrajectoryFixtures.session(List.copyOf(cut), true, 0, 0);
    assertThat(Statistics.of(changed)).isEqualTo(Statistics.fresh(changed));
  }

  @Property
  void a_time_the_view_knows_goes_on_the_newest_turn_only(
      @ForAll("transcripts") List<Session.Item> items) {
    var turns = Statistics.fresh(TrajectoryFixtures.session(items, false, 0, 0));
    var timed = Statistics.timed(turns, Optional.of(Duration.ofSeconds(42)));
    assertThat(timed).hasSameSizeAs(turns);
    if (!turns.isEmpty()) {
      assertThat(timed.getLast().figures().total().known()).contains(Duration.ofSeconds(42));
      assertThat(timed.subList(0, timed.size() - 1)).isEqualTo(turns.subList(0, turns.size() - 1));
    }
    assertThat(Statistics.timed(turns, Optional.empty())).isSameAs(turns);
  }

  @Provide
  Arbitrary<Session> timed() {
    return TrajectoryFixtures.timedSessions();
  }

  /**
   * A turn's times are its steps' summed: its total, its model time, its writing time and its
   * output, each only when every step has it; and its steps tile it, each beginning where the one
   * before ended, so a known total runs from the request to the last step's end.
   */
  @Property(tries = 500)
  void the_sums_of_the_steps_are_the_turn(@ForAll("timed") Session s) {
    for (var turn : Statistics.fresh(s)) {
      var steps = turn.steps();
      if (steps.isEmpty()) {
        continue;
      }
      var total = steps.stream().map(x -> x.figures().total()).reduce(Span.NONE, Span::plus);
      assertThat(turn.figures().total()).isEqualTo(total);
      assertThat(turn.figures().model())
          .isEqualTo(sum(steps.stream().map(x -> x.figures().model()).toList()));
      assertThat(turn.figures().streaming())
          .isEqualTo(sum(steps.stream().map(x -> x.figures().streaming()).toList()));
      for (int k = 1; k < steps.size(); k++) {
        if (steps.get(k).began() > 0) {
          assertThat(steps.get(k).began()).isEqualTo(steps.get(k - 1).ended());
        }
      }
      if (total.known().isPresent()) {
        assertThat(total.known().get().toMillis())
            .isEqualTo(steps.getLast().ended() - steps.getFirst().began());
      }
    }
  }

  private static Optional<Duration> sum(List<Optional<Duration>> parts) {
    var total = Duration.ZERO;
    for (var p : parts) {
      if (p.isEmpty()) {
        return Optional.empty();
      }
      total = total.plus(p.get());
    }
    return Optional.of(total);
  }

  /**
   * The output speed is the output over the time from the first token to the last, and is there
   * only when both are known and that time is not zero.
   */
  @Property(tries = 500)
  void the_speed_is_the_output_over_the_writing_time(@ForAll("timed") Session s) {
    for (var turn : Statistics.fresh(s)) {
      var all = new ArrayList<Statistics.Figures>();
      all.add(turn.figures());
      turn.steps().forEach(x -> all.add(x.figures()));
      for (var f : all) {
        boolean known =
            f.output().isPresent() && f.streaming().isPresent() && !f.streaming().get().isZero();
        assertThat(f.speed().isPresent()).isEqualTo(known);
        f.speed()
            .ifPresent(v ->
                assertThat(v)
                    .isCloseTo(
                        f.output().get() * 1000.0 / f.streaming().get().toMillis(),
                        Offset.offset(1e-6)));
      }
    }
  }

  /** Whatever a backend reported, even more cached than read, the cache hit is a share. */
  @Property(tries = 500)
  void the_cache_hit_of_reported_calls_is_a_share(@ForAll("timed") Session s) {
    for (var turn : Statistics.fresh(s)) {
      turn.figures().cacheHit().ifPresent(h -> assertThat(h).isBetween(0.0, 1.0));
      for (var step : turn.steps()) {
        step.figures().cacheHit().ifPresent(h -> assertThat(h).isBetween(0.0, 1.0));
        step.figures().firstToken().ifPresent(d -> assertThat(d.isNegative()).isFalse());
        step.figures().model().ifPresent(d -> assertThat(d.isNegative()).isFalse());
      }
    }
  }

  /** A timed session derived step by step as it grows is the session derived from nothing. */
  @Property(tries = 300)
  void a_timed_session_that_grows_is_derived_as_from_nothing(
      @ForAll("timed") Session s, @ForAll int cut) {
    int n = s.items().size();
    int at = n == 0 ? 0 : Math.floorMod(cut, n + 1);
    var before =
        new Session(
            s.id(),
            s.title(),
            s.items().subList(0, at),
            s.phase(),
            s.reply(),
            s.changes(),
            s.mode(),
            s.usage(),
            s.backend(),
            s.times().subList(0, at));
    assertThat(Statistics.of(before)).isEqualTo(Statistics.fresh(before));
    assertThat(Statistics.of(s)).isEqualTo(Statistics.fresh(s));
  }

  @Example
  void a_timed_run_has_its_model_time_first_token_speed_and_total() {
    var turns = Statistics.of(TrajectoryFixtures.timed());
    assertThat(turns).hasSize(6);
    for (var turn : turns) {
      var f = turn.figures();
      assertThat(f.model()).isPresent();
      assertThat(f.firstToken()).isPresent();
      assertThat(f.speed()).isPresent();
      assertThat(f.tools().known()).isPresent();
      assertThat(f.total().known()).isPresent();
      assertThat(f.cacheHit()).isPresent();
    }
    assertThat(turns.get(3).steps().get(1).cacheMiss()).isTrue();
    assertThat(turns.stream().flatMap(t -> t.steps().stream()).filter(Statistics.Step::cacheMiss))
        .hasSize(1);
  }

  @Example
  void a_cache_miss_is_a_share_that_fell_below_half() {
    var none = Statistics.Figures.NONE;
    assertThat(Statistics.missed(none.tokens(1000, 900), none.tokens(1000, 20))).isTrue();
    assertThat(Statistics.missed(none.tokens(1000, 900), none.tokens(1000, 800))).isFalse();
    assertThat(Statistics.missed(none, none.tokens(1000, 0))).isFalse();
  }

  @Example
  void a_realistic_run_reads_as_six_turns_with_one_failure_and_a_sub_agent() {
    var turns = Statistics.of(TrajectoryFixtures.realistic());
    assertThat(turns).hasSize(6);
    assertThat(turns.stream().mapToInt(t -> t.tally().failed()).sum()).isEqualTo(1);
    var last = turns.getLast();
    assertThat(last.tally().tools()).anySatisfy(c -> assertThat(c.name()).isEqualTo("subagent"));
    assertThat(last.steps().getLast().figures().context()).isPresent();
    assertThat(last.figures().tools().known()).isEmpty();
  }

  @Example
  void times_read_as_people_say_them() {
    assertThat(StatisticsView.time(Duration.ofMillis(90))).isEqualTo("90 ms");
    assertThat(StatisticsView.time(Duration.ofMillis(39_650))).isEqualTo("39.65 s");
    assertThat(StatisticsView.time(Duration.ofMillis(162_000))).isEqualTo("2.7 min");
    assertThat(StatisticsView.time(Duration.ofSeconds(25))).isEqualTo("25 s");
    assertThat(StatisticsView.share(0.9557)).isEqualTo("95.57%");
  }
}
