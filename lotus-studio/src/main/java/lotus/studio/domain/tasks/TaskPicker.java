package lotus.studio.domain.tasks;

import java.util.Objects;

/**
 * Run Task while it is open: the field's text and the chosen row. Value type.
 *
 * @param typed the field's text
 * @param selected the chosen row among the matches
 */
public record TaskPicker(String typed, int selected) {

  /** Open on an empty field. */
  public static final TaskPicker EMPTY = new TaskPicker("", 0);

  public TaskPicker {
    Objects.requireNonNull(typed, "typed");
  }
}
