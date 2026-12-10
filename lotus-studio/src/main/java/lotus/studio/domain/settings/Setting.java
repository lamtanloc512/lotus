package lotus.studio.domain.settings;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * One setting the Settings page offers, as data: its key, the section and group it shows under,
 * what it is called and does, the control that sets it, its default, and how it is read from and
 * written to the {@link Settings}. Values are text: {@code true}/{@code false} or a choice's value.
 *
 * <p>Value type; its two functions are pure.
 *
 * @param key the key, unique among the settings
 * @param section the section of the page it is on
 * @param group the heading it is under in its section
 * @param title its name
 * @param about a line on what it does
 * @param control how it is set
 * @param fallback its default, already {@link Control#normal}
 * @param read its value in some settings
 * @param write some settings with a value of it, already normal
 */
public record Setting(
    String key,
    Section section,
    String group,
    String title,
    String about,
    Control control,
    String fallback,
    Function<Settings, String> read,
    BiFunction<Settings, String, Settings> write) {

  public Setting {
    Objects.requireNonNull(key, "key");
    Objects.requireNonNull(section, "section");
    Objects.requireNonNull(group, "group");
    Objects.requireNonNull(title, "title");
    Objects.requireNonNull(about, "about");
    Objects.requireNonNull(control, "control");
    Objects.requireNonNull(read, "read");
    Objects.requireNonNull(write, "write");
    fallback = control.normal(fallback, fallback);
  }

  /**
   * The page's sections, in the order its side lists them. Some hold nothing Lotus Studio can set
   * yet; they are listed all the same, so the page reads as it will.
   */
  public enum Section {
    GENERAL("General"),
    APPEARANCE("Appearance"),
    KEYMAP("Keymap"),
    EDITOR("Editor"),
    SERVERS("Languages & Tools"),
    SEARCH("Search & Files"),
    WINDOW("Window & Layout"),
    PANELS("Panels"),
    TERMINAL("Terminal"),
    GIT("Version Control"),
    MODEL("AI"),
    AGENT("Agent"),
    SETUP("Skills & MCP");

    private final String title;

    Section(String title) {
      this.title = title;
    }

    /** Its name on the page. */
    public String title() {
      return title;
    }
  }

  /** How a setting is set, and which values it allows. */
  public sealed interface Control {
    /**
     * {@code value} as this control allows it, or {@code fallback} when it allows nothing like it.
     */
    String normal(String value, String fallback);
  }

  /** On or off. */
  public record Toggle() implements Control {
    @Override
    public String normal(String value, String fallback) {
      var v = value == null ? "" : value.strip();
      return v.equalsIgnoreCase("true") ? "true" : v.equalsIgnoreCase("false") ? "false" : fallback;
    }
  }

  /** One of a few values, each with its label. */
  public record Choice(List<Option> options) implements Control {
    public Choice {
      options = List.copyOf(options);
      if (options.isEmpty()) {
        throw new IllegalArgumentException("a choice needs options");
      }
    }

    @Override
    public String normal(String value, String fallback) {
      var v = value == null ? "" : value.strip();
      return options.stream()
          .map(Option::value)
          .filter(o -> o.equalsIgnoreCase(v))
          .findFirst()
          .orElse(fallback);
    }
  }

  /** A whole number from {@code min} to {@code max}, a press stepping by {@code step}. */
  public record Number(int min, int max, int step) implements Control {
    public Number {
      if (min > max || step < 1) {
        throw new IllegalArgumentException("bad range " + min + ".." + max + " by " + step);
      }
    }

    @Override
    public String normal(String value, String fallback) {
      try {
        var d = Double.parseDouble(value == null ? "" : value.strip());
        if (!Double.isFinite(d)) {
          return fallback;
        }
        return String.valueOf(Math.clamp(Math.round(d), min, max));
      } catch (NumberFormatException e) {
        return fallback;
      }
    }
  }

  /** A value of a choice and its label. */
  public record Option(String value, String label) {
    public Option {
      Objects.requireNonNull(value, "value");
      Objects.requireNonNull(label, "label");
    }
  }

  /** Its value in {@code s}. */
  public String value(Settings s) {
    return read.apply(s);
  }

  /**
   * {@code s} with this setting at {@code value}, made one it allows; a value unlike any keeps it.
   */
  public Settings set(Settings s, String value) {
    return write.apply(s, control.normal(value, read.apply(s)));
  }

  /** Whether {@code query}'s words are each in its title, group, section, line or key. */
  public boolean matches(String query) {
    var hay = String.join(" ", title, group, section.title(), about, key).toLowerCase(Locale.ROOT);
    for (var word : query.toLowerCase(Locale.ROOT).strip().split("\\s+")) {
      if (!hay.contains(word)) {
        return false;
      }
    }
    return true;
  }
}
