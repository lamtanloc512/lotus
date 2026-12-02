package lotus.api;

import java.util.List;
import java.util.Objects;

/**
 * An icon as vector data: SVG path strings in a square {@code viewBox}, stroked with round caps and joins as
 * Lucide and Feather icons are drawn, or filled when {@code strokeWidth} is 0, as Codicons are (even-odd: a shape inside another cuts a hole). Shown with {@code ui.icon(icon)}, sized and coloured
 * by its node's style. Value type.
 *
 * @param name        a name for dumps and tests, such as {@code folder}
 * @param viewBox     the side of the square the paths are drawn in (24 for Lucide)
 * @param strokeWidth the line width in viewBox units (2 for Lucide), or 0 for paths that are filled
 * @param paths       SVG path data ({@code d} attributes), drawn in order
 * @param crop        the empty margin inside the view box that is not shown, on each side: the icon's size is the
 *                    square between {@code crop} and {@code viewBox - crop} (0 for most sets)
 */
public record Icon(String name, float viewBox, float strokeWidth, List<String> paths, float crop) {

    /** An icon shown with its whole view box. */
    public Icon(String name, float viewBox, float strokeWidth, List<String> paths) {
        this(name, viewBox, strokeWidth, paths, 0);
    }

    /** This icon without {@code margin} units of its view box on each side. */
    public Icon cropped(float margin) {
        return new Icon(name, viewBox, strokeWidth, paths, margin);
    }

    /**
     * @throws IllegalArgumentException if the view box is not positive, the stroke is negative, or there is no path
     */
    public Icon {
        Objects.requireNonNull(name, "name");
        paths = List.copyOf(paths);
        if (!(viewBox > 0) || !(strokeWidth >= 0) || paths.isEmpty() || !(crop >= 0) || !(crop * 2 < viewBox)) {
            throw new IllegalArgumentException("an icon needs a positive view box, a stroke of 0 or more and a path: " + name);
        }
    }

    /** An icon whose paths are filled, in a square of {@code viewBox} units. */
    public static Icon filled(String name, float viewBox, String... paths) {
        return new Icon(name, viewBox, 0, List.of(paths));
    }

    /** Whether the paths are filled rather than stroked. */
    public boolean filled() {
        return strokeWidth == 0;
    }

    /** A 24-unit icon stroked 2 units wide, as Lucide draws them. */
    public static Icon lucide(String name, String... paths) {
        return new Icon(name, 24, 2, List.of(paths));
    }
}
