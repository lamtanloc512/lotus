package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lotus.api.TextRange;

/** Find (plain text, ignoring case, wrapping round) and quick open's file matching. Pure. */
final class Search {

    private Search() {
    }

    /** The first match at or after {@code from}, else the first from the top. */
    static Optional<TextRange> next(String text, String what, int from) {
        if (what.isEmpty()) {
            return Optional.empty();
        }
        int start = Math.clamp(from, 0, text.length());
        for (int i = start; i + what.length() <= text.length(); i++) {
            if (text.regionMatches(true, i, what, 0, what.length())) {
                return Optional.of(new TextRange(i, i + what.length()));
            }
        }
        for (int i = 0; i < start && i + what.length() <= text.length(); i++) {
            if (text.regionMatches(true, i, what, 0, what.length())) {
                return Optional.of(new TextRange(i, i + what.length()));
            }
        }
        return Optional.empty();
    }

    /** The last match starting at or before {@code from}, else the last from the bottom. */
    static Optional<TextRange> previous(String text, String what, int from) {
        if (what.isEmpty() || what.length() > text.length()) {
            return Optional.empty();
        }
        int start = Math.min(from, text.length() - what.length());
        for (int i = start; i >= 0; i--) {
            if (text.regionMatches(true, i, what, 0, what.length())) {
                return Optional.of(new TextRange(i, i + what.length()));
            }
        }
        for (int i = text.length() - what.length(); i > start; i--) {
            if (text.regionMatches(true, i, what, 0, what.length())) {
                return Optional.of(new TextRange(i, i + what.length()));
            }
        }
        return Optional.empty();
    }

    /** Every match, left to right, not overlapping, at most {@code limit}. */
    static List<TextRange> all(String text, String what, int limit) {
        var out = new ArrayList<TextRange>();
        if (what.isEmpty()) {
            return out;
        }
        for (int i = 0; i + what.length() <= text.length() && out.size() < limit; i++) {
            if (text.regionMatches(true, i, what, 0, what.length())) {
                out.add(new TextRange(i, i + what.length()));
                i += what.length() - 1;
            }
        }
        return out;
    }

    /**
     * The files whose path (under {@code root}) contains {@code query}'s characters in order, best first:
     * matches in the file name before matches in folders, then shorter paths.
     */
    static List<Path> files(Path root, List<Path> index, String query, int limit) {
        var q = query.strip().toLowerCase(Locale.ROOT);
        record Hit(Path path, int rank) {
        }
        var hits = new ArrayList<Hit>();
        for (var p : index) {
            var rel = root.relativize(p).toString().toLowerCase(Locale.ROOT);
            var name = p.getFileName().toString().toLowerCase(Locale.ROOT);
            if (q.isEmpty() || subsequence(rel, q)) {
                int rank = name.startsWith(q) ? 0 : name.contains(q) ? 1 : subsequence(name, q) ? 2 : 3;
                hits.add(new Hit(p, rank * 10_000 + Math.min(rel.length(), 9_999)));
            }
        }
        hits.sort(Comparator.comparingInt(Hit::rank));
        return hits.stream().limit(limit).map(Hit::path).toList();
    }

    private static boolean subsequence(String in, String q) {
        int j = 0;
        for (int i = 0; i < in.length() && j < q.length(); i++) {
            if (in.charAt(i) == q.charAt(j)) {
                j++;
            }
        }
        return j == q.length();
    }
}
