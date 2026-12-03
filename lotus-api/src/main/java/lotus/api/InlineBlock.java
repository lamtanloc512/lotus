package lotus.api;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Rows an editor shows between two lines of its text that are not part of the text, as editors show the lines a
 * change removed: read-only, with no line numbers, never holding the caret, and left out of a selection and of
 * what it copies. Each of {@code lines} is one row, cut where the editor ends, or wrapped as the editor wraps its
 * own lines; a block with actions and no lines still has one row, for them. The actions are small buttons at the
 * right end of the block's first row, over its text; pressing one sends its message. They show always, or only
 * while the pointer is on the block or on the {@code follows} lines after it (the lines it is about), unless
 * {@code always}. Value type.
 *
 * <p>A block above a line that a fold hides is not shown; the rows of a line that wraps stay together below it.
 *
 * @param line        the line it is shown above, from 0; the line count puts it after the last line
 * @param lines       the text of its rows
 * @param style       its rows' background, and their text colour; with no colour, the editor's highlighter colours
 *                    the rows as code of its language, starting afresh at the block's first row
 * @param actions     its buttons, left to right
 * @param actionStyle the buttons' look: the bar's background and border, the labels' colour, and a {@link Style#hover}
 *                    background for the button under the pointer
 * @param follows     how many lines after the block it is about: its buttons show while the pointer is on them too
 * @param always      its buttons show whatever the pointer does
 * @param <M>         the message type
 */
public record InlineBlock<M>(int line, List<String> lines, Style style, List<Action<M>> actions, Style actionStyle,
                             int follows, boolean always) {
    public InlineBlock {
        if (follows < 0) {
            throw new IllegalArgumentException("follows " + follows);
        }
        lines = List.copyOf(lines);
        actions = List.copyOf(actions);
        Objects.requireNonNull(style, "style");
        Objects.requireNonNull(actionStyle, "actionStyle");
        if (line < 0) {
            throw new IllegalArgumentException("line " + line);
        }
        for (var l : lines) {
            if (l.indexOf('\n') >= 0) {
                throw new IllegalArgumentException("a row holds one line: " + l);
            }
        }
    }

    /** A block of {@code lines} above {@code line}, in {@code style}, with no buttons. */
    public static <M> InlineBlock<M> of(int line, List<String> lines, Style style) {
        return new InlineBlock<>(line, lines, style, List.of(), Style.empty(), 0, true);
    }

    /** This block with {@code actions} drawn in {@code look}, always shown. */
    public InlineBlock<M> actions(List<Action<M>> actions, Style look) {
        return new InlineBlock<>(line, lines, style, actions, look, follows, always);
    }

    /**
     * This block with its buttons shown only while the pointer is on it or on the {@code follows} lines after it,
     * or whatever the pointer does when {@code always}.
     */
    public InlineBlock<M> onHover(int follows, boolean always) {
        return new InlineBlock<>(line, lines, style, actions, actionStyle, follows, always);
    }

    /** How many rows it takes: one per line, and one for its buttons when it has buttons and no lines. */
    public int rows() {
        return Math.max(lines.size(), actions.isEmpty() ? 0 : 1);
    }

    /**
     * A button of a block: its picture when it has one, else its label.
     *
     * @param icon    its picture, if it has one
     * @param label   what it says, or for a picture what it does (the tree dump names it so); never empty
     * @param message what a press sends
     * @param <M>     the message type
     */
    public record Action<M>(Optional<Icon> icon, String label, M message) {
        public Action {
            Objects.requireNonNull(icon, "icon");
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(message, "message");
            if (label.isBlank()) {
                throw new IllegalArgumentException("a button needs a label");
            }
        }

        /** A button with a label. */
        public static <M> Action<M> of(String label, M message) {
            return new Action<>(Optional.empty(), label, message);
        }

        /** A button that shows {@code icon}; {@code name} says what it does. */
        public static <M> Action<M> icon(Icon icon, String name, M message) {
            return new Action<>(Optional.of(icon), name, message);
        }
    }
}
