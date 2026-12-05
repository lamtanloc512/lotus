package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import lotus.api.Result;
import lotus.api.TextRange;

/**
 * Find and replace over a text, quick open's file matching and the symbol pickers'. Pure: a text, a {@link Find} (what to look for
 * and the {@link Options}) and nothing else go in; matches or an error message come out. A pattern that is not
 * valid, or that would take too long, is an {@link Result.Err}, never an exception.
 */
final class Search {

    private Search() {
    }

    /**
     * How a find reads its text. The defaults are today's find: plain text, ignoring case, anywhere.
     *
     * @param regex     the find text is a regular expression ({@code ^} and {@code $} match at each line)
     * @param matchCase upper and lower case differ
     * @param wholeWord a match has no letter, digit or underscore next to it
     * @param within    only matches inside this span of the text (clamped to the text), or anywhere
     */
    record Options(boolean regex, boolean matchCase, boolean wholeWord, Optional<TextRange> within) {
        Options {
            Objects.requireNonNull(within, "within");
        }

        static final Options DEFAULT = new Options(false, false, false, Optional.empty());

        Options regex(boolean on) {
            return new Options(on, matchCase, wholeWord, within);
        }

        Options matchCase(boolean on) {
            return new Options(regex, on, wholeWord, within);
        }

        Options wholeWord(boolean on) {
            return new Options(regex, matchCase, on, within);
        }

        Options within(Optional<TextRange> span) {
            return new Options(regex, matchCase, wholeWord, span);
        }
    }

    /**
     * What to find: the text typed in the find bar, read as {@code options} say.
     *
     * @param text    the find text
     * @param options how to read it
     */
    record Find(String text, Options options) {
        Find {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(options, "options");
        }

        static final Find EMPTY = new Find("", Options.DEFAULT);

        Find text(String t) {
            return new Find(t, options);
        }

        Find options(Options o) {
            return new Find(text, o);
        }

        /** There is nothing to look for. */
        boolean isEmpty() {
            return text.isEmpty();
        }
    }

    /** The text after replacing, and how many matches were replaced. */
    record Replaced(String text, int count) {
    }

    /** Reading steps one search may spend: a pattern that backtracks without end stops at this. */
    private static final int BASE_BUDGET = 5_000_000;

    private static final String WORD = "[\\p{L}\\p{N}_]";

    /** The matches of {@code find} in {@code text}, left to right, not overlapping, at most {@code limit}. */
    static Result<List<TextRange>> all(CharSequence text, Find find, int limit) {
        return run(text, find, m -> {
            var out = new ArrayList<TextRange>();
            while (out.size() < limit && m.find()) {
                if (m.end() > m.start()) {
                    out.add(new TextRange(m.start(), m.end()));
                }
            }
            return out;
        });
    }

    /** The first match starting at or after {@code from}, else the first from the top. */
    static Result<Optional<TextRange>> next(CharSequence text, Find find, int from) {
        return run(text, find, m -> {
            TextRange first = null;
            while (m.find()) {
                if (m.end() == m.start()) {
                    continue;
                }
                var r = new TextRange(m.start(), m.end());
                if (r.start() >= from) {
                    return Optional.of(r);
                }
                first = first == null ? r : first;
            }
            return Optional.ofNullable(first);
        });
    }

    /** The last match starting at or before {@code from}, else the last from the bottom. */
    static Result<Optional<TextRange>> previous(CharSequence text, Find find, int from) {
        return run(text, find, m -> {
            TextRange last = null;
            TextRange before = null;
            while (m.find()) {
                if (m.end() == m.start()) {
                    continue;
                }
                last = new TextRange(m.start(), m.end());
                if (last.start() <= from) {
                    before = last;
                }
            }
            return Optional.ofNullable(before != null ? before : last);
        });
    }

    /**
     * {@code text} with every match replaced by {@code with}. With {@code regex} on, {@code with} may use groups
     * ({@code $1}, {@code ${name}}, {@code $0}) and {@code \} escapes; off, it is taken as it is.
     */
    static Result<Replaced> replaceAll(String text, Find find, String with) {
        if (find.isEmpty()) {
            return Result.ok(new Replaced(text, 0));
        }
        return run(text, find, m -> {
            var out = new StringBuilder();
            int count = 0;
            while (m.find()) {
                if (m.end() > m.start()) {
                    m.appendReplacement(out, replacement(find, with));
                    count++;
                }
            }
            m.appendTail(out);
            return new Replaced(out.toString(), count);
        });
    }

    /**
     * {@code text} with the match at {@code at} replaced by {@code with}, or empty if no match is there now
     * (the text changed since it was found).
     */
    static Result<Optional<String>> replaceOne(String text, Find find, TextRange at, String with) {
        return run(text, find, m -> {
            var out = new StringBuilder();
            while (m.find()) {
                if (m.start() == at.start() && m.end() == at.end() && m.end() > m.start()) {
                    m.appendReplacement(out, replacement(find, with));
                    m.appendTail(out);
                    return Optional.of(out.toString());
                }
            }
            return Optional.<String>empty();
        });
    }

    /** One match and what it becomes. */
    record Replacement(TextRange range, String text) {
    }

