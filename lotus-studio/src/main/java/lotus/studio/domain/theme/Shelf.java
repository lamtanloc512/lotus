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

  /**
   * One theme file and its look.
   *
   * @param about where it comes from, shown beside its name: the file's name, or the extension that
   *     gives it
   */
  public record Offer(ThemeChoice.Imported choice, Look look, String about) {
    public Offer {
      Objects.requireNonNull(choice, "choice");
      Objects.requireNonNull(look, "look");
      Objects.requireNonNull(about, "about");
    }

    /** A theme file in the themes folder, about it its file's name. */
    public Offer(ThemeChoice.Imported choice, Look look) {
      this(choice, look, String.valueOf(choice.file().getFileName()));
    }
  }
}
