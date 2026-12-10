package lotus.pad;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Properties;
import lotus.agent.CompactAt;
import lotus.agent.Session;
import lotus.agent.scope.AgentOptions;
import lotus.api.Indent;
import lotus.kit.Fonts;
import lotus.kit.Look;
import lotus.kit.Theme;
import lotus.pad.agent.ModelPicks;
import lotus.pad.look.ThemeChoice;
import lotus.pad.terminal.TermPrefs;

/**
 * The user's settings for Lotuspad (the model's key and name are in {@code AgentSettings}): the
 * look, the code editor, and how the agent works. Value type; {@link #print} and {@link #parse}
 * turn it into the text of {@code ~/.lotuspad/settings.properties} and back (law: {@code
 * parse(print(p))} is {@code p}).
 *
 * @param appearance light, dark, or as the system is
 * @param codeSize the code font size, in points
 * @param indent the indent new files get
 * @param lineNumbers editors show line numbers
 * @param guides editors show indent guides
 * @param autoClose typing an opening bracket or quote in an editor adds its closer
 * @param defaultMode the mode new sessions start in
 * @param agent the agent's steps, allowed commands and whether it reads instructions (AGENTS.md,
 *     CLAUDE.md)
 * @param sidebar the Agent view's sidebar width, in logical pixels ({@link #SIDEBAR_MIN} to {@link
 *     #SIDEBAR_MAX})
 * @param uiSize the workbench's body text size, in points (tabs, lists, the conversation)
 * @param uiFont the workbench's font: the system's or the bundled Auvyx faces
 * @param panel the Agent view's right-hand panel's width, in logical pixels ({@link #PANEL_MIN} to
 *     {@link #PANEL_MAX})
 * @param projects the folders in the projects panel, in the order added
 * @param predict the code editor predicts the rest of the line as the user types (it asks the
 *     model, so it is off until the user turns it on)
 * @param blame the code editor shows who last changed the caret's line, and when, faintly after it
 * @param saving what a save does first
 * @param minimap code editors show the miniature of the file at their right
 * @param wrap code editors wrap long lines at their width (task 1.8)
 * @param recentModels the ids of the models picked from the composer's menu, the latest first, at
 *     most {@link ModelMenu#RECENT}
 * @param theme the look: VS Code's Modern as the appearance says, a bundled look, or an imported
 *     theme file
 * @param terminal the terminal panel's settings
 * @param picks the models starred and hidden in the composer's model menu
 * @param options the other settings of {@link SettingsCatalog}, the user's and the open project's
 * @param beside the Editor view's right-hand panel's width (the conversation beside the code), kept
 *     apart from the Agent view's {@code panel}: resizing the panel in one view leaves the other's
 *     width
 * @param editorSidebar the Editor view's sidebar width, kept apart from the Agent view's {@code
 *     sidebar} as {@code beside} is from {@code panel}: each view keeps its own split
 */
