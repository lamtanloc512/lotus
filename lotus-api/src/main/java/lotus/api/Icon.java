package lotus.api;

import java.util.List;
import java.util.Objects;

/**
 * A line icon as vector data: SVG path strings in a square {@code viewBox}, stroked (not filled) with round
 * caps and joins, as Lucide and Feather icons are drawn. Shown with {@code ui.icon(icon)}, sized and coloured
 * by its node's style. Value type.
 *
 * @param name        a name for dumps and tests, such as {@code folder}
 * @param viewBox     the side of the square the paths are drawn in (24 for Lucide)
 * @param strokeWidth the line width in viewBox units (2 for Lucide)
 * @param paths       SVG path data ({@code d} attributes), drawn in order
 */
public record Icon(String name, float viewBox, float strokeWidth, List<String> paths) {

    /**
     * @throws IllegalArgumentException if the view box or stroke is not positive, or there is no path
     */
    public Icon {
        Objects.requireNonNull(name, "name");
        paths = List.copyOf(paths);
        if (!(viewBox > 0) || !(strokeWidth > 0) || paths.isEmpty()) {
            throw new IllegalArgumentException("an icon needs a positive view box and stroke and a path: " + name);
        }
    }

    /** A 24-unit icon stroked 2 units wide, as Lucide draws them. */
    public static Icon lucide(String name, String... paths) {
        return new Icon(name, 24, 2, List.of(paths));
    }
}
