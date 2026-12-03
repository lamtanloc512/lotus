package lotus.agent;

import java.util.Locale;

/**
 * How much of a tool's output a session keeps. A command can print tens of megabytes; the model has read what it
 * printed, but the transcript, the file the session is saved in (written whole at the end of every turn) and every
 * frame that draws it must not carry that. A longer output keeps its head and its tail with a line between them that
 * says how much was cut.
 *
 * <p>Pure. Laws ({@code OutputCapLawsTest}): the result is never longer than {@link #LIMIT}; capping is idempotent;
 * a text within the limit is returned as it is; a longer one keeps the start and the end of the original and says
 * how many characters and lines are gone.
 */
public final class OutputCap {

    private OutputCap() {
    }

    /** The most characters a kept output has: 64 K, marker included. */
    public static final int LIMIT = 64 * 1024;

    /** Room for the marker, which is never longer than this. */
    private static final int MARKER = 120;

    /** {@code text} as the session keeps it: itself when it fits, else its head and tail with a marker between. */
    public static String of(String text) {
        if (text.length() <= LIMIT) {
            return text;
        }
        int keep = (LIMIT - MARKER) / 2;
        int headEnd = lineEnd(text, keep);
        int tailStart = lineStart(text, text.length() - keep);
        var cut = text.substring(headEnd, tailStart);
        var marker = "\n… " + lines(cut) + " lines (" + size(cut.length()) + ") cut …\n";
        return text.substring(0, headEnd) + marker + text.substring(tailStart);
    }

    /** The end of the head: the last line break in the final quarter of {@code keep}, else {@code keep}, never inside a surrogate pair. */
    private static int lineEnd(String text, int keep) {
        int at = text.lastIndexOf('\n', keep - 1);
        if (at >= keep - keep / 4) {
            return at;
        }
        return Character.isHighSurrogate(text.charAt(keep - 1)) ? keep - 1 : keep;
    }

    /** The start of the tail: just after the first line break in the first quarter of it, else {@code from}. */
    private static int lineStart(String text, int from) {
        int at = text.indexOf('\n', from);
        if (at >= 0 && at < from + (text.length() - from) / 4) {
            return at + 1;
        }
        return Character.isLowSurrogate(text.charAt(from)) ? from + 1 : from;
    }

    private static long lines(String cut) {
        return cut.chars().filter(c -> c == '\n').count() + 1;
    }

    private static String size(int chars) {
        if (chars < 10_000) {
            return chars + " characters";
        }
        return chars < 1_048_576 ? chars / 1024 + " KB" : String.format(Locale.ROOT, "%.1f MB", chars / 1_048_576.0);
    }
}