record Prefs(
    Appearance appearance,
    int codeSize,
    Indent indent,
    boolean lineNumbers,
    boolean guides,
    boolean autoClose,
    Session.Mode defaultMode,
    AgentOptions agent,
    int sidebar,
    int uiSize,
    UiFont uiFont,
    int panel,
    List<Path> projects,
    boolean predict,
    boolean blame,
    Saving saving,
    boolean minimap,
    boolean wrap,
    List<String> recentModels,
    ThemeChoice theme,
    TermPrefs terminal,
    ModelPicks picks,
    Options options,
    int beside,
    int editorSidebar) {

  /** With the Editor view's right-hand panel and sidebar as wide as the Agent view's. */
  Prefs(
      Appearance appearance,
      int codeSize,
      Indent indent,
      boolean lineNumbers,
      boolean guides,
      boolean autoClose,
      Session.Mode defaultMode,
      AgentOptions agent,
      int sidebar,
      int uiSize,
      UiFont uiFont,
      int panel,
      List<Path> projects,
      boolean predict,
      boolean blame,
      Saving saving,
      boolean minimap,
      boolean wrap,
      List<String> recentModels,
      ThemeChoice theme,
      TermPrefs terminal,
      ModelPicks picks,
      Options options) {
    this(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        panel,
        sidebar);
  }

  /** With every other setting at its default ({@link SettingsCatalog}). */
  Prefs(
      Appearance appearance,
      int codeSize,
      Indent indent,
      boolean lineNumbers,
      boolean guides,
      boolean autoClose,
      Session.Mode defaultMode,
      AgentOptions agent,
      int sidebar,
      int uiSize,
      UiFont uiFont,
      int panel,
      List<Path> projects,
      boolean predict,
      boolean blame,
      Saving saving,
      boolean minimap,
      boolean wrap,
      List<String> recentModels,
      ThemeChoice theme,
      TermPrefs terminal,
      ModelPicks picks) {
    this(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        Options.NONE);
  }

  /** These prefs with {@code o} as the other settings' values. */
  Prefs options(Options o) {
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        o,
        beside,
        editorSidebar);
  }

  /** These prefs with the user's {@code key} set to {@code value}. */
  Prefs option(String key, String value) {
    return options(options.with(key, value));
  }

  /** With no starred or hidden models. */
  Prefs(
      Appearance appearance,
      int codeSize,
      Indent indent,
      boolean lineNumbers,
      boolean guides,
      boolean autoClose,
      Session.Mode defaultMode,
      AgentOptions agent,
      int sidebar,
      int uiSize,
      UiFont uiFont,
      int panel,
      List<Path> projects,
      boolean predict,
      boolean blame,
      Saving saving,
      boolean minimap,
      boolean wrap,
      List<String> recentModels,
      ThemeChoice theme,
      TermPrefs terminal) {
    this(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        ModelPicks.NONE);
  }

  /** With the terminal's default settings. */
  Prefs(
      Appearance appearance,
      int codeSize,
      Indent indent,
      boolean lineNumbers,
      boolean guides,
      boolean autoClose,
      Session.Mode defaultMode,
      AgentOptions agent,
      int sidebar,
      int uiSize,
      UiFont uiFont,
      int panel,
      List<Path> projects,
      boolean predict,
      boolean blame,
      Saving saving,
      boolean minimap,
      boolean wrap,
      List<String> recentModels,
      ThemeChoice theme) {
    this(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        TermPrefs.DEFAULT);
  }

  /** These prefs with the terminal panel's settings {@code t}. */
  Prefs terminal(TermPrefs t) {
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        t,
        picks,
        options,
        beside,
        editorSidebar);
  }

  /** With the default theme: VS Code's Modern, as the appearance says. */
  Prefs(
      Appearance appearance,
      int codeSize,
      Indent indent,
      boolean lineNumbers,
      boolean guides,
      boolean autoClose,
      Session.Mode defaultMode,
      AgentOptions agent,
      int sidebar,
      int uiSize,
      UiFont uiFont,
      int panel,
      List<Path> projects,
      boolean predict,
      boolean blame,
      Saving saving,
      boolean minimap,
      boolean wrap,
      List<String> recentModels) {
    this(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        ThemeChoice.AUTO);
  }

  /** With no recent models. */
  Prefs(
      Appearance appearance,
      int codeSize,
      Indent indent,
      boolean lineNumbers,
      boolean guides,
      boolean autoClose,
      Session.Mode defaultMode,
      AgentOptions agent,
      int sidebar,
      int uiSize,
      UiFont uiFont,
      int panel,
      List<Path> projects,
      boolean predict,
      boolean blame,
      Saving saving,
      boolean minimap,
      boolean wrap) {
    this(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        List.of());
  }

  /** With the minimap shown. */
  Prefs(
      Appearance appearance,
      int codeSize,
      Indent indent,
      boolean lineNumbers,
      boolean guides,
      boolean autoClose,
      Session.Mode defaultMode,
      AgentOptions agent,
      int sidebar,
      int uiSize,
      UiFont uiFont,
      int panel,
      List<Path> projects,
      boolean predict,
      boolean blame,
      Saving saving) {
    this(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        true,
        false);
  }

  /** These prefs with the minimap shown or not. */
  Prefs minimap(boolean on) {
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        on,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        beside,
        editorSidebar);
  }

  /** With the minimap shown or not, and lines not wrapped. */
  Prefs(
      Appearance appearance,
      int codeSize,
      Indent indent,
      boolean lineNumbers,
      boolean guides,
      boolean autoClose,
      Session.Mode defaultMode,
      AgentOptions agent,
      int sidebar,
      int uiSize,
      UiFont uiFont,
      int panel,
      List<Path> projects,
      boolean predict,
      boolean blame,
      Saving saving,
      boolean minimap) {
    this(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        false);
  }

  /** These prefs with long lines wrapped or not. */
  Prefs wrap(boolean on) {
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        on,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        beside,
        editorSidebar);
  }

  /**
   * What a save does first (task 5.11), unless the file's {@code .editorconfig} says otherwise.
   *
   * @param trim take trailing spaces and tabs off every line
   * @param finalNewline end the text with a line break
   * @param format have the file's language server format it
   * @param autosave save a file a moment after typing rests in it (task 2.9), as it is: no fixes,
   *     no format
   * @param hotExit quitting keeps the unsaved files, untitled ones too, and the next launch on the
   *     folder opens them again, unsaved, instead of asking first (task 2.9)
   * @param restore the next launch on a folder puts its window back as it was left: the session
   *     tabs, the editor's tabs and panes, the panels ({@link Workspace})
   */
  record Saving(
      boolean trim,
      boolean finalNewline,
      boolean format,
      boolean autosave,
      boolean hotExit,
      boolean restore) {
    static final Saving NONE = new Saving(false, false, false);

    /** Restoring the previous session. */
    Saving(boolean trim, boolean finalNewline, boolean format, boolean autosave, boolean hotExit) {
      this(trim, finalNewline, format, autosave, hotExit, true);
    }

    /** Without autosave, keeping unsaved files on quit. */
    Saving(boolean trim, boolean finalNewline, boolean format) {
      this(trim, finalNewline, format, false, true);
    }

    Saving trim(boolean on) {
      return new Saving(on, finalNewline, format, autosave, hotExit, restore);
    }

    Saving finalNewline(boolean on) {
      return new Saving(trim, on, format, autosave, hotExit, restore);
    }

    Saving format(boolean on) {
      return new Saving(trim, finalNewline, on, autosave, hotExit, restore);
    }

    Saving autosave(boolean on) {
      return new Saving(trim, finalNewline, format, on, hotExit, restore);
    }

    Saving hotExit(boolean on) {
      return new Saving(trim, finalNewline, format, autosave, on, restore);
    }

    Saving restore(boolean on) {
      return new Saving(trim, finalNewline, format, autosave, hotExit, on);
    }
  }

  /** Saving nothing more than the text. */
  Prefs(
      Appearance appearance,
      int codeSize,
      Indent indent,
      boolean lineNumbers,
      boolean guides,
      boolean autoClose,
      Session.Mode defaultMode,
      AgentOptions agent,
      int sidebar,
      int uiSize,
      UiFont uiFont,
      int panel,
      List<Path> projects,
      boolean predict,
      boolean blame) {
    this(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        Saving.NONE);
  }

  /** These prefs with {@code s} as what a save does first. */
  Prefs saving(Saving s) {
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        s,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        beside,
        editorSidebar);
  }

  boolean trimWhitespace() {
    return saving.trim();
  }

  boolean finalNewline() {
    return saving.finalNewline();
  }

  /** With the line's blame shown. */
  Prefs(
      Appearance appearance,
      int codeSize,
      Indent indent,
      boolean lineNumbers,
      boolean guides,
      boolean autoClose,
      Session.Mode defaultMode,
      AgentOptions agent,
      int sidebar,
      int uiSize,
      UiFont uiFont,
      int panel,
      List<Path> projects,
      boolean predict) {
    this(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        true);
  }

  /** These prefs with the caret line's blame shown or not. */
  Prefs blame(boolean on) {
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        on,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        beside,
        editorSidebar);
  }

  /** Without edit predictions. */
  Prefs(
      Appearance appearance,
      int codeSize,
      Indent indent,
      boolean lineNumbers,
      boolean guides,
      boolean autoClose,
      Session.Mode defaultMode,
      AgentOptions agent,
      int sidebar,
      int uiSize,
      UiFont uiFont,
      int panel,
      List<Path> projects) {
    this(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        false);
  }

  /** These prefs with edit predictions on or off. */
  Prefs predict(boolean on) {
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        on,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        beside,
        editorSidebar);
  }

  /** With no projects yet. */
  Prefs(
      Appearance appearance,
      int codeSize,
      Indent indent,
      boolean lineNumbers,
      boolean guides,
      boolean autoClose,
      Session.Mode defaultMode,
      AgentOptions agent,
      int sidebar,
      int uiSize,
      UiFont uiFont,
      int panel) {
    this(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        List.of());
  }

  /** These prefs with {@code list} as the projects. */
  Prefs projects(List<Path> list) {
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        list,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        beside,
        editorSidebar);
  }

  /**
   * The narrowest and widest right-hand panel; the window leaves less than the widest when it is
   * small.
   */
  static final int PANEL_MIN = 200, PANEL_MAX = 1400;

  /** With the right-hand panel's default width. */
  Prefs(
      Appearance appearance,
      int codeSize,
      Indent indent,
      boolean lineNumbers,
      boolean guides,
      boolean autoClose,
      Session.Mode defaultMode,
      AgentOptions agent,
      int sidebar,
      int uiSize,
      UiFont uiFont) {
    this(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        400);
  }

  /** The workbench's font. */
  enum UiFont {
    SYSTEM,
    AUVYX
  }

  /** Workbench sizes offered; 14 is the design system's own. */
  static final List<Integer> UI_SIZES = List.of(12, 13, 14, 15, 16);

  /** With the default workbench font and size. */
  Prefs(
      Appearance appearance,
      int codeSize,
      Indent indent,
      boolean lineNumbers,
      boolean guides,
      boolean autoClose,
      Session.Mode defaultMode,
      AgentOptions agent,
      int sidebar) {
    this(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        14,
        UiFont.SYSTEM);
  }

  /** The narrowest and widest sidebar. */
  static final int SIDEBAR_MIN = 140, SIDEBAR_MAX = 520;

  /** Dragged narrower than this share of its minimum, a panel closes. */
  static final float CLOSE_BELOW = 0.6f;

  /**
   * The widest a panel may be dragged in a row {@code row} wide when the others in it need {@code
   * others}: its own {@code max} where the row is wide, less where the row is small, and never
   * below {@code min}. A row of no known width ({@code row <= 0}, as in a test that sends a drag by
   * hand) leaves {@code max}.
   */
  static int most(int max, int min, float row, float others) {
    return row <= 0 ? max : Math.clamp((long) Math.floor(row - others), min, Math.max(min, max));
  }

  /**
   * The width a panel takes when a drag asks for {@code wanted}: between {@code min} and {@code
   * max}, or none (the panel closes) when the drag goes well below {@code min}. In between it holds
   * at {@code min}, so a panel snaps shut rather than shrinking to nothing, and opens again if the
   * same drag comes back.
   */
  static OptionalInt fit(float wanted, int min, int max) {
    return wanted < min * CLOSE_BELOW
        ? OptionalInt.empty()
        : OptionalInt.of(Math.clamp(Math.round(wanted), min, max));
  }

  /** With the sidebar's default width. */
  Prefs(
      Appearance appearance,
      int codeSize,
      Indent indent,
      boolean lineNumbers,
      boolean guides,
      boolean autoClose,
      Session.Mode defaultMode,
      AgentOptions agent) {
    this(appearance, codeSize, indent, lineNumbers, guides, autoClose, defaultMode, agent, 260);
  }

  /** Light, dark, or the system's. */
  enum Appearance {
    SYSTEM,
    LIGHT,
    DARK
  }

  /** Code sizes offered. */
  static final List<Integer> CODE_SIZES = List.of(12, 13, 14, 15, 16);

  /** The Agent view's sidebar until the user drags it (ADR 0114). */
  static final int AGENT_SIDEBAR = 280;

  static final Prefs DEFAULT =
      new Prefs(
              Appearance.SYSTEM,
              13,
              Indent.spaces(4),
              true,
              true,
              true,
              Session.Mode.ASK,
              AgentOptions.DEFAULT)
          .sidebar(Harness.View.AGENT, AGENT_SIDEBAR);

  Prefs {
    Objects.requireNonNull(appearance, "appearance");
    Objects.requireNonNull(indent, "indent");
    Objects.requireNonNull(defaultMode, "defaultMode");
    Objects.requireNonNull(agent, "agent");
    Objects.requireNonNull(theme, "theme");
    Objects.requireNonNull(terminal, "terminal");
    Objects.requireNonNull(options, "options");
    codeSize = Math.clamp(codeSize, 9, 32);
    sidebar = Math.clamp(sidebar, SIDEBAR_MIN, SIDEBAR_MAX);
    uiSize = Math.clamp(uiSize, 11, 18);
    Objects.requireNonNull(uiFont, "uiFont");
    panel = Math.clamp(panel, PANEL_MIN, PANEL_MAX);
    beside = Math.clamp(beside, PANEL_MIN, PANEL_MAX);
    editorSidebar = Math.clamp(editorSidebar, SIDEBAR_MIN, SIDEBAR_MAX);
    projects = List.copyOf(projects);
    recentModels =
        recentModels.stream()
            .map(String::strip)
            .filter(id -> !id.isEmpty())
            .distinct()
            .limit(ModelMenu.RECENT)
            .toList();
  }

  /**
   * These prefs with {@code ids} as the recent models: the latest first, at most {@link
   * ModelMenu#RECENT}.
   */
  Prefs recentModels(List<String> ids) {
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        ids,
        theme,
        terminal,
        picks,
        options,
        beside,
        editorSidebar);
  }

  /** These prefs with {@code p} as the starred and hidden models. */
  Prefs picks(ModelPicks p) {
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        p,
        options,
        beside,
        editorSidebar);
  }

  Prefs appearance(Appearance a) {
    return new Prefs(
        a,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        beside,
        editorSidebar);
  }

  Prefs codeSize(int size) {
    return new Prefs(
        appearance,
        size,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        beside,
        editorSidebar);
  }

  Prefs indent(Indent i) {
    return new Prefs(
        appearance,
        codeSize,
        i,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        beside,
        editorSidebar);
  }

  Prefs lineNumbers(boolean on) {
    return new Prefs(
        appearance,
        codeSize,
        indent,
        on,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        beside,
        editorSidebar);
  }

  Prefs guides(boolean on) {
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        on,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        beside,
        editorSidebar);
  }

  Prefs autoClose(boolean on) {
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        on,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        beside,
        editorSidebar);
  }

  Prefs defaultMode(Session.Mode m) {
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        m,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        beside,
        editorSidebar);
  }

  Prefs agent(AgentOptions a) {
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        a,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        beside,
        editorSidebar);
  }

  /** These prefs with both views' sidebars {@code width} wide. */
  Prefs sidebar(int width) {
    return sidebar(Harness.View.AGENT, width).sidebar(Harness.View.EDITOR, width);
  }

  /** The width of view {@code v}'s sidebar. */
  int sidebar(Harness.View v) {
    return v == Harness.View.AGENT ? sidebar : editorSidebar;
  }

  /**
   * These prefs with view {@code v}'s sidebar {@code width} wide; the other view's is left as is.
   */
  Prefs sidebar(Harness.View v, int width) {
    boolean agentView = v == Harness.View.AGENT;
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        agentView ? width : sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        beside,
        agentView ? editorSidebar : width);
  }

  /** These prefs with both views' right-hand panels {@code width} wide. */
  Prefs panel(int width) {
    return panel(Harness.View.AGENT, width).panel(Harness.View.EDITOR, width);
  }

  /** The width of view {@code v}'s right-hand panel. */
  int panel(Harness.View v) {
    return v == Harness.View.AGENT ? panel : beside;
  }

  /**
   * These prefs with view {@code v}'s right-hand panel {@code width} wide; the other view's is left
   * as it is.
   */
  Prefs panel(Harness.View v, int width) {
    boolean agentView = v == Harness.View.AGENT;
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        agentView ? width : panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        agentView ? beside : width,
        editorSidebar);
  }

  Prefs uiSize(int size) {
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        size,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        beside,
        editorSidebar);
  }

  Prefs uiFont(UiFont font) {
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        font,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        theme,
        terminal,
        picks,
        options,
        beside,
        editorSidebar);
  }

  /** These prefs with {@code choice} as the look. */
  Prefs theme(ThemeChoice choice) {
    return new Prefs(
        appearance,
        codeSize,
        indent,
        lineNumbers,
        guides,
        autoClose,
        defaultMode,
        agent,
        sidebar,
        uiSize,
        uiFont,
        panel,
        projects,
        predict,
        blame,
        saving,
        minimap,
        wrap,
        recentModels,
        choice,
        terminal,
        picks,
        options,
        beside,
        editorSidebar);
  }

  /** The picker shows a fixed Modern look for settings saved with the old appearance override. */
  ThemeChoice selectedTheme() {
    if (theme instanceof ThemeChoice.Auto && appearance != Appearance.SYSTEM) {
      return new ThemeChoice.Bundled(Look.modern(appearance == Appearance.DARK).id());
    }
    return theme;
  }

  /**
   * The look to draw with. {@link ThemeChoice.Auto} is VS Code's Modern, dark when the appearance
   * is dark or, for the system's, when {@code system} is; a bundled look is that look whatever the
   * appearance; an imported one is {@code imported} (the file read), Modern until it has been read.
   * The fonts are {@code system}'s unless the user chose the Auvyx faces, and the type scale is the
   * workbench font size.
   */
  Look look(Theme system, Optional<Look> imported) {
    boolean dark =
        switch (appearance) {
          case SYSTEM -> system.darkMode();
          case LIGHT -> false;
          case DARK -> true;
        };
    var base =
        switch (theme) {
          case ThemeChoice.Auto a -> Look.modern(dark);
          case ThemeChoice.Bundled(var id) -> Look.bundled(id).orElseGet(() -> Look.modern(dark));
          case ThemeChoice.Imported i -> imported.orElseGet(() -> Look.modern(dark));
          case ThemeChoice.Installed i -> imported.orElseGet(() -> Look.modern(dark));
        };
    return base.with(uiFonts(system.fonts()), uiSize / 14f);
  }

  /**
   * The workbench's fonts: {@code ui_font_family} when it names a font ({@code auvyx} the bundled
   * faces, {@code system} the system's), else the Auvyx faces or {@code system}'s as {@link
   * #uiFont} says. Code keeps its own.
   */
  Fonts uiFonts(Fonts system) {
    var family = options.text("ui_font_family").strip();
    if (family.isEmpty()) {
      return uiFont == UiFont.AUVYX ? Fonts.auvyx() : system;
    }
    return switch (family.toLowerCase(Locale.ROOT)) {
      case "auvyx" -> Fonts.auvyx();
      case "system" -> system;
      default -> new Fonts(family, system.mono(), family);
    };
  }

  /** The settings file's text. */
  String print() {
    var p = new Properties();
    p.setProperty("appearance", appearance.name().toLowerCase(Locale.ROOT));
    p.setProperty("codeSize", String.valueOf(codeSize));
    p.setProperty("indent", indent.tabs() ? "tabs" : String.valueOf(indent.unit().length()));
    p.setProperty("lineNumbers", String.valueOf(lineNumbers));
    p.setProperty("guides", String.valueOf(guides));
    p.setProperty("autoClose", String.valueOf(autoClose));
    p.setProperty("defaultMode", defaultMode.name().toLowerCase(Locale.ROOT));
    p.setProperty("agent.maxSteps", String.valueOf(agent.maxSteps()));
    p.setProperty("agent.allowedCommands", String.join("\n", agent.allowedCommands()));
    p.setProperty("agent.readAgentsMd", String.valueOf(agent.readAgentsMd()));
    p.setProperty("agent.compactStrong", String.valueOf(agent.compactAt().strong()));
    p.setProperty("agent.compactOther", String.valueOf(agent.compactAt().other()));
    p.setProperty("sidebar", String.valueOf(sidebar));
    p.setProperty("uiSize", String.valueOf(uiSize));
    p.setProperty("uiFont", uiFont.name().toLowerCase(Locale.ROOT));
    p.setProperty("theme", theme.print());
    p.setProperty("panel", String.valueOf(panel));
    p.setProperty("panel.editor", String.valueOf(beside));
    p.setProperty("sidebar.editor", String.valueOf(editorSidebar));
    p.setProperty("predict", String.valueOf(predict));
    p.setProperty("blame", String.valueOf(blame));
    p.setProperty("minimap", String.valueOf(minimap));
    p.setProperty("wrap", String.valueOf(wrap));
    p.setProperty("save.trim", String.valueOf(saving.trim()));
    p.setProperty("save.finalNewline", String.valueOf(saving.finalNewline()));
    p.setProperty("save.format", String.valueOf(saving.format()));
    p.setProperty("save.autosave", String.valueOf(saving.autosave()));
    p.setProperty("save.hotExit", String.valueOf(saving.hotExit()));
    p.setProperty("save.restore", String.valueOf(saving.restore()));
    p.setProperty("recentModels", String.join("\n", recentModels));
    p.setProperty("favouriteModels", String.join("\n", picks.favourites()));
    p.setProperty("hiddenModels", String.join("\n", picks.hidden()));
    p.setProperty("terminal.scrollback", String.valueOf(terminal.scrollback()));
    p.setProperty("terminal.optionAsMeta", String.valueOf(terminal.optionAsMeta()));
    p.setProperty("terminal.clipboard", String.valueOf(terminal.clipboard()));
    p.setProperty("projects", String.join("\n", projects.stream().map(Path::toString).toList()));
    options.user().forEach((k, v) -> p.setProperty(OPTION + k, v));
    var out = new StringWriter();
    try {
      p.store(out, "Lotuspad settings");
    } catch (IOException e) {
      throw new UncheckedIOException(e); // a StringWriter does not fail
    }
    return out.toString();
  }

  /** Settings from a settings file's text; what is missing or unreadable keeps its default. */
  static Prefs parse(String text) {
    var p = new Properties();
    try {
      p.load(new StringReader(text));
    } catch (IOException | IllegalArgumentException e) {
      return DEFAULT;
    }
    var d = DEFAULT;
    var appearance = pick(Appearance.class, p.getProperty("appearance"), d.appearance());
    int size = integer(p.getProperty("codeSize"), d.codeSize());
    var indentText = p.getProperty("indent", "");
    var indent =
        indentText.equals("tabs")
            ? Indent.TABS
            : integer(indentText, 0) >= 1 && integer(indentText, 0) <= 8
                ? Indent.spaces(integer(indentText, 4))
                : d.indent();
    var mode = pick(Session.Mode.class, p.getProperty("defaultMode"), d.defaultMode());
    var commands =
        Arrays.stream(p.getProperty("agent.allowedCommands", "").split("\n"))
            .map(String::strip)
            .filter(s -> !s.isEmpty())
            .toList();
    int steps = Math.max(1, integer(p.getProperty("agent.maxSteps"), d.agent().maxSteps()));
    var compact =
        new CompactAt(
            integer(p.getProperty("agent.compactStrong"), d.agent().compactAt().strong()),
            integer(p.getProperty("agent.compactOther"), d.agent().compactAt().other()));
    var agent =
        new AgentOptions(
            steps,
            commands,
            bool(p.getProperty("agent.readAgentsMd"), d.agent().readAgentsMd()),
            compact);
    int panel = integer(p.getProperty("panel"), d.panel());
    int sidebar = integer(p.getProperty("sidebar"), d.sidebar());
    return new Prefs(
        appearance,
        size,
        indent,
        bool(p.getProperty("lineNumbers"), d.lineNumbers()),
        bool(p.getProperty("guides"), d.guides()),
        bool(p.getProperty("autoClose"), d.autoClose()),
        mode,
        agent,
        sidebar,
        integer(p.getProperty("uiSize"), d.uiSize()),
        pick(UiFont.class, p.getProperty("uiFont"), d.uiFont()),
        panel,
        Arrays.stream(p.getProperty("projects", "").split("\n"))
            .map(String::strip)
            .filter(x -> !x.isEmpty())
            .map(Path::of)
            .toList(),
        bool(p.getProperty("predict"), d.predict()),
        bool(p.getProperty("blame"), d.blame()),
        new Saving(
            bool(p.getProperty("save.trim"), false),
            bool(p.getProperty("save.finalNewline"), false),
            bool(p.getProperty("save.format"), false),
            bool(p.getProperty("save.autosave"), false),
            bool(p.getProperty("save.hotExit"), true),
            bool(p.getProperty("save.restore"), true)),
        bool(p.getProperty("minimap"), d.minimap()),
        bool(p.getProperty("wrap"), d.wrap()),
        Arrays.stream(p.getProperty("recentModels", "").split("\n"))
            .map(String::strip)
            .filter(x -> !x.isEmpty())
            .toList(),
        ThemeChoice.parse(p.getProperty("theme")),
        new TermPrefs(
            integer(p.getProperty("terminal.scrollback"), d.terminal().scrollback()),
            bool(p.getProperty("terminal.optionAsMeta"), d.terminal().optionAsMeta()),
            bool(p.getProperty("terminal.clipboard"), d.terminal().clipboard())),
        new ModelPicks(
            lines(p.getProperty("favouriteModels")), lines(p.getProperty("hiddenModels"))),
        new Options(options(p), Map.of()),
        integer(p.getProperty("panel.editor"), panel),
        integer(
            p.getProperty("sidebar.editor"),
            p.getProperty("sidebar") == null ? d.sidebar(Harness.View.EDITOR) : sidebar));
  }

  /** What the settings file's keys of the other settings start with. */
  static final String OPTION = "o.";

  private static Map<String, String> options(Properties p) {
    var out = new HashMap<String, String>();
    for (var name : p.stringPropertyNames()) {
      if (name.startsWith(OPTION)) {
        out.put(name.substring(OPTION.length()), p.getProperty(name));
      }
    }
    return out;
  }

  private static List<String> lines(String value) {
    return value == null
        ? List.of()
        : Arrays.stream(value.split("\n")).map(String::strip).filter(x -> !x.isEmpty()).toList();
  }

  private static <E extends Enum<E>> E pick(Class<E> type, String value, E fallback) {
    if (value == null) {
      return fallback;
    }
    for (var e : type.getEnumConstants()) {
      if (e.name().equalsIgnoreCase(value.strip())) {
        return e;
      }
    }
    return fallback;
  }

  private static int integer(String value, int fallback) {
    try {
      return value == null ? fallback : Integer.parseInt(value.strip());
    } catch (NumberFormatException e) {
      return fallback;
    }
  }

  private static boolean bool(String value, boolean fallback) {
    return value == null ? fallback : Boolean.parseBoolean(value.strip());
  }
}
