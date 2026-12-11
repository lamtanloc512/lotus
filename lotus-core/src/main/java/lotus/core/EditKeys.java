package lotus.core;

import static lotus.core.TextEdit.Direction.BACKWARD;
import static lotus.core.TextEdit.Direction.FORWARD;
import static lotus.core.TextEdit.Unit.CHARACTER;
import static lotus.core.TextEdit.Unit.LINE;
import static lotus.core.TextEdit.Unit.WORD;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lotus.api.KeyCode;
import lotus.api.Keystroke;
import lotus.api.Modifier;
import lotus.api.Platform;

/**
 * The editing shortcuts of a single-line text field, as each desktop has them. Pure lookup.
 *
 * <table>
 *   <caption>Shortcuts</caption>
 *   <tr><th></th><th>macOS</th><th>Windows, Linux</th></tr>
 *   <tr><td>character</td><td>← →, ⌃B ⌃F</td><td>← →</td></tr>
 *   <tr><td>word</td><td>⌥← ⌥→</td><td>Ctrl+← Ctrl+→</td></tr>
 *   <tr><td>line start / end</td><td>⌘← ⌘→, ↑ ↓, Home End, ⌃A ⌃E</td><td>Home End, ↑ ↓</td></tr>
 *   <tr><td>delete</td><td>⌫ ⌦, ⌥⌫ ⌥⌦ (word), ⌘⌫ (to start), ⌃H ⌃D, ⌃K (to end)</td>
 *       <td>Backspace Del, Ctrl+Backspace Ctrl+Del (word)</td></tr>
 *   <tr><td>select all, copy, cut, paste</td><td>⌘A ⌘C ⌘X ⌘V</td>
 *       <td>Ctrl+A Ctrl+C Ctrl+X Ctrl+V, Ctrl+Insert, Shift+Del, Shift+Insert</td></tr>
 * </table>
 *
 * Shift with any move extends the selection.
 */
public final class EditKeys {

  private EditKeys() {}

  /** What a key does to a text field. */
  public sealed interface Command
      permits Move,
          Delete,
          SelectAll,
          Copy,
          Cut,
          Paste,
          MoveLines,
          Newline,
          Indent,
          Outdent,
          Undo,
          Redo,
          MoveLine,
          DuplicateLines,
          DeleteLines,
          JoinLines,
          GoToBracket,
          ToggleComment,
          AddNextMatch,
          SelectAllMatches,
          AddCaret,
          Fold,
          SelectLine,
          NewlineBelow,
          NewlineAbove,
          IndentLines,
          ExpandSelection,
          ShrinkSelection {}

  /**
   * Grows every selection to the next range around it by the language's syntax (ADR 0120): ⌃⇧⌘→ on
   * macOS, Shift+Alt+→ elsewhere.
   */
  public record ExpandSelection() implements Command {}

  /**
   * Gives every selection back the range it had before the last {@link ExpandSelection}: ⌃⇧⌘← on
   * macOS, Shift+Alt+← elsewhere.
   */
  public record ShrinkSelection() implements Command {}

  /** Selects the caret's lines with their line break; again, one more line: ⌘L (Ctrl+L). */
  public record SelectLine() implements Command {}

  /**
   * A new line below the caret's line, at its indent: ⌘↩ (Ctrl+Enter where the inline assist does
   * not have it).
   */
  public record NewlineBelow() implements Command {}

  /** A new line above the caret's line, at its indent: ⇧⌘↩ (Ctrl+Shift+Enter). */
  public record NewlineAbove() implements Command {}

  /** Indents the caret's lines one level, with or without a selection: ⌘] (Ctrl+]). */
  public record IndentLines() implements Command {}

  /**
   * Moves the caret {@code lines} lines down (negative: up), or that many pages when {@code pages}.
   */
  public record MoveLines(int lines, boolean pages, boolean extend) implements Command {}

  /** A line break that keeps the indent. */
  public record Newline() implements Command {}

  /** Tab: indent the selected lines, or insert a tab. */
  public record Indent() implements Command {}

  /** Shift-Tab: outdent the selected lines. */
  public record Outdent() implements Command {}

  /** Undo the last edit. */
  public record Undo() implements Command {}

  /** Moves the selected lines one line down, or up when not {@code down}. */
  public record MoveLine(boolean down) implements Command {}

  /** Copies the selected lines above them, or below them when {@code down}. */
  public record DuplicateLines(boolean down) implements Command {}

