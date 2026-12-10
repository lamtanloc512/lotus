package lotus.studio.domain.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Rope;
import lotus.studio.domain.editor.Tab;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * The symbol the caret is in, the breadcrumbs' path to it, and how the outline follows the editor.
 */
class OutlineRulesLawsTest {

  private static final Path FILE = Path.of("/p/F.java");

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

  /** When a symbol holds the caret, the one chosen does, and none deeper does. */
  @Property
  void theCaretsSymbolIsTheDeepestThatHoldsIt(
      @ForAll("outlines") List<Lsp.Symbol> symbols,
      @ForAll @IntRange(max = 70) int line,
      @ForAll @IntRange(max = 9) int ch) {
    var caret = new Lsp.Pos(line, ch);
    var chosen = OutlineRules.current(symbols, caret);
    var holding = symbols.stream().filter(s -> OutlineRules.holds(s.range(), caret)).toList();
    if (holding.isEmpty()) {
      chosen.ifPresent(c -> assertThat(c.at().span().start()).isLessThanOrEqualTo(caret));
      return;
    }
    assertThat(chosen).isPresent();
    assertThat(OutlineRules.holds(chosen.get().range(), caret)).isTrue();
    int deepest = holding.stream().mapToInt(Lsp.Symbol::depth).max().orElseThrow();
    assertThat(chosen.get().depth()).isEqualTo(deepest);
  }

  @Property
  void noSymbolsNoCaretSymbol(@ForAll @IntRange(max = 50) int line) {
    assertThat(OutlineRules.current(List.of(), new Lsp.Pos(line, 0))).isEmpty();
  }

  /**
   * The breadcrumbs' symbols end at the caret's symbol, start at the top, go down one level at a
   * time, and keep the outline's order; in a tree whose wholes hold what they hold, each holds the
   * caret.
   */
  @Property
  void theCaretsPathRunsFromTheTopDownToItsSymbol(
      @ForAll("outlines") List<Lsp.Symbol> symbols,
      @ForAll @IntRange(max = 70) int line,
      @ForAll @IntRange(max = 9) int ch) {
    var caret = new Lsp.Pos(line, ch);
    var path = OutlineRules.path(symbols, caret);
    var current = OutlineRules.current(symbols, caret);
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
      if (OutlineRules.holds(current.get().range(), caret)) {
        assertThat(OutlineRules.holds(path.get(i).range(), caret)).isTrue();
      }
    }
  }

  @Property
  void noSymbolsNoPath(@ForAll @IntRange(max = 50) int line) {
    assertThat(OutlineRules.path(List.of(), new Lsp.Pos(line, 0))).isEmpty();
  }

  /**
   * Following a served file is about its text and keeps what was known of that file; following it
   * again changes nothing; with no served file nothing is asked.
   */
  @Property
  void followingIsAboutTheShownTextAndFollowsItself(
      @ForAll("outlines") List<Lsp.Symbol> symbols, @ForAll boolean same, @ForAll boolean served) {
    var before = Rope.of("class F {}\n");
    var known = new Outline.Ready(FILE, before, symbols);
    var text = same ? before : Rope.of("class F { int x; }\n");
    var doc = Tab.Doc.read(FILE, text, "\n", "UTF-8");
    var o = OutlineRules.follow(known, served ? Optional.of(doc) : Optional.empty());
    if (!served) {
      assertThat(o).isEqualTo(Outline.NONE);
      return;
    }
    assertThat(o.about(FILE, text)).isTrue();
    assertThat(o.symbols(FILE)).isEqualTo(symbols);
    assertThat(o == known).isEqualTo(same);
    assertThat(OutlineRules.follow(o, Optional.of(doc))).isSameAs(o);
  }
}
