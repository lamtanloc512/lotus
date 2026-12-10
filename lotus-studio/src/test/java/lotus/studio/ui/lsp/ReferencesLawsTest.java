package lotus.studio.ui.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import lotus.api.Color;
import lotus.api.Highlighter;
import lotus.kit.Theme;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.References;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * The laws of the results tab: grouping, excerpts, the filter, the walk along the list, the bounds,
 * the cells.
 */
class ReferencesLawsTest {

  private static final Path ROOT = Path.of("/project");
  private static final List<Path> FILES =
      List.of(
          ROOT.resolve("a/Main.java"),
          ROOT.resolve("a/Util.java"),
          ROOT.resolve("b/Zed.java"),
          ROOT.resolve("src/test/java/MainTest.java"),
          ROOT.resolve("src/main/java/Core.java"),
          ROOT.resolve("c/Other.java"));
  private static final int LINES = 60;

  private static Lsp.Span span(int line, int from, int endLine, int to) {
    return new Lsp.Span(new Lsp.Pos(line, from), new Lsp.Pos(endLine, to));
  }

  @Provide
  Arbitrary<References.Hit> hits() {
    return Combinators.combine(
            Arbitraries.integers().between(0, FILES.size() - 1),
            Arbitraries.integers().between(0, LINES - 1),
            Arbitraries.integers().between(0, 30),
            Arbitraries.integers().between(1, 12),
            Arbitraries.integers().between(0, 3))
        .as((f, line, from, width, more) ->
            new References.Hit(
                FILES.get(f),
                span(line, from, Math.min(LINES - 1, line + (more == 3 ? 1 : 0)), from + width),
                ""));
  }

  @Provide
  Arbitrary<List<References.Hit>> manyHits() {
    return hits().list().ofMaxSize(80);
  }

  private static String lineText(Path file, int line) {
    return (file.getFileName() + " line " + line + " \tvalue = handle(" + (line % 7) + ");")
        .repeat(1 + line % 2);
  }

  private static Map<Path, List<String>> texts() {
    var out = new HashMap<Path, List<String>>();
    for (var f : FILES) {
      var lines = new ArrayList<String>();
      for (int i = 0; i < LINES; i++) {
        lines.add(lineText(f, i));
      }
      out.put(f, lines);
    }
    return out;
  }

  private static References.View view(List<References.Hit> hits) {
    var query =
        new References.Query(
            References.Kind.REFERENCES,
            "reference",
            "References",
            "handle",
            FILES.getFirst(),
            new Lsp.Pos(0, 0));
    return References.View.of(
        query,
        new References.Loaded(hits.stream().distinct().toList(), texts(), hits.size()),
        ROOT,
        Optional.empty());
  }

  // ---- grouping
  // ----------------------------------------------------------------------------------------

  @Property
  void groupingKeepsEveryReferenceExactlyOnceAndInOrderWithinAFile(
      @ForAll("manyHits") List<References.Hit> hits) {
    var groups = References.group(hits, FILES.getFirst(), ROOT);
    var all = groups.stream().flatMap(g -> g.hits().stream()).toList();
    assertThat(all).containsExactlyInAnyOrderElementsOf(hits.stream().distinct().toList());
    assertThat(groups.stream().map(References.Group::file)).doesNotHaveDuplicates();
    for (var g : groups) {
      assertThat(g.hits()).allMatch(h -> h.file().equals(g.file()));
      for (int i = 1; i < g.hits().size(); i++) {
        var a = g.hits().get(i - 1);
        var b = g.hits().get(i);
        assertThat(a.span().start().compareTo(b.span().start())).isLessThanOrEqualTo(0);
      }
    }
  }

  @Property
  void theFileTheQuestionCameFromIsFirstAndCodeComesBeforeTests(
      @ForAll("manyHits") List<References.Hit> hits) {
    var current = FILES.getFirst();
    var files = References.group(hits, current, ROOT).stream().map(References.Group::file).toList();
    if (files.contains(current)) {
      assertThat(files.getFirst()).isEqualTo(current);
    }
    var others = files.stream().filter(f -> !f.equals(current)).toList();
    boolean seenTest = false;
    for (var f : others) {
      if (References.isTest(f)) {
        seenTest = true;
      } else {
        assertThat(seenTest).as("code after tests in %s", others).isFalse();
      }
    }
  }

