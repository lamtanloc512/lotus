package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tuple;
import net.jqwik.api.Tuple.Tuple2;

/** How a session's run becomes the Trajectory tab's rows, filtered, and its strip. */
class TrajectoryLawsTest {

  @Provide
  Arbitrary<List<Session.Item>> transcripts() {
    return TrajectoryFixtures.transcripts();
  }

  @Provide
  Arbitrary<Trajectory.Filter> filters() {
    return Combinators.combine(
            Arbitraries.subsetOf(Trajectory.Kind.values()),
            Arbitraries.of("", "a", "B", "x1", "  ", "execute", "zz"))
        .as(Trajectory.Filter::new);
  }

  /** The keys every recorded item but a checkpoint has, in order, a sub-agent's after its own. */
  private static void expected(List<Session.Item> items, String prefix, List<String> out) {
    for (int i = 0; i < items.size(); i++) {
      var key = prefix.isEmpty() ? String.valueOf(i) : prefix + "/" + i;
      var item = items.get(i);
      if (item instanceof Session.Checkpoint) {
        continue;
      }
      out.add(key);
      if (item instanceof Session.SubAgent a) {
        expected(a.session().items(), key, out);
      }
    }
  }

  @Property
  void every_item_appears_once_in_recorded_order(@ForAll("transcripts") List<Session.Item> items) {
    var keys = new ArrayList<String>();
    expected(items, "", keys);
    assertThat(Trajectory.fresh(items).stream().map(Trajectory.Row::key).toList())
        .containsExactlyElementsOf(keys);
  }

  @Property
  void turns_and_steps_never_go_back(@ForAll("transcripts") List<Session.Item> items) {
    var rows = Trajectory.fresh(items);
    for (int i = 1; i < rows.size(); i++) {
      var a = rows.get(i - 1);
      var b = rows.get(i);
      assertThat(b.turn()).isGreaterThanOrEqualTo(a.turn());
      if (b.turn() == a.turn()) {
        assertThat(b.step()).isGreaterThanOrEqualTo(a.step());
      } else {
        assertThat(b.step()).isZero();
        assertThat(b.opens()).isTrue();
      }
    }
  }

  @Property
  void a_turn_begins_at_each_request(@ForAll("transcripts") List<Session.Item> items) {
    long requests = items.stream().filter(i -> i instanceof Session.User).count();
    var rows = Trajectory.fresh(items);
    assertThat(Trajectory.turns(rows)).isEqualTo((int) requests);
    assertThat(rows.stream().filter(Trajectory.Row::opens).count()).isEqualTo(requests);
  }

  @Property
  void a_filter_gives_exactly_the_rows_that_pass_in_order(
      @ForAll("transcripts") List<Session.Item> items,
      @ForAll("filters") Trajectory.Filter filter) {
    var rows = Trajectory.fresh(items);
    var shown = Trajectory.filter(rows, filter);
    assertThat(shown).containsExactlyElementsOf(rows.stream().filter(filter::passes).toList());
    assertThat(rows).containsAll(shown);
  }

  @Property
  void the_empty_filter_is_the_identity(@ForAll("transcripts") List<Session.Item> items) {
    var rows = Trajectory.fresh(items);
    assertThat(Trajectory.filter(rows, Trajectory.Filter.ALL)).isSameAs(rows);
    assertThat(
            Trajectory.filter(
                rows, new Trajectory.Filter(EnumSet.allOf(Trajectory.Kind.class), "   ")))
        .isSameAs(rows);
  }

  @Property
  void narrowing_a_filter_narrows_the_rows(
      @ForAll("transcripts") List<Session.Item> items,
      @ForAll("filters") Trajectory.Filter filter) {
    var rows = Trajectory.fresh(items);
    var wide = Trajectory.filter(rows, new Trajectory.Filter(filter.shown(), ""));
    assertThat(wide).containsAll(Trajectory.filter(rows, filter));
  }

