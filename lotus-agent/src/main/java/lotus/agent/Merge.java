package lotus.agent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Three-way merge of texts, line by line, as {@code diff3} does: the changes from a common {@code base} to
 * {@code ours} and to {@code theirs}, applied together when they do not touch the same lines. Used to undo the
 * agent's edits on a file the user edited afterwards: the base is the agent's text, ours the file now, theirs
 * the text before the agent. Pure.
 *
 * <p>Laws ({@code MergeLawsTest}): when one side did not change, the result is the other side; when both made
 * the same change, it is that change; when the sides change lines that neither overlap nor touch, the result
 * holds both changes. Changes that overlap or touch are a conflict: no result, so nothing is guessed.
 */
public final class Merge {

    private Merge() {
    }

    /** One side's change to the base: base lines {@code [from, to)} replaced by {@code lines}. */
    private record Chunk(int from, int to, List<String> lines) {
    }

    /** {@code base} with the changes of both sides, or empty when they conflict. */
    public static Optional<String> three(String base, String ours, String theirs) {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(ours, "ours");
        Objects.requireNonNull(theirs, "theirs");
        if (ours.equals(theirs) || theirs.equals(base)) {
            return Optional.of(ours);
        }
        if (ours.equals(base)) {
            return Optional.of(theirs);
        }
        var b = lines(base);
        var a = chunks(b, lines(ours));
        var t = chunks(b, lines(theirs));
        var out = new StringBuilder();
        int at = 0; // the next base line not yet written
        int i = 0;
        int j = 0;
        while (i < a.size() || j < t.size()) {
            Chunk next;
            if (j >= t.size() || (i < a.size() && a.get(i).from() <= t.get(j).from())) {
                next = a.get(i);
                if (j < t.size() && meet(next, t.get(j))) {
                    if (!next.equals(t.get(j))) {
                        return Optional.empty();
                    }
                    j++; // both made this very change
                }
                i++;
            } else {
                next = t.get(j);
                if (i < a.size() && meet(next, a.get(i))) {
                    if (!next.equals(a.get(i))) {
                        return Optional.empty();
                    }
                    i++;
                }
                j++;
            }
            for (int k = at; k < next.from(); k++) {
                out.append(b.get(k));
            }
            next.lines().forEach(out::append);
            at = next.to();
        }
        for (int k = at; k < b.size(); k++) {
            out.append(b.get(k));
        }
        return Optional.of(out.toString());
    }

    /** Whether two changes overlap or touch (share an edge): then which to apply, or in what order, is unclear. */
    private static boolean meet(Chunk x, Chunk y) {
        return x.from() <= y.to() && y.from() <= x.to();
    }

    /** The text's lines, each with its line break (the last may have none). */
    static List<String> lines(String text) {
        var out = new ArrayList<String>();
        int start = 0;
        for (int k = 0; k < text.length(); k++) {
            if (text.charAt(k) == '\n') {
                out.add(text.substring(start, k + 1));
                start = k + 1;
            }
        }
        if (start < text.length()) {
            out.add(text.substring(start));
        }
        return out;
    }

    /** The changes from {@code base} to {@code side}, in base order, from {@link Diff}'s shortest edit script. */
    private static List<Chunk> chunks(List<String> base, List<String> side) {
        // each distinct line (with its break) becomes a token, so Diff compares whole lines and line ends too
        var ids = new HashMap<String, Integer>();
        var a = tokens(base, ids);
        var c = tokens(side, ids);
        var out = new ArrayList<Chunk>();
        int from = -1;
        int to = 0;
        var added = new ArrayList<String>();
        int at = 0; // base lines seen
        for (var line : Diff.lines(a, c)) {
            switch (line.kind()) {
                case SAME -> {
                    if (from >= 0) {
                        out.add(new Chunk(from, to, List.copyOf(added)));
                        from = -1;
                        added.clear();
                    }
                    at++;
                }
                case REMOVED -> {
                    if (from < 0) {
                        from = at;
                        to = at;
                    }
                    at++;
                    to = at;
                }
                case ADDED -> {
                    if (from < 0) {
                        from = at;
                        to = at;
                    }
                    added.add(side.get(line.newLine() - 1));
                }
            }
        }
        if (from >= 0) {
            out.add(new Chunk(from, to, List.copyOf(added)));
        }
        return out;
    }

    private static String tokens(List<String> lines, java.util.Map<String, Integer> ids) {
        var out = new StringBuilder();
        for (var l : lines) {
            out.append(ids.computeIfAbsent(l, k -> ids.size())).append('\n');
        }
        return out.toString();
    }
}