  // ---- excerpts
  // ----------------------------------------------------------------------------------------

  @Property
  void excerptsNeverOverlapAndCoverEveryReferenceWithItsContextClippedToTheFile(
      @ForAll("manyHits") List<References.Hit> hits,
      @ForAll @IntRange(min = 0, max = 4) int context) {
    for (var g : References.group(hits, FILES.getFirst(), ROOT)) {
      var chunks = References.chunks(g.hits(), LINES, context);
      for (int i = 1; i < chunks.size(); i++) {
        assertThat(chunks.get(i - 1).to()).isLessThanOrEqualTo(chunks.get(i).from());
        if (context > 0) {
          assertThat(chunks.get(i - 1).to())
              .as("touching excerpts are one")
              .isLessThan(chunks.get(i).from());
        }
      }
      for (var c : chunks) {
        assertThat(c.from()).isGreaterThanOrEqualTo(0);
        assertThat(c.to()).isLessThanOrEqualTo(LINES);
        assertThat(c.from()).isLessThan(c.to());
      }
      for (var h : g.hits()) {
        int from = Math.max(0, h.line() - context);
        int to = Math.min(LINES, h.endLine() + context + 1);
        var holding = chunks.stream().filter(c -> c.hits().contains(h)).toList();
        assertThat(holding).as("the excerpt of %s", h).hasSize(1);
        assertThat(holding.getFirst().from()).isLessThanOrEqualTo(from);
        assertThat(holding.getFirst().to()).isGreaterThanOrEqualTo(to);
      }
      assertThat(chunks.stream().mapToInt(c -> c.hits().size()).sum()).isEqualTo(g.hits().size());
    }
  }

  @Property
  void mergingExcerptsIsIdempotent(
      @ForAll("manyHits") List<References.Hit> hits,
      @ForAll @IntRange(min = 0, max = 4) int context) {
    for (var g : References.group(hits, FILES.getFirst(), ROOT)) {
      var once = References.chunks(g.hits(), LINES, context);
      assertThat(References.merged(once, context > 0)).isEqualTo(once);
    }
  }

  @Property
  void withNoContextEveryLineWithAPlaceIsARowOfItsOwn(
      @ForAll("manyHits") List<References.Hit> hits) {
    for (var g : References.group(hits, FILES.getFirst(), ROOT)) {
      var chunks = References.chunks(g.hits(), LINES, 0);
      var lines = new HashSet<Integer>();
      g.hits()
          .forEach(h -> {
            for (int l = h.line(); l <= h.endLine(); l++) {
              lines.add(l);
            }
          });
      assertThat(chunks.stream().mapToInt(References.Chunk::lines).sum()).isEqualTo(lines.size());
    }
  }

  // ---- the filter
  // ----------------------------------------------------------------------------------------

  @Property
  void theFilterKeepsExactlyTheReferencesWhosePathOrLineHoldEveryWord(
      @ForAll("manyHits") List<References.Hit> hits, @ForAll("words") String filter) {
    var v = view(hits).filter(filter);
    var shown =
        References.shown(v).groups().stream()
            .flatMap(g -> g.hits().stream())
            .collect(Collectors.toSet());
    var words =
        List.of(filter.strip().toLowerCase(Locale.ROOT).split("\\s+")).stream()
            .filter(w -> !w.isEmpty())
            .toList();
    var expected = new HashSet<References.Hit>();
    for (var h : hits) {
      var hay =
          (References.shown(ROOT, h.file()) + "\n" + lineText(h.file(), h.line()))
              .toLowerCase(Locale.ROOT);
      if (words.stream().allMatch(hay::contains)) {
        expected.add(h);
      }
    }
    assertThat(shown).isEqualTo(expected);
    assertThat(References.shown(v).matching()).isEqualTo(expected.size());
  }

  @Provide
  Arbitrary<String> words() {
    return Arbitraries.of(
        "",
        "main",
        "line 3",
        "Util handle",
        "test",
        "VALUE",
        "zed 4",
        "  ",
        "src java",
        "nothing like it");
  }

  // ---- walking
  // ---------------------------------------------------------------------------------------------

