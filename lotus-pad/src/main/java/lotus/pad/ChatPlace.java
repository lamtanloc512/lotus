package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * What a link the agent wrote points at inside its file: the element its words name ({@code HarnessView.composer} on
 * the line of {@code HarnessView.java:1297} names {@code composer}), so following the link selects it, not only its
 * line. Pure.
 */
final class ChatPlace {

    private ChatPlace() {
    }

    /** How far from the named line an element is looked for, above and below. */
    static final int NEAR = 3;

    private static final Pattern NAME = Pattern.compile("[\\p{L}_$][\\p{L}\\p{N}_$]*");

    /**
     * The names {@code label} holds that could be an element, the last first ({@code Pad.update} gives
     * {@code update}, {@code Pad}); a file's own name and extension ({@code Harness.java}) and bare numbers are none.
     */
    static List<String> names(String label, String fileName) {
        var stem = fileName.contains(".") ? fileName.substring(0, fileName.lastIndexOf('.')) : fileName;
        var ext = fileName.contains(".") ? fileName.substring(fileName.lastIndexOf('.') + 1) : "";
        var out = new ArrayList<String>();
        var m = NAME.matcher(label);
        while (m.find()) {
            out.addFirst(m.group());
        }
        if (label.strip().startsWith(fileName) || label.strip().endsWith(fileName)) {
            out.removeIf(n -> n.equals(stem) || n.equals(ext)); // the link names the file itself
        }
        return out.stream().distinct().toList();
    }

    /**
     * Where in {@code text} the link should select, from 0: the first of {@link #names} that is a whole word on
     * {@code line} (from 0; -1 when the link names no line), else on a line at most {@link #NEAR} away (nearest
     * first), else, with no line, its first whole-word use in the file; with none of them the line itself from its
     * first non-blank character to its end; empty with neither a name nor a line found.
     */
    static Optional<Lsp.Span> element(CharSequence text, int line, String label, String fileName) {
        var lines = text.toString().split("\n", -1);
        var names = names(label, fileName);
        if (line >= 0 && line < lines.length) {
            for (int d = 0; d <= NEAR; d++) {
                for (int n : d == 0 ? new int[] {line} : new int[] {line - d, line + d}) {
                    if (n < 0 || n >= lines.length) {
                        continue;
                    }
                    for (var name : names) {
                        int at = word(lines[n], name);
                        if (at >= 0) {
                            return Optional.of(span(n, at, at + name.length()));
                        }
                    }
                }
            }
            var l = lines[line];
            int start = 0;
            while (start < l.length() && Character.isWhitespace(l.charAt(start))) {
                start++;
            }
            int end = l.stripTrailing().length();
            return Optional.of(span(line, Math.min(start, end), end));
        }
        if (line >= 0) {
            return Optional.empty();
        }
        for (var name : names) {
            for (int n = 0; n < lines.length; n++) {
                int at = word(lines[n], name);
                if (at >= 0) {
                    return Optional.of(span(n, at, at + name.length()));
                }
            }
        }
        return Optional.empty();
    }

    /** Where {@code name} stands in {@code line} as a whole word, or -1. */
    static int word(String line, String name) {
        int at = line.indexOf(name);
        while (at >= 0) {
            boolean before = at == 0 || !part(line.charAt(at - 1));
            int end = at + name.length();
            boolean after = end >= line.length() || !part(line.charAt(end));
            if (before && after) {
                return at;
            }
            at = line.indexOf(name, at + 1);
        }
        return -1;
    }

    private static boolean part(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    private static Lsp.Span span(int line, int from, int to) {
        return new Lsp.Span(new Lsp.Pos(line, from), new Lsp.Pos(line, to));
    }
}
