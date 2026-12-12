package lotus.studio.domain.outline;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lotus.studio.domain.lsp.Lsp;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** The outline's rows and the symbol the caret is in. */
class OutlinePageLawsTest {

  private static final Path FILE = Path.of("f.java");

  /**
   * A document's symbols as a server's tree flattens them: depths that go down by one at most, each
   * a line of its own, a symbol's whole running to the line before its next sibling or a shallower
   * one.
   */
  @Provide
  Arbitrary<List<Lsp.Symbol>> outlines() {
    return Arbitraries.integers()
        .between(0, 3)
        .list()
        .ofMaxSize(30)
        .map(steps -> {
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
            out.add(
                new Lsp.Symbol(
                    "s" + (i % 4),
                    Lsp.SymbolKind.CLASS,
                    "",
                    new Lsp.Location(FILE, name),
                    depths.get(i),
                    whole));
          }
          return List.copyOf(out);
        });
  }

  @Property
  void withNothingFoldedEverySymbolIsARowInOrder(@ForAll("outlines") List<Lsp.Symbol> symbols) {
    assertThat(OutlinePage.rows(symbols, Set.of()).stream().map(OutlinePage.Row::symbol).toList())
        .isEqualTo(symbols);
  }

  /** A row is never under a folded symbol, and every symbol not under one is a row. */
  @Property
  void foldingHidesExactlyWhatIsUnderTheFolded(
      @ForAll("outlines") List<Lsp.Symbol> symbols,
      @ForAll List<@IntRange(max = 29) Integer> picks) {
    var keys = OutlinePage.rows(symbols, Set.of()).stream().map(OutlinePage.Row::key).toList();
    var folded = new HashSet<String>();
    for (var p : picks) {
      if (p < symbols.size()) {
        folded.add(keys.get(p));
      }
    }
    var rows = OutlinePage.rows(symbols, folded);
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
      if (parent && folded.contains(keys.get(i))) {
        hideDeeperThan = s.depth();
      }
    }
    assertThat(rows.stream().map(OutlinePage.Row::symbol).toList()).isEqualTo(expected);
    assertThat(rows)
        .allSatisfy(r -> assertThat(r.open()).isEqualTo(!r.parent() || !folded.contains(r.key())));
  }

  /** A symbol's key names it and what holds it, so the same tree gives the same keys. */
  @Property
  void aKeyEndsWithTheNameAndStartsWithItsOutermostHolder(
      @ForAll("outlines") List<Lsp.Symbol> symbols) {
    for (int i = 0; i < symbols.size(); i++) {
      var parts = OutlinePage.key(symbols, i).split("\u0000");
      assertThat(parts).hasSize(symbols.get(i).depth() + 1);
      assertThat(parts[parts.length - 1]).isEqualTo(symbols.get(i).name());
    }
  }

  /** A blank query (even only spaces) is no filter: the folded rows, as without a search. */
  @Property
  void aBlankQueryIsNoFilter(
      @ForAll("outlines") List<Lsp.Symbol> symbols, @ForAll Set<String> collapsed) {
    assertThat(OutlinePage.rows(symbols, collapsed, "  "))
        .isEqualTo(OutlinePage.rows(symbols, collapsed));
  }

  /**
   * Searching keeps every match and the ancestors holding it, folds aside, in order; a kept symbol
   * that does not match holds a match under it.
   */
  @Property
  void searchingKeepsMatchesAndTheirAncestors(
      @ForAll("outlines") List<Lsp.Symbol> symbols, @ForAll String query) {
    var rows = OutlinePage.rows(symbols, Set.of(), query);
    var needle = query.strip().toLowerCase(java.util.Locale.ROOT);
    var kept = new HashSet<Lsp.Symbol>();
    var stack = new ArrayList<Lsp.Symbol>();
    for (var s : symbols) {
      while (!stack.isEmpty() && stack.getLast().depth() >= s.depth()) {
        stack.removeLast();
      }
      if (needle.isEmpty() || s.name().toLowerCase(java.util.Locale.ROOT).contains(needle)) {
        kept.add(s);
        kept.addAll(stack);
      }
      stack.add(s);
    }
    var expected = symbols.stream().filter(kept::contains).toList();
    assertThat(rows.stream().map(OutlinePage.Row::symbol).toList()).isEqualTo(expected);
    assertThat(rows).allSatisfy(r -> assertThat(r.open()).isTrue());
  }

  /**
   * No two rows share a key, even when a server reports the same symbol twice; the view keys rows
   * by it.
   */
  @Property
  void noTwoRowsShareAKey(@ForAll("outlines") List<Lsp.Symbol> symbols) {
    var twice = new ArrayList<>(symbols);
    twice.addAll(symbols);
    var keys = OutlinePage.rows(twice, Set.of()).stream().map(OutlinePage.Row::key).toList();
    assertThat(keys).doesNotHaveDuplicates();
  }
}