  @Property
  void nextAndPreviousCycleThroughEveryVisibleReferenceInOrder(
      @ForAll("manyHits") List<References.Hit> hits, @ForAll("folds") Set<Integer> folded) {
    var base = view(hits);
    var shut = new HashSet<Path>();
    for (int i : folded) {
      if (i < base.groups().size()) {
        shut.add(base.groups().get(i).file());
      }
    }
    var v = base.folded(shut);
    var walk = References.navigable(v);
    if (walk.isEmpty()) {
      assertThat(References.step(walk, Optional.empty(), 1)).isEmpty();
      return;
    }
    var at = Optional.<References.Hit>empty();
    var seen = new ArrayList<References.Hit>();
    for (int i = 0; i < walk.size(); i++) {
      at = References.step(walk, at, 1);
      seen.add(at.get());
    }
    assertThat(seen).as("forward visits every place in order").isEqualTo(walk);
    assertThat(References.step(walk, at, 1)).as("and wraps").contains(walk.getFirst());
    assertThat(References.step(walk, Optional.of(walk.getFirst()), -1)).contains(walk.getLast());
    for (var h : walk) {
      assertThat(References.step(walk, References.step(walk, Optional.of(h), 1), -1)).contains(h);
    }
    // a closed group is one stop; the others are all there
    var open =
        v.groups().stream()
            .filter(g -> !shut.contains(g.file()))
            .mapToInt(g -> g.hits().size())
            .sum();
    assertThat(walk)
        .hasSize(open + (int) v.groups().stream().filter(g -> shut.contains(g.file())).count());
  }

  @Provide
  Arbitrary<Set<Integer>> folds() {
    return Arbitraries.integers().between(0, 6).set().ofMaxSize(4);
  }

  // ---- bounds
  // ----------------------------------------------------------------------------------------------

  @Property(tries = 6)
  void whatIsDrawnIsBoundedAndIsTheStartOfWhatMatches(
      @ForAll @IntRange(min = 0, max = 4_500) int n,
      @ForAll @IntRange(min = 1, max = 700) int files) {
    var hits = new ArrayList<References.Hit>();
    var texts = new HashMap<Path, List<String>>();
    for (int i = 0; i < n; i++) {
      var f = ROOT.resolve("f" + (i % files) + "/File.java");
      hits.add(new References.Hit(f, span(i / files, 0, i / files, 3), ""));
    }
    var query =
        new References.Query(
            References.Kind.REFERENCES,
            "reference",
            "References",
            "x",
            ROOT.resolve("f0/File.java"),
            new Lsp.Pos(0, 0));
    var v =
        References.View.of(query, new References.Loaded(hits, texts, n), ROOT, Optional.empty());
    var s = References.shown(v);
    assertThat(s.hits()).isLessThanOrEqualTo(References.MAX_HITS);
    assertThat(s.files()).isLessThanOrEqualTo(References.MAX_FILES);
    assertThat(s.matching()).isEqualTo(n);
    assertThat(s.matchingFiles()).isEqualTo(Math.min(n, files));
    assertThat(s.groups().stream().mapToInt(g -> g.hits().size()).sum()).isEqualTo(s.hits());
    if (n <= References.MAX_HITS && Math.min(n, files) <= References.MAX_FILES) {
      assertThat(s.hits()).as("nothing is left out when it all fits").isEqualTo(n);
      assertThat(s.more()).isFalse();
    } else {
      assertThat(s.more()).isTrue();
    }
    var order = v.groups().stream().flatMap(g -> g.hits().stream()).toList();
    var drawn = s.groups().stream().flatMap(g -> g.hits().stream()).toList();
    for (var g : s.groups()) { // what is drawn of a file is the start of it
      var all =
          v.groups().stream().filter(x -> x.file().equals(g.file())).findFirst().orElseThrow();
      assertThat(all.hits().subList(0, g.hits().size())).isEqualTo(g.hits());
    }
    assertThat(order).containsAll(drawn);
  }

  // ---- the cells
  // -------------------------------------------------------------------------------------------

