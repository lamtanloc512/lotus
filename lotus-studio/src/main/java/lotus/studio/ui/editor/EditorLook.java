package lotus.studio.ui.editor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lotus.api.Color;
import lotus.api.EditorOptions;
import lotus.api.FontWeight;
import lotus.api.Highlighter;
import lotus.api.Node;
import lotus.api.Style;
import lotus.api.Syntax;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;
import lotus.studio.domain.Message;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.settings.Viewing;
import lotus.studio.domain.syntax.Rainbow;

/**
 * The code editors' look and behaviour as the Editor and Appearance settings say: the code's font
 * ({@code buffer_font_family}, {@code buffer_font_weight}, {@code buffer_line_height}), the {@link
 * EditorOptions} of every code editor (caret, highlighting, whitespace, guides, gutter, scrolling,
 * wrapping, typing), the colours of brackets by depth, and what the wheel's zoom sends. Pure.
 */
public final class EditorLook {

  private EditorLook() {}

  /** The code's size by default, in points. */
  public static final float TEXT_SIZE = 13;

  /** The room each line of code takes by default, a multiple of the font size. */
  public static final float LINE_HEIGHT = 1.6f;

  /** The line height {@code buffer_line_height} asks, a multiple of the font size. */
  public static float lineHeight(Settings p) {
    return p.options().text("buffer_line_height").equals("standard") ? 1.3f : LINE_HEIGHT;
  }

  /** The code's font family: {@code buffer_font_family}, else the theme's monospaced font. */
  public static String family(Settings p, Theme t) {
    var family = p.options().text("buffer_font_family");
    return family.isBlank() ? t.fonts().mono() : family;
  }

  /** The weight nearest {@code buffer_font_weight}. */
  public static FontWeight weight(Settings p) {
    int asked = p.options().integer("buffer_font_weight");
    var best = FontWeight.REGULAR;
    for (var w : FontWeight.values()) {
      if (Math.abs(w.value() - asked) < Math.abs(best.value() - asked)) {
        best = w;
      }
    }
    return best;
  }

  /** The code's family and weight at the default size, without a line height. */
  public static Style face(Theme t) {
    return face(t, TEXT_SIZE);
  }

  /** The code's family and weight at {@code size} points, without a line height. */
  public static Style face(Theme t, float size) {
    return Style.empty().fontFamily(t.fonts().mono()).fontWeight(FontWeight.REGULAR).fontSize(size);
  }

  /**
   * The code's family, weight and size as {@code p} sets them, without a line height: for cards and
   * lists that set their own.
   */
  public static Style face(Settings p, Theme t) {
    return Style.empty()
        .fontFamily(family(p, t))
        .fontWeight(weight(p))
        .fontSize(p.viewing().codeSize());
  }

  /** The code's family, weight, size and line height as {@code p} sets them, as editors draw it. */
  public static Style font(Settings p, Theme t) {
    return face(p, t).lineHeight(lineHeight(p));
  }

