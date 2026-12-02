package lotus.api;

import java.util.Objects;

/**
 * A thin bar in an editor's line-number gutter beside a run of lines, as editors show what changed against a
 * saved version: green for added lines, blue for changed ones, a small mark where lines were removed. The
 * program chooses the colour, so a theme decides how a change looks; the editor only draws. Value type.
 *
 * <p>Lines count from 0, as the editor's text splits at {@code \n}. A range covers lines {@code from} to
 * {@code to} (excluded). An empty range ({@code from == to}) is a point between line {@code from - 1} and line
 * {@code from}: lines were removed there. Marks past the text's last line are ignored; an editor without line
 * numbers draws none.
 *
 * @param from  the first line covered, or the line below the point
 * @param to    the line after the last one covered; {@code from} for a point
 * @param color the bar's colour
 */
public record GutterMark(int from, int to, Color color) {
    public GutterMark {
        Objects.requireNonNull(color, "color");
        if (from < 0 || to < from) {
            throw new IllegalArgumentException("not a line range: " + from + ".." + to);
        }
    }

    /** Whether the mark sits between two lines instead of covering lines. */
    public boolean point() {
        return from == to;
    }
}
