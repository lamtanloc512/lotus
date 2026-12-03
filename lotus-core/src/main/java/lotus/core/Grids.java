package lotus.core;

import lotus.api.Node;

/**
 * Where a {@link Node.Grid}'s cells are: the size of one cell in its font, the cells its box holds, and the cell
 * under a point. Pure; shared by layout, the input machine and the painter, so they agree to the pixel.
 */
public final class Grids {

    private Grids() {
    }

    /**
     * The size of one cell.
     *
     * @param width  a character's advance in the grid's font: a tenth of ten capitals, so rounding does not add up
     * @param height a line's height
     */
    public record Metrics(float width, float height) {
    }

    /** One cell of {@code grid}'s font, measured by {@code text}. */
    public static Metrics metrics(Node.Grid<?> grid, TextMeasurer text) {
        var spec = TextSpec.of(grid.style()).singleLine();
        float w = text.measure("MMMMMMMMMM", spec, Float.POSITIVE_INFINITY).width() / 10f;
        float h = text.measure("M", spec, Float.POSITIVE_INFINITY).height();
        return new Metrics(Math.max(w, 1f), Math.max(h, 1f));
    }

    /** The part of {@code bounds} the cells fill: inside the grid's padding. */
    public static Rect content(Node.Grid<?> grid, Rect bounds) {
        return grid.style().padding().map(bounds::inset).orElse(bounds);
    }

    /** The whole cells {@code bounds} holds, (columns, rows), at least 1 by 1. */
    public static int[] capacity(Node.Grid<?> grid, Rect bounds, Metrics m) {
        var inner = content(grid, bounds);
        return new int[] {Math.max(1, (int) Math.floor(inner.width() / m.width() + 1e-3)),
                Math.max(1, (int) Math.floor(inner.height() / m.height() + 1e-3))};
    }

    /** The cell under {@code p}, (row, column), clamped into the grid's cells. */
    public static int[] cellAt(Node.Grid<?> grid, Rect bounds, Metrics m, Point p) {
        var inner = content(grid, bounds);
        int column = (int) Math.floor((p.x() - inner.x()) / m.width());
        int row = (int) Math.floor((p.y() - inner.y()) / m.height());
        return new int[] {Math.clamp(row, 0, grid.cells().rows() - 1), Math.clamp(column, 0, grid.cells().columns() - 1)};
    }
}
