package lotus.studio.domain.settings;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Every setting the Settings page lists and a search finds, in page order. Pure data.
 *
 * <p>Laws ({@code SettingsCatalogLawsTest}): keys are unique; every default is a value its setting
 * allows and is what the default settings hold; writing a setting and reading it back gives the
 * value written, made one it allows; writing one setting changes no other.
 */
public final class SettingsCatalog {

  private SettingsCatalog() {}

  /** Every setting, section by section, in the order they show. */
  public static final List<Setting> ALL = all();

  private static final Map<String, Setting> BY_KEY = byKey();

  /** The setting {@code key}, if there is one. */
  public static Optional<Setting> find(String key) {
    return Optional.ofNullable(key == null ? null : BY_KEY.get(key.strip()));
  }

  /** The settings in {@code section}, in order. */
  public static List<Setting> on(Setting.Section section) {
    return ALL.stream().filter(s -> s.section() == section).toList();
  }

  /** The settings {@code query} finds, in page order; none for a blank query. */
  public static List<Setting> search(String query) {
    return query.isBlank() ? List.of() : ALL.stream().filter(s -> s.matches(query)).toList();
  }

  /** {@code s} with {@code key} at {@code value}; {@code s} itself when there is no such key. */
  public static Settings set(Settings s, String key, String value) {
    return find(key).map(x -> x.set(s, value)).orElse(s);
  }