  @Property
  void a_list_that_grows_is_derived_as_from_nothing_and_keeps_its_rows(
      @ForAll("transcripts") List<Session.Item> items,
      @ForAll("transcripts") List<Session.Item> more,
      @ForAll("filters") Trajectory.Filter filter) {
    var before = Trajectory.of(List.copyOf(items));
    var grown = new ArrayList<>(items);
    grown.addAll(more);
    var after = Trajectory.of(List.copyOf(grown));
    assertThat(after).isEqualTo(Trajectory.fresh(grown));
    int kept = 0;
    while (kept < before.size()
        && !items.isEmpty()
        && Integer.parseInt(before.get(kept).key().split("/")[0]) < items.size() - 1) {
      kept++;
    }
    for (int i = 0; i < kept; i++) {
      assertThat(after.get(i)).isSameAs(before.get(i));
    }
    var f1 = Trajectory.filter(before, filter);
    assertThat(f1).isEqualTo(Trajectory.plainFilter(before, filter));
    assertThat(Trajectory.filter(after, filter)).isEqualTo(Trajectory.plainFilter(after, filter));
  }

  @Property
  void a_changed_end_is_derived_as_from_nothing(
      @ForAll("transcripts") List<Session.Item> items,
      @ForAll("transcripts") List<Session.Item> end) {
    Trajectory.of(List.copyOf(items));
    var changed = new ArrayList<>(items.subList(0, items.size() / 2));
    changed.addAll(end);
    assertThat(Trajectory.of(List.copyOf(changed))).isEqualTo(Trajectory.fresh(changed));
  }

  @Property
  void the_strip_covers_every_row_once_and_marks_the_first_of_each_lane(
      @ForAll("transcripts") List<Session.Item> items) {
    var rows = Trajectory.fresh(items);
    var buckets = Trajectory.strip(rows);
    assertThat(buckets.size()).isLessThanOrEqualTo(Trajectory.BUCKETS);
    int at = 0;
    for (var b : buckets) {
      assertThat(b.from()).isEqualTo(at);
      assertThat(b.to()).isGreaterThan(b.from());
      at = b.to();
      var range = rows.subList(b.from(), b.to());
      assertThat(b.input()).isEqualTo(first(range, Trajectory.Lane.INPUT));
      assertThat(b.model()).isEqualTo(first(range, Trajectory.Lane.MODEL));
      assertThat(b.tools()).isEqualTo(first(range, Trajectory.Lane.TOOLS));
      assertThat(b.failed())
          .isEqualTo(range.stream().anyMatch(r -> r.failed() && r.tag().lane().isPresent()));
    }
    assertThat(at).isEqualTo(rows.size());
  }

  private static Optional<String> first(List<Trajectory.Row> rows, Trajectory.Lane lane) {
    return rows.stream()
        .filter(r -> r.tag().lane().equals(Optional.of(lane)))
        .map(Trajectory.Row::key)
        .findFirst();
  }

  @Property
  void a_strip_kept_while_the_run_grows_is_the_strip_from_nothing(
      @ForAll("transcripts") List<Session.Item> items,
      @ForAll("transcripts") List<Session.Item> more) {
    var before = Trajectory.of(List.copyOf(items));
    var grown = new ArrayList<>(items);
    grown.addAll(more);
    var after = Trajectory.of(List.copyOf(grown));
    Trajectory.strip(before);
    var kept = Trajectory.strip(after);
    Trajectory.strip(List.of());
    assertThat(kept).isEqualTo(Trajectory.strip(new ArrayList<>(after)));
  }

  @Provide
  Arbitrary<Session> timed() {
    return TrajectoryFixtures.timedSessions();
  }

  /**
   * A top-level row's time is its item's stamp, a call's duration its result's time less its own;
   * every span ends no sooner than it starts.
   */
  @Property(tries = 500)
  void a_rows_time_is_its_items_stamp(@ForAll("timed") Session s) {
    var d = Trajectory.fresh(s);
    for (var r : d.rows()) {
      if (r.agent().isPresent()) {
        continue;
      }
      var stamp = s.stamp(r.item());
      assertThat(r.at()).isEqualTo(stamp.start());
      if (s.items().get(r.item()) instanceof Session.Tool) {
        assertThat(r.duration())
            .isEqualTo(
                stamp.start().isPresent() && stamp.end().isPresent()
                    ? Optional.of(Duration.ofMillis(stamp.ended() - stamp.began()))
                    : Optional.empty());
      }
    }
    for (var span : d.spans()) {
      assertThat(span.end()).isGreaterThanOrEqualTo(span.start());
    }
  }

