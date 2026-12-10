package lotus.studio.domain.tasks;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.api.Result;
import lotus.studio.domain.Message;

/** What happens in the task runner. Value types. */
public sealed interface TasksMessage extends Message {

  /** Open Run Task, and read the open folder's tasks again. */
  record Show() implements TasksMessage {}

  /** {@code root}'s tasks, read; {@code thenTests} runs the tests once they are known. */
  record Found(Path root, Result<List<Task>> tasks, boolean thenTests) implements TasksMessage {
    public Found {
      Objects.requireNonNull(root, "root");
      Objects.requireNonNull(tasks, "tasks");
    }
  }

  /** The picker's field changed. */
  record Typed(String text) implements TasksMessage {
    public Typed {
      Objects.requireNonNull(text, "text");
    }
  }

  /** Move the chosen row by {@code delta}, wrapping round. */
  record Move(int delta) implements TasksMessage {}

  /** Run {@code task}, the row clicked. */
  record Pick(Task task) implements TasksMessage {
    public Pick {
      Objects.requireNonNull(task, "task");
    }
  }

  /** Run the chosen row (Enter). */
  record Confirm() implements TasksMessage {}

  /** Close the picker and run nothing. */
  record Close() implements TasksMessage {}

  /** Run the open folder's tests. */
  record RunTests() implements TasksMessage {}

  /** Run the last task again, or open the picker when none ran. */
  record RerunLast() implements TasksMessage {}
}
