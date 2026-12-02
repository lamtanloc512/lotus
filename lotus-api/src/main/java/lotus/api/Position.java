package lotus.api;

/**
 * Where a caret stands in an editor, as people count: line and column from 1, columns in characters with
 * tabs expanded. Value type.
 *
 * @param line      the line, from 1
 * @param column    the column, from 1
 * @param index     the UTF-16 index in the text
 * @param selected  how many UTF-16 units are selected (0 for a bare caret)
 */
public record Position(int line, int column, int index, int selected) {
}
