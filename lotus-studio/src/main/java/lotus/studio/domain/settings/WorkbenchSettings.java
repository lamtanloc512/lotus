package lotus.studio.domain.settings;

import static lotus.studio.domain.settings.SettingsCatalog.choice;
import static lotus.studio.domain.settings.SettingsCatalog.decimal;
import static lotus.studio.domain.settings.SettingsCatalog.list;
import static lotus.studio.domain.settings.SettingsCatalog.number;
import static lotus.studio.domain.settings.SettingsCatalog.toggle;

import java.util.List;
import lotus.studio.domain.search.ProjectSearch;

/**
 * The settings of the General, Search \& Files, Window \& Layout and Panels pages kept in {@link
 * Options}, as {@link SettingsCatalog} lists them; {@link Workbench} reads them for the views and
 * the update. Pure data.
 */
final class WorkbenchSettings {

  private WorkbenchSettings() {}

  /** The globs {@code file_scan_exclusions} starts with. */
  static final String EXCLUSIONS =
      "**/.git, **/.svn, **/.hg, **/.jj, **/CVS, **/.DS_Store, **/Thumbs.db,"
          + " **/.classpath, **/.settings";

  static List<Setting> all() {
    var g = Setting.Section.GENERAL;
    var s = Setting.Section.SEARCH;
    var w = Setting.Section.WINDOW;
    var p = Setting.Section.PANELS;
    return List.of(
        toggle(
            "confirm_quit",
            g,
            "Closing",
            "Confirm before quitting",
            "\u2318Q asks to be pressed again," + " even with every file saved.",
            false),
        choice(
            "when_closing_with_no_tabs",
            g,
            "Closing",
            "Closing with no tabs open",
            "What closing a tab"
                + " does when none is open: keep the window, or close it (and quit).",
            "platform_default",
            "platform_default",
            "Platform default",
            "close_window",
            "Close the window",
            "keep_window_open",
            "Keep the window open"),
        toggle(
            "close_on_file_delete",
            g,
            "Closing",
            "Close tabs of deleted files",
            "A file deleted on disk" + " closes its tab, unless it holds unsaved changes.",
            false),
        toggle(
            "search.case_sensitive",
            s,
            "Search",
            "Match case",
            "Find and project search start with" + " Match Case on.",
            false),
        toggle(
            "search.whole_word",
            s,
            "Search",
            "Whole word",
            "Find and project search start with Whole" + " Word on.",
            false),
        toggle(
            "search.regex",
            s,
            "Search",
            "Regular expression",
            "Find and project search start reading" + " the query as a regular expression.",
            false),
        toggle(
            "use_smartcase_search",
            s,
            "Search",
            "Smart case",
            "A query with a capital letter matches" + " case; one in lower case ignores it.",
            false),
        toggle(
            "search_wrap",
            s,
            "Search",
            "Wrap around",
            "Next and Previous go on from the other end of" + " the file.",
            true),
        toggle(
            "search.search_on_type",
            s,
            "Search",
            "Search as you type",
            "Matches are found while you" + " type; off, Enter searches.",
            true),
        choice(
            "seed_search_query_from_cursor",
            s,
            "Search",
            "Start from the caret",
            "What opening find" + " or project search puts in its field.",
            "selection",
            "always",
            "Selection or word",
            "selection",
            "Selection only",
            "never",
            "Nothing"),
        toggle(
            "search.include_ignored",
            s,
            "Search",
            "Search ignored files",
            "Project search reads files" + " .gitignore leaves out too.",
            false),
        number(
            "search.max_file_size",
            s,
            "Search",
            "Largest file searched",
            "Project search skips files larger than this, in megabytes.",
            ProjectSearch.MAX_MEGABYTES,
            1,
            256,
            1),
        toggle(
            "command_palette.use_command_history",
            s,
            "Command palette",
            "Recent commands first",
            "An empty palette lists the commands you ran last at its top.",
            true),
        list(
            "file_scan_exclusions",
            s,
            "Files",
            "Excluded files",
            "Globs of files and folders the folder"
                + " panel, Go to File and project search leave out.",
            EXCLUSIONS,
            "**/.git, **/node_modules"),
        toggle(
            "status_bar.cursor_position_button",
            w,
            "Status bar",
            "Caret position",
            "The caret's line" + " and column; a press opens Go to Line.",
            true),
        choice(
            "line_indicator_format",
            w,
            "Status bar",
            "Selection format",
            "How the status bar counts a" + " selection.",
            "long",
            "long",
            "3 lines, 120 chars",
            "short",
            "3, 120"),
        toggle(
            "status_bar.active_language_button",
            w,
            "Status bar",
            "Language",
            "The shown file's" + " language.",
            true),
        choice(
            "status_bar.active_encoding_button",
            w,
            "Status bar",
            "Encoding",
            "When the file's encoding" + " shows; a press reopens or saves it in another.",
            "non_utf8",
            "non_utf8",
            "When not UTF-8",
            "always",
            "Always",
            "never",
            "Never"),
        toggle(
            "status_bar.line_endings_button",
            w,
            "Status bar",
            "Line endings",
            "Always say how lines" + " end; off, only Windows line ends show.",
            false),
        toggle(
            "diagnostics.button",
            w,
            "Status bar",
            "Problems",
            "The counts of errors and warnings.",
            true),
        toggle(
            "terminal.button",
            w,
            "Status bar",
            "Terminal button",
            "The button that shows the terminal" + " panel.",
            true),
        toggle(
            "tab_bar.show",
            w,
            "Tabs",
            "Show tabs",
            "The open files as tabs above the editor.",
            true),
        toggle("tabs.file_icons", w, "Tabs", "File icons", "A tab shows its file's icon.", true),
        toggle(
            "tabs.git_status",
            w,
            "Tabs",
            "Git status",
            "A tab's name takes its file's git colour.",
            false),
        choice(
            "tabs.close_position",
            w,
            "Tabs",
            "Close button side",
            "Where a tab's close button is.",
            "right",
            "right",
            "Right",
            "left",
            "Left"),
        choice(
            "tabs.show_close_button",
            w,
            "Tabs",
            "Close button",
            "Whether tabs show a close button; the"
                + " middle button and \u2318W close them anyway.",
            "always",
            "always",
            "Always",
            "hidden",
            "Hidden"),
        choice(
            "tabs.activate_on_close",
            w,
            "Tabs",
            "After closing a tab",
            "Which tab shows when the shown" + " one closes.",
            "neighbour",
            "neighbour",
            "The one to its right",
            "left_neighbour",
            "The one to its left"),
        number(
            "max_tabs",
            w,
            "Tabs",
            "Most tabs",
            "Opening more closes the leftmost saved tab that is" + " not pinned. 0 is no limit.",
            0,
            0,
            100,
            1),
        toggle(
            "preview_tabs.enabled",
            w,
            "Preview tabs",
            "Preview tabs",
            "One click opens a file in an"
                + " italic tab the next one replaces; off, every file opened stays.",
            true),
        toggle(
            "preview_tabs.enable_preview_from_file_finder",
            w,
            "Preview tabs",
            "Preview from Go to File",
            "A file opened from Go to File is a preview too.",
            false),
        decimal(
            "active_pane_modifiers.inactive_opacity",
            w,
            "Panes",
            "Other panes' opacity",
            "How" + " strongly the panes without the focus show, from 0.2 to 1.",
            1,
            0.2,
            1,
            0.1),
        number(
            "active_pane_modifiers.border_size",
            w,
            "Panes",
            "Focused pane border",
            "A border round the" + " pane with the focus when the editor is split, in pixels.",
            0,
            0,
            4,
            1),
        toggle(
            "project_panel.hide_hidden",
            p,
            "Project panel",
            "Hide hidden files",
            "Files and folders" + " whose names start with a dot stay out of the folder panel.",
            true),
        choice(
            "project_panel.sort_mode",
            p,
            "Project panel",
            "Sort",
            "How each folder's entries are" + " ordered.",
            "directories_first",
            "directories_first",
            "Folders first",
            "mixed",
            "Mixed",
            "files_first",
            "Files first"),
        toggle(
            "project_panel.file_icons",
            p,
            "Project panel",
            "File icons",
            "Each file's icon.",
            true),
        toggle(
            "project_panel.compact_packages",
            p,
            "Project panel",
            "Compact packages",
            "Under a source root, a chain of folders that each hold only one folder shows as"
                + " one row, a package such as lotus.pad.",
            true),
        toggle(
            "project_panel.show_node_modules",
            p,
            "Project panel",
            "Show node_modules",
            "Show a project's node_modules folder among its files; its packages are always under"
                + " External Libraries.",
            false),
        toggle(
            "project_panel.folder_icons",
            p,
            "Project panel",
            "Folder icons",
            "Each folder's icon.",
            true),
        toggle(
            "project_panel.git_status",
            p,
            "Project panel",
            "Git status",
            "Names in their git colour:" + " changed, new, ignored.",
            true),
        toggle(
            "project_panel.bold_folder_labels",
            p,
            "Project panel",
            "Bold folder names",
            "Folders'" + " names in bold.",
            false),
        number(
            "project_panel.indent_size",
            p,
            "Project panel",
            "Indent",
            "How far each level steps in, in" + " pixels.",
            14,
            8,
            40,
            1),
        choice(
            "project_panel.indent_guides.show",
            p,
            "Project panel",
            "Indent guides",
            "A faint line at" + " each level.",
            "always",
            "always",
            "Always",
            "never",
            "Never"),
        toggle(
            "project_panel.auto_reveal_entries",
            p,
            "Project panel",
            "Reveal the shown file",
            "Showing a" + " file opens its folders in the panel.",
            false),
        number(
            "outline_panel.indent_size",
            p,
            "Outline panel",
            "Indent",
            "How far each level steps in, in" + " pixels.",
            14,
            8,
            40,
            1),
        choice(
            "outline_panel.indent_guides.show",
            p,
            "Outline panel",
            "Indent guides",
            "A faint line at" + " each level.",
            "always",
            "always",
            "Always",
            "never",
            "Never"));
  }
}