    /**
     * Each match in {@code text} with what {@link #replaceAll} puts in its place, in order (law: putting each in
     * gives {@link #replaceAll}'s text).
     */
    static Result<java.util.List<Replacement>> replacements(String text, Find find, String with) {
        if (find.isEmpty()) {
            return Result.ok(java.util.List.of());
        }
        return run(text, find, m -> {
            var out = new java.util.ArrayList<Replacement>();
            var sb = new StringBuilder();
            int last = 0;
            while (m.find()) {
                if (m.end() > m.start()) {
                    int before = sb.length() + (m.start() - last);
                    m.appendReplacement(sb, replacement(find, with));
                    out.add(new Replacement(new TextRange(m.start(), m.end()), sb.substring(before)));
                    last = m.end();
                }
            }
            return java.util.List.copyOf(out);
        });
    }

    private static String replacement(Find find, String with) {
        return find.options().regex() ? with : Matcher.quoteReplacement(with);
    }

    /** The pattern {@code find} stands for, or why it is not one. */
    static Result<Pattern> pattern(Find find) {
        var o = find.options();
        var core = o.regex() ? find.text() : Pattern.quote(find.text());
        var source = o.wholeWord() ? "(?<!" + WORD + ")(?:" + core + ")(?!" + WORD + ")" : core;
        int flags = (o.matchCase() ? 0 : Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                | (o.regex() ? Pattern.MULTILINE : 0);
        try {
            return Result.ok(Pattern.compile(source, flags));
        } catch (PatternSyntaxException e) {
            return Result.err(e.getDescription());
        } catch (StackOverflowError e) {
            return Result.err("Pattern too complex");
        }
    }

    /** Runs {@code body} on a matcher over {@code text}, set up for {@code find}; an empty find matches nothing. */
    private static <T> Result<T> run(CharSequence text, Find find, Function<Matcher, T> body) {
        if (find.isEmpty()) {
            return Result.ok(body.apply(Pattern.compile("(?!)").matcher("")));
        }
        return pattern(find).flatMap(p -> {
            var m = p.matcher(new Budgeted(text, BASE_BUDGET + 4L * text.length()));
            find.options().within().ifPresent(w -> m.region(Math.min(w.start(), text.length()),
                    Math.min(w.end(), text.length())));
            m.useTransparentBounds(true).useAnchoringBounds(false);
            try {
                return Result.ok(body.apply(m));
            } catch (Exhausted | StackOverflowError e) {
                return Result.err("Pattern takes too long");
            } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
                return Result.err(String.valueOf(e.getMessage()));
            }
        });
    }

    private static final class Exhausted extends RuntimeException {
        @java.io.Serial
        private static final long serialVersionUID = 1L;

        Exhausted() {
            super(null, null, false, false);
        }
    }

    /** A text that stops being read after a number of steps. Local mutation: one search, one thread. */
    private static final class Budgeted implements CharSequence {
        private final CharSequence text;
        private long left;

        Budgeted(CharSequence text, long budget) {
            this.text = text;
            this.left = budget;
        }

        @Override
        public int length() {
            return text.length();
        }

        @Override
        public char charAt(int index) {
            if (--left < 0) {
                throw new Exhausted();
            }
            return text.charAt(index);
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return text.subSequence(start, end);
        }

        @Override
        public String toString() {
            return text.toString();
        }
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
                int tier = tier(name, q);
                int rank = tier < 0 ? 3 : tier;
                hits.add(new Hit(p, rank * 10_000 + Math.min(rel.length(), 9_999)));
            }
        }
        hits.sort(Comparator.comparingInt(Hit::rank));
        return hits.stream().limit(limit).map(Hit::path).toList();
    }

    /**
     * How well {@code name} matches {@code q}, both lower case: 0 when it starts with it, 1 when it contains it, 2
     * when it has its characters in order, -1 when it does not match.
     */
    static int tier(String name, String q) {
        return name.startsWith(q) ? 0 : name.contains(q) ? 1 : subsequence(name, q) ? 2 : -1;
    }

    /**
     * The symbols whose name matches {@code query}, best first by the same tiers as {@link #files} (starts with it,
     * contains it, has its characters in order), shorter names before longer, then in the order given. A blank
     * {@code query} keeps every symbol in the order given.
     */
    static List<Lsp.Symbol> symbols(List<Lsp.Symbol> all, String query, int limit) {
        var q = query.strip().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            return all.stream().limit(limit).toList();
        }
        record Hit(Lsp.Symbol symbol, int rank) {
        }
        var hits = new ArrayList<Hit>();
        for (var s : all) {
            int tier = tier(s.name().toLowerCase(Locale.ROOT), q);
            if (tier >= 0) {
                hits.add(new Hit(s, tier * 10_000 + Math.min(s.name().length(), 9_999)));
            }
        }
        hits.sort(Comparator.comparingInt(Hit::rank)); // stable: ties stay in document order
        return hits.stream().limit(limit).map(Hit::symbol).toList();
    }

    /** Whether {@code in} holds the characters of {@code q} in order. */
    static boolean subsequence(String in, String q) {
        int j = 0;
        for (int i = 0; i < in.length() && j < q.length(); i++) {
            if (in.charAt(i) == q.charAt(j)) {
                j++;
            }
        }
        return j == q.length();
    }
}