  /** Deletes the selected lines. */
  public record DeleteLines() implements Command {}

  /** Joins the caret's line with the next one. */
  public record JoinLines() implements Command {}

  /** Comments out the selected lines, or takes the comment off. */
  public record ToggleComment() implements Command {}

  /**
   * Selects the next place the selected text (or the word at the caret) stands too: ⌘D (Ctrl+D).
   */
  public record AddNextMatch() implements Command {}

  /**
   * Selects every place the selected text (or the word at the caret) stands: ⇧⌘L (Ctrl+Shift+L).
   */
  public record SelectAllMatches() implements Command {}

  /**
   * Adds a caret on the line below the selections, or above them when not {@code down}: ⌥⌘↓ ⌥⌘↑
   * (Ctrl+Alt).
   */
  public record AddCaret(boolean down) implements Command {}

  /**
   * Folds (task 1.9): closes the fold around the caret's line ({@code all}: every fold), or opens
   * it when not {@code close}. ⌥⌘[ ⌥⌘] (Ctrl+Alt+[ ]), with Shift for all of them.
   */
  public record Fold(boolean close, boolean all) implements Command {}

  /** Moves the caret to the partner of the bracket it touches. */
  public record GoToBracket() implements Command {}

  /** Redo the last undone edit. */
  public record Redo() implements Command {}

  /** Moves the caret; {@code extend} grows the selection. */
  public record Move(TextEdit.Direction direction, TextEdit.Unit unit, boolean extend)
      implements Command {}

  /** Deletes the selection, or else from the caret. */
  public record Delete(TextEdit.Direction direction, TextEdit.Unit unit) implements Command {}

  /** Selects everything. */
  public record SelectAll() implements Command {}

  /** Copies the selection to the clipboard. */
  public record Copy() implements Command {}

  /** Copies the selection to the clipboard and deletes it. */
  public record Cut() implements Command {}

  /** Inserts the clipboard's text. */
  public record Paste() implements Command {}

  /**
   * The command {@code keystroke} stands for in a single-line text field on {@code platform}, if
   * any.
   */
  public static Optional<Command> of(Keystroke keystroke, Platform platform) {
    return of(keystroke, platform, false);
  }

  /**
   * The command {@code keystroke} stands for in a text field on {@code platform}; a {@code
   * multiline} editor adds line moves (↑ ↓ keep the column), pages, the document's edges (⌘↑ ⌘↓,
   * Ctrl+Home/End), Enter, Tab and Shift-Tab, undo (⌘Z, ⇧⌘Z; Ctrl+Z, Ctrl+Y), and the line
   * commands: ⌥↑ ⌥↓ (Alt) move the lines, ⇧⌥↑ ⇧⌥↓ duplicate them, ⇧⌘K (Ctrl+Shift+K) deletes them,
   * and on macOS Ctrl+J joins with the next line, ⌃M (Ctrl+Shift+\\ elsewhere) goes to the partner
   * of the bracket at the caret, ⌘/ (Ctrl+/) toggles the comment on the selected lines, and the
   * selections (task 1.6): ⌘D (Ctrl+D) adds the next match, ⇧⌘L (Ctrl+Shift+L) selects every match,
   * ⌥⌘↑ ⌥⌘↓ (Ctrl+Alt+↑ ↓) add a caret above or below, and ⌃⇧⌘→ ⌃⇧⌘← (Shift+Alt+→ ←) expand and
   * shrink the selections by syntax.
   */
  public static Optional<Command> of(Keystroke keystroke, Platform platform, boolean multiline) {
    if (multiline) {
      var lines = lines(keystroke, platform);
      if (lines != null) {
        return Optional.of(lines);
      }
    }
    return single(keystroke, platform);
  }

