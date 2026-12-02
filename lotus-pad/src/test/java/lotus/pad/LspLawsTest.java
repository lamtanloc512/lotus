package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.TextRange;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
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
