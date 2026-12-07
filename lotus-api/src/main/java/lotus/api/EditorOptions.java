package lotus.api;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * How a code editor looks and behaves beyond its text and style, as a user sets it: the caret, the
 * line it is on, white space, rulers, line numbers, scrolling, the hover's delay, where lines wrap,
 * and what Enter and typed brackets do. {@link #DEFAULT} is the editor without options; set them
 * with {@link Node.Editor#options}. Value type.
 *
 * @param caret the caret's shape
 * @param blink the caret blinks; off, it stays on
 * @param currentLine how the caret's line stands out
 * @param whitespace where spaces and tabs show as faint dots and arrows
 * @param rulers columns a faint vertical line is drawn at, as wrap guides; sorted, without repeats
 * @param numbers how line numbers count
 * @param minDigits the digits the gutter keeps room for, at least
 * @param foldMarkers the gutter has a column of fold markers; folds still work by keys without it
 * @param beyond how far the text scrolls past its last line
 * @param verticalMargin the lines kept between the caret and the top or bottom edge as it moves
 * @param horizontalMargin the columns kept between the caret and the left or right edge as it moves
 * @param scrollSpeed what the wheel's distance is multiplied by
 * @param fastScrollSpeed what it is multiplied by with Option (Alt) held
 * @param hoverDelay the seconds the pointer rests before the editor reports a hover
 * @param wrapColumn when lines wrap ({@link Node.Editor#wrap}): the column they wrap at, 0 for the
 *     editor's width
 * @param bounded when lines wrap at {@code wrapColumn}: at the editor's width instead when it is
 *     narrower
 * @param roundedSelection a selection's corners are rounded
 * @param surround an opener or quote typed over a selection wraps it (with {@link
 *     Syntax#autoClose})
 * @param autoIndent what indent Enter gives the new line
 * @param extendComments Enter in a line comment starts the new line with the comment's token
 * @param indentPaste lines pasted where only indent precedes the caret are moved to that indent,
 *     keeping their shape
 * @param multiCursor the modifier held with a click to add a caret; the platform's command key then
 *     follows links when it is {@link MultiCursor#ALT}, Option (Alt) when it is {@link
 *     MultiCursor#COMMAND}
 * @param hideMouse when the pointer hides over the window until it moves
 * @param colors the colours of what these options draw
 */
public record EditorOptions(
    Caret caret,
    boolean blink,
    LineHighlight currentLine,
    Whitespace whitespace,
    List<Integer> rulers,
    Numbers numbers,
    int minDigits,
    boolean foldMarkers,
    Beyond beyond,
    int verticalMargin,
    float horizontalMargin,
    float scrollSpeed,
    float fastScrollSpeed,
    double hoverDelay,
    int wrapColumn,
    boolean bounded,
    boolean roundedSelection,
    boolean surround,
    AutoIndent autoIndent,
    boolean extendComments,
    boolean indentPaste,
    MultiCursor multiCursor,
    HideMouse hideMouse,
    Colors colors) {

  /** The caret's shape. */
  public enum Caret {
    /** A thin bar before the character. */
    BAR,
    /** The character's cell, filled, the character drawn on it in the page's colour. */
    BLOCK,
    /** A line under the character. */
    UNDERLINE,
    /** The character's cell, outlined. */
    HOLLOW
  }

  /** How the caret's line stands out, while nothing is selected. */
  public enum LineHighlight {
    /** It does not. */
    NONE,
    /** Its number, on a band across the gutter. */
    GUTTER,
    /** A band across the text. */
    LINE,
    /** Both. */
    ALL
  }

  /** Where spaces and tabs show. */
  public enum Whitespace {
    /** Nowhere. */
    NONE,
    /** In a selection. */
    SELECTION,
    /** Everywhere. */
    ALL,
    /** At a line's start and end, and two or more together. */
    BOUNDARY,
    /** At a line's end. */
    TRAILING
  }

  /** How line numbers count. */
  public enum Numbers {
    /** From the first line. */
    ABSOLUTE,
    /** From the caret's line, which shows its own number; a wrapped line counts once. */
    RELATIVE,
    /** From the caret's line, each wrapped row counted and numbered. */
    RELATIVE_ROWS
  }

  /** How far the text scrolls past its last line. */
  public enum Beyond {
    /** Until the last line is at the bottom. */
    OFF,
    /** Until the last line is at the top. */
    ONE_PAGE,
    /** The {@link #verticalMargin} lines past the last line. */
    MARGIN
  }

  /** What indent Enter gives the new line. */
  public enum AutoIndent {
    /**
     * The line's, one level more after an opener, one less as a closer is typed alone on its line.
     */
    SYNTAX_AWARE,
    /** The line's. */
    PRESERVE,
    /** None. */
    NONE
  }

  /** The modifier held with a click to add a caret. */
  public enum MultiCursor {
    /** Option (Alt). */
    ALT,
    /** The platform's command key: Command on macOS, Control elsewhere. */
    COMMAND
  }

  /** When the pointer hides until it moves. */
  public enum HideMouse {
    /** Never. */
    NEVER,
    /** As text is typed into the editor. */
    ON_TYPING,
    /** As text is typed, and as a key edits or moves in it. */
    ON_TYPING_AND_ACTION
  }

  /**
   * The colours of what the options draw; each falls back to the text's colour, faint.
   *
   * @param line the caret line's band
   * @param activeNumber the caret line's number
   * @param whitespace the dots and arrows of white space
   * @param ruler the rulers
   */
  public record Colors(
      Optional<Color> line,
      Optional<Color> activeNumber,
      Optional<Color> whitespace,
      Optional<Color> ruler) {
    public Colors {
      Objects.requireNonNull(line, "line");
      Objects.requireNonNull(activeNumber, "activeNumber");
      Objects.requireNonNull(whitespace, "whitespace");
      Objects.requireNonNull(ruler, "ruler");
    }

    /** No colours given. */
    public static final Colors NONE =
        new Colors(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
  }

  /** The editor as it is without options. */
  public static final EditorOptions DEFAULT =
      new EditorOptions(
          Caret.BAR,
          true,
          LineHighlight.NONE,
          Whitespace.NONE,
          List.of(),
          Numbers.ABSOLUTE,
          3,
          true,
          Beyond.OFF,
          0,
          4,
          1,
          1,
          0.3,
          0,
          false,
          false,
          true,
          AutoIndent.SYNTAX_AWARE,
          false,
          false,
          MultiCursor.ALT,
          HideMouse.NEVER,
          Colors.NONE);

  public EditorOptions {
    Objects.requireNonNull(caret, "caret");
    Objects.requireNonNull(currentLine, "currentLine");
    Objects.requireNonNull(whitespace, "whitespace");
    Objects.requireNonNull(numbers, "numbers");
    Objects.requireNonNull(beyond, "beyond");
    Objects.requireNonNull(autoIndent, "autoIndent");
    Objects.requireNonNull(multiCursor, "multiCursor");
    Objects.requireNonNull(hideMouse, "hideMouse");
    Objects.requireNonNull(colors, "colors");
    rulers = rulers.stream().filter(c -> c > 0).distinct().sorted().toList();
    minDigits = Math.clamp(minDigits, 1, 9);
    verticalMargin = Math.max(0, verticalMargin);
    horizontalMargin = Math.max(0, horizontalMargin);
    if (!(scrollSpeed > 0) || !(fastScrollSpeed > 0) || !(hoverDelay >= 0) || wrapColumn < 0) {
      throw new IllegalArgumentException(
          "bad editor options "
              + scrollSpeed
              + " "
              + fastScrollSpeed
              + " "
              + hoverDelay
              + " "
              + wrapColumn);
    }
  }

  /** With the caret in {@code shape}, blinking or not. */
  public EditorOptions caret(Caret shape, boolean blinks) {
    return new EditorOptions(
        shape,
        blinks,
        currentLine,
        whitespace,
        rulers,
        numbers,
        minDigits,
        foldMarkers,
        beyond,
        verticalMargin,
        horizontalMargin,
        scrollSpeed,
        fastScrollSpeed,
        hoverDelay,
        wrapColumn,
        bounded,
        roundedSelection,
        surround,
        autoIndent,
        extendComments,
        indentPaste,
        multiCursor,
        hideMouse,
        colors);
  }

  /** With the caret's line standing out as {@code how} says. */
  public EditorOptions currentLine(LineHighlight how) {
    return new EditorOptions(
        caret,
        blink,
        how,
        whitespace,
        rulers,
        numbers,
        minDigits,
        foldMarkers,
        beyond,
        verticalMargin,
        horizontalMargin,
        scrollSpeed,
        fastScrollSpeed,
        hoverDelay,
        wrapColumn,
        bounded,
        roundedSelection,
        surround,
        autoIndent,
        extendComments,
        indentPaste,
        multiCursor,
        hideMouse,
        colors);
  }

  /** With spaces and tabs shown {@code where}. */
  public EditorOptions whitespace(Whitespace where) {
    return new EditorOptions(
        caret,
        blink,
        currentLine,
        where,
        rulers,
        numbers,
        minDigits,
        foldMarkers,
        beyond,
        verticalMargin,
        horizontalMargin,
        scrollSpeed,
        fastScrollSpeed,
        hoverDelay,
        wrapColumn,
        bounded,
        roundedSelection,
        surround,
        autoIndent,
        extendComments,
        indentPaste,
        multiCursor,
        hideMouse,
        colors);
  }

  /** With rulers at {@code columns}. */
  public EditorOptions rulers(List<Integer> columns) {
    return new EditorOptions(
        caret,
        blink,
        currentLine,
        whitespace,
        columns,
        numbers,
        minDigits,
        foldMarkers,
        beyond,
        verticalMargin,
        horizontalMargin,
        scrollSpeed,
        fastScrollSpeed,
        hoverDelay,
        wrapColumn,
        bounded,
        roundedSelection,
        surround,
        autoIndent,
        extendComments,
        indentPaste,
        multiCursor,
        hideMouse,
        colors);
  }

  /**
   * With line numbers counted as {@code counting}, room for {@code digits} and fold markers or not.
   */
  public EditorOptions gutter(Numbers counting, int digits, boolean folds) {
    return new EditorOptions(
        caret,
        blink,
        currentLine,
        whitespace,
        rulers,
        counting,
        digits,
        folds,
        beyond,
        verticalMargin,
        horizontalMargin,
        scrollSpeed,
        fastScrollSpeed,
        hoverDelay,
        wrapColumn,
        bounded,
        roundedSelection,
        surround,
        autoIndent,
        extendComments,
        indentPaste,
        multiCursor,
        hideMouse,
        colors);
  }

  /**
   * Scrolling past the end as {@code past} says, keeping margins around the caret, at wheel speeds.
   */
  public EditorOptions scrolling(Beyond past, int lines, float columns, float speed, float fast) {
    return new EditorOptions(
        caret,
        blink,
        currentLine,
        whitespace,
        rulers,
        numbers,
        minDigits,
        foldMarkers,
        past,
        lines,
        columns,
        speed,
        fast,
        hoverDelay,
        wrapColumn,
        bounded,
        roundedSelection,
        surround,
        autoIndent,
        extendComments,
        indentPaste,
        multiCursor,
        hideMouse,
        colors);
  }

  /** With a hover after the pointer rests {@code seconds}. */
  public EditorOptions hoverDelay(double seconds) {
    return new EditorOptions(
        caret,
        blink,
        currentLine,
        whitespace,
        rulers,
        numbers,
        minDigits,
        foldMarkers,
        beyond,
        verticalMargin,
        horizontalMargin,
        scrollSpeed,
        fastScrollSpeed,
        seconds,
        wrapColumn,
        bounded,
        roundedSelection,
        surround,
        autoIndent,
        extendComments,
        indentPaste,
        multiCursor,
        hideMouse,
        colors);
  }

  /** Wrapping at {@code column} (0: the editor's width), at most the width when {@code atMost}. */
  public EditorOptions wrapAt(int column, boolean atMost) {
    return new EditorOptions(
        caret,
        blink,
        currentLine,
        whitespace,
        rulers,
        numbers,
        minDigits,
        foldMarkers,
        beyond,
        verticalMargin,
        horizontalMargin,
        scrollSpeed,
        fastScrollSpeed,
        hoverDelay,
        column,
        atMost,
        roundedSelection,
        surround,
        autoIndent,
        extendComments,
        indentPaste,
        multiCursor,
        hideMouse,
        colors);
  }

  /** With a selection's corners rounded or not. */
  public EditorOptions roundedSelection(boolean on) {
    return new EditorOptions(
        caret,
        blink,
        currentLine,
        whitespace,
        rulers,
        numbers,
        minDigits,
        foldMarkers,
        beyond,
        verticalMargin,
        horizontalMargin,
        scrollSpeed,
        fastScrollSpeed,
        hoverDelay,
        wrapColumn,
        bounded,
        on,
        surround,
        autoIndent,
        extendComments,
        indentPaste,
        multiCursor,
        hideMouse,
        colors);
  }

  /**
   * Typing as these say: surrounding a selection, indenting, carrying line comments on, indenting
   * pastes.
   */
  public EditorOptions typing(
      boolean surrounds, AutoIndent indents, boolean comments, boolean pastes) {
    return new EditorOptions(
        caret,
        blink,
        currentLine,
        whitespace,
        rulers,
        numbers,
        minDigits,
        foldMarkers,
        beyond,
        verticalMargin,
        horizontalMargin,
        scrollSpeed,
        fastScrollSpeed,
        hoverDelay,
        wrapColumn,
        bounded,
        roundedSelection,
        surrounds,
        indents,
        comments,
        pastes,
        multiCursor,
        hideMouse,
        colors);
  }

  /** Adding a caret with {@code key} and a click. */
  public EditorOptions multiCursor(MultiCursor key) {
    return new EditorOptions(
        caret,
        blink,
        currentLine,
        whitespace,
        rulers,
        numbers,
        minDigits,
        foldMarkers,
        beyond,
        verticalMargin,
        horizontalMargin,
        scrollSpeed,
        fastScrollSpeed,
        hoverDelay,
        wrapColumn,
        bounded,
        roundedSelection,
        surround,
        autoIndent,
        extendComments,
        indentPaste,
        key,
        hideMouse,
        colors);
  }

  /** Hiding the pointer {@code when}. */
  public EditorOptions hideMouse(HideMouse when) {
    return new EditorOptions(
        caret,
        blink,
        currentLine,
        whitespace,
        rulers,
        numbers,
        minDigits,
        foldMarkers,
        beyond,
        verticalMargin,
        horizontalMargin,
        scrollSpeed,
        fastScrollSpeed,
        hoverDelay,
        wrapColumn,
        bounded,
        roundedSelection,
        surround,
        autoIndent,
        extendComments,
        indentPaste,
        multiCursor,
        when,
        colors);
  }

  /** Drawn in {@code paints}. */
  public EditorOptions colors(Colors paints) {
    return new EditorOptions(
        caret,
        blink,
        currentLine,
        whitespace,
        rulers,
        numbers,
        minDigits,
        foldMarkers,
        beyond,
        verticalMargin,
        horizontalMargin,
        scrollSpeed,
        fastScrollSpeed,
        hoverDelay,
        wrapColumn,
        bounded,
        roundedSelection,
        surround,
        autoIndent,
        extendComments,
        indentPaste,
        multiCursor,
        hideMouse,
        paints);
  }

  /** The modifier a click is held with to add a caret on {@code platform}. */
  public Modifier addsCaret(Platform platform) {
    return multiCursor == MultiCursor.ALT ? Modifier.ALT : platform.command();
  }

  /** The modifier held to follow a link on {@code platform}: whichever key does not add a caret. */
  public Modifier followsLinks(Platform platform) {
    return multiCursor == MultiCursor.ALT ? platform.command() : Modifier.ALT;
  }
}
