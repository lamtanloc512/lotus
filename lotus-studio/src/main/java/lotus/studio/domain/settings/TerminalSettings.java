package lotus.studio.domain.settings;

import static lotus.studio.domain.settings.SettingsCatalog.choice;
import static lotus.studio.domain.settings.SettingsCatalog.decimal;
import static lotus.studio.domain.settings.SettingsCatalog.list;
import static lotus.studio.domain.settings.SettingsCatalog.number;
import static lotus.studio.domain.settings.SettingsCatalog.text;
import static lotus.studio.domain.settings.SettingsCatalog.toggle;

import java.util.List;

/**
 * The settings of the Terminal pages kept in {@link Options}, as {@link SettingsCatalog} lists
 * them. Pure data.
 */
final class TerminalSettings {

  private TerminalSettings() {}

  static final String WORKING_DIRECTORY = "terminal.working_directory";
  static final String FONT_FAMILY = "terminal.font_family";
  static final String FONT_SIZE = "terminal.font_size";
  static final String FONT_WEIGHT = "terminal.font_weight";
  static final String LINE_HEIGHT = "terminal.line_height";
  static final String CURSOR_SHAPE = "terminal.cursor_shape";
  static final String MINIMUM_CONTRAST = "terminal.minimum_contrast";
  static final String ALTERNATE_SCROLL = "terminal.alternate_scroll";
  static final String COPY_ON_SELECT = "terminal.copy_on_select";
  static final String KEEP_SELECTION_ON_COPY = "terminal.keep_selection_on_copy";
  static final String OPEN_LINKS_IN_MOUSE_MODE = "terminal.open_links_in_mouse_mode";
  static final String BELL = "terminal.bell";
  static final String SCROLL_MULTIPLIER = "terminal.scroll_multiplier";
  static final String BREADCRUMBS = "terminal.toolbar.breadcrumbs";
  static final String STARTS_OPEN = "terminal.starts_open";
  static final String DEFAULT_HEIGHT = "terminal.default_height";
  static final String COUNT_BADGE = "terminal.show_count_badge";

  /** Where a new terminal starts ({@link #WORKING_DIRECTORY}). */
  enum Folder {
    CURRENT_PROJECT_DIRECTORY,
    CURRENT_FILE_DIRECTORY,
    ALWAYS_HOME
  }

  /** The cursor's shape until a program sets one ({@link #CURSOR_SHAPE}). */
  enum CursorShape {
    BLOCK,
    BAR,
    UNDERLINE,
    HOLLOW
  }

  /** A line's height in terminals ({@link #LINE_HEIGHT}), as a multiple of the font's size. */
  enum LineHeight {
    STANDARD(1.3f),
    COMFORTABLE(1.618f);

    final float factor;

    LineHeight(float factor) {
      this.factor = factor;
    }
  }

  static List<Setting> all() {
    var t = Setting.Section.TERMINAL;
    var p = Setting.Section.PANELS;
    return List.of(
        text(
            "terminal.shell",
            t,
            "Environment",
            "Shell",
            "The program new terminals run, with its arguments. Empty: your" + " login shell.",
            "",
            "System login shell"),
        choice(
            WORKING_DIRECTORY,
            t,
            "Environment",
            "Working directory",
            "Where a new terminal starts. One"
                + " opened from another terminal starts in that one's folder.",
            "current_project_directory",
            "current_project_directory",
            "Project folder",
            "current_file_directory",
            "Shown file's folder",
            "always_home",
            "Home folder"),
        list(
            "terminal.env",
            t,
            "Environment",
            "Environment variables",
            "Added to new terminals' environment, as" + " NAME=value.",
            "",
            "NAME=value"),
        choice(
            "terminal.detect_venv",
            t,
            "Environment",
            "Activate Python environments",
            "A new shell in a folder with"
                + " a .venv, venv, .env or env virtual environment activates it.",
            "off",
            "off",
            "Off",
            "on",
            "On"),
        text(
            FONT_FAMILY,
            t,
            "Font",
            "Font",
            "The font of terminals. Empty: the editor's monospace font.",
            "",
            "Editor's font"),
        number(
            FONT_SIZE,
            t,
            "Font",
            "Font size",
            "The size of terminal text. 0: the code size.",
            0,
            0,
            72,
            1),
        number(
            FONT_WEIGHT,
            t,
            "Font",
            "Font weight",
            "The weight of terminal text, 100 to 900; bold text" + " stays bold.",
            400,
            100,
            900,
            100),
        choice(
            LINE_HEIGHT,
            t,
            "Font",
            "Line height",
            "The room between terminal lines.",
            "standard",
            "standard",
            "Standard",
            "comfortable",
            "Comfortable"),
        choice(
            CURSOR_SHAPE,
            t,
            "Display",
            "Cursor shape",
            "The cursor's shape until a program sets its" + " own.",
            "block",
            "block",
            "Block",
            "bar",
            "Bar",
            "underline",
            "Underline",
            "hollow",
            "Hollow"),
        number(
            MINIMUM_CONTRAST,
            t,
            "Display",
            "Minimum contrast",
            "Text whose colour reads poorly on its cell is made lighter or darker to reach this"
                + " APCA contrast, 0 to 106; 45 keeps colourful themes and still reads. Box drawing"
                + " and blocks keep their colours. 0: colours as programs set them.",
            45,
            0,
            106,
            5),
        choice(
            ALTERNATE_SCROLL,
            t,
            "Behavior",
            "Alternate scroll",
            "In full-screen programs such as less"
                + " and man, the wheel sends arrow keys. Off: only when the program asks.",
            "on",
            "on",
            "On",
            "off",
            "Off"),
        toggle(
            COPY_ON_SELECT,
            t,
            "Behavior",
            "Copy on select",
            "Text selected with the mouse goes to the" + " clipboard.",
            false),
        toggle(
            KEEP_SELECTION_ON_COPY,
            t,
            "Behavior",
            "Keep selection on copy",
            "The selection stays after" + " it is copied.",
            true),
        toggle(
            OPEN_LINKS_IN_MOUSE_MODE,
            t,
            "Behavior",
            "Open links in mouse mode",
            "⌘-click (Ctrl-click on Linux and Windows) opens a link also while a program takes the"
                + " mouse, as vim and tmux do.",
            true),
        choice(
            BELL,
            t,
            "Behavior",
            "Bell",
            "What a program's bell does.",
            "off",
            "off",
            "Nothing",
            "system",
            "System sound"),
        decimal(
            SCROLL_MULTIPLIER,
            t,
            "Behavior",
            "Scroll speed",
            "Lines a turn of the wheel scrolls, times" + " this.",
            1.0,
            0.1,
            10,
            0.1),
        toggle(
            BREADCRUMBS,
            t,
            "Toolbar",
            "Show the title",
            "The shown terminal's whole title in its" + " toolbar.",
            false),
        toggle(
            STARTS_OPEN,
            p,
            "Terminal panel",
            "Starts open",
            "A folder opened with no saved window shows" + " the terminal panel.",
            false),
        number(
            DEFAULT_HEIGHT,
            p,
            "Terminal panel",
            "Default height",
            "The terminal panel's height when it"
                + " opens with no terminal; a drag of its edge sets it until they are all closed.",
            260,
            120,
            1200,
            20),
        toggle(
            COUNT_BADGE,
            p,
            "Terminal panel",
            "Count badge",
            "The number of terminals beside the" + " status bar's terminal button.",
            false));
  }
}
