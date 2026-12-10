package lotus.studio.ui.editor;

import java.util.List;
import java.util.Optional;
import lotus.api.Color;
import lotus.api.EditorOptions;
import lotus.api.FontWeight;
import lotus.api.Style;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;

/**
 * How every code editor looks and behaves: the code's font with its line height, and the {@link
 * EditorOptions} of a code editor (a bar caret that blinks, the caret's line lit in the text and
 * the gutter, whitespace shown in a selection, four digits of line numbers with fold markers, one
 * page of room past the last line, rounded selections). These are the editor settings' defaults;
 * none of them is a setting yet. Pure.
 */
public final class EditorLook {

  private EditorLook() {}

  /** The code's size, in points. */
  public static final float TEXT_SIZE = 13;

  /** The room each line of code takes, a multiple of the font size. */
  public static final float LINE_HEIGHT = 1.6f;

  /** The code's family, weight and size, without a line height: for cards that set their own. */
  public static Style face(Theme t) {
    return face(t, TEXT_SIZE);
  }

  /** The code's family and weight at {@code size} points, without a line height. */
  public static Style face(Theme t, float size) {
    return Style.empty().fontFamily(t.fonts().mono()).fontWeight(FontWeight.REGULAR).fontSize(size);
  }

  /** The code's family, weight, size and line height, as editors draw it. */
  public static Style font(Theme t) {
    return font(t, TEXT_SIZE);
  }

  /** The code's family, weight and line height at {@code size} points, as editors draw it. */
  public static Style font(Theme t, float size) {
    return face(t, size).lineHeight(LINE_HEIGHT);
  }

  /**
   * The options of a code editor showing {@code ink} text on a page with {@code syntax}'s colours.
   */
  public static EditorOptions options(Theme t, SyntaxTheme syntax, Color ink) {
    var colors =
        new EditorOptions.Colors(
            Optional.of(ink.withAlpha(t.darkMode() ? 0.07 : 0.05)),
            Optional.of(ink),
            Optional.of(ink.withAlpha(0.3)),
            Optional.of(syntax.guides().orElse(ink.withAlpha(0.12))));
    return EditorOptions.DEFAULT
        .caret(EditorOptions.Caret.BAR, true)
        .currentLine(EditorOptions.LineHighlight.ALL)
        .whitespace(EditorOptions.Whitespace.SELECTION)
        .rulers(List.of())
        .gutter(EditorOptions.Numbers.ABSOLUTE, 4, true)
        .scrolling(EditorOptions.Beyond.ONE_PAGE, 3, 5, 1.0f, 4.0f)
        .hoverDelay(0.3)
        .wrapAt(0, false)
        .roundedSelection(true)
        .typing(true, EditorOptions.AutoIndent.SYNTAX_AWARE, true, true)
        .multiCursor(EditorOptions.MultiCursor.ALT)
        .hideMouse(EditorOptions.HideMouse.ON_TYPING_AND_ACTION)
        .colors(colors);
  }
}
