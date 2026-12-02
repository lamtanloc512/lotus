package lotus.api;

import java.util.Objects;

/**
 * A wavy line under a range of an editor's text, as editors mark problems: red for an error, amber for a
 * warning. Value type.
 *
 * @param range the text it underlines, in UTF-16 indices
 * @param color its colour
 */
public record Squiggle(TextRange range, Color color) {
    public Squiggle {
        Objects.requireNonNull(range, "range");
        Objects.requireNonNull(color, "color");
    }
}
