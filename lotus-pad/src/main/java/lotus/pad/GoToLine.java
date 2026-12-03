package lotus.pad;

import java.math.BigInteger;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.api.Indent;
import lotus.api.Position;

/**
 * Go to Line's rule, pure: what a typed {@code line} or {@code line:column} means in a document. Lines and
 * columns count from 1 as the status bar shows them: a column is a display column, with tabs advancing to the next
 * multiple of {@link Indent#TAB_COLUMNS}. A column inside a tab's width goes to that tab. A number past the end
 * goes to the end, and 0 or a negative number to 1. Text that is not a place gives nothing.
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
    static Optional<Position> target(String input, CharSequence text) {
        var m = PLACE.matcher(input.strip());
        if (!m.matches()) {
            return Optional.empty();
        }
        int line = clamp(m.group(1), 1, lineCount(text));
        int start = lineStart(text, line);
        int end = lineEnd(text, start);
        if (m.group(2) == null) {
            return Optional.of(new Position(line, 1, start, 0));
        }
        int wanted = clamp(m.group(2), 1, Integer.MAX_VALUE) - 1;
        int col = 0;
        int k = start;
        while (k < end) {
            int cp = Character.codePointAt(text, k);
            int next = col + width(cp, col);
            if (next > wanted) {
                break;
            }
            col = next;
            k += Character.charCount(cp);
        }
        return Optional.of(new Position(line, col + 1, k, 0));
    }

    /** The display columns one code point takes when it starts at display column {@code col}. */
    private static int width(int codePoint, int col) {
        return codePoint == '\t' ? Indent.TAB_COLUMNS - col % Indent.TAB_COLUMNS : 1;
    }

    /** How many lines the text has: one more than its line breaks. */
    static int lineCount(CharSequence text) {
        int n = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                n++;
            }
        }
        return n;
    }

    /** The index where the 1-based {@code line} starts. */
    static int lineStart(CharSequence text, int line) {
        int at = 0;
        for (int l = 1; l < line; l++) {
            int nl = Chars.indexOf(text, '\n', at);
            if (nl < 0) {
                return text.length();
            }
            at = nl + 1;
        }
        return at;
    }

    /** The index of the line break that ends the line starting at {@code start}, or the text's end. */
    private static int lineEnd(CharSequence text, int start) {
        int nl = Chars.indexOf(text, '\n', start);
        return nl < 0 ? text.length() : nl;
    }

    /** The number in {@code digits}, held into {@code [min, max]}: a huge typed number is still a number. */
    private static int clamp(String digits, int min, int max) {
        var n = new BigInteger(digits);
        return n.max(BigInteger.valueOf(min)).min(BigInteger.valueOf(max)).intValue();
    }
}
