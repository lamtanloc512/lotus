package lotus.studio.domain.settings;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lotus.studio.domain.files.Json;
import lotus.studio.domain.theme.ThemeChoice;

/**
 * The settings as a {@code settings.json}: what differs from the defaults, keys nested at their
 * dots ({@code "project_panel": {"compact_packages": false}}), the look under {@code theme};
 * comments and trailing commas are allowed. Also every setting at its default, each with what it
 * does, as a file to read. The folder open last is not a setting and is kept apart. Pure.
 *
 * <p>Laws ({@code SettingsJsonLawsTest}): {@code apply(s, read(print(t)))} is {@code t} with {@code
 * s}'s folder; {@link #read} never throws, and names each key it does not know.
 */
public final class SettingsJson {

  private SettingsJson() {}

  /** The file's name. */
  public static final String NAME = "settings.json";

  /** The name of the defaults written out to read. */
  public static final String DEFAULTS = "default-settings.json";

  /** The key of the look chosen, which the page sets through Select Color Theme. */
  static final String THEME = "theme";

  /**
   * What {@link #read} found: the values by key, and a line for each key or value it could not use.
   */
  public record Read(Map<String, String> values, List<String> problems) {
    public Read {
      values = Map.copyOf(values);
      problems = List.copyOf(problems);
    }
  }

  /** The settings in {@code s} that differ from their defaults, as a {@code settings.json}. */
  public static String print(Settings s) {
    return "// Lotus Studio settings: what differs from the defaults (Settings › General ›"
        + " Defaults).\n"
        + "// Saving this file applies it.\n"
        + json(values(s))
        + "\n";
  }

  /** The values {@code s} sets that differ from their defaults, by key. */
  static Map<String, String> values(Settings s) {
    var values = new LinkedHashMap<String, String>();
    if (!s.theme().equals(Settings.DEFAULT.theme())) {
      values.put(THEME, s.theme().print());
    }
    for (var x : SettingsCatalog.ALL) {
      var v = x.value(s);
      if (!v.equals(x.fallback())) {
        values.put(x.key(), v);
      }
    }
    return values;
  }

  /**
   * The settings file {@code text} with {@code key} set to {@code value}, or taken out when {@code
   * value} is blank. Law ({@code SettingsJsonLawsTest}): reading it gives every value {@code text}
   * gave but {@code key}'s, and {@code value} for {@code key} when it is one the setting allows.
   */
  public static String with(String text, String key, String value) {
    var values = new LinkedHashMap<>(read(text).values());
    if (value.isBlank()) {
      values.remove(key);
    } else {
      values.put(key, value);
    }
    return "// This project's Lotus Studio settings, laid over the user's.\n" + json(values) + "\n";
  }

  /** Whether the files {@code a} and {@code b} set the same values, whatever their layout. */
  public static boolean same(String a, String b) {
    return read(a).values().equals(read(b).values());
  }

  /** Every setting at its default, each with what it does, as a {@code settings.json} to read. */
  public static String defaults() {
    var out =
        new StringBuilder(
            "// Lotus Studio's default settings. Copy what you want to change into your"
                + " settings.json\n"
                + "// (Settings › General › Open); this file is written again each time it is"
                + " opened.\n"
                + "{\n"
                + "  // The look: auto, a bundled look's id, or file: and a theme file's path.\n"
                + "  \"theme\": \"auto\",\n");
    for (int i = 0; i < SettingsCatalog.ALL.size(); i++) {
      var s = SettingsCatalog.ALL.get(i);
      out.append("  // ")
          .append(s.section().title())
          .append(" › ")
          .append(s.title())
          .append(": ")
          .append(s.about())
          .append('\n');
      if (s.control() instanceof Setting.Choice c) {
        out.append("  // One of: ")
            .append(String.join(", ", c.options().stream().map(Setting.Option::value).toList()))
            .append('\n');
      }
      out.append("  ")
          .append(quote(s.key()))
          .append(": ")
          .append(literal(s, s.fallback()))
          .append(i < SettingsCatalog.ALL.size() - 1 ? ",\n" : "\n");
    }
    return out.append("}\n").toString();
  }

  /** {@code values} by dotted key as a JSON object, nested at the dots, two spaces to a level. */
  static String json(Map<String, String> values) {
    var tree = new LinkedHashMap<String, Object>();
    for (var e : values.entrySet()) {
      var parts = e.getKey().split("\\.");
      Map<String, Object> at = tree;
      for (int i = 0; i < parts.length - 1; i++) {
        @SuppressWarnings("unchecked")
        var next =
            (Map<String, Object>)
                at.computeIfAbsent(parts[i], x -> new LinkedHashMap<String, Object>());
        at = next;
      }
      at.put(
          parts[parts.length - 1],
          SettingsCatalog.find(e.getKey())
              .map(s -> literal(s, e.getValue()))
              .orElse(quote(e.getValue())));
    }
    var out = new StringBuilder();
    write(tree, 0, out);
    return out.toString();
  }

  private static void write(Map<String, Object> tree, int depth, StringBuilder out) {
    if (tree.isEmpty()) {
      out.append("{}");
      return;
    }
    out.append("{\n");
    int i = 0;
    for (var e : tree.entrySet()) {
      out.append("  ".repeat(depth + 1)).append(quote(e.getKey())).append(": ");
      if (e.getValue() instanceof Map<?, ?> inner) {
        @SuppressWarnings("unchecked")
        var map = (Map<String, Object>) inner;
        write(map, depth + 1, out);
      } else {
        out.append(e.getValue());
      }
      out.append(++i < tree.size() ? ",\n" : "\n");
    }
    out.append("  ".repeat(depth)).append('}');
  }

