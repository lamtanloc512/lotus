package lotus.studio.domain.tasks;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The task runner: the open folder's tasks as last found, the picker while it is open, and the task
 * run last. Value type.
 *
 * @param found the tasks found, in order
 * @param picker Run Task, while it is open
 * @param last the task run last, which Rerun Last Task runs
 */
public record Tasks(List<Task> found, Optional<TaskPicker> picker, Optional<Task> last) {

  /** Nothing found, closed, nothing run. */
  public static final Tasks NONE = new Tasks(List.of(), Optional.empty(), Optional.empty());

  public Tasks {
    found = List.copyOf(found);
    Objects.requireNonNull(picker, "picker");
    Objects.requireNonNull(last, "last");
  }

  public Tasks found(List<Task> f) {
    return new Tasks(f, picker, last);
  }

  public Tasks picker(Optional<TaskPicker> p) {
    return new Tasks(found, p, last);
  }

  public Tasks last(Optional<Task> l) {
    return new Tasks(found, picker, l);
  }
}
