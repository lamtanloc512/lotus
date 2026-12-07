package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import lotus.api.TextRange;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Assume;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** Positions and indices are inverse; edits apply as if from the end; completion and snippets. */
class LspLawsTest {

    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.strings().withChars("ab \n\tλ😀").ofMaxLength(40);
    }

    @Provide
    Arbitrary<List<Lsp.Signature>> signatures() {
        return Arbitraries.strings().ofMaxLength(6).map(s -> new Lsp.Signature(s, "")).list().ofMaxSize(5);
    }

    /** The active signature is one the server offered; the marked one when that index exists; none without any. */
    @Property(tries = 300)
    void theActiveSignatureIsOneOfTheOfferedOnesAndNoneWithoutAny(@ForAll("signatures") List<Lsp.Signature> all,
                                                                  @ForAll int index) {
        var got = Lsp.active(all, index);
        if (all.isEmpty()) {
            assertThat(got).isEmpty();
            return;
        }
        assertThat(got).isPresent();
        assertThat(all).contains(got.get());
        if (index >= 0 && index < all.size()) {
            assertThat(got).contains(all.get(index));
        }
    }

    /** A span marks exactly the text between its two positions; an empty one marks nothing; past the end clamps. */
    @Property(tries = 400)
    void aSpanMarksTheTextBetweenItsPositions(@ForAll("texts") String text,
                                              @ForAll @IntRange(min = 0, max = 60) int a,
                                              @ForAll @IntRange(min = 0, max = 60) int b) {
        int from = Math.min(Math.min(a, b), text.length());
        int to = Math.min(Math.max(a, b), text.length());
        var got = Lsp.ranges(text, List.of(new Lsp.Span(Lsp.pos(text, from), Lsp.pos(text, to))));
        if (from == to) {
            assertThat(got).isEmpty();
        } else {
            assertThat(got).containsExactly(new TextRange(from, to));
        }
    }

    @Property(tries = 500)
    void indexAndPositionAreInverse(@ForAll("texts") String text) {
        for (int i = 0; i <= text.length(); i++) {
            assertThat(Lsp.index(text, Lsp.pos(text, i))).isEqualTo(i);
        }
    }

    // ---- how the protocol counts lines in a raw text ---------------------------------------------

    /** The protocol ends a line at LF, CRLF or a lone CR; a line's columns never include its end. */
    @Example
    void aLineEndsAtLfCrlfOrALoneCrAndItsColumnsDoNotIncludeTheEnd() {
        var text = "ab\r\ncd\ref\ngh";
        assertThat(Lsp.index(text, new Lsp.Pos(0, 2))).isEqualTo(2);
        assertThat(Lsp.index(text, new Lsp.Pos(0, 99))).isEqualTo(2); // not between the CR and the LF
        assertThat(Lsp.index(text, new Lsp.Pos(1, 0))).isEqualTo(4);
        assertThat(Lsp.index(text, new Lsp.Pos(1, 99))).isEqualTo(6); // before the lone CR
        assertThat(Lsp.index(text, new Lsp.Pos(2, 0))).isEqualTo(7);
        assertThat(Lsp.index(text, new Lsp.Pos(3, 1))).isEqualTo(11);
        assertThat(Lsp.index(text, new Lsp.Pos(4, 0))).isEqualTo(text.length());
        assertThat(Lsp.pos(text, 2)).isEqualTo(new Lsp.Pos(0, 2));
        assertThat(Lsp.pos(text, 3)).isEqualTo(new Lsp.Pos(0, 2)); // inside a CRLF: the end of its line
        assertThat(Lsp.pos(text, 4)).isEqualTo(new Lsp.Pos(1, 0));
        assertThat(Lsp.pos(text, 7)).isEqualTo(new Lsp.Pos(2, 0));
        assertThat(Lsp.pos(text, text.length())).isEqualTo(new Lsp.Pos(3, 2));
    }

    @Provide
    Arbitrary<String> rawTexts() {
        return Arbitraries.strings().withChars("ab \n\r\tλ😀").ofMaxLength(40);
    }

    /** Index and position are inverse on a raw text too, except inside a CRLF, which has no position of its own. */
    @Property(tries = 500)
    void indexAndPositionAreInverseOnARawText(@ForAll("rawTexts") String text) {
        for (int i = 0; i <= text.length(); i++) {
            boolean insideCrlf = i > 0 && i < text.length() && text.charAt(i - 1) == '\r' && text.charAt(i) == '\n';
            var back = Lsp.index(text, Lsp.pos(text, i));
            assertThat(back).isEqualTo(insideCrlf ? i - 1 : i);
        }
    }

    /** A position past a line's end stops before that line's end, of any kind. */
    @Property(tries = 300)
    void positionsPastALinesEndStopBeforeItsEndOfAnyKind(@ForAll("rawTexts") String text) {
        for (int line = 0; line < 8; line++) {
            int at = Lsp.index(text, new Lsp.Pos(line, 1_000));
            assertThat(at == text.length() || text.charAt(at) == '\n' || text.charAt(at) == '\r').isTrue();
        }
    }

    /** The mark is not in the protocol's count: the first line's columns start after it. */
    @Example
    void aLeadingByteOrderMarkIsNotCounted() {
        var text = "\uFEFFab\ncd";
        assertThat(Lsp.index(text, new Lsp.Pos(0, 0))).isEqualTo(1);
        assertThat(Lsp.index(text, new Lsp.Pos(0, 2))).isEqualTo(3);
        assertThat(Lsp.index(text, new Lsp.Pos(1, 1))).isEqualTo(5);
        assertThat(Lsp.pos(text, 1)).isEqualTo(new Lsp.Pos(0, 0));
        assertThat(Lsp.pos(text, 0)).isEqualTo(new Lsp.Pos(0, 0));
        assertThat(Lsp.pos(text, 3)).isEqualTo(new Lsp.Pos(0, 2));
        assertThat(Lsp.apply(text, List.of(new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 1)), "X"))))
                .isEqualTo("\uFEFFXb\ncd");
        assertThat(Lsp.apply("\uFEFF", List.of(new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0)), "i"))))
                .isEqualTo("\uFEFFi");
        var middle = "a\uFEFFb"; // only a leading mark is set aside
        assertThat(Lsp.index(middle, new Lsp.Pos(0, 2))).isEqualTo(2);
    }

    /** Edits for a document take plain line ends: CRLF and a lone CR in the new text are one LF. */
    @Example
    void editsForADocumentHaveLfOnlyInTheirNewText() {
        var at = new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0));
        var edits = Lsp.forDocument(List.of(new Lsp.Edit(at, "a\r\nb\rc\nd\r\r\ne")));
        assertThat(edits).containsExactly(new Lsp.Edit(at, "a\nb\nc\nd\n\ne"));
    }

    @Property(tries = 300)
    void positionsPastALinesEndStopAtIt(@ForAll("texts") String text) {
        var lines = text.split("\n", -1);
        for (int line = 0; line < lines.length; line++) {
            int at = Lsp.index(text, new Lsp.Pos(line, 1_000));
            assertThat(at == text.length() || text.charAt(at) == '\n').isTrue();
        }
    }

    @Property(tries = 300)
    void noEditsChangeNothing(@ForAll("texts") String text) {
        assertThat(Lsp.apply(text, List.of())).isEqualTo(text);
    }

    /** Edits made one by one from the last to the first give what apply gives for them all at once. */
    @Property(tries = 300)
    void editsReferToTheTextBeforeAnyOfThem(@ForAll("texts") String text,
                                            @ForAll("cuts") List<Integer> cuts) {
        var points = cuts.stream().map(c -> Math.min(c, text.length())).distinct().sorted().toList();
        var edits = new ArrayList<Lsp.Edit>();
        for (int i = 0; i + 1 < points.size(); i += 2) {
            var span = new Lsp.Span(Lsp.pos(text, points.get(i)), Lsp.pos(text, points.get(i + 1)));
            edits.add(new Lsp.Edit(span, "<" + i + ">"));
        }
        var expected = new StringBuilder(text);
        for (int i = edits.size() - 1; i >= 0; i--) {
            int from = Lsp.index(text, edits.get(i).span().start());
            int to = Lsp.index(text, edits.get(i).span().end());
            expected.replace(from, to, edits.get(i).text());
        }
        var shuffled = new ArrayList<>(edits);
        java.util.Collections.reverse(shuffled);
        assertThat(Lsp.apply(text, shuffled)).isEqualTo(expected.toString());
    }

    @Provide
    Arbitrary<List<Integer>> cuts() {
        return Arbitraries.integers().between(0, 40).list().ofMaxSize(8);
    }

    // ---- edits across files ----------------------------------------------------------------------

    private static final Path FILE = Path.of("/project/a.txt");

    /** Disjoint edits at distinct places: replace [p0,p1), [p2,p3), ... with a marker each. */
    private static List<Lsp.Edit> disjoint(String text, List<Integer> cuts) {
        var points = cuts.stream().map(c -> Math.min(c, text.length())).distinct().sorted().toList();
        var edits = new ArrayList<Lsp.Edit>();
        for (int i = 0; i + 1 < points.size(); i += 2) {
            var span = new Lsp.Span(Lsp.pos(text, points.get(i)), Lsp.pos(text, points.get(i + 1)));
            edits.add(new Lsp.Edit(span, "<" + i + ">"));
        }
        return edits;
    }

    /** Applying edits that do not overlap gives the same text whatever order the server listed them in. */
    @Property(tries = 400)
    void applyingDisjointEditsDoesNotDependOnTheirOrder(@ForAll("texts") String text,
                                                        @ForAll("cuts") List<Integer> cuts, @ForAll long seed) {
        var edits = disjoint(text, cuts);
        var shuffled = new ArrayList<>(edits);
        java.util.Collections.shuffle(shuffled, new Random(seed));
        var listed = new Lsp.WorkspaceEdit(Map.of(FILE, edits), List.of());
        var other = new Lsp.WorkspaceEdit(Map.of(FILE, shuffled), List.of());
        assertThat(Lsp.refusal(listed)).isEmpty();
        assertThat(Lsp.refusal(other)).isEmpty();
        assertThat(other.applyTo(Map.of(FILE, text))).isEqualTo(listed.applyTo(Map.of(FILE, text)));
    }

    // ---- an independent model of applying edits -----------------------------------------------------

    /** The start of each line of {@code text}, counted as the protocol counts (LF, CRLF, a lone CR); no mark. */
    static List<Integer> lineStarts(String text) {
        var starts = new ArrayList<Integer>(List.of(0));
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                i++;
                starts.add(i + 1);
            } else if (c == '\n' || c == '\r') {
                starts.add(i + 1);
            }
        }
        return starts;
    }

    static Lsp.Pos posOf(String text, int index) {
        var starts = lineStarts(text);
        int line = 0;
        while (line + 1 < starts.size() && starts.get(line + 1) <= index) {
            line++;
        }
        return new Lsp.Pos(line, index - starts.get(line));
    }

    static int offsetOf(String text, Lsp.Pos p) {
        return lineStarts(text).get(p.line()) + p.character();
    }

    /**
     * The text with {@code edits} applied one at a time from the end of the text, so earlier offsets never move.
     * Edits are taken last to first in the order the protocol gives them: by start, then end, then as listed, so
     * inserts at one place end up in listed order.
     */
    static String oneAtATimeFromTheEnd(String text, List<Lsp.Edit> edits) {
        var order = new ArrayList<Integer>();
        for (int i = 0; i < edits.size(); i++) {
            order.add(i);
        }
        order.sort(java.util.Comparator.<Integer>comparingInt(i -> offsetOf(text, edits.get(i).span().start()))
                .thenComparingInt(i -> offsetOf(text, edits.get(i).span().end())).thenComparingInt(i -> i));
        var out = new StringBuilder(text);
        for (int k = order.size() - 1; k >= 0; k--) {
            var e = edits.get(order.get(k));
            out.replace(offsetOf(text, e.span().start()), offsetOf(text, e.span().end()), e.text());
        }
        return out.toString();
    }

    @Provide
    Arbitrary<List<Integer>> manyCuts() {
        return Arbitraries.integers().between(0, 40).list().ofMaxSize(14);
    }

    /** Edits over sorted points that may repeat: replacements, inserts, adjacent edits, several inserts at one place. */
    static List<Lsp.Edit> touching(String text, List<Integer> cuts) {
        var points = new ArrayList<Integer>();
        for (int c : cuts) {
            int p = Math.min(c, text.length());
            if (p > 0 && p < text.length() && text.charAt(p - 1) == '\r' && text.charAt(p) == '\n') {
                p--; // not inside a CRLF
            }
            points.add(p);
        }
        java.util.Collections.sort(points);
        var edits = new ArrayList<Lsp.Edit>();
        for (int i = 0; i + 1 < points.size(); i += 2) {
            edits.add(new Lsp.Edit(new Lsp.Span(posOf(text, points.get(i)), posOf(text, points.get(i + 1))), "<" + i + ">"));
        }
        return edits;
    }

    /**
     * Whatever order a server lists edits that do not overlap in (inserts, edits that touch, several inserts at
     * one place), applying them gives what applying them one at a time from the end gives, with inserts at one
     * place in the order they were listed; and they are not refused.
     */
    @Property(tries = 1000)
    void applyingEditsThatTouchMatchesTheOneAtATimeModel(@ForAll("rawTexts") String text,
                                                         @ForAll("manyCuts") List<Integer> cuts, @ForAll long seed) {
        var edits = new ArrayList<>(touching(text, cuts));
        java.util.Collections.shuffle(edits, new Random(seed));
        assertThat(Lsp.overlap(edits)).isFalse();
        assertThat(Lsp.refusal(new Lsp.WorkspaceEdit(Map.of(FILE, edits), List.of()))).isEmpty();
        assertThat(Lsp.apply(text, edits)).isEqualTo(oneAtATimeFromTheEnd(text, edits));
    }

    @Example
    void theModelAgreesOnTheCasesTheOldPropertyNeverMade() {
        var text = "abcdef";
        var at2 = new Lsp.Span(new Lsp.Pos(0, 2), new Lsp.Pos(0, 2));
        var edits = List.of(new Lsp.Edit(at2, "1"), new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 2), new Lsp.Pos(0, 4)), "R"),
                new Lsp.Edit(at2, "2"), new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 4), new Lsp.Pos(0, 5)), "S"));
        assertThat(oneAtATimeFromTheEnd(text, edits)).isEqualTo("ab12RSf");
        assertThat(Lsp.apply(text, edits)).isEqualTo("ab12RSf");
    }

    /** An edit that overlaps another is always refused, whatever the order, and whatever else is in the list. */
    @Property(tries = 400)
    void anEditThatOverlapsAnotherIsAlwaysRefused(@ForAll("texts") String text, @ForAll("cuts") List<Integer> cuts,
                                                  @ForAll long seed, @ForAll @IntRange(min = 1, max = 5) int into,
                                                  @ForAll @IntRange(min = 1, max = 5) int past,
                                                  @ForAll boolean insert) {
        var edits = disjoint(text, cuts);
        var wide = edits.stream().filter(e -> Lsp.index(text, e.span().end()) - Lsp.index(text, e.span().start()) >= 2)
                .findFirst();
        Assume.that(wide.isPresent());
        int from = Lsp.index(text, wide.get().span().start());
        int to = Lsp.index(text, wide.get().span().end());
        int inside = from + 1 + (into - 1) % (to - from - 1); // strictly inside the replaced text
        int far = Math.min(text.length(), to + past);
        var intruder = new Lsp.Edit(new Lsp.Span(Lsp.pos(text, inside), Lsp.pos(text, insert ? inside : far)), "!");
        var all = new ArrayList<>(edits);
        all.add(intruder);
        java.util.Collections.shuffle(all, new Random(seed));
        assertThat(Lsp.overlap(all)).isTrue();
        assertThat(Lsp.refusal(new Lsp.WorkspaceEdit(Map.of(FILE, all), List.of()))).isPresent();
    }

    /** Edits that only touch (an insert where another edit starts or ends, one after another) are not overlaps. */
    @Example
    void editsThatOnlyTouchAreNotOverlaps() {
        var at = new Lsp.Pos(0, 2);
        var replace = new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 2), new Lsp.Pos(0, 4)), "X");
        var before = new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 0), at), "Y");
        var insertAtStart = new Lsp.Edit(new Lsp.Span(at, at), "I");
        var insertAtEnd = new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 4), new Lsp.Pos(0, 4)), "J");
        assertThat(Lsp.overlap(List.of(before, replace, insertAtStart, insertAtEnd))).isFalse();
        assertThat(Lsp.apply("abcdef", List.of(replace, insertAtEnd, before, insertAtStart))).isEqualTo("YIXJef");
    }

    /** Inserts at one place come out in the order the server listed them, as the protocol says. */
    @Example
    void insertsAtOnePlaceKeepTheirListedOrder() {
        var at = new Lsp.Span(new Lsp.Pos(0, 1), new Lsp.Pos(0, 1));
        var edits = List.of(new Lsp.Edit(at, "1"), new Lsp.Edit(at, "2"), new Lsp.Edit(at, "3"));
        assertThat(Lsp.apply("ab", edits)).isEqualTo("a123b");
    }

    /** An empty workspace edit changes nothing and is empty, however it is built. */
    @Property(tries = 200)
    void anEmptyWorkspaceEditChangesNothing(@ForAll("texts") String text) {
        var texts = Map.of(FILE, text);
        assertThat(Lsp.WorkspaceEdit.EMPTY.applyTo(texts)).isEmpty();
        assertThat(Lsp.refusal(Lsp.WorkspaceEdit.EMPTY)).isEmpty();
        var noEdits = new Lsp.WorkspaceEdit(Map.of(FILE, List.of()), List.of());
        assertThat(noEdits).isEqualTo(Lsp.WorkspaceEdit.EMPTY);
        assertThat(noEdits.isEmpty()).isTrue();
        assertThat(Lsp.mapIndex(text, List.of(), text.length() / 2)).isEqualTo(text.length() / 2);
    }

    /** A caret before every edit stays; one after every edit moves by what they added or removed. */
    @Property(tries = 300)
    void aCaretMovesWithTheEditsBeforeIt(@ForAll("texts") String text, @ForAll("cuts") List<Integer> cuts) {
        var edits = disjoint(text, cuts);
        Assume.that(!edits.isEmpty());
        int first = Lsp.index(text, edits.getFirst().span().start());
        int last = Lsp.index(text, edits.getLast().span().end());
        int delta = Lsp.apply(text, edits).length() - text.length();
        assertThat(Lsp.mapIndex(text, edits, first)).isEqualTo(first);
        assertThat(Lsp.mapIndex(text, edits, last)).isEqualTo(last + delta);
        assertThat(Lsp.mapIndex(text, edits, text.length())).isEqualTo(text.length() + delta);
    }

    @Example
    void quickFixesComeFirstEachGroupInItsOrder() {
        var a = new Lsp.Action("a", "refactor", Optional.empty(), false, 1);
        var b = new Lsp.Action("b", "quickfix", Optional.empty(), false, 2);
        var c = new Lsp.Action("c", "", Optional.empty(), false, 3);
        var d = new Lsp.Action("d", "quickfix.import", Optional.empty(), false, 4);
        assertThat(Lsp.quickFixesFirst(List.of(a, b, c, d))).containsExactly(b, d, a, c);
    }

    @Example
    void onlyProblemsAtTheCaretOrUnderTheSelectionAreSentWithAnAction() {
        var one = new Lsp.Diagnostic(new Lsp.Span(new Lsp.Pos(1, 2), new Lsp.Pos(1, 5)), Lsp.Severity.ERROR, "m", "");
        var two = new Lsp.Diagnostic(new Lsp.Span(new Lsp.Pos(4, 0), new Lsp.Pos(4, 1)), Lsp.Severity.ERROR, "n", "");
        var caret = new Lsp.Span(new Lsp.Pos(1, 5), new Lsp.Pos(1, 5)); // at the end of a problem still touches it
        assertThat(Lsp.touching(List.of(one, two), caret)).containsExactly(one);
        assertThat(Lsp.touching(List.of(one, two), new Lsp.Span(new Lsp.Pos(1, 6), new Lsp.Pos(1, 6)))).isEmpty();
        assertThat(Lsp.touching(List.of(one, two), new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(9, 0))))
                .containsExactly(one, two);
    }

    @Example
    void aWordEndsWhereTheNameEnds() {
        assertThat(Lsp.wordEnd("foo_bar.baz", 2)).isEqualTo(7);
        assertThat(Lsp.wordEnd("foo.", 3)).isEqualTo(3);
        assertThat(Lsp.wordEnd("", 0)).isZero();
    }

    @Provide
    Arbitrary<String> codeText() {
        return Arbitraries.of("a", "Z", "_", "$", "9", " ", "(", ".", "\n", "ệ", "😀").list().ofMaxSize(40)
                .map(parts -> String.join("", parts));
    }

    /** The word at a character is a whole name: it holds the character, is all word characters and cannot grow. */
    @Property
    void theWordAtACharacterIsTheWholeNameItIsPartOf(@ForAll("codeText") String text, @ForAll @IntRange(min = -3, max = 45) int index) {
        var word = Lsp.wordAt(text, index);
        if (index < 0 || index >= text.length() || !Lsp.isWord(text.charAt(index))) {
            assertThat(word).isEmpty();
            return;
        }
        var w = word.orElseThrow();
        assertThat(w.start()).isLessThanOrEqualTo(index);
        assertThat(w.end()).isGreaterThan(index);
        assertThat(text.substring(w.start(), w.end()).chars().allMatch(c -> Lsp.isWord((char) c))).isTrue();
        assertThat(w.start() == 0 || !Lsp.isWord(text.charAt(w.start() - 1))).isTrue();
        assertThat(w.end() == text.length() || !Lsp.isWord(text.charAt(w.end()))).isTrue();
    }

    @Example
    void aWordAtACharacterOfWhitespaceOrPunctuationIsNone() {
        assertThat(Lsp.wordAt("foo_bar.baz", 3)).contains(new TextRange(0, 7));
        assertThat(Lsp.wordAt("foo_bar.baz", 7)).isEmpty();
        assertThat(Lsp.wordAt("foo_bar.baz", 8)).contains(new TextRange(8, 11));
        assertThat(Lsp.wordAt("a b", 1)).isEmpty();
        assertThat(Lsp.wordAt("", 0)).isEmpty();
    }

    // ---- symbols ------------------------------------------------------------------------------

    private static final Path SYMBOLS_FILE = Path.of("/project/a.py");

    /** The depths of a tree's symbols in document order: it starts at the top, and goes at most one level deeper. */
    @Provide
    Arbitrary<List<Integer>> depths() {
        return Arbitraries.integers().between(0, 3).list().ofMaxSize(25).map(raw -> {
            var out = new ArrayList<Integer>();
            int last = -1;
            for (int d : raw) {
                last = Math.min(d, last + 1);
                out.add(last);
            }
            return out;
        });
    }

    /** A tree whose symbols, in document order, are named {@code 0}, {@code 1}, ... at the given depths. */
    private static List<Lsp.Outline> tree(List<Integer> depths) {
        var roots = new ArrayList<Object[]>(); // each: name, children (a list of the same)
        var path = new ArrayList<List<Object[]>>(); // the child lists from the top down to the last symbol's parent
        path.add(roots);
        for (int i = 0; i < depths.size(); i++) {
            while (path.size() > depths.get(i) + 1) {
                path.removeLast();
            }
            var children = new ArrayList<Object[]>();
            path.getLast().add(new Object[] {String.valueOf(i), children});
            path.add(children);
        }
        return outlines(roots);
    }

    @SuppressWarnings("unchecked")
    private static List<Lsp.Outline> outlines(List<Object[]> nodes) {
        var out = new ArrayList<Lsp.Outline>();
        for (var n : nodes) {
            out.add(new Lsp.Outline((String) n[0], Lsp.SymbolKind.FUNCTION, new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 1)),
                    outlines((List<Object[]>) n[1])));
        }
        return out;
    }

    /** Flattening a tree of document symbols keeps each symbol once, in document order, at its depth. */
    @Property(tries = 400)
    void flatteningKeepsEverySymbolOnceInDocumentOrder(@ForAll("depths") List<Integer> depths) {
        var flat = Lsp.flattenOutline(SYMBOLS_FILE, tree(depths));
        assertThat(flat).extracting(Lsp.Symbol::name)
                .containsExactlyElementsOf(java.util.stream.IntStream.range(0, depths.size()).mapToObj(String::valueOf).toList());
        assertThat(flat).extracting(Lsp.Symbol::depth).containsExactlyElementsOf(depths);
    }

    /** A child's depth is its parent's plus one, and its container is the parent's name; a top-level one has none. */
    @Property(tries = 400)
    void aChildIsOneDeeperThanItsParentAndNamesIt(@ForAll("depths") List<Integer> depths) {
        var flat = Lsp.flattenOutline(SYMBOLS_FILE, tree(depths));
        var byName = new HashMap<String, Lsp.Symbol>();
        flat.forEach(s -> byName.put(s.name(), s));
        for (var s : flat) {
            if (s.depth() == 0) {
                assertThat(s.container()).isEmpty();
            } else {
                assertThat(byName.get(s.container()).depth()).isEqualTo(s.depth() - 1);
                assertThat(Integer.parseInt(s.container())).isLessThan(Integer.parseInt(s.name()));
            }
            assertThat(s.at().file()).isEqualTo(SYMBOLS_FILE);
        }
    }

    @Provide
    Arbitrary<List<String>> symbolNames() {
        return Arbitraries.strings().withChars('a', 'b', 'c', 'D').ofMaxLength(5).list().ofMaxSize(12);
    }

    /** A symbol search keeps only matches, each once and from the given ones; an empty query keeps the order. */
    @Property(tries = 300)
    void aSymbolSearchOnlyKeepsMatchesOnceAndAnEmptyQueryKeepsTheOrder(@ForAll("symbolNames") List<String> names,
                                                                      @ForAll @net.jqwik.api.constraints.StringLength(max = 3)
                                                                      @net.jqwik.api.constraints.CharRange(from = 'a', to = 'd') String query,
                                                                      @ForAll @IntRange(min = 1, max = 15) int limit) {
        var all = new ArrayList<Lsp.Symbol>();
        for (int i = 0; i < names.size(); i++) {
            all.add(new Lsp.Symbol(names.get(i), Lsp.SymbolKind.OTHER, "", new Lsp.Location(SYMBOLS_FILE,
                    new Lsp.Span(new Lsp.Pos(i, 0), new Lsp.Pos(i, 0))), 0)); // the line makes each one different
        }
        var got = Search.symbols(all, query, limit);
        assertThat(got).hasSizeLessThanOrEqualTo(limit);
        assertThat(all).containsAll(got);
        assertThat(got).doesNotHaveDuplicates();
        for (var s : got) {
            assertThat(Search.tier(s.name().toLowerCase(), query)).isGreaterThanOrEqualTo(0);
        }
        if (query.isEmpty()) {
            assertThat(got).containsExactlyElementsOf(all.subList(0, Math.min(limit, all.size())));
        }
    }

    /**
     * The order {@link Search#symbols} states: names that start with the query, then those that contain it, then
     * those with its letters in order; shorter names first within a tier; ties in the order given. Nothing that
     * matches is lost when the limit is large.
     */
    @Property(tries = 500)
    void aSymbolSearchRanksStartsWithBeforeContainsBeforeLettersInOrderThenShorterThenAsGiven(
            @ForAll("symbolNames") List<String> names,
            @ForAll @net.jqwik.api.constraints.StringLength(min = 1, max = 3)
            @net.jqwik.api.constraints.CharRange(from = 'a', to = 'd') String query) {
        var all = new ArrayList<Lsp.Symbol>();
        for (int i = 0; i < names.size(); i++) {
            all.add(new Lsp.Symbol(names.get(i), Lsp.SymbolKind.OTHER, "", new Lsp.Location(SYMBOLS_FILE,
                    new Lsp.Span(new Lsp.Pos(i, 0), new Lsp.Pos(i, 0))), 0));
        }
        var got = Search.symbols(all, query, 100);
        var q = query.toLowerCase();
        assertThat(got).containsExactlyInAnyOrderElementsOf(all.stream()
                .filter(s -> Search.tier(s.name().toLowerCase(), q) >= 0).toList());
        for (int i = 0; i + 1 < got.size(); i++) {
            var a = got.get(i);
            var b = got.get(i + 1);
            int tierA = Search.tier(a.name().toLowerCase(), q);
            int tierB = Search.tier(b.name().toLowerCase(), q);
            assertThat(tierA).isLessThanOrEqualTo(tierB);
            if (tierA == tierB) {
                assertThat(a.name().length()).isLessThanOrEqualTo(b.name().length());
                if (a.name().length() == b.name().length()) {
                    assertThat(a.at().span().start().line()).isLessThan(b.at().span().start().line());
                }
            }
        }
        for (var s : got) {
            var name = s.name().toLowerCase();
            int tier = Search.tier(name, q);
            assertThat(tier == 0).isEqualTo(name.startsWith(q));
            assertThat(tier == 1).isEqualTo(!name.startsWith(q) && name.contains(q));
        }
    }

    @Example
    void aSymbolSearchOrdersTheDocumentedExample() {
        var names = List.of("xabcx", "a_b_c", "abc", "zabc", "ab", "abcd", "other");
        var all = new ArrayList<Lsp.Symbol>();
        for (int i = 0; i < names.size(); i++) {
            all.add(new Lsp.Symbol(names.get(i), Lsp.SymbolKind.OTHER, "", new Lsp.Location(SYMBOLS_FILE,
                    new Lsp.Span(new Lsp.Pos(i, 0), new Lsp.Pos(i, 0))), 0));
        }
        assertThat(Search.symbols(all, "abc", 50)).extracting(Lsp.Symbol::name)
                .containsExactly("abc", "abcd", "zabc", "xabcx", "a_b_c");
    }

    @Property
    void aServerStatusReadsBackAsTheStateItWasMadeFor(@ForAll @net.jqwik.api.constraints.StringLength(max = 12) String name) {
        assertThat(Lsp.Status.starting("python", name).state()).isEqualTo(Lsp.ServerState.STARTING);
        assertThat(Lsp.Status.ready("python", name).state()).isEqualTo(Lsp.ServerState.READY);
        assertThat(Lsp.Status.missing("python", name).state()).isEqualTo(Lsp.ServerState.MISSING);
        assertThat(Lsp.Status.failed("python", name).state()).isEqualTo(Lsp.ServerState.FAILED);
    }

    @Example
    void aNameSpanKeepsAOneLineRangeAndOtherwiseGoesToItsStart() {
        var name = new Lsp.Span(new Lsp.Pos(3, 4), new Lsp.Pos(3, 9));
        assertThat(Lsp.nameSpan(name)).isEqualTo(name);
        var body = new Lsp.Span(new Lsp.Pos(3, 4), new Lsp.Pos(8, 1));
        assertThat(Lsp.nameSpan(body)).isEqualTo(new Lsp.Span(new Lsp.Pos(3, 4), new Lsp.Pos(3, 4)));
    }

    @Example
    void snippetsLoseTheirPlaceholders() {
        assertThat(Lsp.flatten("greet(${1:name}, ${2:greeting})$0")).isEqualTo("greet(name, greeting)");
        assertThat(Lsp.flatten("for ${1:x} in ${2:${3:xs}}:")).isEqualTo("for x in xs:");
        assertThat(Lsp.flatten("price: \\$5")).isEqualTo("price: $5");
    }

    @Example
    void acceptingReplacesTheWordBeforeTheCaret() {
        var c = new Lsp.Completion("path", "module", "path", Lsp.Kind.MODULE, Optional.empty(), "a");
        var done = Lsp.accept("os.pa\n", 3, 5, c);
        assertThat(done.text().toString()).isEqualTo("os.path\n");
        assertThat(done.caret()).isEqualTo(7);
    }

    @Example
    void acceptingAddsTheImportTheServerAskedFor() {
        var text = "class A {\n    Lis\n}\n";
        var importing = new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0)), "import java.util.List;\n\n");
        var c = new Lsp.Completion("List", "java.util", "List", Lsp.Kind.INTERFACE, Optional.empty(), "a",
                List.of(importing), "", 0);
        int caret = text.indexOf("Lis") + 3;
        var done = Lsp.accept(text, caret - 3, caret, c);
        assertThat(done.text()).isEqualTo("import java.util.List;\n\nclass A {\n    List\n}\n");
        assertThat(done.text().substring(0, done.caret())).endsWith("    List");
    }

    /**
     * Accepting is one batch of edits: the word's replacement and every edit of {@code also} before or after it, each
     * at its place in the text the server was asked about; the caret ends just after the inserted word.
     */
    @Property
    void acceptingIsTheWordAndItsEditsInOneBatch(@ForAll("completable") String text, @ForAll long seed) {
        var r = new Random(seed);
        int caret = r.nextInt(text.length() + 1);
        int from = r.nextInt(caret + 1);
        var also = new ArrayList<Lsp.Edit>();
        also.addAll(spans(text, r, 0, from));
        also.addAll(spans(text, r, caret, text.length()));
        var c = new Lsp.Completion("word", "", "WORD", Lsp.Kind.OTHER, Optional.empty(), "word", also, "", 0);
        var done = Lsp.accept(text, from, caret, c);
        var batch = new ArrayList<>(also);
        batch.add(new Lsp.Edit(new Lsp.Span(Lsp.pos(text, from), Lsp.pos(text, caret)), "WORD"));
        assertThat(done.text()).isEqualTo(Lsp.apply(text, batch));
        assertThat(done.text().substring(done.caret() - 4, done.caret())).isEqualTo("WORD");
    }

    /** An edit that overlaps the word being replaced is left out, as if the server had not sent it. */
    @Property
    void anEditOverTheWordIsLeftOut(@ForAll("completable") String text, @ForAll long seed) {
        Assume.that(text.length() >= 2);
        var r = new Random(seed);
        int caret = 1 + r.nextInt(text.length());
        int from = r.nextInt(caret);
        int a = r.nextInt(caret);
        int b = Math.max(a + 1, from + 1 + r.nextInt(text.length() - from));
        var over = new Lsp.Edit(new Lsp.Span(Lsp.pos(text, a), Lsp.pos(text, b)), "zz");
        var plain = new Lsp.Completion("word", "", "WORD", Lsp.Kind.OTHER, Optional.empty(), "word");
        var with = new Lsp.Completion("word", "", "WORD", Lsp.Kind.OTHER, Optional.empty(), "word", List.of(over),
                "", 0);
        assertThat(Lsp.accept(text, from, caret, with)).isEqualTo(Lsp.accept(text, from, caret, plain));
    }

    /**
     * Resolving fills in and settles: the result has nothing more to ask, resolving it again with the same answer gives
     * it back, and what goes in and where stays the listing's.
     */
    @Property
    void resolvingSettlesAndKeepsWhatGoesIn(@ForAll("items") Lsp.Completion listed, @ForAll("items") Lsp.Completion answer) {
        var done = Lsp.resolved(listed, answer);
        assertThat(done.unresolved()).isFalse();
        assertThat(Lsp.resolved(done, answer)).isEqualTo(done);
        assertThat(List.of(done.label(), done.insert(), done.sort(), done.edit(), done.kind()))
                .isEqualTo(List.of(listed.label(), listed.insert(), listed.sort(), listed.edit(), listed.kind()));
        assertThat(done.also()).isEqualTo(listed.also().isEmpty() ? answer.also() : listed.also());
    }

    /**
     * Edits that come after the word was typed touch only the text before it: from {@code start} on the text is the same,
     * the caret moves by what they changed, and with none before {@code start} nothing changes.
     */
    @Property
    void lateEditsLeaveTheTypedWordAndWhatFollows(@ForAll("completable") String text, @ForAll long seed) {
        var r = new Random(seed);
        int start = r.nextInt(text.length() + 1);
        int caret = start + r.nextInt(text.length() - start + 1);
        var before = spans(text, r, 0, start);
        var also = new ArrayList<>(before);
        also.addAll(spans(text, r, start, text.length()).stream()
                .filter(e -> Lsp.index(text, e.span().end()) > start).toList());
        var done = Lsp.late(text, start, caret, also);
        assertThat(done.text()).endsWith(text.substring(start));
        assertThat(done.caret() - caret).isEqualTo(done.text().length() - text.length());
        assertThat(done.text()).isEqualTo(Lsp.apply(text, before));
        if (before.isEmpty()) {
            assertThat(done).isEqualTo(new Lsp.Accepted(text, caret));
        }
    }

    @Provide
    Arbitrary<Lsp.Completion> items() {
        var words = Arbitraries.of("", "List", "java.util", "An ordered collection.");
        var edits = Arbitraries.of(List.<Lsp.Edit>of(), List.of(new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 0),
                new Lsp.Pos(0, 0)), "import java.util.List;\n")));
        return net.jqwik.api.Combinators.combine(words, words, Arbitraries.of(Lsp.Kind.class), edits, words,
                        Arbitraries.longs().between(0, 3))
                .as((label, detail, kind, also, doc, ref) -> new Lsp.Completion(label, detail, label, kind,
                        Optional.empty(), label, also, doc, ref));
    }

    @Provide
    Arbitrary<String> completable() {
        return Arbitraries.strings().withChars("ab\n").ofMaxLength(30);
    }

    /** Up to three edits in {@code [from, to]} of {@code text} that do not overlap, in order. */
    private static List<Lsp.Edit> spans(String text, Random r, int from, int to) {
        int n = r.nextInt(4) * 2;
        var cuts = new ArrayList<Integer>();
        for (int i = 0; i < n; i++) {
            cuts.add(from + r.nextInt(to - from + 1));
        }
        cuts.sort(null);
        var out = new ArrayList<Lsp.Edit>();
        for (int i = 0; i < n; i += 2) {
            out.add(new Lsp.Edit(new Lsp.Span(Lsp.pos(text, cuts.get(i)), Lsp.pos(text, cuts.get(i + 1))),
                    "x".repeat(r.nextInt(3))));
        }
        return out;
    }

    @Example
    void filteringPutsPrefixesFirst() {
        var items = List.of(item("isPath", "1"), item("path", "2"), item("pathsep", "3"), item("other", "0"),
                item("PATH_MAX", "0"));
        assertThat(Lsp.filter(items, "pa", 10)).extracting(Lsp.Completion::label)
                .containsExactly("path", "pathsep", "PATH_MAX", "isPath");
    }

    private static Lsp.Completion item(String label, String sort) {
        return new Lsp.Completion(label, "", label, Lsp.Kind.OTHER, Optional.empty(), sort);
    }
}