  /**
   * {@code value} of {@code s} as JSON: a boolean, a number, a list for a list setting, else a
   * string.
   */
  static String literal(Setting s, String value) {
    return switch (s.control()) {
      case Setting.Toggle t -> value;
      case Setting.Number n -> value;
      case Setting.Decimal d -> value;
      case Setting.Choice c -> quote(value);
      case Setting.Text t -> t.list() ? list(value) : quote(value);
      case Setting.Font f -> quote(value);
    };
  }

  private static String list(String value) {
    var items = new ArrayList<String>();
    for (var item : value.split(",")) {
      if (!item.isBlank()) {
        items.add(quote(item.strip()));
      }
    }
    return "[" + String.join(", ", items) + "]";
  }

  static String quote(String text) {
    var out = new StringBuilder("\"");
    for (var ch : text.toCharArray()) {
      switch (ch) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        case '\t' -> out.append("\\t");
        case '\r' -> out.append("\\r");
        default -> {
          if (ch < 0x20) {
            out.append(String.format(Locale.ROOT, "\\u%04x", (int) ch));
          } else {
            out.append(ch);
          }
        }
      }
    }
    return out.append('"').toString();
  }

  /**
   * The settings {@code text} sets, by dotted key, each made a value its setting allows; nested
   * objects and dotted keys both name a setting. A key Lotus Studio has no setting for, or a value
   * of the wrong kind, is a problem and is skipped.
   */
  public static Read read(String text) {
    var parsed = Json.object(plain(text));
    if (parsed.isEmpty()) {
      return new Read(
          Map.of(),
          text.isBlank() ? List.of() : List.of("Not a JSON object: the settings were not read."));
    }
    var values = new LinkedHashMap<String, String>();
    var problems = new ArrayList<String>();
    flatten("", parsed.get(), values, problems);
    return new Read(values, problems);
  }

  private static void flatten(
      String prefix, Map<String, Object> obj, Map<String, String> values, List<String> problems) {
    for (var e : obj.entrySet()) {
      var key = prefix + e.getKey();
      if (key.equals(THEME)) {
        if (e.getValue() instanceof String s) {
          values.put(THEME, ThemeChoice.parse(s).print());
        } else {
          problems.add("theme cannot be " + e.getValue() + ".");
        }
        continue;
      }
      var setting = SettingsCatalog.find(key);
      if (setting.isEmpty() && e.getValue() instanceof Map<?, ?> inner) {
        @SuppressWarnings("unchecked")
        var map = (Map<String, Object>) inner;
        flatten(key + ".", map, values, problems);
        continue;
      }
      if (setting.isEmpty()) {
        problems.add("Unknown setting " + key + ".");
        continue;
      }
      var raw =
          switch (e.getValue()) {
            case Json.Literal l when l.text().equals("null") -> setting.get().fallback();
            case Json.Literal l -> l.text();
            case String s -> s;
            case List<?> list ->
                String.join(
                    ", ",
                    list.stream()
                        .map(i -> i instanceof String s ? s : "")
                        .filter(x -> !x.isEmpty())
                        .toList());
            default -> null;
          };
      var v = raw == null ? null : setting.get().control().normal(raw, null);
      if (v == null) {
        problems.add(key + " cannot be " + (raw == null ? "an object" : raw) + ".");
      } else {
        values.put(key, v);
      }
    }
  }

  /** {@code text} with its comments and trailing commas taken out, strings left as they are. */
  static String plain(String text) {
    var out = new StringBuilder(text.length());
    boolean string = false;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (string) {
        out.append(c);
        if (c == '\\' && i + 1 < text.length()) {
          out.append(text.charAt(++i));
        } else if (c == '"') {
          string = false;
        }
      } else if (c == '"') {
        string = true;
        out.append(c);
      } else if (c == '/' && i + 1 < text.length() && text.charAt(i + 1) == '/') {
        while (i < text.length() && text.charAt(i) != '\n') {
          i++;
        }
        out.append('\n');
      } else if (c == '/' && i + 1 < text.length() && text.charAt(i + 1) == '*') {
        int end = text.indexOf("*/", i + 2);
        i = end < 0 ? text.length() : end + 1;
        out.append(' ');
      } else if (c == ',') {
        int j = i + 1;
        while (j < text.length() && Character.isWhitespace(text.charAt(j))) {
          j++;
        }
        if (j < text.length() && (text.charAt(j) == '}' || text.charAt(j) == ']')) {
          continue;
        }
        out.append(c);
      } else {
        out.append(c);
      }
    }
    return out.toString();
  }

  /**
   * {@code s} with every setting {@code r} has at its value, and every other setting (the look too)
   * at its default; the folder stays.
   */
  public static Settings apply(Settings s, Read r) {
    var next =
        s.theme(
            ThemeChoice.parse(r.values().getOrDefault(THEME, Settings.DEFAULT.theme().print())));
    for (var x : SettingsCatalog.ALL) {
      next = x.set(next, r.values().getOrDefault(x.key(), x.fallback()));
    }
    return next;
  }
}
