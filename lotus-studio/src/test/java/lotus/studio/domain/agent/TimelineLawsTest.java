package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import lotus.agent.PlanReview;
import lotus.agent.Session;
import lotus.agent.Todo;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * The laws of {@link Timeline}: the plan's share, its counts, a task's own bar and the keys; and
 * of {@link TimelinePanel}'s folds.
 */
class TimelineLawsTest {

  @Provide
  Arbitrary<Todo.State> states() {
    return Arbitraries.of(Todo.State.class);
  }

  @Provide
  Arbitrary<Timeline.Task> tasks() {
    var leaf =
        Combinators.combine(Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(6), states())
            .as((text, state) -> new Timeline.Task(text, text, state, "", List.of()));
    return Combinators.combine(
            Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(6),
            states(),
            leaf.list().ofMaxSize(4))
        .as((text, state, steps) -> new Timeline.Task(text, text, state, "", steps));
  }

  @Provide
  Arbitrary<List<Timeline.Task>> plans() {
    return tasks().list().ofMaxSize(12);
  }

  @Provide
  Arbitrary<List<Todo>> todos() {
    return Combinators.combine(Arbitraries.of("Read", "Write", "Test", "Ship", "Read"), states())
        .as(Todo::new)
        .list()
        .ofMaxSize(12);
  }

  /** The share done and the share active are in [0, 1], and together not over 1. */
  @Property
  void sharesAreFractions(@ForAll("plans") List<Timeline.Task> plan) {
    var tally = Timeline.Tally.of(plan);
    assertThat(tally.share()).isBetween(0.0, 1.0);
    assertThat(tally.activeShare()).isBetween(0.0, 1.0);
    assertThat(tally.share() + tally.activeShare()).isLessThanOrEqualTo(1.0 + 1e-9);
  }

  /** A plan with every task done has share 1, and is finished. */
  @Property
  void everyTaskDoneIsWhole(@ForAll("plans") List<Timeline.Task> plan) {
    var done =
        plan.stream()
            .map(t -> new Timeline.Task(t.key(), t.title(), Todo.State.DONE, t.note(), t.steps()))
            .toList();
    var tally = Timeline.Tally.of(done);
    if (done.isEmpty()) {
      assertThat(tally.share()).isZero();
      assertThat(tally.finished()).isFalse();
    } else {
      assertThat(tally.share()).isEqualTo(1.0);
      assertThat(tally.finished()).isTrue();
      assertThat(tally.open()).isFalse();
    }
  }

  /** Done, active and pending add up to the tasks counted. */
  @Property
  void countsAddUp(@ForAll("plans") List<Timeline.Task> plan) {
    var tally = Timeline.Tally.of(plan);
    assertThat(tally.done() + tally.active() + tally.pending())
        .isEqualTo(tally.total())
        .isEqualTo(plan.size());
  }

  /** Adding a pending task never raises the share. */
  @Property
  void aPendingTaskNeverRaisesTheShare(
      @ForAll("plans") List<Timeline.Task> plan, @ForAll @IntRange(max = 12) int at) {
    var more = new ArrayList<>(plan);
    more.add(
        Math.min(at, plan.size()),
        new Timeline.Task("new", "new", Todo.State.PENDING, "", List.of()));
    assertThat(Timeline.Tally.of(more).share())
        .isLessThanOrEqualTo(Timeline.Tally.of(plan).share());
  }

  /** Counting is a monoid: two lists counted apart and added are the two counted together. */
  @Property
  void countingIsAMonoid(
      @ForAll("plans") List<Timeline.Task> a, @ForAll("plans") List<Timeline.Task> b) {
    var both = new ArrayList<>(a);
    both.addAll(b);
    assertThat(Timeline.Tally.of(a).plus(Timeline.Tally.of(b))).isEqualTo(Timeline.Tally.of(both));
    assertThat(Timeline.Tally.ZERO.plus(Timeline.Tally.of(a))).isEqualTo(Timeline.Tally.of(a));
    assertThat(Timeline.Tally.of(a).plus(Timeline.Tally.ZERO)).isEqualTo(Timeline.Tally.of(a));
  }

  /**
   * A done task's bar is full; an undone one's is its steps' share, in [0, 1], or none without
   * steps.
   */
  @Property
  void aTasksOwnBar(@ForAll("tasks") Timeline.Task task) {
    var bar = task.bar();
    if (task.state() == Todo.State.DONE) {
      assertThat(bar).hasValue(1.0);
    } else if (task.steps().isEmpty()) {
      assertThat(bar).isEmpty();
    } else {
      assertThat(bar).hasValue(Timeline.Tally.of(task.steps()).share());
      assertThat(bar.getAsDouble()).isBetween(0.0, 1.0);
    }
  }

