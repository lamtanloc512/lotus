package lotus.core.vt;

/**
 * One cell as a reader sees it. A blank cell is {@code " "}. A wide character takes two cells: the first
 * holds the text with {@code width} 2, the second is empty text with {@code width} 0. Combining marks are
 * part of the text of the cell they follow. A value.
 */
public record Cell(String text, Attrs attrs, int width) {

    public static final Cell BLANK = new Cell(" ", Attrs.PLAIN, 1);
}
