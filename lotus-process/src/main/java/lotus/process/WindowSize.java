package lotus.process;

/**
 * A terminal's size in character cells. Each side is 1 to 65535, the range of the kernel's {@code winsize},
 * which holds unsigned 16-bit numbers. Value.
 *
 * @param columns the width in cells
 * @param rows    the height in cells
 */
public record WindowSize(int columns, int rows) {

    private static final int MAX = 0xffff;

    /**
     * @throws IllegalArgumentException if a side is outside 1 to 65535
     */
    public WindowSize {
        if (columns < 1 || columns > MAX || rows < 1 || rows > MAX) {
            throw new IllegalArgumentException(
                    "A window size needs 1 to " + MAX + " columns and rows, not " + columns + " x " + rows);
        }
    }
}
