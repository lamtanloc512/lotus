package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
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

    // ---- symbols ------------------------------------------------------------------------------

    private static final Path FILE = Path.of("/project/a.py");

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
        var flat = Lsp.flattenOutline(FILE, tree(depths));
        assertThat(flat).extracting(Lsp.Symbol::name)
                .containsExactlyElementsOf(java.util.stream.IntStream.range(0, depths.size()).mapToObj(String::valueOf).toList());
        assertThat(flat).extracting(Lsp.Symbol::depth).containsExactlyElementsOf(depths);
    }

    /** A child's depth is its parent's plus one, and its container is the parent's name; a top-level one has none. */
    @Property(tries = 400)
    void aChildIsOneDeeperThanItsParentAndNamesIt(@ForAll("depths") List<Integer> depths) {
        var flat = Lsp.flattenOutline(FILE, tree(depths));
        var byName = new HashMap<String, Lsp.Symbol>();
        flat.forEach(s -> byName.put(s.name(), s));
        for (var s : flat) {
            if (s.depth() == 0) {
                assertThat(s.container()).isEmpty();
            } else {
                assertThat(byName.get(s.container()).depth()).isEqualTo(s.depth() - 1);
                assertThat(Integer.parseInt(s.container())).isLessThan(Integer.parseInt(s.name()));
            }
            assertThat(s.at().file()).isEqualTo(FILE);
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
            all.add(new Lsp.Symbol(names.get(i), Lsp.SymbolKind.OTHER, "", new Lsp.Location(FILE,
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
