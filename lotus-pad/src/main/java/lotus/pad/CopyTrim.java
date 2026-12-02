package lotus.pad;

import java.util.ArrayList;

/**
 * What Copy and Trim puts on the clipboard: lines of code taken out of their nesting, ready to paste anywhere.
 * Pure.
 *
 * <p>Laws ({@code CopyTrimLawsTest}):
 * <ul>
 *   <li>no line of the result ends in white space (a line's own {@code \r} before its break is the break, not
 *       white space, and stays);</li>
 *   <li>when there is any non-blank line, at least one starts in column 0;</li>
 *   <li>the non-blank lines keep their indentation relative to each other, and their text after it;</li>
 *   <li>text that has no indentation and no trailing white space comes back as it was;</li>
 *   <li>it is idempotent: trimming a trimmed text changes nothing.</li>
 * </ul>
 */
final class CopyTrim {

    private CopyTrim() {
    }

    /**
     * {@code text} without the white space at the ends of its lines, and without the indentation every non-blank line
     * has in common: as many characters are taken off the start of each non-blank line as the least indented one has
     * of white space. Blank lines become empty. Line breaks stay as they are.
     */
    static String of(String text) {
        var lines = text.split("\n", -1);
        var bodies = new ArrayList<String>(lines.length);
        var ends = new ArrayList<String>(lines.length);
        int margin = Integer.MAX_VALUE;
        for (var line : lines) {
            boolean cr = line.endsWith("\r");
            var body = (cr ? line.substring(0, line.length() - 1) : line).stripTrailing();
            bodies.add(body);
            ends.add(cr ? "\r" : "");
            if (!body.isEmpty()) {
                margin = Math.min(margin, indentation(body));
            }
        }
        var out = new StringBuilder(text.length());
        for (int i = 0; i < bodies.size(); i++) {
            var body = bodies.get(i);
            out.append(body.isEmpty() ? "" : body.substring(margin)).append(ends.get(i));
            if (i < bodies.size() - 1) {
                out.append('\n');
            }
        }
        return out.toString();
    }

    /** How many characters of white space start {@code line}, which is not blank. */
    static int indentation(String line) {
        int n = 0;
        while (n < line.length() && Character.isWhitespace(line.charAt(n))) {
            n++;
        }
        return n;
    }
}