  private static Command lines(Keystroke k, Platform platform) {
    boolean shift = k.has(Modifier.SHIFT);
    var m =
        k.modifiers().stream()
            .filter(x -> x != Modifier.SHIFT)
            .collect(Collectors.toUnmodifiableSet());
    boolean none = m.isEmpty();
    boolean cmd = m.equals(Set.of(platform.command()));
    boolean mac = platform == Platform.MAC;
    boolean linux = platform == Platform.LINUX;
    boolean ctrl = m.equals(Set.of(Modifier.CONTROL));
    boolean alt = m.equals(Set.of(Modifier.ALT));
    boolean cmdAlt = m.equals(Set.of(platform.command(), Modifier.ALT));
    boolean ctrlAlt = m.equals(Set.of(Modifier.CONTROL, Modifier.ALT));
    // Expand and Shrink Selection: ⌃⇧⌘→ ⌃⇧⌘← on macOS, Shift+Alt+→ Shift+Alt+← elsewhere
    boolean grow = shift && (mac ? m.equals(Set.of(Modifier.CONTROL, Modifier.META)) : alt);
    // Zed's keys: add a caret is ⌥⌘↑ on macOS, Shift+Alt+↑ on Linux, Ctrl+Alt+↑ on Windows;
    // duplicate a line is
    // ⇧⌥↑ on macOS and Windows, Ctrl+Alt+Shift+↑ on Linux
    boolean addCaret = mac ? cmdAlt && !shift : linux ? alt && shift : ctrlAlt && !shift;
    boolean duplicate = linux ? ctrlAlt && shift : alt && shift;
    boolean move = alt && !shift;
    return switch (k.key()) {
      case UP ->
          addCaret
              ? new AddCaret(false)
              : none
                  ? new MoveLines(-1, false, shift)
                  : cmd && mac
                      ? new Move(BACKWARD, TextEdit.Unit.DOCUMENT, shift)
                      : duplicate ? new DuplicateLines(false) : move ? new MoveLine(false) : null;
      case DOWN ->
          addCaret
              ? new AddCaret(true)
              : none
                  ? new MoveLines(1, false, shift)
                  : cmd && mac
                      ? new Move(FORWARD, TextEdit.Unit.DOCUMENT, shift)
                      : duplicate ? new DuplicateLines(true) : move ? new MoveLine(true) : null;
      case RIGHT -> grow ? new ExpandSelection() : null;
      case LEFT -> grow ? new ShrinkSelection() : null;
      case HOME -> cmd ? new Move(BACKWARD, TextEdit.Unit.DOCUMENT, shift) : null;
      case END -> cmd ? new Move(FORWARD, TextEdit.Unit.DOCUMENT, shift) : null;
      case PAGE_UP -> none ? new MoveLines(-1, true, shift) : null;
      case PAGE_DOWN -> none ? new MoveLines(1, true, shift) : null;
      case ENTER ->
          none
              ? new Newline()
              : cmd && mac
                  ? (shift ? new NewlineAbove() : new NewlineBelow())
                  : cmd && shift
                      ? new NewlineAbove()
                      : null; // Ctrl+Enter is the inline assist's off macOS
      case TAB -> none && !shift ? new Indent() : none ? new Outdent() : null;
      case Z -> cmd ? (shift ? new Redo() : new Undo()) : null;
      case Y -> cmd && !mac && !shift ? new Redo() : null;
      case SLASH -> cmd && !shift ? new ToggleComment() : null;
      case M -> !platform.equals(Platform.WINDOWS) && !shift && ctrl ? new GoToBracket() : null;
      case BACKSLASH -> shift && (mac ? cmd : ctrl) ? new GoToBracket() : null;
      case J ->
          mac ? (!shift && ctrl ? new JoinLines() : null) : shift && ctrl ? new JoinLines() : null;
      case K -> shift && cmd ? new DeleteLines() : null;
      case D -> cmd && !shift ? new AddNextMatch() : null;
      case BRACKET_LEFT ->
          cmdAlt
              ? new Fold(true, shift)
              : !mac && shift && ctrl
                  ? new Fold(true, false)
                  : cmd && !shift ? new Outdent() : null;
      case BRACKET_RIGHT ->
          cmdAlt
              ? new Fold(false, shift)
              : !mac && shift && ctrl
                  ? new Fold(false, false)
                  : cmd && !shift ? new IndentLines() : null;
      case L -> cmd ? (shift ? new SelectAllMatches() : new SelectLine()) : null;
      case N ->
          mac && ctrl
              ? new MoveLines(1, false, shift)
              : mac && m.equals(Set.of(Modifier.META, Modifier.CONTROL)) && !shift
                  ? new AddCaret(true)
                  : null;
      case P ->
          mac && ctrl
              ? new MoveLines(-1, false, shift)
              : mac && m.equals(Set.of(Modifier.META, Modifier.CONTROL)) && !shift
                  ? new AddCaret(false)
                  : null;
      default -> null;
    };
  }

