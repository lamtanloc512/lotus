package lotus.studio.domain.settings;

import static lotus.studio.domain.settings.SettingsCatalog.choice;
import static lotus.studio.domain.settings.SettingsCatalog.decimal;
import static lotus.studio.domain.settings.SettingsCatalog.list;
import static lotus.studio.domain.settings.SettingsCatalog.number;
import static lotus.studio.domain.settings.SettingsCatalog.text;
import static lotus.studio.domain.settings.SettingsCatalog.toggle;

import java.util.ArrayList;
import java.util.List;
import lotus.studio.domain.syntax.Trees;

/**
 * The settings of the Appearance, Editor and Languages \& Tools pages kept in {@link Options}, as
 * {@link SettingsCatalog} lists them. Pure data.
 */
final class EditorSettings {

  private EditorSettings() {}

  static final String SOFT_WRAP = "soft_wrap";

  static List<Setting> all() {
    var a = Setting.Section.APPEARANCE;
    var e = Setting.Section.EDITOR;
    var s = Setting.Section.SERVERS;
    var out = new ArrayList<Setting>();
    out.add(
        SettingsCatalog.font(
            "buffer_font_family",
            a,
            "Buffer font",
            "Code font",
            "The font of code in editors"
                + " and diffs: any font on this machine, or empty for the theme's monospaced font.",
            "The theme's"));
    out.add(
        number(
            "buffer_font_weight",
            a,
            "Buffer font",
            "Code weight",
            "How heavy code is drawn, from 100 (thin)" + " to 900 (black); 400 is regular.",
            400,
            100,
            900,
            100));
    out.add(
        choice(
            "buffer_line_height",
            a,
            "Buffer font",
            "Line height",
            "The room each line of code takes.",
            "comfortable",
            "comfortable",
            "Comfortable",
            "standard",
            "Standard"));

    out.add(
        toggle(
            "cursor_blink",
            e,
            "Cursor",
            "Blink",
            "The caret blinks while the editor waits.",
            true));
    out.add(
        choice(
            "cursor_shape",
            e,
            "Cursor",
            "Shape",
            "How the caret is drawn.",
            "bar",
            "bar",
            "Bar",
            "block",
            "Block",
            "underline",
            "Underline",
            "hollow",
            "Hollow"));
    out.add(
        choice(
            "multi_cursor_modifier",
            e,
            "Cursor",
            "Add a caret with",
            "The key held with a click to add a"
                + " caret; the other one follows a name to its definition.",
            "alt",
            "alt",
            "Option",
            "cmd_or_ctrl",
            "Command"));
    out.add(
        choice(
            "hide_mouse",
            e,
            "Cursor",
            "Hide the pointer",
            "The pointer hides as you type, until it moves.",
            "on_typing_and_action",
            "never",
            "Never",
            "on_typing",
            "When typing",
            "on_typing_and_action",
            "When typing or using keys"));

    out.add(
        choice(
            "current_line_highlight",
            e,
            "Highlighting",
            "Current line",
            "How the caret's line stands out.",
            "all",
            "none",
            "None",
            "gutter",
            "Gutter",
            "line",
            "Line",
            "all",
            "Both"));
    out.add(
        toggle(
            "selection_highlight",
            e,
            "Highlighting",
            "Highlight the selection's text",
            "Other places the selected text is in the file are marked.",
            true));
    out.add(
        toggle(
            "rounded_selection",
            e,
            "Highlighting",
            "Rounded selection",
            "A selection's corners are rounded.",
            true));
    out.add(
        toggle(
            "colorize_brackets",
            e,
            "Highlighting",
            "Colour brackets by depth",
            "Brackets that nest take" + " colours in turn, outside strings and comments.",
            false));
    out.add(
        toggle(
            Trees.SETTING,
            e,
            "Highlighting",
            "Read code with Tree-sitter",
            "Java is coloured, folded and selected by its syntax tree when Tree-sitter's"
                + " libraries are installed; other languages keep their lexer.",
            false));

    out.add(
        choice(
            "show_whitespaces",
            e,
            "Whitespace",
            "Show whitespace",
            "Where spaces show as dots and tabs as" + " arrows.",
            "selection",
            "selection",
            "In selection",
            "none",
            "None",
            "all",
            "All",
            "boundary",
            "Boundary",
            "trailing",
            "Trailing"));

    out.add(
        toggle(
            "show_wrap_guides",
            e,
            "Guides",
            "Show wrap guides",
            "Faint vertical lines at the wrap guides'"
                + " columns, and at the preferred line length when lines wrap at it.",
            true));
    out.add(
        list(
            "wrap_guides",
            e,
            "Guides",
            "Wrap guides",
            "The columns to draw a guide at.",
            "",
            "80, 120"));

    out.add(
        new Setting(
            SOFT_WRAP,
            e,
            "Wrapping",
            "Soft wrap",
            "Long lines go on in rows below: at the editor's"
                + " width, at the preferred line length, or at whichever is less (bounded).",
            SettingsCatalog.choiceOf(
                "none",
                "None",
                "editor_width",
                "Editor width",
                "preferred_line_length",
                "Preferred length",
                "bounded",
                "Bounded"),
            "none",
            p -> p.viewing().wrap() ? wrapMode(p) : "none",
            (p, x) -> p.viewing(p.viewing().wrap(!x.equals("none"))).option(SOFT_WRAP, x),
            true));
    out.add(
        number(
            "preferred_line_length",
            e,
            "Wrapping",
            "Preferred line length",
            "The column lines wrap at, when" + " soft wrap says so.",
            80,
            10,
            400,
            1));

    out.add(
        toggle(
            "gutter.runnables",
            e,
            "Gutter",
            "Run buttons",
            "A run button on the line of a program's entry"
                + " point and of each test; a press runs it in a terminal tab.",
            true));
    out.add(
        choice(
            "relative_line_numbers",
            e,
            "Gutter",
            "Relative line numbers",
            "Count lines from the caret's,"
                + " which shows its own number; wrapped counts each row.",
            "disabled",
            "disabled",
            "Off",
            "enabled",
            "On",
            "wrapped",
            "Wrapped"));
    out.add(
        toggle(
            "gutter.folds",
            e,
            "Gutter",
            "Fold markers",
            "A column of markers to fold and unfold blocks." + " The fold keys work without it.",
            true));
    out.add(
        number(
            "gutter.min_line_number_digits",
            e,
            "Gutter",
            "Line number digits",
            "The digits the gutter" + " keeps room for, at least.",
            4,
            1,
            9,
            1));

    out.add(
        choice(
            "scroll_beyond_last_line",
            e,
            "Scrolling",
            "Scroll beyond the last line",
            "How far past the end" + " the text scrolls.",
            "one_page",
            "one_page",
            "One page",
            "off",
            "Off",
            "vertical_scroll_margin",
            "Margin"));
    out.add(
        number(
            "vertical_scroll_margin",
            e,
            "Scrolling",
            "Vertical margin",
            "The lines kept above and below" + " the caret as it moves.",
            3,
            0,
            20,
            1));
    out.add(
        number(
            "horizontal_scroll_margin",
            e,
            "Scrolling",
            "Horizontal margin",
            "The columns kept left and right" + " of the caret as it moves.",
            5,
            0,
            40,
            1));
    out.add(
        decimal(
            "scroll_sensitivity",
            e,
            "Scrolling",
            "Scroll speed",
            "What the wheel's distance is multiplied" + " by.",
            1.0,
            0.1,
            10,
            0.1));
    out.add(
        decimal(
            "fast_scroll_sensitivity",
            e,
            "Scrolling",
            "Fast scroll speed",
            "The same, with Option held.",
            4.0,
            0.1,
            20,
            0.5));
    out.add(
        toggle(
            "mouse_wheel_zoom",
            e,
            "Scrolling",
            "Zoom with the wheel",
            "Command and the wheel make code" + " larger or smaller.",
            false));

    out.add(
        toggle(
            "hover_popover_enabled",
            e,
            "Hover",
            "Hover cards",
            "Resting the pointer on code shows what the" + " language server knows of it.",
            true));
    out.add(
        number(
            "hover_popover_delay",
            e,
            "Hover",
            "Hover delay",
            "How long the pointer rests first, in" + " milliseconds.",
            300,
            0,
            3_000,
            50));

    out.add(
        toggle(
            "use_auto_surround",
            e,
            "Typing",
            "Surround the selection",
            "A bracket or quote typed over a"
                + " selection goes around it (with brackets closing).",
            true));
    out.add(
        choice(
            "auto_indent",
            e,
            "Typing",
            "Auto indent",
            "What indent Enter gives the new line.",
            "syntax_aware",
            "syntax_aware",
            "Syntax aware",
            "preserve_indent",
            "Keep the line's",
            "none",
            "None"));
    out.add(
        toggle(
            "auto_indent_on_paste",
            e,
            "Typing",
            "Indent pasted lines",
            "Lines pasted at an indent are" + " moved to it, keeping their shape.",
            true));
    out.add(
        toggle(
            "extend_comment_on_newline",
            e,
            "Typing",
            "Continue comments",
            "Enter in a line comment starts" + " the next line with the comment's token.",
            true));
    out.add(
        toggle(
            "extend_list_on_newline",
            e,
            "Typing",
            "Continue lists",
            "Enter on a Markdown list item starts" + " the next item.",
            true));

    out.add(
        choice(
            "line_ending",
            e,
            "Files",
            "Line endings",
            "What new files use, and what saving makes all lines"
                + " end with when enforced. A file's .editorconfig has the last word.",
            "detect",
            "detect",
            "Keep the file's",
            "prefer_lf",
            "LF for new files",
            "prefer_crlf",
            "CRLF for new files",
            "enforce_lf",
            "Always LF",
            "enforce_crlf",
            "Always CRLF"));
    out.add(
        toggle(
            "toolbar.breadcrumbs",
            e,
            "Toolbar",
            "Breadcrumbs",
            "The file's path and the symbols the caret" + " is in, above each editor.",
            true));
    out.add(
        toggle(
            "toolbar.quick_actions",
            e,
            "Toolbar",
            "Quick actions",
            "Find, Inline Assist and the editor"
                + " menus at the right of the bar above each editor.",
            true));
    out.add(
        toggle(
            "toolbar.selections_menu",
            e,
            "Toolbar",
            "Selection menu",
            "The bar's menu of selection, caret" + " and line commands.",
            true));
    out.add(
        toggle(
            "markdown_preview.open_markdown_files_in_preview",
            e,
            "Files",
            "Open Markdown as a preview",
            "Opening a Markdown file shows its preview tab.",
            false));

    out.add(
        text(
            "java.home",
            s,
            "Java",
            "JDK",
            "The home of the JDK this project builds with: its terminals' JAVA_HOME and the Java"
                + " server's default runtime. Empty: the login shell's JAVA_HOME, else the newest"
                + " JDK found.",
            "",
            "/usr/lib/jvm/java-21"));
    out.add(
        toggle(
            "show_completions_on_input",
            s,
            "Completions",
            "Complete as you type",
            "Typing a character that" + " starts a member or a call opens the completion list.",
            true));
    out.add(
        toggle(
            "auto_signature_help",
            s,
            "Completions",
            "Show signatures",
            "Typing ( or , in a call shows" + " its signature.",
            true));
    out.add(
        choice(
            "diagnostics_max_severity",
            s,
            "Diagnostics",
            "Problems shown",
            "The least serious problem the" + " editor underlines.",
            "all",
            "off",
            "None",
            "error",
            "Errors",
            "warning",
            "Warnings",
            "info",
            "Info",
            "hint",
            "Hints",
            "all",
            "All"));
    out.add(
        toggle(
            "diagnostics.inline.enabled",
            s,
            "Diagnostics",
            "Problems at line ends",
            "A line's most serious" + " problem is written after it.",
            false));
    out.add(
        toggle(
            "inlay_hints.enabled",
            s,
            "Inlay hints",
            "Inlay hints",
            "What the language server knows but the code does not say, such as parameter names and"
                + " inferred types, is shown inside the lines.",
            true));
    out.add(
        toggle(
            "inlay_hints.show_type_hints",
            s,
            "Inlay hints",
            "Types",
            "Inferred types after names.",
            true));
    out.add(
        toggle(
            "inlay_hints.show_parameter_hints",
            s,
            "Inlay hints",
            "Parameter names",
            "Parameter names" + " before arguments.",
            true));
    out.add(
        toggle(
            "inlay_hints.show_other_hints",
            s,
            "Inlay hints",
            "Other hints",
            "Hints of other kinds.",
            true));
    out.add(
        toggle(
            "semantic_tokens.enabled",
            s,
            "Colours",
            "Colours from the language server",
            "Names are coloured by what the server says they are (a parameter, a field, a type)"
                + " over the highlighter's colours.",
            true));
    return out;
  }

  /**
   * How long lines wrap while wrapping is on: {@code soft_wrap}'s mode, the editor's width when it
   * names none.
   */
  static String wrapMode(Settings p) {
    var mode = p.options().text(SOFT_WRAP);
    return mode.equals("none") ? "editor_width" : mode;
  }
}
