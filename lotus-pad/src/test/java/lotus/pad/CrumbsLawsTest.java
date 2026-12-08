package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.pad.lsp.Lsp;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** The laws of the breadcrumbs' segments, bounds and symbol rows. */
class CrumbsLawsTest {

  @Provide
  Arbitrary<List<String>> names() {
    return Arbitraries.strings()
        .alpha()
        .numeric()
        .ofMinLength(1)
        .ofMaxLength(8)
        .list()
        .ofMaxSize(6);
  }

  private static Path under(Path top, List<String> names) {
    var p = top;
    for (var n : names) {
      p = p.resolve(n);
    }
    return p;
  }

  private static void aChainDownTo(List<Crumbs.Segment> segments, Path file) {
    for (var s : segments) {
      assertThat(file.startsWith(s.folder())).isTrue();
      assertThat(s.label()).isNotEmpty();
    }
    for (int i = 1; i < segments.size(); i++) {
      assertThat(segments.get(i).folder().getParent()).isEqualTo(segments.get(i - 1).folder());
    }
    if (!segments.isEmpty()) {
      assertThat(segments.getLast().folder()).isEqualTo(file.getParent());
    }
  }

  @Property
  void aFileInTheProjectGoesFromTheProjectFolderToItsOwn(
      @ForAll("names") List<String> above, @ForAll("names") List<String> below) {
    var root = under(Path.of("/w", "project"), above);
    var file = under(root, below).resolve("Main.java");
    var segments = Crumbs.segments(root, file);
    aChainDownTo(segments, file);
    assertThat(segments.getFirst().folder()).isEqualTo(root);
    assertThat(segments).hasSize(below.size() + 1);
    var joined = new ArrayList<String>();
    segments.forEach(s -> joined.add(s.label()));
    joined.add(file.getFileName().toString());
    var place = root.getFileName().resolve(root.relativize(file)).toString();
    assertThat(String.join("/", joined)).isEqualTo(place);
  }

  @Property
  void aFileOutsideTheProjectGoesFromTheTopOfItsPath(@ForAll("names") List<String> names) {
    var file = under(Path.of("/elsewhere"), names).resolve("notes.txt");
    var segments = Crumbs.segments(Path.of("/w", "project"), file);
    aChainDownTo(segments, file);
    assertThat(segments.getFirst().folder()).isEqualTo(Path.of("/elsewhere"));
    assertThat(segments).hasSize(names.size() + 1);
  }

  @Property
  void boundingKeepsTheFirstAndCountsTheRest(
      @ForAll @IntRange(min = 0, max = 300) int n, @ForAll @IntRange(min = 0, max = 300) int max) {
    var items = new ArrayList<Integer>();
    for (int i = 0; i < n; i++) {
      items.add(i);
    }
    var b = Crumbs.bounded(items, max);
    assertThat(b.shown()).isEqualTo(items.subList(0, Math.min(n, max)));
    assertThat(b.shown().size() + b.more()).isEqualTo(n);
  }

  private static Lsp.Symbol symbol(int i, int depth) {
    var at = new Lsp.Span(new Lsp.Pos(i, 0), new Lsp.Pos(i, 4));
    return new Lsp.Symbol(
        "s" + i, Lsp.SymbolKind.FUNCTION, "", new Lsp.Location(Path.of("/A.java"), at), depth, at);
  }

  @Provide
  Arbitrary<List<Lsp.Symbol>> outlines() {
    return Arbitraries.integers()
        .between(0, 3)
        .list()
        .ofMaxSize(260)
        .map(depths -> {
          var out = new ArrayList<Lsp.Symbol>();
          for (int i = 0; i < depths.size(); i++) {
            out.add(symbol(i, depths.get(i)));
          }
          return out;
        });
  }

  @Property
  void theSymbolRowsAreTheOutlineInOrderWithThePressedOneChecked(
      @ForAll("outlines") List<Lsp.Symbol> symbols,
      @ForAll @IntRange(min = -1, max = 260) int pressed,
      @ForAll @IntRange(min = 0, max = 250) int max) {
    var chosen =
        pressed >= 0 && pressed < symbols.size()
            ? Optional.of(symbols.get(pressed))
            : Optional.<Lsp.Symbol>empty();
    var rows = Crumbs.symbolRows(symbols, chosen, max);
    var shown = rows.shown().stream().map(Crumbs.SymbolRow::symbol).toList();
    assertThat(shown).isEqualTo(symbols.subList(0, Math.min(symbols.size(), max)));
    assertThat(shown.size() + rows.more()).isEqualTo(symbols.size());
    var checked = rows.shown().stream().filter(Crumbs.SymbolRow::chosen).toList();
    assertThat(checked).hasSizeLessThanOrEqualTo(1);
    assertThat(checked.size() == 1).isEqualTo(chosen.filter(shown::contains).isPresent());
    checked.forEach(r -> assertThat(Optional.of(r.symbol())).isEqualTo(chosen));
  }
}
