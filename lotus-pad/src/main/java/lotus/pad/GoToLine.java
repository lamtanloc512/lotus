package lotus.pad;

import java.math.BigInteger;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.api.Position;

/**
 * Go to Line's rule, pure: what a typed {@code line} or {@code line:column} means in a document. Lines and
 * columns count from 1 as the status bar shows them; a number past the end goes to the end, and 0 or a negative
 * number to 1. Text that is not a place gives nothing.
 */
final class GoToLine {

    private static final Pattern PLACE = Pattern.compile("(-?\\d+)(?::(-?\\d+))?");

    private GoToLine() {
    }

    /**
     * The place {@code input} names in {@code text}: its line and column, and the index of that character.
     *
     * @param input what the user typed, such as {@code 42} or {@code 42:7}
     * @param text  the document
     * @return the place, or empty when {@code input} is not a number or number:number
     */
    static Optional<Position> target(String input, String text) {
        var m = PLACE.matcher(input.strip());
        if (!m.matches()) {
            return Optional.empty();
        }
        int line = clamp(m.group(1), 1, lineCount(text));
        int start = lineStart(text, line);
        int end = lineEnd(text, start);
        int column = m.group(2) == null ? 1 : clamp(m.group(2), 1, end - start + 1);
        return Optional.of(new Position(line, column, start + column - 1, 0));
    }

    /** How many lines the text has: one more than its line breaks. */
    static int lineCount(String text) {
        int n = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                n++;
            }
        }
        return n;
    }

    /** The index where the 1-based {@code line} starts. */
    static int lineStart(String text, int line) {
        int at = 0;
        for (int l = 1; l < line; l++) {
            int nl = text.indexOf('\n', at);
            if (nl < 0) {
                return text.length();
            }
            at = nl + 1;
        }
        return at;
    }

    /** The index of the line break that ends the line starting at {@code start}, or the text's end. */
    private static int lineEnd(String text, int start) {
        int nl = text.indexOf('\n', start);
        return nl < 0 ? text.length() : nl;
    }

    /** The number in {@code digits}, held into {@code [min, max]}: a huge typed number is still a number. */
    private static int clamp(String digits, int min, int max) {
        var n = new BigInteger(digits);
        return n.max(BigInteger.valueOf(min)).min(BigInteger.valueOf(max)).intValue();
    }
}