  @Property
  void everyRowOfAnExcerptIsItsNumberThenItsLineInsideTheGrid(
      @ForAll("manyHits") List<References.Hit> hits,
      @ForAll @IntRange(min = 0, max = 3) int context,
      @ForAll boolean gap) {
    var lines = texts().get(FILES.getFirst());
    var ink = ReferencesView.ink(Theme.light(), Color.BLACK);
    var mine = hits.stream().filter(h -> h.file().equals(FILES.getFirst())).toList();
    var group = References.group(mine, FILES.getFirst(), ROOT);
    if (group.isEmpty()) {
      return;
    }
    for (var chunk : References.chunks(group.getFirst().hits(), LINES, context)) {
      var cells =
          ReferencesView.cells(
              chunk,
              lines,
              Highlighter.NONE,
              2,
              ink,
              Optional.of(chunk.hits().getFirst()),
              context == 0,
              gap);
      assertThat(cells.rows()).isEqualTo(chunk.lines() + (gap ? 1 : 0));
      assertThat(cells.columns()).isEqualTo(ReferencesView.BLEED);
      for (int r = (gap ? 1 : 0); r < cells.rows(); r++) {
        int n = chunk.from() + r - (gap ? 1 : 0);
        var shown = cells.text(r);
        var expected = String.format("%2d", n + 1) + "  " + lines.get(n).replace("\t", "    ");
        if (expected.length() - 4 <= ReferencesView.MAX_COLUMNS) {
          assertThat(shown).isEqualTo(expected.stripTrailing());
        } else {
          assertThat(shown).startsWith(String.format("%2d", n + 1));
        }
        for (var run : cells.lines().get(r).runs()) {
          assertThat(run.end()).isLessThanOrEqualTo(ReferencesView.BLEED);
        }
      }
    }
  }

  @Property
  void aClickOnARowMeansThePlaceOnThatLineOrTheNearestOne(
      @ForAll("manyHits") List<References.Hit> hits,
      @ForAll @IntRange(min = 0, max = 3) int context) {
    for (var g : References.group(hits, FILES.getFirst(), ROOT)) {
      for (var chunk : References.chunks(g.hits(), LINES, context)) {
        for (int r = 0; r < chunk.lines(); r++) {
          var h = ReferencesView.hitAt(chunk, r, false);
          int line = chunk.from() + r;
          assertThat(chunk.hits()).contains(h);
          assertThat(away(h, line))
              .isEqualTo(chunk.hits().stream().mapToInt(o -> away(o, line)).min().orElseThrow());
        }
      }
    }
  }

  // ---- problems
  // ----------------------------------------------------------------------------------------------

  @Provide
  Arbitrary<Map<Path, List<Lsp.Diagnostic>>> diagnostics() {
    var one =
        Combinators.combine(
                Arbitraries.integers().between(0, LINES - 1),
                Arbitraries.integers().between(0, 20),
                Arbitraries.of(Lsp.Severity.values()),
                Arbitraries.integers().between(0, 6),
                Arbitraries.of("", "javac"))
            .as((line, from, level, lines, source) ->
                new Lsp.Diagnostic(
                    span(line, from, line, from + 3),
                    level,
                    String.join("\n", Collections.nCopies(lines, "cannot find symbol " + line)),
                    source));
    return Arbitraries.maps(Arbitraries.of(FILES), one.list().ofMinSize(1).ofMaxSize(12))
        .ofMaxSize(FILES.size());
  }

  /** Every problem the servers gave is one place, in the file it is in, with the problem it is. */
  @Property
  void everyProblemIsOnePlace(@ForAll("diagnostics") Map<Path, List<Lsp.Diagnostic>> problems) {
    var hits = References.problems(problems);
    int all = problems.values().stream().mapToInt(List::size).sum();
    assertThat(hits).hasSize(all);
    for (var h : hits) {
      assertThat(problems.get(h.file())).contains(h.problem().orElseThrow());
      assertThat(h.span()).isEqualTo(h.problem().get().span());
    }
  }