  /** A plan's tasks keep each step's text and state, in order, under keys no two alike. */
  @Property
  void tasksKeepTheirStepsUnderDistinctKeys(
      @ForAll("todos") List<Todo> todos, @ForAll boolean current) {
    var timeline = Timeline.of(new PlanReview.Latest(todos, current));
    assertThat(timeline.current()).isEqualTo(current);
    assertThat(timeline.tasks()).hasSameSizeAs(todos);
    var keys = new HashSet<String>();
    for (int i = 0; i < todos.size(); i++) {
      var task = timeline.tasks().get(i);
      assertThat(task.title()).isEqualTo(todos.get(i).text());
      assertThat(task.state()).isEqualTo(todos.get(i).state());
      assertThat(task.note()).isEmpty();
      assertThat(task.steps()).isEmpty();
      assertThat(keys.add(task.key())).as("key %s once", task.key()).isTrue();
    }
  }

  /**
   * A task's key stays while its text and the steps of the same text before it stay, whatever any
   * state.
   */
  @Property
  void aKeyFollowsTheTextNotTheState(@ForAll("todos") List<Todo> todos) {
    var flipped =
        todos.stream()
            .map(t ->
                new Todo(
                    t.text(), t.state() == Todo.State.DONE ? Todo.State.PENDING : Todo.State.DONE))
            .toList();
    var a = Timeline.of(new PlanReview.Latest(todos, true));
    var b = Timeline.of(new PlanReview.Latest(flipped, true));
    assertThat(b.tasks().stream().map(Timeline.Task::key).toList())
        .isEqualTo(a.tasks().stream().map(Timeline.Task::key).toList());
  }

  /** A share reads as a percentage with two decimals, within half a hundredth of a percent. */
  @Property
  void percentHasTwoDecimals(
      @ForAll @IntRange(max = 50) int done, @ForAll @IntRange(min = 1, max = 50) int total) {
    double share = Math.min(done, total) / (double) total;
    var text = Timeline.percent(share);
    assertThat(text).matches("\\d{1,3}\\.\\d{2}%");
    double back = Double.parseDouble(text.substring(0, text.length() - 1)) / 100;
    assertThat(Math.abs(back - share)).isLessThanOrEqualTo(0.00005 + 1e-12);
  }

  @Example
  void percentExamples() {
    var before = Locale.getDefault();
    Locale.setDefault(Locale.GERMANY);
    try {
      assertThat(Timeline.percent(7 / 12.0)).isEqualTo("58.33%");
      assertThat(Timeline.percent(1)).isEqualTo("100.00%");
      assertThat(Timeline.percent(0)).isEqualTo("0.00%");
    } finally {
      Locale.setDefault(before);
    }
  }

  /**
   * Folding a task twice gives the folds back, choosing the Timeline or the Overview keeps them, and
   * the panel's keys are not the conversation's.
   */
  @Property
  void foldingTwiceIsNothing(@ForAll("keys") List<String> folds, @ForAll("key") String key) {
    var a = Agent.starting("", Session.Mode.ASK);
    var id = a.session().id();
    for (var f : folds) {
      a = TimelinePanel.fold(a, id, f);
    }
    var once = TimelinePanel.fold(a, id, key);
    assertThat(TimelinePanel.folded(once, id).contains(key))
        .isNotEqualTo(TimelinePanel.folded(a, id).contains(key));
    assertThat(TimelinePanel.folded(TimelinePanel.fold(once, id, key), id))
        .containsExactlyInAnyOrderElementsOf(TimelinePanel.folded(a, id));
    var shown = TimelinePanel.showTimeline(a, id);
    assertThat(TimelinePanel.folded(shown, id)).isEqualTo(TimelinePanel.folded(a, id));
    assertThat(TimelinePanel.showsTimeline(shown, id)).isTrue();
    assertThat(TimelinePanel.showsTimeline(TimelinePanel.overview(shown, id), id)).isFalse();
    assertThat(TimelinePanel.folded(TimelinePanel.overview(shown, id), id))
        .isEqualTo(TimelinePanel.folded(a, id));
    assertThat(
            List.of(
                TimelinePanel.timeline(id),
                TimelinePanel.task(id, key),
                Agent.turn(id, 0),
                Agent.thought(id, 0),
                Agent.steps(id, key),
                Agent.call(id, key)))
        .doesNotHaveDuplicates();
  }

  @Provide
  Arbitrary<String> key() {
    return Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(2);
  }

  @Provide
  Arbitrary<List<String>> keys() {
    return key().list().ofMaxSize(140);
  }
}
