package lotus.api;

import java.util.Objects;

/**
 * Text an editor draws inside a line that is not part of its text, as code editors show a parameter's name or an
 * inferred type: drawn before the character at {@code at}, after a caret there, and pushing what follows it to the
 * right. It holds no index: the caret steps over it, a press on it lands at {@code at}, a selection and a copy are
 * of the text alone, and a wrapped line counts its width. Value type.
 *
 * <p>An index past the text shows nothing, and so does an inlay on a row too long to shape (more than a thousand
 * characters) or on a line while an input method composes on it.
 *
 * @param at    the index it stands before
 * @param text  what is drawn: one line, without a tab or a line break
 * @param look  its colour, weight and slant, and its background, drawn as a pill behind the text
 * @param left  whether a space's width is kept free before it, outside the pill
 * @param right whether a space's width is kept free after it
 */
public record Inlay(int at, String text, Style look, boolean left, boolean right) {
    public Inlay {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(look, "look");
        if (at < 0) {
            throw new IllegalArgumentException("negative index: " + at);
        }
        if (text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0 || text.indexOf('\t') >= 0) {
            throw new IllegalArgumentException("an inlay is one line without tabs: " + text);
        }
    }

    /** An inlay with no room kept around it. */
    public static Inlay of(int at, String text, Style look) {
        return new Inlay(at, text, look, false, false);
    }

    /** How many display columns it takes: its text and the spaces kept around it. */
    public int columns() {
        return text.length() + (left ? 1 : 0) + (right ? 1 : 0);
    }
}