  private static Optional<Command> single(Keystroke keystroke, Platform platform) {
    Objects.requireNonNull(keystroke, "keystroke");
    Objects.requireNonNull(platform, "platform");
    boolean shift = keystroke.has(Modifier.SHIFT);
    var others =
        keystroke.modifiers().stream()
            .filter(m -> m != Modifier.SHIFT)
            .collect(Collectors.toUnmodifiableSet());
    var key = keystroke.key();
    return Optional.ofNullable(
        platform == Platform.MAC ? mac(key, shift, others) : pc(key, shift, others));
  }

  private static Command mac(KeyCode key, boolean shift, Set<Modifier> m) {
    boolean none = m.isEmpty();
    boolean alt = m.equals(Set.of(Modifier.ALT));
    boolean cmd = m.equals(Set.of(Modifier.META));
    boolean ctrl = m.equals(Set.of(Modifier.CONTROL));
    return switch (key) {
      case LEFT ->
          none
              ? new Move(BACKWARD, CHARACTER, shift)
              : alt
                  ? new Move(BACKWARD, WORD, shift)
                  : cmd ? new Move(BACKWARD, LINE, shift) : null;
      case RIGHT ->
          none
              ? new Move(FORWARD, CHARACTER, shift)
              : alt ? new Move(FORWARD, WORD, shift) : cmd ? new Move(FORWARD, LINE, shift) : null;
      case UP, HOME -> none || (cmd && key == KeyCode.UP) ? new Move(BACKWARD, LINE, shift) : null;
      case DOWN, END ->
          none || (cmd && key == KeyCode.DOWN) ? new Move(FORWARD, LINE, shift) : null;
      case BACKSPACE ->
          none
              ? new Delete(BACKWARD, CHARACTER)
              : alt ? new Delete(BACKWARD, WORD) : cmd ? new Delete(BACKWARD, LINE) : null;
      case DELETE -> none ? new Delete(FORWARD, CHARACTER) : alt ? new Delete(FORWARD, WORD) : null;
      case A -> cmd && !shift ? new SelectAll() : ctrl ? new Move(BACKWARD, LINE, shift) : null;
      case E -> ctrl ? new Move(FORWARD, LINE, shift) : null;
      case B -> ctrl ? new Move(BACKWARD, CHARACTER, shift) : null;
      case F -> ctrl ? new Move(FORWARD, CHARACTER, shift) : null;
      case H -> ctrl && !shift ? new Delete(BACKWARD, CHARACTER) : null;
      case D -> ctrl && !shift ? new Delete(FORWARD, CHARACTER) : null;
      case K -> ctrl && !shift ? new Delete(FORWARD, LINE) : null;
      case W -> ctrl && !shift ? new Delete(BACKWARD, WORD) : null;
      case C -> cmd && !shift ? new Copy() : null;
      case X -> cmd && !shift ? new Cut() : null;
      case V -> cmd && !shift ? new Paste() : null;
      default -> null;
    };
  }

  private static Command pc(KeyCode key, boolean shift, Set<Modifier> m) {
    boolean none = m.isEmpty();
    boolean ctrl = m.equals(Set.of(Modifier.CONTROL));
    return switch (key) {
      case LEFT ->
          none
              ? new Move(BACKWARD, CHARACTER, shift)
              : ctrl ? new Move(BACKWARD, WORD, shift) : null;
      case RIGHT ->
          none ? new Move(FORWARD, CHARACTER, shift) : ctrl ? new Move(FORWARD, WORD, shift) : null;
      case HOME, UP -> none ? new Move(BACKWARD, LINE, shift) : null;
      case END, DOWN -> none ? new Move(FORWARD, LINE, shift) : null;
      case BACKSPACE ->
          none ? new Delete(BACKWARD, CHARACTER) : ctrl ? new Delete(BACKWARD, WORD) : null;
      case DELETE ->
          none && shift
              ? new Cut()
              : none ? new Delete(FORWARD, CHARACTER) : ctrl ? new Delete(FORWARD, WORD) : null;
      case INSERT -> ctrl && !shift ? new Copy() : none && shift ? new Paste() : null;
      case A -> ctrl && !shift ? new SelectAll() : null;
      case C -> ctrl && !shift ? new Copy() : null;
      case X -> ctrl && !shift ? new Cut() : null;
      case V -> ctrl && !shift ? new Paste() : null;
      default -> null;
    };
  }
}
