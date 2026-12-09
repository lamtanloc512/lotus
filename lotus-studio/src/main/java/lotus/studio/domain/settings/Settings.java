package lotus.studio.domain.settings;

import java.util.Objects;
import java.util.Properties;
import lotus.studio.domain.theme.ThemeChoice;

/**
 * What the user set, kept between launches. Written as {@code key=value} lines ({@link #print},
 * {@link #parse}).
 *
 * <p>Law: {@code parse(s.print())} is {@code s}. Value type.
 *
 * @param theme the look chosen
 */
public record Settings(ThemeChoice theme) {

  /** Nothing set yet. */
  public static final Settings DEFAULT = new Settings(ThemeChoice.AUTO);

  public Settings {
    Objects.requireNonNull(theme, "theme");
  }

  public Settings theme(ThemeChoice t) {
    return new Settings(t);
  }

  /** The settings file's text. */
  public String print() {
    return "theme=" + theme.print() + "\n";
  }

  /** The settings {@code text} holds; a key missing or unreadable keeps its default. */
  public static Settings parse(Properties text) {
    return new Settings(ThemeChoice.parse(text.getProperty("theme")));
  }
}