  /**
   * The rows of an excerpt are its lines in order, after the gap row when there is one, and under
   * each line the message of every problem that starts on it, one row a message line up to {@link
   * ReferencesView#NOTE_LINES} (at least one); a click on a message's row means its problem; the
   * cells have a row each.
   */
  @Property
  void anExcerptsRowsAreItsLinesWithEachProblemsMessageUnderItsLine(
      @ForAll("diagnostics") Map<Path, List<Lsp.Diagnostic>> problems,
      @ForAll @IntRange(min = 0, max = 3) int context,
      @ForAll boolean gap) {
    var ink = ReferencesView.ink(Theme.light(), Color.BLACK);
    for (var g : References.group(References.problems(problems), ROOT, ROOT)) {
      for (var chunk : References.chunks(g.hits(), LINES, context)) {
        var rows = ReferencesView.rows(chunk, gap);
        var lines =
            rows.stream()
                .filter(r -> r instanceof ReferencesView.Line)
                .map(r -> ((ReferencesView.Line) r).n())
                .toList();
        assertThat(lines).isEqualTo(IntStream.range(chunk.from(), chunk.to()).boxed().toList());
        assertThat(rows.getFirst() instanceof ReferencesView.Gap).isEqualTo(gap);
        int line = -1;
        var notes = new HashMap<References.Hit, Integer>();
        for (int r = 0; r < rows.size(); r++) {
          switch (rows.get(r)) {
            case ReferencesView.Line l -> line = l.n();
            case ReferencesView.Note n -> {
              assertThat(n.hit().line()).as("under the line it starts on").isEqualTo(line);
              assertThat(n.index()).isEqualTo(notes.getOrDefault(n.hit(), 0));
              notes.merge(n.hit(), 1, Integer::sum);
              assertThat(ReferencesView.hitAt(chunk, r, gap)).isEqualTo(n.hit());
            }
            case ReferencesView.Gap _ -> assertThat(r).isZero();
          }
        }
        for (var h : chunk.hits()) {
          long size = h.problem().get().message().strip().lines().filter(x -> !x.isBlank()).count();
          assertThat(notes.get(h)).isEqualTo(Math.clamp(size, 1, ReferencesView.NOTE_LINES));
        }
        var cells =
            ReferencesView.cells(
                chunk,
                texts().get(g.file()),
                Highlighter.NONE,
                2,
                ink,
                Optional.of(chunk.hits().getFirst()),
                context == 0,
                gap);
        assertThat(cells.rows()).isEqualTo(rows.size());
      }
    }
  }

  private static int away(References.Hit h, int line) {
    return Math.max(0, Math.max(h.line() - line, line - h.endLine()));
  }

  // ---- the popup
  // -------------------------------------------------------------------------------------------

  @Property
  void theChoiceKeepsTheRowsThatHoldEveryWordAndItsChosenRowStaysInRange(
      @ForAll("manyHits") List<References.Hit> hits,
      @ForAll("words") String typed,
      @ForAll @IntRange(min = -5, max = 5) int moves) {
    var distinct = hits.stream().distinct().limit(References.POPUP_MAX).toList();
    var query =
        new References.Query(
            References.Kind.PLACES,
            "definition",
            "Definitions",
            "x",
            FILES.getFirst(),
            new Lsp.Pos(0, 0));
    var choice =
        new References.Choice(query, distinct, texts(), ROOT, "", 0).typed(typed).moved(moves);
    var words = References.words(typed);
    assertThat(choice.rows())
        .allMatch(h ->
            References.matches(
                words, References.shown(ROOT, h.file()), References.lineOf(texts(), h)));
    assertThat(distinct.stream().filter(h -> !choice.rows().contains(h)))
        .noneMatch(h ->
            References.matches(
                words, References.shown(ROOT, h.file()), References.lineOf(texts(), h)));
    assertThat(choice.selected()).isBetween(0, Math.max(0, choice.rows().size() - 1));
  }

  // ---- the usages popup
  // ---------------------------------------------------------------------------------------

  @Provide
  Arbitrary<List<References.Hit>> lotsOfHits() {
    return hits().list().ofMaxSize(260);
  }

  @Property
  void boundingKeepsTheFirstRowsInOrderAsRunsOfOneFile(
      @ForAll("lotsOfHits") List<References.Hit> rows,
      @ForAll @IntRange(min = 0, max = 150) int max) {
    var b = References.bounded(rows, max);
    int kept = Math.min(rows.size(), max);
    assertThat(b.hits()).isEqualTo(rows.subList(0, kept));
    assertThat(b.hits().size() + b.more()).isEqualTo(rows.size());
    assertThat(b.groups()).allMatch(g -> !g.hits().isEmpty());
    assertThat(b.groups())
        .allMatch(g -> g.hits().stream().allMatch(h -> h.file().equals(g.file())));
    for (int i = 1; i < b.groups().size(); i++) {
      assertThat(b.groups().get(i).file()).isNotEqualTo(b.groups().get(i - 1).file());
    }
  }

