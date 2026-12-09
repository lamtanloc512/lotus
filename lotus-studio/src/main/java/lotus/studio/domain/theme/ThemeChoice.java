package lotus.studio.domain.theme;

import java.nio.file.Path;
import java.util.Objects;
import lotus.kit.Look;

/**
 * Which look the user chose: Modern for the system's light or dark ({@link Auto}, the default), one
 * of the bundled looks ({@link Bundled}), or a VS Code theme file ({@link Imported}). Saved as one
 * word or {@code file:} and a path.
 *
 * <p>Law: {@code parse(c.print())} is {@code c}. Value type.
 */
public sealed interface ThemeChoice {

  /** The default. */
  Auto AUTO = new Auto();

  /** Light Modern or Dark Modern, as the system is. */
  record Auto() implements ThemeChoice {}

  /** A bundled look, by one of {@link Look#bundled()}'s ids. */
  record Bundled(String id) implements ThemeChoice {
    public Bundled {
      if (Look.bundled(id).isEmpty()) {
        throw new IllegalArgumentException("no bundled look " + id);
      }
    }
  }

  /** A VS Code theme file, read when it is chosen and at each launch. */
  record Imported(Path file) implements ThemeChoice {
    public Imported {
      Objects.requireNonNull(file, "file");
    }
  }

  /** The settings file's text for this choice. */
  default String print() {
    return switch (this) {
      case Auto a -> "auto";
      case Bundled b -> b.id();
      case Imported i -> "file:" + i.file();
    };
  }

  /** The choice {@code text} names; anything unknown or missing is {@link #AUTO}. */
  static ThemeChoice parse(String text) {
    if (text == null) {
      return AUTO;
    }
    var word = text.strip();
    if (word.startsWith("file:") && word.length() > 5) {
      return new Imported(Path.of(word.substring(5)));
    }
    return Look.bundled(word).<ThemeChoice>map(l -> new Bundled(l.id())).orElse(AUTO);
  }
}
