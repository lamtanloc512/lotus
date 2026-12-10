package lotus.studio.domain.settings;

import java.util.Arrays;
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
 * @param perProject a project's {@code .lotuspad/settings.json} may set it ({@link Layer})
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
    BiFunction<Settings, String, Settings> write,
    boolean perProject) {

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

  /** A setting only the user's {@code settings.json} sets. */
  public Setting(
      String key,
      Section section,
      String group,
      String title,
      String about,
      Control control,
      String fallback,
      Function<Settings, String> read,
      BiFunction<Settings, String, Settings> write) {
    this(key, section, group, title, about, control, fallback, read, write, false);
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

  /**
   * A number with a fraction, from {@code min} to {@code max}, a press stepping by {@code step};
   * kept to two places, a whole one written without them.
   */
  public record Decimal(double min, double max, double step) implements Control {
    public Decimal {
      if (min > max || step <= 0) {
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
        var c = Math.clamp(Math.round(d * 100) / 100.0, min, max);
        return c == Math.rint(c) ? String.valueOf((long) c) : String.valueOf(c);
      } catch (NumberFormatException e) {
        return fallback;
      }
    }
  }

  /**
   * Words on one line; {@code hint} shows while empty. A {@code list} is items split by commas,
   * kept stripped, without empty ones, joined by a comma and a space; the settings file writes it
   * as a JSON array.
   */
  public record Text(String hint, boolean list) implements Control {
    public Text {
      Objects.requireNonNull(hint, "hint");
    }

    @Override
    public String normal(String value, String fallback) {
      if (value == null) {
        return fallback;
      }
      var line = value.replaceAll("[\\r\\n]+", " ").strip();
      if (!list) {
        return line;
      }
      return String.join(
          ", ",
          Arrays.stream(line.split(",")).map(String::strip).filter(x -> !x.isEmpty()).toList());
    }
  }

  /**
   * A font family's name on one line, picked from the fonts installed or typed; {@code hint} shows
   * while empty.
   */
  public record Font(String hint) implements Control {
    public Font {
      Objects.requireNonNull(hint, "hint");
    }

    @Override
    public String normal(String value, String fallback) {
      return value == null ? fallback : value.replaceAll("[\\r\\n]+", " ").strip();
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

  /**
   * Whether {@code query}'s words are each in its title, group, section, line or key, ignoring
   * case; a word's {@code _} also matches a space.
   */
  public boolean matches(String query) {
    var hay = String.join(" ", title, about, key, group, section.title()).toLowerCase(Locale.ROOT);
    for (var word : query.toLowerCase(Locale.ROOT).strip().split("\\s+")) {
      if (!word.isEmpty() && !hay.contains(word.replace('_', ' ')) && !hay.contains(word)) {
        return false;
      }
    }
    return true;
  }
}
