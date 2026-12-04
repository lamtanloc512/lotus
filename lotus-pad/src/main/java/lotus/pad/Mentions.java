package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The files a composer's draft mentions, as {@link Harness#mention} writes them: {@code @src/A.java},
 * {@code @"my dir/A b.java"}, each with {@code :12-20} (or {@code #L12}) for some of its lines. Pure.
 *
 * <p>A mention starts at an {@code @} that begins the draft or follows a whitespace, names a path that ends at a
 * whitespace unless it is quoted, and may end with its lines. Laws: the mentions of a draft are in order and never
 * overlap; {@link #without} takes exactly one out, with the space it added, and leaves the others as they were.
 */
final class Mentions {

    private Mentions() {
    }

    /**
     * One mention of a draft.
     *
     * @param path  the file it names, unquoted and without its lines
     * @param from  the first line it names, 0 when it names none
     * @param to    the last line it names, 0 when it names none
     * @param start the index of its {@code @}
     * @param end   the index just after its last character
     */
    record Mention(String path, int from, int to, int start, int end) {

        /** What a chip calls it: {@code A.java}, or {@code A.java:12-20} for some of its lines. */
        String label() {
            var name = path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
            if (from == 0) {
                return name;
            }
            return name + ":" + from + (to > from ? "-" + to : "");
        }
    }

    /** The lines that end a mention: {@code :12-20}, {@code :12}, {@code #L12}. */
    private static final Pattern TAIL = Pattern.compile(":([0-9]{1,6})(?:-([0-9]{1,6}))?$|#L([0-9]{1,6})$");

    /** The mentions of {@code draft}, in the order they appear. */
    static List<Mention> of(String draft) {
        var out = new ArrayList<Mention>();
        int length = draft.length();
        int i = 0;
        while (i < length) {
            if (draft.charAt(i) != '@' || i > 0 && !Character.isWhitespace(draft.charAt(i - 1))) {
                i++;
                continue;
            }
            int at = i + 1;
            boolean quoted = at < length && draft.charAt(at) == '"';
            int pathFrom = quoted ? at + 1 : at;
            int pathTo = quoted ? draft.indexOf('"', pathFrom) : wordEnd(draft, pathFrom);
            if (pathTo <= pathFrom) {
                i++;
                continue;
            }
            var path = draft.substring(pathFrom, pathTo);
            int from = 0;
            int to = 0;
            int end = pathTo;
            if (quoted) {
                int specTo = wordEnd(draft, pathTo + 1);
                int[] lines = lines(draft.substring(pathTo + 1, specTo));
                if (lines != null) {
                    from = lines[0];
                    to = lines[1];
                    end = specTo;
                } else {
                    end = pathTo + 1;
                }
            } else {
                var m = TAIL.matcher(path);
                if (m.find() && m.start() > 0) {
                    int[] lines = lines(m.group());
                    from = lines[0];
                    to = lines[1];
                    path = path.substring(0, m.start());
                    end = pathTo;
                }
            }
            if (!path.isEmpty()) {
                out.add(new Mention(path, from, to, i, end));
            }
            i = Math.max(end, i + 1);
        }
        return out;
    }

    /** {@code draft} without {@code mention}, and without the space that separated it. */
    static String without(String draft, Mention mention) {
        int from = mention.start();
        int to = mention.end();
        if (to < draft.length() && draft.charAt(to) == ' ') {
            to++;
        }
        return draft.substring(0, from) + draft.substring(to);
    }

    private static int wordEnd(String draft, int from) {
        int i = from;
        while (i < draft.length() && !Character.isWhitespace(draft.charAt(i))) {
            i++;
        }
        return i;
    }

    /** The lines of {@code spec} ({@code :12-20}, {@code :12}, {@code #L12}), or null when it names none. */
    private static int[] lines(String spec) {
        var m = TAIL.matcher(spec);
        if (!m.matches()) {
            return null;
        }
        if (m.group(3) != null) {
            int line = Integer.parseInt(m.group(3));
            return new int[] {line, line};
        }
        int from = Integer.parseInt(m.group(1));
        return new int[] {from, m.group(2) != null ? Integer.parseInt(m.group(2)) : from};
    }
}
