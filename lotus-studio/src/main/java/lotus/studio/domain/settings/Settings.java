package lotus.studio.domain.settings;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import lotus.studio.domain.theme.ThemeChoice;

/**
 * What the user set, kept between launches. Written as {@code key=value} lines ({@link #print},
 * {@link #parse}), each value escaped as {@link Properties} reads it.
 *
 * <p>Law: {@code parse(s.print())} is {@code s}. Value type.
 *
 * @param theme the look chosen
 * @param folder the folder open last, opened again at launch
 */
public record Settings(ThemeChoice theme, Optional<Path> folder) {

  /** Nothing set yet. */
  public static final Settings DEFAULT = new Settings(ThemeChoice.AUTO, Optional.empty());

  public Settings {
    Objects.requireNonNull(theme, "theme");
    Objects.requireNonNull(folder, "folder");
  }

  public Settings theme(ThemeChoice t) {
    return new Settings(t, folder);
  }

  public Settings folder(Optional<Path> f) {
    return new Settings(theme, f);
  }

  /** The settings file's text. */
  public String print() {
    var out = new StringBuilder("theme=").append(escaped(theme.print())).append('\n');
    folder.ifPresent(f -> out.append("folder=").append(escaped(f.toString())).append('\n'));
    return out.toString();
  }

  /** The settings {@code text} holds; a key missing or unreadable keeps its default. */
  public static Settings parse(Properties text) {
    var folder = text.getProperty("folder", "").strip();
    return new Settings(
        ThemeChoice.parse(text.getProperty("theme")),
        folder.isEmpty() ? Optional.empty() : Optional.of(Path.of(folder)));
  }

  private static String escaped(String value) {
    var out = new StringBuilder();
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      switch (c) {
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        case '\t' -> out.append("\\t");
        case '\f' -> out.append("\\f");
        default -> {
          if (i == 0 && (c == ' ' || c == '#' || c == '!')) {
            out.append('\\');
          }
          out.append(c);
        }
      }
    }
    return out.toString();
  }
}