  /** A timed session kept while it grows is derived as from nothing, its spans too. */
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
    var kept = Trajectory.derived(before);
    var grown = Trajectory.derived(s);
    var fresh = Trajectory.fresh(s);
    assertThat(kept.rows()).isEqualTo(Trajectory.fresh(before).rows());
    assertThat(grown.rows()).isEqualTo(fresh.rows());
    assertThat(grown.spans()).isEqualTo(fresh.spans());
  }

  /**
   * On real time the strip has at most {@link Trajectory#BUCKETS} columns and names, in each lane
   * of each column, the first span in recorded order that touches it.
   */
  @Property(tries = 300)
  void a_timed_strip_names_the_first_span_in_each_column(@ForAll("timed") Session s) {
    var d = Trajectory.fresh(s);
    var buckets = Trajectory.strip(d);
    assertThat(buckets.size()).isLessThanOrEqualTo(Trajectory.BUCKETS);
    if (!Trajectory.timed(d)) {
      assertThat(buckets).isEqualTo(Trajectory.strip(new ArrayList<>(d.rows())));
      return;
    }
    long t0 = d.spans().stream().mapToLong(Trajectory.Span::start).min().orElseThrow();
    long t1 = d.spans().stream().mapToLong(Trajectory.Span::end).max().orElseThrow();
    long size = Trajectory.SLICE;
    while ((t1 - t0) / size + 1 > Trajectory.BUCKETS) {
      size *= 2;
    }
    assertThat((long) buckets.size()).isEqualTo((t1 - t0) / size + 1);
    for (int c = 0; c < buckets.size(); c++) {
      long from = t0 + c * size;
      long to = from + size;
      var b = buckets.get(c);
      assertThat(b.model()).isEqualTo(touching(d, Trajectory.Lane.MODEL, from, to));
      assertThat(b.tools()).isEqualTo(touching(d, Trajectory.Lane.TOOLS, from, to));
      assertThat(b.input()).isEqualTo(touching(d, Trajectory.Lane.INPUT, from, to));
    }
  }

  private static Optional<String> touching(
      Trajectory.Derived d, Trajectory.Lane lane, long from, long to) {
    return d.spans().stream()
        .filter(s -> s.lane() == lane && s.start() < to && s.end() >= from)
        .map(Trajectory.Span::key)
        .findFirst();
  }

  @Property
  void nothing_records_a_time(@ForAll("transcripts") List<Session.Item> items) {
    for (var r : Trajectory.fresh(items)) {
      assertThat(r.at()).isEmpty();
      assertThat(r.duration().isPresent()).isEqualTo(r.name().equals("subagent"));
    }
  }

  @Example
  void a_long_strip_keeps_its_columns_while_the_run_grows() {
    var items = new ArrayList<Session.Item>();
    for (int i = 0; i < 3000; i++) {
      items.add(new Session.Reply("b" + i, "r" + i));
    }
    var first = Trajectory.strip(Trajectory.of(List.copyOf(items)));
    items.add(new Session.Reply("x", "one more"));
    var second = Trajectory.strip(Trajectory.of(List.copyOf(items)));
    for (int i = 0; i < first.size() - 1; i++) {
      assertThat(second.get(i)).isSameAs(first.get(i));
    }
  }

  @Example
  void a_line_is_the_first_line_that_is_not_blank_cut_to_its_length() {
    assertThat(Trajectory.line("\n  \n  hello world  \nnext")).isEqualTo("hello world");
    assertThat(Trajectory.line("x".repeat(500))).hasSize(Trajectory.LINE).endsWith("…");
    assertThat(Trajectory.line("")).isEmpty();
  }

  @Example
  void a_sub_agents_calls_answer_to_sub_calls() {
    var realistic = TrajectoryFixtures.realistic();
    var rows = Trajectory.fresh(realistic.items());
    var sub = rows.stream().filter(r -> r.kind() == Trajectory.Kind.SUBCALL).toList();
    assertThat(sub).isNotEmpty().allSatisfy(r -> assertThat(r.agent()).contains("vanban-reviewer"));
    var only = new Trajectory.Filter(Set.of(Trajectory.Kind.SUBCALL), "");
    assertThat(Trajectory.filter(rows, only)).containsExactlyElementsOf(sub);
  }

  /** A model call is one row of its step, every item of a timed session one row in order. */
  @Property(tries = 300)
  void a_model_call_is_one_row_with_what_was_reported(@ForAll("timed") Session s) {
    var keys = new ArrayList<String>();
    expected(s.items(), "", keys);
    var rows = Trajectory.fresh(s).rows();
    assertThat(rows.stream().map(Trajectory.Row::key).toList()).containsExactlyElementsOf(keys);
    for (var r : rows) {
      if (r.agent().isEmpty() && s.items().get(r.item()) instanceof Session.Call(var call)) {
        assertThat(r.tag()).isEqualTo(Trajectory.Tag.MODEL);
        assertThat(r.text()).isEqualTo(Trajectory.figures(call));
        assertThat(r.duration())
            .isEqualTo(
                call.began() > 0 && call.last() >= call.began()
                    ? Optional.of(Duration.ofMillis(call.last() - call.began()))
                    : Optional.empty());
      } else {
        assertThat(r.tag()).isNotEqualTo(Trajectory.Tag.MODEL);
      }
    }
  }

  @Provide
  Arbitrary<List<Tuple2<Integer, Long>>> runs() {
    return Combinators.combine(
            Arbitraries.integers().between(0, 5), Arbitraries.longs().between(0, 4_000))
        .as(Tuple::of)
        .list()
        .ofMaxSize(60);
  }

  /**
   * The strip kept while a run is received event by event, a tool call's end and a model call's
   * pieces changing what came before, is at every event the strip derived from nothing.
   */
  @Property(tries = 300)
  void a_timed_strip_kept_while_events_come_is_the_strip_from_nothing(
      @ForAll("runs") List<Tuple2<Integer, Long>> run) {
    long now = TrajectoryFixtures.T0;
    var s = Session.start("run", Session.Mode.AUTO).ask("Go").sent(now);
    var open = new ArrayList<String>();
    var sessions = new ArrayList<Session>();
    var kept = new ArrayList<List<Trajectory.Bucket>>();
    int n = 0;
    for (var step : run) {
      now += step.get2();
      n++;
      AgentEvent e =
          switch (step.get1()) {
            case 0 -> new AgentEvent.Text("b" + n / 4, "word ");
            case 1 -> new AgentEvent.Thinking("t" + n / 4, "hm ");
            case 2 -> {
              open.add("c" + n);
              yield new AgentEvent.ToolCall("c" + n, "read_file", "{}", "");
            }
            case 3 ->
                open.isEmpty()
                    ? new AgentEvent.Text("r" + n, "nothing to answer")
                    : new AgentEvent.ToolResult(
                        open.removeFirst(),
                        "ok",
                        n % 5 == 0 ? AgentEvent.Outcome.FAILED : AgentEvent.Outcome.DONE);
            case 4 ->
                AgentEvent.Call.of("m" + n / 3)
                    .tokens(n * 100, n * 40, n % 2 == 0 ? 50 : AgentEvent.Call.UNKNOWN)
                    .times(now - 900, now - 600, now);
            default -> new AgentEvent.Note("note " + n);
          };
      s = Session.apply(s, e, now);
      sessions.add(s);
      kept.add(Trajectory.strip(Trajectory.derived(s)));
    }
    for (int i = 0; i < sessions.size(); i++) {
      assertThat(kept.get(i)).isEqualTo(Trajectory.strip(Trajectory.fresh(sessions.get(i))));
    }
  }

  @Example
  void a_call_with_nothing_reported_says_so() {
    assertThat(Trajectory.figures(AgentEvent.Call.of(""))).isEqualTo("nothing reported");
    var call =
        AgentEvent.Call.of("m")
            .tokens(18_400, 17_100, 320)
            .times(
                TrajectoryFixtures.T0, TrajectoryFixtures.T0 + 650, TrajectoryFixtures.T0 + 2_050);
    assertThat(Trajectory.figures(call))
        .isEqualTo("18.4K context · 93% cached · 320 output · first token 650 ms · wrote in 1.4 s");
  }
}
