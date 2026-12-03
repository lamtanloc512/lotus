package lotus.api;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What a {@link Node.Grid} shows: a grid of character cells, each row a list of styled runs placed by column, and a
 * cursor. A terminal's screen, as the program draws it; the runtime knows nothing of terminals.
 *
 * <p>Value type. A run sits at a column and covers {@code width} cells: one cell per character, two for a wide one
 * (East Asian wide, emoji), so a row of runs lines up on the grid whatever the font's own advances are. Runs in a
 * row are in column order and do not overlap; cells no run covers show the grid's background.
 *
 * @param columns the grid's width in cells, at least 1
 * @param rows    the grid's height in cells, at least 1; {@code lines} may hold fewer (the rest are empty)
 * @param lines   the rows from the top, at most {@code rows}
 * @param cursor  where the cursor is drawn, if anywhere
 */
public record Cells(int columns, int rows, List<Line> lines, Optional<Cursor> cursor) {

    /**
     * @throws IllegalArgumentException if a size is below 1, there are more lines than rows, a run leaves the grid,
     *                                  or the cursor is outside it
     */
    public Cells {
        if (columns < 1 || rows < 1) {
            throw new IllegalArgumentException("A grid has at least one cell, not " + columns + "x" + rows);
        }
        lines = List.copyOf(lines);
        Objects.requireNonNull(cursor, "cursor");
        if (lines.size() > rows) {
            throw new IllegalArgumentException(lines.size() + " lines in a grid of " + rows + " rows");
        }
        for (var line : lines) {
            if (!line.runs().isEmpty() && line.runs().getLast().end() > columns) {
                throw new IllegalArgumentException("A run ends at column " + line.runs().getLast().end()
                        + " in a grid of " + columns + " columns");
            }
        }
        cursor.ifPresent(c -> {
            if (c.row() >= rows || c.column() >= columns) {
                throw new IllegalArgumentException("The cursor at " + c.row() + "," + c.column() + " is outside "
                        + columns + "x" + rows);
            }
        });
    }

    /** An empty grid of {@code columns} by {@code rows}, with no cursor. */
    public static Cells blank(int columns, int rows) {
        return new Cells(columns, rows, List.of(), Optional.empty());
    }

    /** The text of row {@code row}, with spaces for the cells no run covers and none at its end. */
    public String text(int row) {
        if (row >= lines.size()) {
            return "";
        }
        var out = new StringBuilder();
        int at = 0;
        for (var run : lines.get(row).runs()) {
            out.repeat(' ', run.column() - at).append(run.text());
            at = run.end();
        }
        return out.toString().stripTrailing();
    }

    /**
     * One row: its runs in column order, never overlapping.
     *
     * @param runs the runs
     */
    public record Line(List<Run> runs) {

        /** A row with nothing in it. */
        public static final Line EMPTY = new Line(List.of());

        /**
         * @throws IllegalArgumentException if two runs overlap or are out of order
         */
        public Line {
            runs = List.copyOf(runs);
            int at = 0;
            for (var run : runs) {
                if (run.column() < at) {
                    throw new IllegalArgumentException("A run at column " + run.column() + " overlaps the one before,"
                            + " which ends at " + at);
                }
                at = run.end();
            }
        }
    }

    /**
     * Characters with one look, from {@code column}, covering {@code width} cells.
     *
     * @param column the first cell, from 0
     * @param text   the characters
     * @param width  the cells they cover: their count, or twice that for wide characters; at least 1
     * @param look   how they are drawn
     */
    public record Run(int column, String text, int width, Look look) {

        /**
         * @throws IllegalArgumentException if the column is negative, the width below 1 or the text empty
         */
        public Run {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(look, "look");
            if (column < 0 || width < 1 || text.isEmpty()) {
                throw new IllegalArgumentException("A run needs a column of 0 or more, a width of 1 or more and"
                        + " some text: " + column + ", " + width + ", '" + text + "'");
            }
        }

        /** The first column after this run. */
        public int end() {
            return column + width;
        }
    }

    /**
     * How a run is drawn. Inverse, faint and hidden text are the program's to resolve into these colours.
     *
     * @param foreground the characters' colour
     * @param background the cells' colour, or the grid's own
     * @param bold       a bold face
     * @param italic     an italic face
     * @param underline  a line under the cells
     * @param strike     a line through the cells
     */
    public record Look(Color foreground, Optional<Color> background, boolean bold, boolean italic, boolean underline,
                       boolean strike) {
        public Look {
            Objects.requireNonNull(foreground, "foreground");
            Objects.requireNonNull(background, "background");
        }

        /** Plain characters in {@code foreground} on the grid's background. */
        public static Look of(Color foreground) {
            return new Look(foreground, Optional.empty(), false, false, false, false);
        }
    }

    /**
     * The cursor.
     *
     * @param row    its row, from 0
     * @param column its column, from 0
     * @param shape  how it is drawn
     * @param color  its colour; a block shows the character under it in the grid's background colour
     */
    public record Cursor(int row, int column, Shape shape, Color color) {

        /**
         * How the cursor is drawn: a filled cell, a bar before the cell, a line under it, or the cell's outline (a
         * terminal that does not have the keyboard).
         */
        public enum Shape {
            BLOCK, BAR, UNDERLINE, HOLLOW
        }

        /**
         * @throws IllegalArgumentException if the row or column is negative
         */
        public Cursor {
            Objects.requireNonNull(shape, "shape");
            Objects.requireNonNull(color, "color");
            if (row < 0 || column < 0) {
                throw new IllegalArgumentException("The cursor is at row and column 0 or more, not " + row + "," + column);
            }
        }
    }

    /**
     * What the pointer did on a grid, in cells. Value; closed set.
     */
    public sealed interface Mouse permits Mouse.Press, Mouse.Drag, Mouse.Release, Mouse.Wheel {

        /** The row under the pointer, from 0, within the grid. */
        int row();

        /** The column under the pointer, from 0, within the grid. */
        int column();

        /**
         * The primary button went down.
         *
         * @param clicks    1, or 2 and 3 for a double and a triple click
         * @param modifiers the keys held
         */
        record Press(int row, int column, int clicks, java.util.Set<Modifier> modifiers) implements Mouse {
            public Press {
                modifiers = java.util.Set.copyOf(modifiers);
            }
        }

        /** The pointer moved with the button down that went down on this grid; it is clamped into the grid. */
        record Drag(int row, int column) implements Mouse {
        }

        /** The button came up after a press on this grid. */
        record Release(int row, int column) implements Mouse {
        }

        /**
         * The wheel turned over the grid.
         *
         * @param lines rows to scroll, in fractions for a trackpad's small steps (the program adds them up):
         *              negative towards the top (earlier output), positive towards the bottom
         */
        record Wheel(int row, int column, float lines) implements Mouse {
        }
    }
}
