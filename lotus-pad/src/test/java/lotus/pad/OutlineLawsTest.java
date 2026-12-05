package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** The outline's rows and the symbol the caret is in. */
class OutlineLawsTest {

    private static final Path FILE = Path.of("f.java");

    /**
     * A document's symbols as a server's tree flattens them: depths that go down by one at most, each a line of its
     * own, a symbol's whole running to the line before its next sibling or a shallower one.
     */
    @Provide
    Arbitrary<List<Lsp.Symbol>> outlines() {
        return Arbitraries.integers().between(0, 3).list().ofMaxSize(30).map(steps -> {
            var depths = new ArrayList<Integer>();
            int d = 0;
            for (var s : steps) {
                d = depths.isEmpty() ? 0 : Math.min(d + 1, Math.max(0, s == 3 ? d + 1 : d - s));
                d = Math.min(d, depths.isEmpty() ? 0 : depths.getLast() + 1);
                depths.add(d);
            }
            var out = new ArrayList<Lsp.Symbol>();
            for (int i = 0; i < depths.size(); i++) {
                int end = depths.size();
                for (int j = i + 1; j < depths.size(); j++) {
                    if (depths.get(j) <= depths.get(i)) {
                        end = j;
                        break;
                    }
                }
                var name = new Lsp.Span(new Lsp.Pos(i * 2, 4), new Lsp.Pos(i * 2, 8));
                var whole = new Lsp.Span(new Lsp.Pos(i * 2, 0), new Lsp.Pos(end * 2 - 1, 1));
                out.add(new Lsp.Symbol("s" + (i % 4), Lsp.SymbolKind.CLASS, "", new Lsp.Location(FILE, name),
                        depths.get(i), whole));
            }
            return List.copyOf(out);
        });
    }

    @Property
    void withNothingFoldedEverySymbolIsARowInOrder(@ForAll("outlines") List<Lsp.Symbol> symbols) {
        assertThat(Outline.rows(symbols, Set.of()).stream().map(Outline.Row::symbol).toList()).isEqualTo(symbols);
    }

    /** A row is never under a folded symbol, and every symbol not under one is a row. */
    @Property
    void foldingHidesExactlyWhatIsUnderTheFolded(@ForAll("outlines") List<Lsp.Symbol> symbols,
                                                 @ForAll List<@IntRange(max = 29) Integer> picks) {
        var folded = new HashSet<String>();
        for (var p : picks) {
            if (p < symbols.size()) {
                folded.add(Outline.key(symbols, p));
            }
        }
        var rows = Outline.rows(symbols, folded);
        var expected = new ArrayList<Lsp.Symbol>();
        int hideDeeperThan = Integer.MAX_VALUE;
        for (int i = 0; i < symbols.size(); i++) {
            var s = symbols.get(i);
            if (s.depth() > hideDeeperThan) {
                continue;
            }
            hideDeeperThan = Integer.MAX_VALUE;
            expected.add(s);
            boolean parent = i + 1 < symbols.size() && symbols.get(i + 1).depth() > s.depth();
            if (parent && folded.contains(Outline.key(symbols, i))) {
                hideDeeperThan = s.depth();
            }
        }
        assertThat(rows.stream().map(Outline.Row::symbol).toList()).isEqualTo(expected);
        assertThat(rows).allSatisfy(r -> assertThat(r.open()).isEqualTo(!r.parent() || !folded.contains(r.key())));
    }

    /** A symbol's key names it and what holds it, so the same tree gives the same keys. */
    @Property
    void aKeyEndsWithTheNameAndStartsWithItsOutermostHolder(@ForAll("outlines") List<Lsp.Symbol> symbols) {
        for (int i = 0; i < symbols.size(); i++) {
            var parts = Outline.key(symbols, i).split("\u0000");
            assertThat(parts).hasSize(symbols.get(i).depth() + 1);
            assertThat(parts[parts.length - 1]).isEqualTo(symbols.get(i).name());
        }
    }

    /** When a symbol holds the caret, the one chosen does, and none deeper does. */
    @Property
    void theCaretsSymbolIsTheDeepestThatHoldsIt(@ForAll("outlines") List<Lsp.Symbol> symbols,
                                                @ForAll @IntRange(max = 70) int line, @ForAll @IntRange(max = 9) int ch) {
        var caret = new Lsp.Pos(line, ch);
        var chosen = Outline.current(symbols, caret);
        var holding = symbols.stream().filter(s -> Outline.holds(s.range(), caret)).toList();
        if (holding.isEmpty()) {
            chosen.ifPresent(c -> assertThat(c.at().span().start()).isLessThanOrEqualTo(caret));
            return;
        }
        assertThat(chosen).isPresent();
        assertThat(Outline.holds(chosen.get().range(), caret)).isTrue();
        int deepest = holding.stream().mapToInt(Lsp.Symbol::depth).max().orElseThrow();
        assertThat(chosen.get().depth()).isEqualTo(deepest);
    }

    @Property
    void noSymbolsNoCaretSymbol(@ForAll @IntRange(max = 50) int line) {
        assertThat(Outline.current(List.of(), new Lsp.Pos(line, 0))).isEmpty();
    }

    /**
     * The breadcrumbs' symbols end at the caret's symbol, start at the top, go down one level at a time, and keep the
     * outline's order; in a tree whose wholes hold what they hold, each holds the caret.
     */
    @Property
    void theCaretsPathRunsFromTheTopDownToItsSymbol(@ForAll("outlines") List<Lsp.Symbol> symbols,
                                                    @ForAll @IntRange(max = 70) int line,
                                                    @ForAll @IntRange(max = 9) int ch) {
        var caret = new Lsp.Pos(line, ch);
        var path = Outline.path(symbols, caret);
        var current = Outline.current(symbols, caret);
        assertThat(path.isEmpty()).isEqualTo(current.isEmpty());
        if (path.isEmpty()) {
            return;
        }
        assertThat(path.getLast()).isEqualTo(current.get());
        for (int i = 0; i < path.size(); i++) {
            assertThat(path.get(i).depth()).isEqualTo(i);
            if (i > 0) {
                assertThat(symbols.indexOf(path.get(i - 1))).isLessThan(symbols.indexOf(path.get(i)));
            }
            if (Outline.holds(current.get().range(), caret)) {
                assertThat(Outline.holds(path.get(i).range(), caret)).isTrue();
            }
        }
    }

    @Property
    void noSymbolsNoPath(@ForAll @IntRange(max = 50) int line) {
        assertThat(Outline.path(List.of(), new Lsp.Pos(line, 0))).isEmpty();
    }
}
