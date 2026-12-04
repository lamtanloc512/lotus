package lotus.agent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A text written as its line edits from another text, so a file kept in several versions is held once and then as
 * the lines that changed. Pure functions.
 *
 * <p>A patch is lines: {@code =n} keeps the base's next {@code n} lines, {@code -n} skips them, {@code +n} adds the
 * {@code n} lines after it. Texts are split at every {@code \n}, a last empty line included, so any string comes back
 * exactly, with or without a final line break, with {@code \r} kept in its line.
 *
 * <p>Laws ({@code TextDeltaLawsTest}): {@code apply(base, patch(base, text))} is {@code text} whenever a patch is
 * made; a text against itself is a patch of one keep; {@code apply} never throws and gives {@code null} for a patch
 * that does not fit its base.
 */
final class TextDelta {

    private TextDelta() {
    }

    /** At most this many ints of search state per patch, so a patch of two large, unlike texts stays cheap. */
    private static final long BUDGET = 4_000_000;

    /**
     * The patch from {@code base} to {@code text}, or {@code null} when it would not be shorter than {@code text}
     * by a quarter or the texts differ in too many lines to search.
     */
    static String patch(String base, String text) {
        var a = lines(base);
        var b = lines(text);
        int limit = (int) Math.min(2_000, BUDGET / (2L * (a.size() + b.size()) + 2));
        var diff = Diff.lines(a, b, limit);
        if (diff == null) {
            return null;
        }
        var out = new StringBuilder();
        int run = 0;
        Diff.Kind kind = null;
        var added = new ArrayList<String>();
        for (var line : diff) {
            if (line.kind() != kind) {
                op(out, kind, run, added);
                kind = line.kind();
                run = 0;
                added.clear();
            }
            run++;
            if (kind == Diff.Kind.ADDED) {
                added.add(line.text());
            }
        }
        op(out, kind, run, added);
        if (!out.isEmpty()) {
            out.setLength(out.length() - 1);
        }
        return out.length() * 4L < text.length() * 3L || text.length() < 64 && out.length() < text.length()
                ? out.toString() : null;
    }

    private static void op(StringBuilder out, Diff.Kind kind, int run, List<String> added) {
        if (kind == null || run == 0) {
            return;
        }
        switch (kind) {
            case SAME -> out.append('=').append(run).append('\n');
            case REMOVED -> out.append('-').append(run).append('\n');
            case ADDED -> {
                out.append('+').append(run).append('\n');
                for (var line : added) {
                    out.append(line).append('\n');
                }
            }
        }
    }

    /** {@code base} with {@code patch} applied, or {@code null} when the patch does not fit it. */
    static String apply(String base, String patch) {
        var from = lines(base);
        var ops = patch.isEmpty() ? new String[0] : patch.split("\n", -1);
        var out = new StringBuilder(base.length() + patch.length());
        int at = 0;
        int written = 0;
        for (int i = 0; i < ops.length; i++) {
            var op = ops[i];
            int n = count(op);
            if (n < 0) {
                return null;
            }
            switch (op.charAt(0)) {
                case '=' -> {
                    if (at + n > from.size()) {
                        return null;
                    }
                    for (int k = 0; k < n; k++) {
                        written = line(out, written, from.get(at++));
                    }
                }
                case '-' -> {
                    if (at + n > from.size()) {
                        return null;
                    }
                    at += n;
                }
                case '+' -> {
                    if (i + n >= ops.length) {
                        return null;
                    }
                    for (int k = 0; k < n; k++) {
                        written = line(out, written, ops[++i]);
                    }
                }
                default -> {
                    return null;
                }
            }
        }
        return at == from.size() ? out.toString() : null;
    }

    private static int line(StringBuilder out, int written, String line) {
        if (written > 0) {
            out.append('\n');
        }
        out.append(line);
        return written + 1;
    }

    private static int count(String op) {
        if (op.length() < 2) {
            return -1;
        }
        try {
            int n = Integer.parseInt(op, 1, op.length(), 10);
            return n > 0 ? n : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** The lines of {@code text}, split at every {@code \n}: never empty, its last line empty after a final break. */
    private static List<String> lines(String text) {
        return Arrays.asList(text.split("\n", -1));
    }
}