  @Property
  void groupedRowsGiveEachFileOneGroup(
      @ForAll("lotsOfHits") List<References.Hit> hits,
      @ForAll @IntRange(min = 0, max = 150) int max) {
    var rows =
        References.group(hits, FILES.getFirst(), ROOT).stream()
            .flatMap(g -> g.hits().stream())
            .toList();
    var files = References.bounded(rows, max).groups().stream().map(References.Group::file);
    assertThat(files).doesNotHaveDuplicates();
  }

  @Property
  void theUsagesPopupDrawsAtMostItsBoundAndItsChosenRowIsOneOfThem(
      @ForAll("lotsOfHits") List<References.Hit> hits,
      @ForAll("words") String typed,
      @ForAll @IntRange(min = -300, max = 300) int moves) {
    var rows =
        References.group(hits, FILES.getFirst(), ROOT).stream()
            .flatMap(g -> g.hits().stream())
            .toList();
    var query =
        new References.Query(
            References.Kind.REFERENCES,
            "reference",
            "References",
            "x",
            FILES.getFirst(),
            new Lsp.Pos(0, 0));
    var choice =
        new References.Choice(
                query, rows, texts(), ROOT, "", 0, true, Optional.empty(), rows.size())
            .typed(typed)
            .moved(moves);
    var drawn = choice.drawn();
    assertThat(drawn.hits()).hasSizeLessThanOrEqualTo(References.USAGES_MAX);
    assertThat(drawn.hits().size() + drawn.more()).isEqualTo(choice.rows().size());
    assertThat(choice.selected()).isBetween(0, Math.max(0, drawn.hits().size() - 1));
    assertThat(choice.loaded().hits()).isEqualTo(rows);
  }

  @Property
  void aMarkedLineIsTheStrippedLineCutAtThePlace(
      @ForAll("hits") References.Hit h, @ForAll @IntRange(min = 0, max = 8) int indent) {
    var line = " ".repeat(indent) + lineText(h.file(), h.line()) + "  ";
    var whole = References.marked(line, h, Integer.MAX_VALUE);
    var text = line.strip();
    assertThat(whole.before() + whole.name() + whole.after()).isEqualTo(text);
    int from = Math.clamp(h.span().start().character() - indent, 0, text.length());
    assertThat(whole.before()).hasSize(from);
    if (h.span().end().line() == h.line()) {
      int to = Math.clamp(h.span().end().character() - indent, from, text.length());
      assertThat(whole.name()).isEqualTo(text.substring(from, to));
    } else {
      assertThat(whole.after()).isEmpty();
    }
    var cut = References.marked(line, h, 5);
    assertThat(cut.name()).isEqualTo(whole.name());
    assertThat(cut.after()).isEqualTo(whole.after());
    assertThat(cut.before().length()).isLessThanOrEqualTo(6);
    assertThat(whole.before()).endsWith(cut.before().replace("\u2026", ""));
  }

  // ---- what the header says
  // ------------------------------------------------------------------------------------

  @Property
  void theHeaderCountsWhatMatches(@ForAll("manyHits") List<References.Hit> hits) {
    var v = view(hits);
    var s = References.shown(v);
    var text = ReferencesView.summary(v, s);
    assertThat(text).startsWith(s.matching() + (s.matching() == 1 ? " reference" : " references"));
    assertThat(text)
        .contains(" in " + s.matchingFiles() + (s.matchingFiles() == 1 ? " file" : " files"));
  }

  @Property
  void aTestFileIsOneWhoseFolderOrNameSaysSo(@ForAll("names") String name) {
    assertThat(References.isTest(ROOT.resolve(name)))
        .isEqualTo(name.contains("test") || name.contains("Test"));
  }

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.of(
        "src/test/java/AFoo.java",
        "src/main/java/Foo.java",
        "tests/foo.py",
        "lib/Foo.java",
        "pkg/FooTest.java",
        "pkg/Foo.java",
        "web/foo.test.ts",
        "web/foo.ts",
        "go/foo_test.go",
        "go/foo.go");
  }
}
