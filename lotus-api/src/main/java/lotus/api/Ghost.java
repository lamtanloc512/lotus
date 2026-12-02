package lotus.api;

import java.util.Objects;

/**
 * Text an editor shows but does not hold, as code editors show a predicted completion: faint, after the caret,
 * until the program puts it in the text or takes it away. It is drawn only: it is not part of the value, the caret
 * never enters it, and clicks and selections ignore it. Value type.
 *
 * <p>It is one line, drawn at {@code at}'s place on its line, or after the line's last character when text that is
 * not blank follows {@code at}, so it never covers the text. An index past the text shows nothing.
 *
 * @param at    where the text would go
 * @param text  what is shown: one line, without a line break
 * @param color its colour
 */
public record Ghost(int at, String text, Color color) {
    public Ghost {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(color, "color");
        if (at < 0) {
            throw new IllegalArgumentException("negative index: " + at);
        }
        if (text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("a ghost is one line");
        }
    }
}
