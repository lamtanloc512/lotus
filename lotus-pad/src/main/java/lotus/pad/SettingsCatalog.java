package lotus.pad;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import lotus.agent.Session;
import lotus.agent.scope.AgentOptions;
import lotus.api.Indent;

/**
 * Every setting the Settings dialog lists, the settings file holds and a search finds, in page
 * order: those with a field of their own in {@link Prefs} first in each area, then those kept in
 * {@link Options}. Each area's settings are in a class of their own ({@link EditorSettings}, {@link
 * TerminalSettings}, {@link WorkbenchSettings}, {@link GitAiSettings}); this one joins them and
 * builds settings. Pure data.
 *
 * <p>Laws ({@code SettingsCatalogLawsTest}): keys are unique; every default is a value its setting
 * allows; writing a setting and reading it back gives the value written, made one it allows;
 * writing one setting changes no other.
 */
final class SettingsCatalog {

  private SettingsCatalog() {}

  /** Every setting, in page order and, within a page, in the order its groups show. */
  static final List<Setting> ALL = all();

  private static final Map<String, Setting> BY_KEY = byKey();

  private static List<Setting> all() {
    var out = new ArrayList<Setting>();
    out.addAll(typed());
    out.addAll(EditorSettings.all());
    out.addAll(TerminalSettings.all());
    out.addAll(WorkbenchSettings.all());
    out.addAll(GitAiSettings.all());
    var order = List.of(Settings.Section.values());
    var groups =
        new ArrayList<String>(); // a group's settings together, where it first shows on its page
    for (var x : out) {
      if (!groups.contains(x.page() + "/" + x.group())) {
        groups.add(x.page() + "/" + x.group());
      }
    }
    out.sort(
        Comparator.<Setting>comparingInt(x -> order.indexOf(x.page()))
            .thenComparingInt(x -> groups.indexOf(x.page() + "/" + x.group())));
    return List.copyOf(out);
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

  /** The setting {@code key}, if there is one. */
  static Optional<Setting> find(String key) {
    return Optional.ofNullable(key == null ? null : BY_KEY.get(key.strip()));
  }

  /** The settings on {@code page}, in order. */
  static List<Setting> on(Settings.Section page) {
    return ALL.stream().filter(s -> s.page() == page).toList();
  }

  /** The settings {@code query} finds, in page order; none for a blank query. */
  static List<Setting> search(String query) {
    return query.isBlank() ? List.of() : ALL.stream().filter(s -> s.matches(query)).toList();
  }

  // ---- building settings
  // --------------------------------------------------------------------------

  /** A setting kept in {@link Options}, on or off. */
  static Setting toggle(
      String key, Settings.Section page, String group, String title, String about, boolean on) {
    return kept(key, page, group, title, about, new Setting.Toggle(), String.valueOf(on));
  }

  /**
   * A setting kept in {@link Options}, one of {@code options} (value, label, value, label…), the
   * first its default.
   */
  static Setting choice(
      String key,
      Settings.Section page,
      String group,
      String title,
      String about,
      String fallback,
      String... options) {
    return kept(key, page, group, title, about, choiceOf(options), fallback);
  }

  /** A setting kept in {@link Options}, a whole number. */
  static Setting number(
      String key,
      Settings.Section page,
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

  /** A setting kept in {@link Options}, a number with a fraction. */
  static Setting decimal(
      String key,
      Settings.Section page,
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

  /** A setting kept in {@link Options}, words on one line. */
  static Setting text(
      String key,
      Settings.Section page,
      String group,
      String title,
      String about,
      String fallback,
      String hint) {
    return kept(key, page, group, title, about, new Setting.Text(hint, false), fallback);
  }

  /** A setting kept in {@link Options}, a font family picked from the installed ones or typed. */
  static Setting font(
      String key, Settings.Section page, String group, String title, String about, String hint) {
    return kept(key, page, group, title, about, new Setting.Font(hint), "");
  }

  /**
   * A setting kept in {@link Options}, a list of items (globs, names, columns), written with commas
   * between.
   */
  static Setting list(
      String key,
      Settings.Section page,
      String group,
      String title,
      String about,
      String fallback,
      String hint) {
    return kept(key, page, group, title, about, new Setting.Text(hint, true), fallback);
  }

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
      Settings.Section page,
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
        p -> p.options().text(key),
        (p, v) -> p.option(key, v),
        false);
  }

  private static Setting field(
      String key,
      Settings.Section page,
      String group,
      String title,
      String about,
      Setting.Control control,
      String fallback,
      Function<Prefs, String> read,
      BiFunction<Prefs, String, Prefs> write) {
    return new Setting(key, page, group, title, about, control, fallback, read, write, true);
  }

  private static Setting flag(
      String key,
      Settings.Section page,
      String group,
      String title,
      String about,
      boolean fallback,
      Function<Prefs, Boolean> read,
      BiFunction<Prefs, Boolean, Prefs> write) {
    return field(
        key,
        page,
        group,
        title,
        about,
        new Setting.Toggle(),
        String.valueOf(fallback),
        p -> String.valueOf(read.apply(p)),
        (p, v) -> write.apply(p, Boolean.parseBoolean(v)));
  }

  // ---- the settings with fields of their own
  // ---------------------------------------------------------

  private static List<Setting> typed() {
    var d = Prefs.DEFAULT;
    var g = Settings.Section.GENERAL;
    var a = Settings.Section.APPEARANCE;
    var e = Settings.Section.EDITOR;
    var t = Settings.Section.TERMINAL;
    var v = Settings.Section.GIT;
    var ai = Settings.Section.AGENT;
    var out = new ArrayList<Setting>();
    out.add(
        flag(
            "session.restore_unsaved_buffers",
            g,
            "Workspace restoration",
            "Keep unsaved files on quit",
            "Quitting keeps them, untitled ones too, and opens them again next time instead of"
                + " asking first.",
            d.saving().hotExit(),
            p -> p.saving().hotExit(),
            (p, x) -> p.saving(p.saving().hotExit(x))));
    out.add(
        field(
            "restore_on_startup",
            g,
            "Workspace restoration",
            "Restore on startup",
            "Opening a folder brings back its session tabs, open files with their carets and"
                + " scroll, split panes, panels and terminals as you left them.",
            choiceOf("last_session", "Last session", "none", "Nothing"),
            "last_session",
            p -> p.saving().restore() ? "last_session" : "none",
            (p, x) -> p.saving(p.saving().restore(x.equals("last_session")))));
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
        field(
            "ui_font_size",
            a,
            "UI font",
            "UI font size",
            "The size of lists, tabs, menus and the conversation.",
            new Setting.Number(11, 18, 1),
            String.valueOf(d.uiSize()),
            p -> String.valueOf(p.uiSize()),
            (p, x) -> p.uiSize(Integer.parseInt(x))));
    out.add(
        field(
            "buffer_font_size",
            a,
            "Buffer font",
            "Code size",
            "The size of code in editors and diffs.",
            new Setting.Number(9, 32, 1),
            String.valueOf(d.codeSize()),
            p -> String.valueOf(p.codeSize()),
            (p, x) -> p.codeSize(Integer.parseInt(x))));
    out.add(
        field(
            "tab_size",
            e,
            "Indentation",
            "Tab size",
            "The indent new files get, in spaces. Files you open"
                + " keep the indent they use, and a file's .editorconfig has the last word.",
            new Setting.Number(1, 8, 1),
            "4",
            p -> String.valueOf(p.indent().tabs() ? 4 : p.indent().unit().length()),
            (p, x) -> p.indent().tabs() ? p : p.indent(Indent.spaces(Integer.parseInt(x)))));
    out.add(
        flag(
            "hard_tabs",
            e,
            "Indentation",
            "Indent with tabs",
            "New files indent with a tab character.",
            false,
            p -> p.indent().tabs(),
            (p, x) -> x == p.indent().tabs() ? p : p.indent(x ? Indent.TABS : Indent.spaces(4))));
    out.add(
        flag(
            "use_autoclose",
            e,
            "Autoclose",
            "Close brackets and quotes",
            "Typing ( [ { or a quote adds the" + " closing one.",
            d.autoClose(),
            Prefs::autoClose,
            Prefs::autoClose));
    out.add(
        flag(
            "gutter.line_numbers",
            e,
            "Gutter",
            "Line numbers",
            "Numbers in the gutter of editors.",
            d.lineNumbers(),
            Prefs::lineNumbers,
            Prefs::lineNumbers));
    out.add(
        flag(
            "indent_guides.enabled",
            e,
            "Indent guides",
            "Indent guides",
            "A faint line at each level of indent.",
            d.guides(),
            Prefs::guides,
            Prefs::guides));
    out.add(
        field(
            "minimap.show",
            e,
            "Minimap",
            "Show minimap",
            "A miniature of the file at the editor's right, to" + " see and drag through it.",
            choiceOf("always", "Always", "never", "Never"),
            "always",
            p -> p.minimap() ? "always" : "never",
            (p, x) -> p.minimap(x.equals("always"))));
    out.add(
        field(
            "format_on_save",
            e,
            "Formatting",
            "Format on save",
            "The file's language server formats it as" + " it is saved.",
            choiceOf("on", "On", "off", "Off"),
            "off",
            p -> p.saving().format() ? "on" : "off",
            (p, x) -> p.saving(p.saving().format(x.equals("on")))));
    out.add(
        flag(
            "remove_trailing_whitespace_on_save",
            e,
            "Formatting",
            "Trim trailing whitespace",
            "A save takes the spaces and tabs off the ends of lines. A file's .editorconfig has the"
                + " last word.",
            d.saving().trim(),
            p -> p.saving().trim(),
            (p, x) -> p.saving(p.saving().trim(x))));
    out.add(
        flag(
            "ensure_final_newline_on_save",
            e,
            "Formatting",
            "End with a line break",
            "A save ends the file with"
                + " a line break. A file's .editorconfig has the last word.",
            d.saving().finalNewline(),
            p -> p.saving().finalNewline(),
            (p, x) -> p.saving(p.saving().finalNewline(x))));
    out.add(
        field(
            "autosave",
            e,
            "Auto save",
            "Auto save",
            "Save a file a second after typing rests in it, as it is.",
            choiceOf("off", "Off", "after_delay", "After a delay"),
            "off",
            p -> p.saving().autosave() ? "after_delay" : "off",
            (p, x) -> p.saving(p.saving().autosave(x.equals("after_delay")))));
    out.add(
        flag(
            "show_edit_predictions",
            Settings.Section.MODEL,
            "Edit predictions",
            "Predict the rest of the line",
            "As you type, the model suggests how the line goes on; Tab takes it. Each suggestion is"
                + " a request to the model.",
            d.predict(),
            Prefs::predict,
            Prefs::predict));
    out.add(
        field(
            "terminal.max_scroll_history_lines",
            t,
            "Advanced",
            "Scrollback",
            "The lines a new terminal keeps" + " after they scroll off the top.",
            new Setting.Number(1_000, 100_000, 1_000),
            String.valueOf(d.terminal().scrollback()),
            p -> String.valueOf(p.terminal().scrollback()),
            (p, x) -> p.terminal(p.terminal().scrollback(Integer.parseInt(x)))));
    out.add(
        flag(
            "terminal.option_as_meta",
            t,
            "Behavior",
            "Option as Meta",
            "Option with a key sends Escape and the key, for Emacs and the shell's word keys. Off,"
                + " Option types characters, as in Terminal.",
            d.terminal().optionAsMeta(),
            p -> p.terminal().optionAsMeta(),
            (p, x) -> p.terminal(p.terminal().optionAsMeta(x))));
    out.add(
        flag(
            "terminal.osc52_clipboard",
            t,
            "Behavior",
            "Let terminal programs copy",
            "A program in a terminal"
                + " may put text on the clipboard (OSC 52), as tmux and vim do over ssh.",
            d.terminal().clipboard(),
            p -> p.terminal().clipboard(),
            (p, x) -> p.terminal(p.terminal().clipboard(x))));
    out.add(
        flag(
            "git.inline_blame.enabled",
            v,
            "Inline blame",
            "Inline blame",
            "Who last changed the caret's line"
                + " and when, faintly after it, in a git repository.",
            d.blame(),
            Prefs::blame,
            Prefs::blame));
    out.add(
        field(
            "agent.default_mode",
            ai,
            "Sessions",
            "New sessions start in",
            "What the agent may do without" + " asking.",
            choiceOf("ask", "Ask", "accept_edits", "Edits", "plan", "Plan", "auto", "Auto"),
            "ask",
            p -> p.defaultMode().name().toLowerCase(Locale.ROOT),
            (p, x) -> p.defaultMode(Session.Mode.valueOf(x.toUpperCase(Locale.ROOT)))));
    out.add(
        flag(
            "agent.read_rules",
            ai,
            "Sessions",
            "Read instructions",
            "Give the agent your ~/.lotuspad/AGENTS.md,"
                + " then the folder's AGENTS.md (or its CLAUDE.md when there is none).",
            d.agent().readAgentsMd(),
            p -> p.agent().readAgentsMd(),
            (p, x) ->
                p.agent(
                    new AgentOptions(
                        p.agent().maxSteps(),
                        p.agent().allowedCommands(),
                        x,
                        p.agent().compactAt()))));
    out.add(
        field(
            "agent.max_steps",
            ai,
            "Sessions",
            "Steps per request",
            "The most tool calls and replies one" + " request may take.",
            new Setting.Number(1, 1_000, 10),
            String.valueOf(d.agent().maxSteps()),
            p -> String.valueOf(p.agent().maxSteps()),
            (p, x) ->
                p.agent(
                    new AgentOptions(
                        Integer.parseInt(x),
                        p.agent().allowedCommands(),
                        p.agent().readAgentsMd(),
                        p.agent().compactAt()))));
    return out;
  }
}
