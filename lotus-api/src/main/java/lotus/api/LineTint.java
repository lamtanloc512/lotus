package lotus.api;

import java.util.Objects;

/**
 * Whole lines of an editor drawn on a background of their own, across the text area from the gutter to the right
 * edge, as editors show the lines a change added. It is drawn only: it moves nothing and takes no input. The program
 * chooses the colour (a theme's, at low alpha); lines past the text show nothing. Value type.
 *
 * @param from  the first line tinted, from 0
 * @param to    the line after the last one tinted
 * @param color the background's colour
 */
public record LineTint(int from, int to, Color color) {
    public LineTint {
        Objects.requireNonNull(color, "color");
        if (from < 0 || to < from) {
            throw new IllegalArgumentException("not a line range: " + from + ".." + to);
        }
    }
}
