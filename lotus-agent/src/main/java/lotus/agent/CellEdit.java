package lotus.agent;

import java.util.Locale;
import java.util.Optional;

/**
 * What a {@code notebook_edit} call does to its cell, read from its {@code edit_mode} by one rule
 * that the tool and the chat's cards share: no mode or a blank one is {@link #REPLACE}, otherwise
 * the name without surrounding space and without case.
 *
 * <p>Before the call runs, Lotuspad's own agent adds to the input the chat shows two fields the
 * model does not send: {@link #CELL}, the cell as the user knows it (its place, id and type, or
 * where a new one goes), and {@link #OLD_SOURCE}, the source the edit replaces or deletes.
 */
public enum CellEdit {
  REPLACE,
  INSERT,
  DELETE;

  /** The field of a call's shown input that names the cell. */
  public static final String CELL = "cell";

  /** The field of a call's shown input that holds the cell's source before the edit. */
  public static final String OLD_SOURCE = "old_source";

  /** The mode {@code editMode} names; empty for a name that is none of the three. */
  public static Optional<CellEdit> named(String editMode) {
    if (editMode == null || editMode.isBlank()) {
      return Optional.of(REPLACE);
    }
    var name = editMode.strip().toUpperCase(Locale.ROOT);
    for (var m : values()) {
      if (m.name().equals(name)) {
        return Optional.of(m);
      }
    }
    return Optional.empty();
  }
}
