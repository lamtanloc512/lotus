package lotus.studio.domain.theme;

import java.util.List;
import java.util.Objects;
import lotus.kit.Look;

/**
 * The theme files found in the themes folder, each with the look it gives. Value type.
 *
 * @param themes in the order found
 */
public record Shelf(List<Offer> themes) {

  /** Nothing found, or not looked yet. */
  public static final Shelf EMPTY = new Shelf(List.of());

  public Shelf {
    themes = List.copyOf(themes);
  }

  /** One theme file and its look. */
  public record Offer(ThemeChoice.Imported choice, Look look) {
    public Offer {
      Objects.requireNonNull(choice, "choice");
      Objects.requireNonNull(look, "look");
    }
  }
}
