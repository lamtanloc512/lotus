package lotus.api;

import java.util.Objects;

/**
 * A span of an editor's text drawn on a soft background of its own, as code editors tint the name the pointer rests
 * on. It is drawn only: it moves nothing, takes no input and is not part of the value. The program chooses the
 * colour (a theme's, at low alpha); an index past the text shows nothing. Value type.
 *
 * @param range the tinted text indices, the end excluded
 * @param color the background's colour
 */
public record Tint(TextRange range, Color color) {
    public Tint {
        Objects.requireNonNull(range, "range");
        Objects.requireNonNull(color, "color");
    }
}