  /**
   * The options of a code editor showing {@code ink} text on a page with {@code syntax}'s colours,
   * as the settings in {@code p} say.
   */
  public static EditorOptions options(Settings p, Theme t, SyntaxTheme syntax, Color ink) {
    var o = p.options();
    var wrapMode = p.viewing().wrap() ? wrapMode(p) : "none";
    int length = o.integer("preferred_line_length");
    boolean atLength = wrapMode.equals("preferred_line_length") || wrapMode.equals("bounded");
    var rulers = new ArrayList<Integer>();
    if (o.bool("show_wrap_guides")) {
      rulers.addAll(columns(o.text("wrap_guides")));
      if (atLength) {
        rulers.add(length);
      }
    }
    var numbers =
        switch (o.text("relative_line_numbers")) {
          case "enabled" -> EditorOptions.Numbers.RELATIVE;
          case "wrapped" -> EditorOptions.Numbers.RELATIVE_ROWS;
          default -> EditorOptions.Numbers.ABSOLUTE;
        };
    var beyond =
        switch (o.text("scroll_beyond_last_line")) {
          case "off" -> EditorOptions.Beyond.OFF;
          case "vertical_scroll_margin" -> EditorOptions.Beyond.MARGIN;
          default -> EditorOptions.Beyond.ONE_PAGE;
        };
    var indent =
        switch (o.text("auto_indent")) {
          case "preserve_indent" -> EditorOptions.AutoIndent.PRESERVE;
          case "none" -> EditorOptions.AutoIndent.NONE;
          default -> EditorOptions.AutoIndent.SYNTAX_AWARE;
        };
    var colors =
        new EditorOptions.Colors(
            Optional.of(ink.withAlpha(t.darkMode() ? 0.07 : 0.05)),
            Optional.of(ink),
            Optional.of(ink.withAlpha(0.3)),
            Optional.of(syntax.guides().orElse(ink.withAlpha(0.12))));
    return EditorOptions.DEFAULT
        .caret(enumOf(EditorOptions.Caret.class, o.text("cursor_shape")), o.bool("cursor_blink"))
        .currentLine(enumOf(EditorOptions.LineHighlight.class, o.text("current_line_highlight")))
        .whitespace(enumOf(EditorOptions.Whitespace.class, o.text("show_whitespaces")))
        .rulers(rulers)
        .gutter(numbers, o.integer("gutter.min_line_number_digits"), o.bool("gutter.folds"))
        .scrolling(
            beyond,
            o.integer("vertical_scroll_margin"),
            o.integer("horizontal_scroll_margin"),
            o.number("scroll_sensitivity"),
            o.number("fast_scroll_sensitivity"))
        .hoverDelay(o.integer("hover_popover_delay") / 1000.0)
        .wrapAt(atLength ? length : 0, wrapMode.equals("bounded"))
        .roundedSelection(o.bool("rounded_selection"))
        .typing(
            o.bool("use_auto_surround"),
            indent,
            o.bool("extend_comment_on_newline"),
            o.bool("auto_indent_on_paste"))
        .multiCursor(
            o.text("multi_cursor_modifier").equals("cmd_or_ctrl")
                ? EditorOptions.MultiCursor.COMMAND
                : EditorOptions.MultiCursor.ALT)
        .hideMouse(enumOf(EditorOptions.HideMouse.class, o.text("hide_mouse")))
        .colors(colors);
  }

  /**
   * {@code editor} with the options of a code editor, as {@link #options}, and, when {@code
   * mouse_wheel_zoom} is on, the wheel with the command key making code a point larger or smaller.
   */
  public static Node.Editor<Message> apply(
      Node.Editor<Message> editor, Settings p, Theme t, SyntaxTheme syntax, Color ink) {
    var out = editor.options(options(p, t, syntax, ink));
    if (p.options().bool("mouse_wheel_zoom")) {
      int size = p.viewing().codeSize();
      out =
          out.onZoom(by ->
              new SettingsMessage.Set(
                  "buffer_font_size",
                  String.valueOf(Math.clamp(size + by, Viewing.MIN_SIZE, Viewing.MAX_SIZE))));
    }
    return out;
  }

  /** {@code h}, its brackets coloured by depth when {@code colorize_brackets} is on. */
  public static Highlighter highlighter(Highlighter h, Syntax syntax, Settings p, Theme t) {
    if (!p.options().bool("colorize_brackets") || syntax.brackets().isEmpty()) {
      return h;
    }
    return Rainbow.of(h, syntax, List.of(t.warning(), t.info(), t.success()));
  }

  /**
   * How long lines wrap while wrapping is on: {@code soft_wrap}'s mode, else the editor's width.
   */
  static String wrapMode(Settings p) {
    var mode = p.options().text("soft_wrap");
    return mode.equals("none") ? "editor_width" : mode;
  }

  /** The columns in {@code list} ({@code "80, 120"}), those that are whole numbers above 0. */
  static List<Integer> columns(String list) {
    var out = new ArrayList<Integer>();
    for (var item : list.split(",")) {
      try {
        int c = Integer.parseInt(item.strip());
        if (c > 0) {
          out.add(c);
        }
      } catch (NumberFormatException e) {
        continue;
      }
    }
    return out;
  }

  private static <E extends Enum<E>> E enumOf(Class<E> type, String value) {
    return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
  }
}
