package lotus.parity;

import java.util.List;
import lotus.pad.agent.Timeline;

/** {@link Fixture#STEPPED} as Lotuspad's Timeline. */
final class PadSteps {

  private PadSteps() {}

  /** The plan, made for the newest request. */
  static Timeline plan() {
    return new Timeline(tasks(Fixture.STEPPED), true);
  }

  private static List<Timeline.Task> tasks(List<Fixture.Task> tasks) {
    return tasks.stream()
        .map(t -> new Timeline.Task(t.title(), t.title(), t.state(), t.note(), tasks(t.steps())))
        .toList();
  }
}
