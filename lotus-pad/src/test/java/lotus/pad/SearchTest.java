package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.api.Result;
import lotus.api.TextRange;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Assume;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Find and replace: the laws of matches, and that bad patterns are values. */
class SearchTest {

    private static final int ALL = Integer.MAX_VALUE;

    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.strings().withChars("aAbB _.-\nλΛ1😀").ofMaxLength(40);
    }

    @Provide
    Arbitrary<String> needles() {
        return Arbitraries.strings().withChars("aAb _.1λ").ofMinLength(1).ofMaxLength(4);
    }

    @Provide
    Arbitrary<String> patterns() {
        return Arbitraries.of("a*", "a+", "\\w+", "(a|b)+", "^a", "b$", ".", "[ab]?", "\\s*", "\\bA\\w*", "a.?a", "(?i)b",
                "(", "[", "*a", "a{2,1}", "\\", "(?<n>a)(?<n>b)", "a|", "(a*)*b", "$", "^");
    }

    @Provide
    Arbitrary<Optional<TextRange>> scopes() {
        return Arbitraries.integers().between(0, 50).list().ofSize(2).map(l -> {
            int a = Math.min(l.get(0), l.get(1));
            int b = Math.max(l.get(0), l.get(1));
            return a % 3 == 0 ? Optional.<TextRange>empty() : Optional.of(new TextRange(a, b));
        });
    }

    @Provide
    Arbitrary<Search.Options> options() {
        return Combinators.combine(Arbitraries.of(true, false), Arbitraries.of(true, false), Arbitraries.of(true, false),
                scopes()).as(Search.Options::new);
    }

    private static List<TextRange> hits(String text, Search.Find find) {
        return switch (Search.all(text, find, ALL)) {
            case Result.Ok<List<TextRange>>(var list) -> list;
            case Result.Err<List<TextRange>> _ -> List.of();
        };
    }

    private static boolean isWord(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    // ---- the laws ------------------------------------------------------------------------------

    /** In order, not overlapping, not empty, inside the text and inside the span searched; never an exception. */
    @Property(tries = 1000)
    void matchesAreOrderedDisjointAndInside(@ForAll("texts") String text, @ForAll("patterns") String pattern,
                                            @ForAll("options") Search.Options options) {
        var find = new Search.Find(pattern, options.regex(true));
        var found = hits(text, find);
        int end = 0;
        for (var r : found) {
            assertThat(r.length()).isPositive();
            assertThat(r.start()).isGreaterThanOrEqualTo(end);
            end = r.end();
            assertThat(r.end()).isLessThanOrEqualTo(text.length());
            options.within().ifPresent(w -> {
                assertThat(r.start()).isGreaterThanOrEqualTo(w.start());
                assertThat(r.end()).isLessThanOrEqualTo(Math.min(w.end(), text.length()));
            });
        }
    }

    @Property(tries = 1000)
    void plainMatchesAreOrderedDisjointAndInside(@ForAll("texts") String text, @ForAll("needles") String needle,
                                                 @ForAll("options") Search.Options options) {
        var found = hits(text, new Search.Find(needle, options.regex(false)));
        int end = 0;
        for (var r : found) {
            assertThat(r.start()).isGreaterThanOrEqualTo(end);
            assertThat(text.regionMatches(!options.matchCase(), r.start(), needle, 0, needle.length())).isTrue();
            assertThat(r.length()).isEqualTo(needle.length());
            end = r.end();
            options.within().ifPresent(w -> assertThat(r.end()).isLessThanOrEqualTo(Math.min(w.end(), text.length())));
        }
    }

    /** A plain search is the regular expression search for the quoted text. */
    @Property(tries = 1000)
    void plainEqualsRegexOfTheQuotedPattern(@ForAll("texts") String text, @ForAll("needles") String needle,
                                            @ForAll("options") Search.Options options) {
        var plain = Search.all(text, new Search.Find(needle, options.regex(false)), ALL);
        var regex = Search.all(text, new Search.Find(Pattern.quote(needle), options.regex(true)), ALL);
        assertThat(plain).isEqualTo(regex);
    }

    /** With the defaults it is today's find: plain, ignoring case, left to right (the matches in {@code all} too, whatever the needle). */
    @Property(tries = 1000)
    void defaultsAreTheOldFind(@ForAll("texts") String text, @ForAll("needles") String needle,
                               @ForAll("pos") int from) {
        var find = new Search.Find(needle, Search.Options.DEFAULT);
        assertThat(hits(text, find)).isEqualTo(oldAll(text, needle));
        Assume.that(!overlapsItself(needle));
        assertThat(Search.next(text, find, from)).isEqualTo(Result.ok(oldNext(text, needle, from)));
        assertThat(Search.previous(text, find, from - 1)).isEqualTo(Result.ok(oldPrevious(text, needle, from - 1)));
    }

    /** A needle that can start inside its own match ("aa" in "aaa"): there, matches have to be chosen left to right. */
    private static boolean overlapsItself(String needle) {
        for (int k = 1; k < needle.length(); k++) {
            if (needle.regionMatches(true, k, needle, 0, needle.length() - k)) {
                return true;
            }
        }
        return false;
    }

    @Provide
    Arbitrary<Integer> pos() {
        return Arbitraries.integers().between(0, 45);
    }

    /** Turning match case on never adds matches: each is an occurrence the case-blind search has, and there are no more. */
    @Property(tries = 1000)
    void matchCaseNeverAddsMatches(@ForAll("texts") String text, @ForAll("needles") String needle,
                                   @ForAll("options") Search.Options options) {
        var off = hits(text, new Search.Find(needle, options.regex(false).matchCase(false)));
        var on = hits(text, new Search.Find(needle, options.regex(false).matchCase(true)));
        assertThat(on.size()).isLessThanOrEqualTo(off.size());
        for (var r : on) {
            assertThat(text.regionMatches(true, r.start(), needle, 0, needle.length())).isTrue();
        }
    }

    /** Whole word matches are plain matches that have no word character beside them. */
    @Property(tries = 1000)
    void wholeWordMatchesAreAmongThePlainOnes(@ForAll("texts") String text, @ForAll("needles") String needle,
                                              @ForAll("options") Search.Options options) {
        var base = options.regex(false).wholeWord(false);
        var plain = hits(text, new Search.Find(needle, base));
        var whole = hits(text, new Search.Find(needle, base.wholeWord(true)));
        assertThat(whole.size()).isLessThanOrEqualTo(plain.size());
        for (var r : whole) {
            assertThat(text.regionMatches(!options.matchCase(), r.start(), needle, 0, needle.length())).isTrue();
            assertThat(r.start() == 0 || !isWord(text.charAt(r.start() - 1))).isTrue();
            assertThat(r.end() == text.length() || !isWord(text.charAt(r.end()))).isTrue();
        }
    }

    /** Where plain matches cannot overlap one another, whole word matches are literally a subset of them. */
    @Property(tries = 1000)
    void wholeWordIsASubsetWhenMatchesCannotOverlap(@ForAll("texts") String text,
                                                    @ForAll("scopes") Optional<TextRange> within) {
        var base = new Search.Options(false, false, false, within);
        var plain = hits(text, new Search.Find("ab", base));
        assertThat(hits(text, new Search.Find("ab", base.wholeWord(true)))).isSubsetOf(plain);
    }

    /** Replacing every match by the text matched changes nothing. */
    @Property(tries = 1000)
    void replacingWithTheMatchedTextLeavesTheTextAlone(@ForAll("texts") String text, @ForAll("patterns") String pattern,
                                                       @ForAll("options") Search.Options options) {
        var find = new Search.Find(pattern, options.regex(true));
        if (Search.all(text, find, 1) instanceof Result.Ok<?>) {
            assertThat(Search.replaceAll(text, find, "$0")).isEqualTo(Result.ok(new Search.Replaced(text,
                    hits(text, find).size())));
        }
    }

    @Property(tries = 1000)
    void replacingPlainTextWithItselfLeavesTheTextAlone(@ForAll("texts") String text, @ForAll("needles") String needle,
                                                        @ForAll("options") Search.Options options) {
        var find = new Search.Find(needle, options.regex(false).matchCase(true));
        var done = Search.replaceAll(text, find, needle);
        assertThat(done).isEqualTo(Result.ok(new Search.Replaced(text, hits(text, find).size())));
    }

    /** Next and previous pick among the matches, the first from a place and the last up to it, round the ends. */
    @Property(tries = 1000)
    void nextAndPreviousChooseAmongTheMatches(@ForAll("texts") String text, @ForAll("needles") String needle,
                                              @ForAll("options") Search.Options options, @ForAll("pos") int from) {
        var find = new Search.Find(needle, options.regex(false));
        var all = hits(text, find);
        var expectedNext = all.stream().filter(r -> r.start() >= from).findFirst()
                .or(() -> all.stream().findFirst());
        var expectedPrevious = all.reversed().stream().filter(r -> r.start() <= from).findFirst()
                .or(() -> all.reversed().stream().findFirst());
        assertThat(Search.next(text, find, from)).isEqualTo(Result.ok(expectedNext));
        assertThat(Search.previous(text, find, from)).isEqualTo(Result.ok(expectedPrevious));
    }

    /** Replacing only inside the span leaves the rest of the text as it was. */
    @Property(tries = 500)
    void replacingInASpanLeavesTheOutsideAlone(@ForAll("texts") String text, @ForAll("needles") String needle,
                                               @ForAll("scopes") Optional<TextRange> within) {
        var find = new Search.Find(needle, new Search.Options(false, false, false, within));
        var done = ((Result.Ok<Search.Replaced>) Search.replaceAll(text, find, "#")).value();
        within.ifPresent(w -> {
            int from = Math.min(w.start(), text.length());
            int to = Math.min(w.end(), text.length());
            assertThat(done.text()).startsWith(text.substring(0, from));
            assertThat(done.text()).endsWith(text.substring(to));
        });
    }

    // ---- patterns that are not valid or take too long are values ----------------------------------

    @Property(tries = 1000)
    void anyTextIsSafeAsAPattern(@ForAll("texts") String text,
                                 @ForAll("regexChars") String pattern, @ForAll("options") Search.Options options) {
        var find = new Search.Find(pattern, options.regex(true));
        var found = Search.all(text, find, ALL);
        Search.next(text, find, 3);
        Search.previous(text, find, 3);
        Search.replaceAll(text, find, "$1");
        assertThat(found).isNotNull();
    }

    @Provide
    Arbitrary<String> regexChars() {
        return Arbitraries.strings().withChars("ab()[]{}*+?|\\^$.-,:<>=!012&#").ofMaxLength(8);
    }

    @Example
    void anInvalidExpressionIsAnErrorWithAReason() {
        var found = Search.all("abc", new Search.Find("(", Search.Options.DEFAULT.regex(true)), ALL);
        assertThat(found).isInstanceOf(Result.Err.class);
        assertThat(((Result.Err<?>) found).message()).isNotBlank();
        assertThat(Search.all("a(c", new Search.Find("(", Search.Options.DEFAULT), ALL)).isEqualTo(Result.ok(
                List.of(new TextRange(1, 2)))); // the same text is fine as plain text
    }

    @Example
    void aPatternThatBacktracksWithoutEndStopsWithAnError() {
        var text = ",".repeat(40);
        long t0 = System.nanoTime();
        var found = Search.all(text, new Search.Find("(.*?,){10}x", Search.Options.DEFAULT.regex(true)), ALL);
        assertThat(found).isInstanceOf(Result.Err.class);
        assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(5_000);
    }

    @Example
    void aPatternThatMatchesNothingFindsNoMatchAndDoesNotLoop() {
        var find = new Search.Find("a*", Search.Options.DEFAULT.regex(true));
        assertThat(Search.all("baab", find, ALL)).isEqualTo(Result.ok(List.of(new TextRange(1, 3))));
        assertThat(Search.all("xyz", new Search.Find("^", Search.Options.DEFAULT.regex(true)), ALL))
                .isEqualTo(Result.ok(List.of()));
        assertThat(Search.replaceAll("baab", find, "-")).isEqualTo(Result.ok(new Search.Replaced("b-b", 1)));
    }

    @Example
    void groupsInTheReplacementWorkOnlyWithRegex() {
        var regex = new Search.Find("(\\w+) (\\w+)", Search.Options.DEFAULT.regex(true));
        assertThat(Search.replaceAll("hello world", regex, "$2 $1")).isEqualTo(Result.ok(new Search.Replaced("world hello", 1)));
        var plain = new Search.Find("hello", Search.Options.DEFAULT);
        assertThat(Search.replaceAll("hello world", plain, "$1\\")).isEqualTo(Result.ok(new Search.Replaced("$1\\ world", 1)));
        assertThat(Search.replaceAll("hello world", regex, "$3")).isInstanceOf(Result.Err.class);
        assertThat(Search.replaceAll("hello world", new Search.Find("o", Search.Options.DEFAULT.regex(true)), "\\"))
                .isInstanceOf(Result.Err.class);
    }

    @Example
    void replaceOneReplacesTheMatchWhereItIsAndNothingIfItMoved() {
        var find = new Search.Find("(a)(b)", Search.Options.DEFAULT.regex(true));
        assertThat(Search.replaceOne("ab ab", find, new TextRange(3, 5), "$2$1")).isEqualTo(Result.ok(Optional.of("ab ba")));
        assertThat(Search.replaceOne("ab ab", find, new TextRange(1, 3), "x")).isEqualTo(Result.ok(Optional.empty()));
    }

    @Example
    void caseAndWholeWordAndSelectionNarrowTheMatches() {
        var o = Search.Options.DEFAULT;
        assertThat(hits("Foo foo food", new Search.Find("foo", o))).hasSize(3);
        assertThat(hits("Foo foo food", new Search.Find("foo", o.matchCase(true)))).containsExactly(new TextRange(4, 7),
                new TextRange(8, 11));
        assertThat(hits("Foo foo food", new Search.Find("foo", o.wholeWord(true)))).containsExactly(new TextRange(0, 3),
                new TextRange(4, 7));
        assertThat(hits("foo foo foo", new Search.Find("foo", o.within(Optional.of(new TextRange(3, 8))))))
                .containsExactly(new TextRange(4, 7));
        assertThat(hits("foobar", new Search.Find("foo", o.wholeWord(true).within(Optional.of(new TextRange(0, 3))))))
                .isEmpty(); // the word goes on past the end of the selection
    }

    // ---- the find before this one, kept as the oracle for the defaults ------------------------------

    private static Optional<TextRange> oldNext(String text, String what, int from) {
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

    private static Optional<TextRange> oldPrevious(String text, String what, int from) {
        if (what.length() > text.length()) {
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

    private static List<TextRange> oldAll(String text, String what) {
        var out = new ArrayList<TextRange>();
        for (int i = 0; i + what.length() <= text.length(); i++) {
            if (text.regionMatches(true, i, what, 0, what.length())) {
                out.add(new TextRange(i, i + what.length()));
                i += what.length() - 1;
            }
        }
        return out;
    }
}
