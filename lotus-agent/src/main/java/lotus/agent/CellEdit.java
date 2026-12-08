package lotus.agent;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * What a {@code notebook_edit} call does to its cell, read from its {@code edit_mode} by one rule
 * that the tool and the chat's cards share: no mode or a blank one is {@link #REPLACE}, otherwise
 * the name without surrounding space and without case.
 *
 * <p>Before the call runs, Lotuspad's own agent adds to the input the chat shows two fields the
 * model does not send: {@link #CELL}, the cell as the user knows it (its place, id and type, or
 * where a new one goes), and {@link #OLD_SOURCE}, the source the edit replaces or deletes, cut to
 * what a card shows. Any fields of those names the model sent are dropped first. {@link #sent}
 * counts the input without them, as the model sent it.
 */
public enum CellEdit {
  REPLACE,
  INSERT,
  DELETE;

  /** The field of a call's shown input that names the cell. */
  public static final String CELL = "cell";

  /** The field of a call's shown input that holds the cell's source before the edit. */
  public static final String OLD_SOURCE = "old_source";

  /** The most lines of {@link #OLD_SOURCE} kept: as many diff lines as a card shows whole. */
  public static final int SHOWN_LINES = 2000;

  /** The most characters of {@link #OLD_SOURCE} kept. */
  public static final int SHOWN_CHARS = 50_000;

  /**
   * {@code input}, the JSON object a {@code notebook_edit} call's model sent without {@link #CELL}
   * and {@link #OLD_SOURCE}, with those two added at its end. Law ({@code CellEditLawsTest}):
   * {@link #sent} of the result is {@code input}'s length.
   */
  public static String shown(String input, String cell, String oldSource) {
    int close = input.lastIndexOf('}');
    var head = input.substring(0, close);
    var comma = head.strip().endsWith("{") ? "" : ",";
    return head
        + comma
        + member(CELL, cell)
        + ","
        + member(OLD_SOURCE, oldSource)
        + input.substring(close);
  }

  /**
   * How many characters of {@code input}, a call of the tool {@code tool}, the model sent: a {@code
   * notebook_edit} call's input without what {@link #shown} added, else its length.
   */
  public static int sent(String tool, String input) {
    if (!"notebook_edit".equals(tool)) {
      return input.length();
    }
    var object = Json.object(input);
    if (object.isEmpty()) {
      return input.length();
    }
    int added = 0;
    int present = 0;
    for (var key : List.of(CELL, OLD_SOURCE)) {
      if (object.get().get(key).orElse(null) instanceof Json.Str(var value)) {
        added += member(key, value).length() + 1;
        present++;
      }
    }
    if (present > 0 && object.get().fields().size() == present) {
      added--;
    }
    return Math.max(0, input.length() - added);
  }

  private static String member(String key, String value) {
    return new Json.Str(key).render() + ":" + new Json.Str(value).render();
  }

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
