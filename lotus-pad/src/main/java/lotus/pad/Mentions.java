package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The files a composer's draft mentions, as {@link Harness#mention} writes them: {@code @src/A.java},
 * {@code @"my dir/A b.java"}, each with {@code :12-20} (or {@code #L12}) for some of its lines. Pure.
 *
 * <p>A mention starts at an {@code @} that begins the draft or follows a whitespace, names a path that ends at a
 * whitespace unless it is quoted, and may end with its lines. Laws: the mentions of a draft are in order and never
 * overlap; {@link #without} takes exactly one out, with the space it added, and leaves the others as they were.
 *
 * <p>A mention being typed is read at the caret ({@link #typing}) and finished with a path ({@link #take}). Laws
 * ({@code MentionTypingLawsTest}): what is typed starts at an {@code @} at the draft's start or after a whitespace and
 * holds no whitespace up to the caret unless it is quoted; taking a file leaves a mention of exactly that path,
 * nothing typed at the caret after it, and the draft around it as it was; taking a folder leaves it typed, with the
 * folder and a {@code /} as what is asked.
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

    /**
     * A mention being typed: the {@code @} at {@code start}, what is asked so far, and where what {@link #take}
     * replaces ends.
     *
     * @param start  the index of its {@code @}
     * @param end    the index just after the word, or the closing quote, the caret is in
     * @param query  the text between the {@code @} (and an opening quote) and the caret
     * @param quoted it opened with a quote, so it may hold spaces
     */
    record Typing(int start, int end, String query, boolean quoted) {
    }

    /** A draft with a mention taken, and where the caret goes: just after it. */
    record Taken(String text, int caret) {
    }

    /** {@code path} as a mention writes it after the {@code @}: quoted when it holds a space. */
    static String written(String path) {
        return path.contains(" ") ? "\"" + path + "\"" : path;
    }

    /**
     * The mention being typed at {@code caret} in {@code draft}: an {@code @} that begins the draft or follows a
     * whitespace, then no whitespace up to the caret; or {@code @"} and no quote nor line break up to the caret.
     * Nothing when the caret is anywhere else, or past a closing quote.
     */
    static Optional<Typing> typing(String draft, int caret) {
        if (caret < 1 || caret > draft.length()) {
            return Optional.empty();
        }
        int lineStart = draft.lastIndexOf('\n', caret - 1) + 1;
        int quote = draft.lastIndexOf('"', caret - 1);
        if (quote > lineStart && draft.charAt(quote - 1) == '@' && opens(draft, quote - 1)) {
            int close = draft.indexOf('"', caret);
            int lineEnd = draft.indexOf('\n', caret);
            int end = close >= 0 && (lineEnd < 0 || close < lineEnd) ? close + 1 : wordEnd(draft, caret);
            return Optional.of(new Typing(quote - 1, end, draft.substring(quote + 1, caret), true));
        }
        int i = caret;
        while (i > 0 && !Character.isWhitespace(draft.charAt(i - 1))) {
            i--;
        }
        if (i == caret || draft.charAt(i) != '@' || i + 1 < caret && draft.charAt(i + 1) == '"') {
            return Optional.empty();
        }
        return Optional.of(new Typing(i, wordEnd(draft, caret), draft.substring(i + 1, caret), false));
    }

    /**
     * {@code draft} with what {@code typing} spans replaced by a mention of {@code path}. A file's mention ends with a
     * space (the one after it, if there is one) and the caret goes after it; a folder's is left open,
     * {@code @src/}, with the caret after its {@code /}, so what is in the folder is asked next.
     */
    static Taken take(String draft, Typing typing, String path, boolean folder) {
        var rest = draft.substring(typing.end());
        if (folder) {
            var at = "@" + (path.contains(" ") ? "\"" + path + "/" : path + "/");
            return new Taken(draft.substring(0, typing.start()) + at + rest, typing.start() + at.length());
        }
        boolean spaced = rest.startsWith(" ");
        var at = "@" + written(path) + (spaced ? "" : " ");
        return new Taken(draft.substring(0, typing.start()) + at + rest, typing.start() + at.length() + (spaced ? 1 : 0));
    }

    private static boolean opens(String draft, int at) {
        return at == 0 || Character.isWhitespace(draft.charAt(at - 1));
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
