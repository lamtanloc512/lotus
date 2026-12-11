package lotus.studio.domain.agent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.OptionalDouble;
import lotus.agent.PlanReview;
import lotus.agent.Todo;

/**
 * A session's plan as the Timeline tab shows it: its tasks as a tree, and how far along it is.
 * Value type; every function here is pure.
 *
 * <p>What a session records of a plan is each step's text and state ({@link Todo}). A task's note
 * and its sub-steps have a place here so the tab can show them, but no backend records them yet, so
 * {@link #of} gives every task none; neither does a session record the plan's title or when it was
 * made.
 *
 * <p>Laws ({@code TimelineLawsTest}): a share is in {@code [0, 1]}; a plan with every task done has
 * share 1; done, active and pending add up to the total; adding a pending task never raises the
 * share; a done task's bar is full and an undone one's is its steps' share, or none without steps;
 * {@link #of} keys tasks distinctly and keeps the text and state of each step.
 *
 * @param tasks the plan's tasks, in order
 * @param current whether the plan was made for the newest request
 */
public record Timeline(List<Task> tasks, boolean current) {

  public Timeline {
    tasks = List.copyOf(tasks);
  }

  /**
   * One task of the plan.
   *
   * @param key what tells it from its siblings while its text stays: the text, with {@code #n}
   *     after the nth repeat
   * @param title what it is, on one line
   * @param state how far along it is
   * @param note what was said of it, or {@code ""}
   * @param steps its sub-steps, in order
   */
  public record Task(String key, String title, Todo.State state, String note, List<Task> steps) {
    public Task {
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(title, "title");
      Objects.requireNonNull(state, "state");
      Objects.requireNonNull(note, "note");
      steps = List.copyOf(steps);
    }

    /** Its own bar: full when it is done, else its steps' share, else none. */
    public OptionalDouble bar() {
      if (state == Todo.State.DONE) {
        return OptionalDouble.of(1);
      }
      return steps.isEmpty() ? OptionalDouble.empty() : OptionalDouble.of(Tally.of(steps).share());
    }
  }

  /**
   * How many tasks are done, active and pending. A monoid under {@link #plus} with {@link #ZERO}.
   */
  public record Tally(int done, int active, int pending) {

    /** No tasks. */
    public static final Tally ZERO = new Tally(0, 0, 0);

    public Tally {
      if (done < 0 || active < 0 || pending < 0) {
        throw new IllegalArgumentException("a count below zero");
      }
    }

    /** The tasks of {@code tasks} counted by state; sub-steps are not counted. */
    public static Tally of(List<Task> tasks) {
      int done = 0;
      int active = 0;
      int pending = 0;
      for (var t : tasks) {
        switch (t.state()) {
          case DONE -> done++;
          case ACTIVE -> active++;
          case PENDING -> pending++;
        }
      }
      return new Tally(done, active, pending);
    }

    /** Both counts together. */
    public Tally plus(Tally other) {
      return new Tally(done + other.done, active + other.active, pending + other.pending);
    }

    /** Every task counted. */
    public int total() {
      return done + active + pending;
    }

    /** The share done, in {@code [0, 1]}; 0 when there are no tasks. */
    public double share() {
      return total() == 0 ? 0 : (double) done / total();
    }

    /** The share active, in {@code [0, 1 - share()]}; 0 when there are no tasks. */
    public double activeShare() {
      return total() == 0 ? 0 : (double) active / total();
    }

    /** Whether there are tasks and every one is done. */
    public boolean finished() {
      return total() > 0 && done == total();
    }

    /** Whether some task is not done. */
    public boolean open() {
      return done < total();
    }
  }

  /**
   * {@code plan} as a timeline: one task per step, with no note and no sub-steps, keyed by its text
   * ({@code #2}, {@code #3} after a repeat).
   */
  public static Timeline of(PlanReview.Latest plan) {
    var seen = new HashMap<String, Integer>();
    var tasks = new ArrayList<Task>(plan.todos().size());
    for (var todo : plan.todos()) {
      int n = seen.merge(todo.text(), 1, Integer::sum);
      var key = n == 1 ? todo.text() : todo.text() + "#" + n;
      tasks.add(new Task(key, todo.text(), todo.state(), "", List.of()));
    }
    return new Timeline(tasks, plan.current());
  }

  /** Its tasks counted by state. */
  public Tally tally() {
    return Tally.of(tasks);
  }

  /** {@code share} as a percentage with two decimals: {@code 0.5833…} is {@code "58.33%"}. */
  public static String percent(double share) {
    return String.format(Locale.ROOT, "%.2f%%", share * 100);
  }
}
