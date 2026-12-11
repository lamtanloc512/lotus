package lotus.studio.domain.settings;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import lotus.api.Platform;

/**
 * Every setting the Settings page lists and a search finds, in page order and, within a page, in
 * the order its groups show: those with a field of their own in {@link Settings} first, then those
 * kept in {@link Options}. Pure data.
 *
 * <p>Laws ({@code SettingsCatalogLawsTest}): keys are unique; every default is a value its setting
 * allows and is what the default settings hold; writing a setting and reading it back gives the
 * value written, made one it allows; writing one setting changes no other.
 */
public final class SettingsCatalog {

  private SettingsCatalog() {}

  /** The UI font sizes allowed. */
  public static final int UI_MIN = 11, UI_MAX = 18;

  /** Every setting, section by section, in the order they show. */
  public static final List<Setting> ALL = all();

  private static final Map<String, Setting> BY_KEY = byKey();

  /** The setting {@code key}, if there is one. */
  public static Optional<Setting> find(String key) {
    return Optional.ofNullable(key == null || BY_KEY == null ? null : BY_KEY.get(key.strip()));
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
    var out = new ArrayList<Setting>();
    out.addAll(typed());
    out.addAll(EditorSettings.all());
    out.addAll(TerminalSettings.all());
    out.addAll(retyped(WorkbenchSettings.all()));
    out.addAll(VersionControlSettings.all());
    out.addAll(ModelSettings.all().stream().map(SettingsCatalog::userOnly).toList());
    out.addAll(AgentSectionSettings.all().stream().map(SettingsCatalog::userOnly).toList());
    var order = List.of(Setting.Section.values());
    var groups = new ArrayList<String>();
    for (var x : out) {
      if (!groups.contains(x.section() + "/" + x.group())) {
        groups.add(x.section() + "/" + x.group());
      }
    }
    out.sort(
        Comparator.<Setting>comparingInt(x -> order.indexOf(x.section()))
            .thenComparingInt(x -> groups.indexOf(x.section() + "/" + x.group())));
    return List.copyOf(out);
  }

