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
 * @param saving what a save does first, autosave, and what quitting keeps
 * @param compactPackages the folder panel shows chains of single folders in a source root as one
 *     package row
 * @param nodeModules the folder panel shows {@code node_modules} among the project's folders
 */
public record Settings(
    ThemeChoice theme,
    Optional<Path> folder,
    Saving saving,
    boolean compactPackages,
    boolean nodeModules) {

  /** Nothing set yet. */
  public static final Settings DEFAULT =
      new Settings(ThemeChoice.AUTO, Optional.empty(), Saving.DEFAULT, true, false);

  public Settings {
    Objects.requireNonNull(theme, "theme");
    Objects.requireNonNull(folder, "folder");
    Objects.requireNonNull(saving, "saving");
  }

  /** {@code theme} and {@code folder}, the rest as by default. */
  public Settings(ThemeChoice theme, Optional<Path> folder) {
    this(theme, folder, Saving.DEFAULT, true, false);
  }

  public Settings theme(ThemeChoice t) {
    return new Settings(t, folder, saving, compactPackages, nodeModules);
  }

  public Settings folder(Optional<Path> f) {
    return new Settings(theme, f, saving, compactPackages, nodeModules);
  }

  public Settings saving(Saving s) {
    return new Settings(theme, folder, s, compactPackages, nodeModules);
  }

  public Settings compactPackages(boolean on) {
    return new Settings(theme, folder, saving, on, nodeModules);
  }

  public Settings nodeModules(boolean on) {
    return new Settings(theme, folder, saving, compactPackages, on);
  }

  /** The settings file's text. */
  public String print() {
    var out = new StringBuilder("theme=").append(escaped(theme.print())).append('\n');
    folder.ifPresent(f -> out.append("folder=").append(escaped(f.toString())).append('\n'));
    flag(out, "save.trim", saving.trim());
    flag(out, "save.finalNewline", saving.finalNewline());
    flag(out, "save.format", saving.format());
    flag(out, "save.autosave", saving.autosave());
    flag(out, "save.hotExit", saving.hotExit());
    flag(out, "restore", saving.restore());
    flag(out, "panel.compactPackages", compactPackages);
    flag(out, "panel.nodeModules", nodeModules);
    return out.toString();
  }

  /** The settings {@code text} holds; a key missing or unreadable keeps its default. */
  public static Settings parse(Properties text) {
    var folder = text.getProperty("folder", "").strip();
    var d = DEFAULT.saving();
    var saving =
        new Saving(
            flag(text, "save.trim", d.trim()),
            flag(text, "save.finalNewline", d.finalNewline()),
            flag(text, "save.format", d.format()),
            flag(text, "save.autosave", d.autosave()),
            flag(text, "save.hotExit", d.hotExit()),
            flag(text, "restore", d.restore()));
    return new Settings(
        ThemeChoice.parse(text.getProperty("theme")),
        folder.isEmpty() ? Optional.empty() : Optional.of(Path.of(folder)),
        saving,
        flag(text, "panel.compactPackages", DEFAULT.compactPackages()),
        flag(text, "panel.nodeModules", DEFAULT.nodeModules()));
  }

  private static void flag(StringBuilder out, String key, boolean on) {
    out.append(key).append('=').append(on).append('\n');
  }

  private static boolean flag(Properties text, String key, boolean fallback) {
    var v = text.getProperty(key, "").strip();
    return v.equalsIgnoreCase("true") || (!v.equalsIgnoreCase("false") && fallback);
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