  private static List<Setting> all() {
    var g = Setting.Section.GENERAL;
    var e = Setting.Section.EDITOR;
    var p = Setting.Section.PANELS;
    var a = Setting.Section.APPEARANCE;
    var v = Setting.Section.GIT;
    var out = new ArrayList<Setting>();
    out.add(
        flag(
            "session.restore_unsaved_buffers",
            g,
            "Workspace restoration",
            "Keep unsaved files on quit",
            "Quitting keeps them, untitled ones too, and opens them again next time instead of"
                + " asking first.",
            s -> s.saving().hotExit(),
            (s, x) -> s.saving(s.saving().hotExit(x))));
    out.add(
        choice(
            "restore_on_startup",
            g,
            "Workspace restoration",
            "Restore on startup",
            "Opening a folder brings back its session tabs, open files with their carets and"
                + " scroll, split panes, panels and terminals as you left them.",
            List.of(
                new Setting.Option("last_session", "Last session"),
                new Setting.Option("none", "Nothing")),
            s -> s.saving().restore() ? "last_session" : "none",
            (s, x) -> s.saving(s.saving().restore(x.equals("last_session")))));
    out.add(
        flag(
            "confirm_quit",
            g,
            "Closing",
            "Confirm before quitting",
            "⌘Q asks to be pressed again, even with every file saved.",
            s -> s.closing().confirmQuit(),
            (s, x) -> s.closing(s.closing().confirmQuit(x))));
    out.add(
        choice(
            "when_closing_with_no_tabs",
            g,
            "Closing",
            "Closing with no tabs open",
            "What closing a tab does when none is open: keep the window, or close it (and quit).",
            List.of(
                new Setting.Option("platform_default", "Platform default"),
                new Setting.Option("close_window", "Close the window"),
                new Setting.Option("keep_window_open", "Keep the window open")),
            s -> s.closing().noTabs().name().toLowerCase(Locale.ROOT),
            (s, x) ->
                s.closing(s.closing().noTabs(Closing.NoTabs.valueOf(x.toUpperCase(Locale.ROOT))))));
    out.add(
        flag(
            "close_on_file_delete",
            g,
            "Closing",
            "Close tabs of deleted files",
            "A file deleted on disk closes its tab, unless it holds unsaved changes.",
            s -> s.closing().closeOnDelete(),
            (s, x) -> s.closing(s.closing().closeOnDelete(x))));
    out.add(
        new Setting(
            "buffer_font_size",
            a,
            "Buffer font",
            "Code size",
            "The size of code in editors and diffs.",
            new Setting.Number(Viewing.MIN_SIZE, Viewing.MAX_SIZE, 1),
            String.valueOf(Viewing.DEFAULT.codeSize()),
            s -> String.valueOf(s.viewing().codeSize()),
            (s, x) -> s.viewing(s.viewing().codeSize(Integer.parseInt(x)))));
    out.add(
        choice(
            "soft_wrap",
            e,
            "Wrapping",
            "Soft wrap",
            "Long lines go on in rows below, at the editor's width.",
            List.of(
                new Setting.Option("none", "None"),
                new Setting.Option("editor_width", "Editor width")),
            s -> s.viewing().wrap() ? "editor_width" : "none",
            (s, x) -> s.viewing(s.viewing().wrap(x.equals("editor_width")))));
    out.add(
        choice(
            "minimap.show",
            e,
            "Minimap",
            "Show minimap",
            "A miniature of the file at the editor's right, to see and drag through it.",
            List.of(new Setting.Option("always", "Always"), new Setting.Option("never", "Never")),
            s -> s.viewing().minimap() ? "always" : "never",
            (s, x) -> s.viewing(s.viewing().minimap(x.equals("always")))));
    out.add(
        choice(
            "format_on_save",
            e,
            "Formatting",
            "Format on save",
            "The file's language server formats it as it is saved. A file no server serves is"
                + " saved as it is.",
            List.of(new Setting.Option("on", "On"), new Setting.Option("off", "Off")),
            s -> s.saving().format() ? "on" : "off",
            (s, x) -> s.saving(s.saving().format(x.equals("on")))));
    out.add(
        flag(
            "remove_trailing_whitespace_on_save",
            e,
            "Formatting",
            "Trim trailing whitespace",
            "A save takes the spaces and tabs off the ends of lines. A file's .editorconfig has the"
                + " last word.",
            s -> s.saving().trim(),
            (s, x) -> s.saving(s.saving().trim(x))));
    out.add(
        flag(
            "ensure_final_newline_on_save",
            e,
            "Formatting",
            "End with a line break",
            "A save ends the file with a line break. A file's .editorconfig has the last word.",
            s -> s.saving().finalNewline(),
            (s, x) -> s.saving(s.saving().finalNewline(x))));
    out.add(
        choice(
            "autosave",
            e,
            "Auto save",
            "Auto save",
            "Save a file a second after typing rests in it, as it is.",
            List.of(
                new Setting.Option("off", "Off"),
                new Setting.Option("after_delay", "After a delay")),
            s -> s.saving().autosave() ? "after_delay" : "off",
            (s, x) -> s.saving(s.saving().autosave(x.equals("after_delay")))));
    out.add(
        flag(
            "project_panel.compact_packages",
            p,
            "Project panel",
            "Compact packages",
            "Chains of single folders in a source root show as one package row.",
            Settings::compactPackages,
            Settings::compactPackages));
    out.add(
        flag(
            "project_panel.show_node_modules",
            p,
            "Project panel",
            "Show node_modules",
            "Show a project's node_modules folder among its files; its packages are always under"
                + " External Libraries.",
            Settings::nodeModules,
            Settings::nodeModules));
    out.add(
        flag(
            "git.inline_blame.enabled",
            v,
            "Inline blame",
            "Inline blame",
            "Who last changed the caret's line and when, faintly after it, in a git repository.",
            s -> s.viewing().blame(),
            (s, x) -> s.viewing(s.viewing().blame(x))));
    return List.copyOf(out);
  }

  private static Setting flag(
      String key,
      Setting.Section section,
      String group,
      String title,
      String about,
      Function<Settings, Boolean> read,
      BiFunction<Settings, Boolean, Settings> write) {
    return new Setting(
        key,
        section,
        group,
        title,
        about,
        new Setting.Toggle(),
        String.valueOf(read.apply(Settings.DEFAULT)),
        s -> String.valueOf(read.apply(s)),
        (s, v) -> write.apply(s, Boolean.parseBoolean(v)));
  }

  private static Setting choice(
      String key,
      Setting.Section section,
      String group,
      String title,
      String about,
      List<Setting.Option> options,
      Function<Settings, String> read,
      BiFunction<Settings, String, Settings> write) {
    return new Setting(
        key,
        section,
        group,
        title,
        about,
        new Setting.Choice(options),
        read.apply(Settings.DEFAULT),
        read,
        write);
  }

  private static Map<String, Setting> byKey() {
    var out = new LinkedHashMap<String, Setting>();
    for (var s : ALL) {
      if (out.put(s.key(), s) != null) {
        throw new IllegalStateException("two settings are " + s.key());
      }
    }
    return Map.copyOf(out);
  }
}
