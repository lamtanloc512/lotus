package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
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
        assertThat(done.text()).isEqualTo("os.path\n");
        assertThat(done.caret()).isEqualTo(7);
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
