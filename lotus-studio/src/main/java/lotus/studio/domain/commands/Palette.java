package lotus.studio.domain.commands;

import java.util.Objects;

/**
 * The command palette while it is open. Value type.
 *
 * @param typed the field's text
 * @param selected the chosen row of the list
 */
public record Palette(String typed, int selected) {

  /** Open on an empty field, the first row chosen. */
  public static final Palette EMPTY = new Palette("", 0);

  public Palette {
    Objects.requireNonNull(typed, "typed");
  }
}
