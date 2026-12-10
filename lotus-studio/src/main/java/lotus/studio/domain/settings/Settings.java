package lotus.studio.domain.settings;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import lotus.api.Indent;
import lotus.studio.domain.theme.ThemeChoice;

/**
 * What the user set, kept between launches: the settings in {@code settings.json} ({@link
 * SettingsJson}) and the folder open last. Value type.
 *
 * @param theme the look chosen
 * @param folder the folder open last, opened again at launch
 * @param saving what a save does first, autosave, and what quitting keeps
 * @param compactPackages the folder panel shows chains of single folders in a source root as one
 *     package row
 * @param nodeModules the folder panel shows {@code node_modules} among the project's folders
 * @param closing what quitting and closing tabs do
 * @param viewing how code editors show a file
 * @param options the other settings, by key ({@link SettingsCatalog})
 */
public record Settings(
    ThemeChoice theme,
    Optional<Path> folder,
    Saving saving,
    boolean compactPackages,
    boolean nodeModules,
    Closing closing,
    Viewing viewing,
    Options options) {

  /** Nothing set yet. */
  public static final Settings DEFAULT =
      new Settings(
          ThemeChoice.AUTO,
          Optional.empty(),
          Saving.DEFAULT,
          true,
          false,
          Closing.DEFAULT,
          Viewing.DEFAULT,
          Options.NONE);

  public Settings {
    Objects.requireNonNull(theme, "theme");
    Objects.requireNonNull(folder, "folder");
    Objects.requireNonNull(saving, "saving");
    Objects.requireNonNull(closing, "closing");
    Objects.requireNonNull(viewing, "viewing");
    Objects.requireNonNull(options, "options");
  }

  /** These settings, the others at their defaults. */
  public Settings(
      ThemeChoice theme,
      Optional<Path> folder,
      Saving saving,
      boolean compactPackages,
      boolean nodeModules,
      Closing closing,
      Viewing viewing) {
    this(theme, folder, saving, compactPackages, nodeModules, closing, viewing, Options.NONE);
  }

  /** These settings, viewing as by default. */
  public Settings(
      ThemeChoice theme,
      Optional<Path> folder,
      Saving saving,
      boolean compactPackages,
      boolean nodeModules,
      Closing closing) {
    this(theme, folder, saving, compactPackages, nodeModules, closing, Viewing.DEFAULT);
  }

  /** These settings, closing as by default. */
  public Settings(
      ThemeChoice theme,
      Optional<Path> folder,
      Saving saving,
      boolean compactPackages,
      boolean nodeModules) {
    this(theme, folder, saving, compactPackages, nodeModules, Closing.DEFAULT);
  }

  /** {@code theme} and {@code folder}, the rest as by default. */
  public Settings(ThemeChoice theme, Optional<Path> folder) {
    this(theme, folder, Saving.DEFAULT, true, false);
  }

  public Settings theme(ThemeChoice t) {
    return new Settings(t, folder, saving, compactPackages, nodeModules, closing, viewing, options);
  }

  public Settings folder(Optional<Path> f) {
    return new Settings(theme, f, saving, compactPackages, nodeModules, closing, viewing, options);
  }

  public Settings saving(Saving s) {
    return new Settings(theme, folder, s, compactPackages, nodeModules, closing, viewing, options);
  }

  public Settings compactPackages(boolean on) {
    return new Settings(theme, folder, saving, on, nodeModules, closing, viewing, options);
  }

  public Settings nodeModules(boolean on) {
    return new Settings(theme, folder, saving, compactPackages, on, closing, viewing, options);
  }

  public Settings closing(Closing c) {
    return new Settings(theme, folder, saving, compactPackages, nodeModules, c, viewing, options);
  }

  public Settings viewing(Viewing v) {
    return new Settings(theme, folder, saving, compactPackages, nodeModules, closing, v, options);
  }

  public Settings options(Options o) {
    return new Settings(theme, folder, saving, compactPackages, nodeModules, closing, viewing, o);
  }

  /**
   * The indent new files get, and files whose lines say nothing: a tab with {@code hard_tabs}, else
   * {@code tab_size} spaces.
   */
  public Indent indent() {
    return options.bool("hard_tabs") ? Indent.TABS : Indent.spaces(options.integer("tab_size"));
  }

  /** These settings with the setting {@code key}, kept in {@link #options}, at {@code value}. */
  public Settings option(String key, String value) {
    return options(options.with(key, value));
  }

  /**
   * The settings the old {@code settings.properties} held, read once when there is no {@code
   * settings.json} yet; a key missing or unreadable keeps its default.
   */
  public static Settings fromProperties(Properties text) {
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

  private static boolean flag(Properties text, String key, boolean fallback) {
    var v = text.getProperty(key, "").strip();
    return v.equalsIgnoreCase("true") || (!v.equalsIgnoreCase("false") && fallback);
  }
}