  private static List<Setting> typed() {
    var g = Setting.Section.GENERAL;
    var a = Setting.Section.APPEARANCE;
    var e = Setting.Section.EDITOR;
    var t = Setting.Section.TERMINAL;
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
        field(
            "restore_on_startup",
            g,
            "Workspace restoration",
            "Restore on startup",
            "Opening a folder brings back its session tabs, open files with their carets and"
                + " scroll, split panes, panels and terminals as you left them.",
            choiceOf("last_session", "Last session", "none", "Nothing"),
            s -> s.saving().restore() ? "last_session" : "none",
            (s, x) -> s.saving(s.saving().restore(x.equals("last_session")))));
    out.add(
        font(
            "ui_font_family",
            a,
            "UI font",
            "UI font",
            "The font of everything but code: any font on this"
                + " machine, auvyx for the bundled Auvyx faces, or empty for the system's.",
            "System"));
    out.add(
        own(
            "ui_font_size",
            a,
            "UI font",
            "UI font size",
            "The size of lists, tabs, menus and the conversation.",
            new Setting.Number(UI_MIN, UI_MAX, 1),
            "14"));
    out.add(
        field(
            "buffer_font_size",
            a,
            "Buffer font",
            "Code size",
            "The size of code in editors and diffs.",
            new Setting.Number(Viewing.MIN_SIZE, Viewing.MAX_SIZE, 1),
            s -> String.valueOf(s.viewing().codeSize()),
            (s, x) -> s.viewing(s.viewing().codeSize(Integer.parseInt(x)))));
    out.add(
        own(
            "tab_size",
            e,
            "Indentation",
            "Tab size",
            "The indent new files get, in spaces. Files you open"
                + " keep the indent they use, and a file's .editorconfig has the last word.",
            new Setting.Number(1, 8, 1),
            "4"));
    out.add(
        own(
            "hard_tabs",
            e,
            "Indentation",
            "Indent with tabs",
            "New files indent with a tab character.",
            new Setting.Toggle(),
            "false"));
    out.add(
        own(
            "use_autoclose",
            e,
            "Autoclose",
            "Close brackets and quotes",
            "Typing ( [ { or a quote adds the" + " closing one.",
            new Setting.Toggle(),
            "true"));
    out.add(
        own(
            "gutter.line_numbers",
            e,
            "Gutter",
            "Line numbers",
            "Numbers in the gutter of editors.",
            new Setting.Toggle(),
            "true"));
    out.add(
        own(
            "indent_guides.enabled",
            e,
            "Indent guides",
            "Indent guides",
            "A faint line at each level of indent.",
            new Setting.Toggle(),
            "true"));
    out.add(
        field(
            "minimap.show",
            e,
            "Minimap",
            "Show minimap",
            "A miniature of the file at the editor's right, to" + " see and drag through it.",
            choiceOf("always", "Always", "never", "Never"),
            s -> s.viewing().minimap() ? "always" : "never",
            (s, x) -> s.viewing(s.viewing().minimap(x.equals("always")))));
    out.add(
        field(
            "format_on_save",
            e,
            "Formatting",
            "Format on save",
            "The file's language server formats it as" + " it is saved.",
            choiceOf("on", "On", "off", "Off"),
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
            "A save ends the file with"
                + " a line break. A file's .editorconfig has the last word.",
            s -> s.saving().finalNewline(),
            (s, x) -> s.saving(s.saving().finalNewline(x))));
    out.add(
        field(
            "autosave",
            e,
            "Auto save",
            "Auto save",
            "Save a file a second after typing rests in it, as it is.",
            choiceOf("off", "Off", "after_delay", "After a delay"),
            s -> s.saving().autosave() ? "after_delay" : "off",
            (s, x) -> s.saving(s.saving().autosave(x.equals("after_delay")))));
    out.add(
        own(
            "terminal.max_scroll_history_lines",
            t,
            "Advanced",
            "Scrollback",
            "The lines a new terminal keeps" + " after they scroll off the top.",
            new Setting.Number(1_000, 100_000, 1_000),
            "10000"));
    out.add(
        own(
            "terminal.option_as_meta",
            t,
            "Behavior",
            "Option as Meta",
            "Option with a key sends Escape and the key, for Emacs and the shell's word keys. Off,"
                + " Option types characters, as in Terminal.",
            new Setting.Toggle(),
            String.valueOf(Platform.current() != Platform.MAC)));
    out.add(
        own(
            "terminal.osc52_clipboard",
            t,
            "Behavior",
            "Let terminal programs copy",
            "A program in a terminal"
                + " may put text on the clipboard (OSC 52), as tmux and vim do over ssh.",
            new Setting.Toggle(),
            "false"));
    out.add(
        flag(
            "git.inline_blame.enabled",
            v,
            "Inline blame",
            "Inline blame",
            "Who last changed the caret's line"
                + " and when, faintly after it, in a git repository.",
            s -> s.viewing().blame(),
            (s, x) -> s.viewing(s.viewing().blame(x))));
    return out;
  }

  /**
   * {@code list} with the settings that have a field of their own in {@link Settings} read from and
   * written to it, their words, place and default kept.
   */
  private static List<Setting> retyped(List<Setting> list) {
    return list.stream()
        .map(x ->
            switch (x.key()) {
              case "confirm_quit" ->
                  retype(
                      x,
                      s -> String.valueOf(s.closing().confirmQuit()),
                      (s, v) -> s.closing(s.closing().confirmQuit(Boolean.parseBoolean(v))));
              case "when_closing_with_no_tabs" ->
                  retype(
                      x,
                      s -> s.closing().noTabs().name().toLowerCase(Locale.ROOT),
                      (s, v) ->
                          s.closing(
                              s.closing()
                                  .noTabs(Closing.NoTabs.valueOf(v.toUpperCase(Locale.ROOT)))));
              case "close_on_file_delete" ->
                  retype(
                      x,
                      s -> String.valueOf(s.closing().closeOnDelete()),
                      (s, v) -> s.closing(s.closing().closeOnDelete(Boolean.parseBoolean(v))));
              case "project_panel.compact_packages" ->
                  retype(
                      x,
                      s -> String.valueOf(s.compactPackages()),
                      (s, v) -> s.compactPackages(Boolean.parseBoolean(v)));
              case "project_panel.show_node_modules" ->
                  retype(
                      x,
                      s -> String.valueOf(s.nodeModules()),
                      (s, v) -> s.nodeModules(Boolean.parseBoolean(v)));
              default -> x;
            })
        .toList();
  }

  private static Setting retype(
      Setting x, Function<Settings, String> read, BiFunction<Settings, String, Settings> write) {
    return new Setting(
        x.key(),
        x.section(),
        x.group(),
        x.title(),
        x.about(),
        x.control(),
        x.fallback(),
        read,
        write,
        x.perProject());
  }

  /** A setting kept in {@link Options}, on or off, a project may set. */
  static Setting toggle(
      String key, Setting.Section page, String group, String title, String about, boolean on) {
    return kept(key, page, group, title, about, new Setting.Toggle(), String.valueOf(on));
  }

  /**
   * A setting kept in {@link Options}, one of {@code options} (value, label, value, label…), a
   * project may set.
   */
  static Setting choice(
      String key,
      Setting.Section page,
      String group,
      String title,
      String about,
      String fallback,
      String... options) {
    return kept(key, page, group, title, about, choiceOf(options), fallback);
  }

  /**
   * {@code x} as a setting only the user's own settings set: a project's file is not read for it,
   * so a folder never chooses where the user's key is sent or loosens what the agent may do.
   */
  private static Setting userOnly(Setting x) {
    return new Setting(
        x.key(),
        x.section(),
        x.group(),
        x.title(),
        x.about(),
        x.control(),
        x.fallback(),
        x.read(),
        x.write(),
        false);
  }

  /** A setting kept in {@link Options}, a whole number, a project may set. */
  static Setting number(
      String key,
      Setting.Section page,
      String group,
      String title,
      String about,
      int fallback,
      int min,
      int max,
      int step) {
    return kept(
        key,
        page,
        group,
        title,
        about,
        new Setting.Number(min, max, step),
        String.valueOf(fallback));
  }

  /** A setting kept in {@link Options}, a number with a fraction, a project may set. */
  static Setting decimal(
      String key,
      Setting.Section page,
      String group,
      String title,
      String about,
      double fallback,
      double min,
      double max,
      double step) {
    return kept(
        key,
        page,
        group,
        title,
        about,
        new Setting.Decimal(min, max, step),
        String.valueOf(fallback));
  }

  /** A setting kept in {@link Options}, words on one line, a project may set. */
  static Setting text(
      String key,
      Setting.Section page,
      String group,
      String title,
      String about,
      String fallback,
      String hint) {
    return kept(key, page, group, title, about, new Setting.Text(hint, false), fallback);
  }

  /** A setting kept in {@link Options}, a font family, a project may set. */
  static Setting font(
      String key, Setting.Section page, String group, String title, String about, String hint) {
    return kept(key, page, group, title, about, new Setting.Font(hint), "");
  }

  /**
   * A setting kept in {@link Options}, a list of items written with commas between, a project may
   * set.
   */
  static Setting list(
      String key,
      Setting.Section page,
      String group,
      String title,
      String about,
      String fallback,
      String hint) {
    return kept(key, page, group, title, about, new Setting.Text(hint, true), fallback);
  }

  /** A choice of {@code options}, given as value, label, value, label… */
  static Setting.Choice choiceOf(String... options) {
    if (options.length == 0 || options.length % 2 != 0) {
      throw new IllegalArgumentException("options come as value, label pairs");
    }
    var list = new ArrayList<Setting.Option>();
    for (int i = 0; i < options.length; i += 2) {
      list.add(new Setting.Option(options[i], options[i + 1]));
    }
    return new Setting.Choice(list);
  }

  private static Setting kept(
      String key,
      Setting.Section page,
      String group,
      String title,
      String about,
      Setting.Control control,
      String fallback) {
    return new Setting(
        key,
        page,
        group,
        title,
        about,
        control,
        fallback,
        s -> s.options().text(key),
        (s, v) -> s.option(key, v),
        true);
  }

  private static Setting own(
      String key,
      Setting.Section page,
      String group,
      String title,
      String about,
      Setting.Control control,
      String fallback) {
    return new Setting(
        key,
        page,
        group,
        title,
        about,
        control,
        fallback,
        s -> s.options().text(key),
        (s, v) -> s.option(key, v),
        false);
  }

  private static Setting field(
      String key,
      Setting.Section section,
      String group,
      String title,
      String about,
      Setting.Control control,
      Function<Settings, String> read,
      BiFunction<Settings, String, Settings> write) {
    return new Setting(
        key, section, group, title, about, control, read.apply(Settings.DEFAULT), read, write);
  }

  private static Setting flag(
      String key,
      Setting.Section section,
      String group,
      String title,
      String about,
      Function<Settings, Boolean> read,
      BiFunction<Settings, Boolean, Settings> write) {
    return field(
        key,
        section,
        group,
        title,
        about,
        new Setting.Toggle(),
        s -> String.valueOf(read.apply(s)),
        (s, v) -> write.apply(s, Boolean.parseBoolean(v)));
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
