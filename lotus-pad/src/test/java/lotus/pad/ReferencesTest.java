package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Anchor;
import lotus.api.Axis;
import lotus.api.Node;
import lotus.api.Position;
import lotus.api.TextRange;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.MenuEntry;
import lotus.kit.Theme;
import lotus.pad.lsp.LibraryStore;
import lotus.pad.lsp.Lsp;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Find References, the call lists and the several-places answers, headless: they open a tab of
 * excerpts grouped by file in the editor area, a click shows a place beside it, the keyboard walks
 * the list, and a short choice opens a popup at the caret.
 */
class ReferencesTest {

  private Path root;
  private ReferencesFixture fx;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("references").toRealPath();
    fx = new ReferencesFixture(root).write(6, 3);
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Path declaration() {
    return root.resolve("core/src/main/java/com/tvd12/ezyfox/core/EzyPacket.java");
  }

  private Headless<Pad.Model, Pad.Msg> searched() {
    return fx.searched(fx.pad());
  }

  private static Pad.Results results(Headless<Pad.Model, Pad.Msg> app) {
    return References.newest(app.state()).orElseThrow();
  }

  private static List<Pad.Results> allResults(Headless<Pad.Model, Pad.Msg> app) {
    return app.state().docs().stream()
        .filter(t -> t instanceof Pad.Results)
        .map(t -> (Pad.Results) t)
        .toList();
  }

  /** The pane that does not hold the newest results: where their places show. */
  private static Panes.Leaf codePane(Headless<Pad.Model, Pad.Msg> app) {
    int id = results(app).id();
    return app.state().panes().leaves().stream()
        .filter(l -> !l.tabs().contains(id))
        .findFirst()
        .orElseThrow();
  }

  /** The pane that holds the newest results. */
  private static Panes.Leaf resultsPane(Headless<Pad.Model, Pad.Msg> app) {
    int id = results(app).id();
    return app.state().panes().leaves().stream()
        .filter(l -> l.tabs().contains(id))
        .findFirst()
        .orElseThrow();
  }

  private static Pad.Tab shownIn(Headless<Pad.Model, Pad.Msg> app, Panes.Leaf leaf) {
    return app.state().docs().stream()
        .filter(d -> d.id() == leaf.shown())
        .findFirst()
        .orElseThrow();
  }

  private static List<String> tabs(Headless<Pad.Model, Pad.Msg> app) {
    return app.state().docs().stream().map(t -> t.name() + (t.preview() ? "*" : "")).toList();
  }

  // ---- the tab
  // ---------------------------------------------------------------------------------------

  @Example
  void findReferencesOpensATabInTheEditorAreaNotABar() throws IOException {
    var app = searched();
    var tab = results(app);
    assertThat(app.state().panel()).isNotEqualTo(Pad.Panel.REFERENCES);
    assertThat(app.state().tab()).contains(tab);
    assertThat(tab.name()).isEqualTo("References: EzyPacket");
    assertThat(tab.preview()).as("italic until kept").isTrue();
    assertThat(tab.path()).isEmpty();
    int uses = fx.uses().size();
    assertThat(app.dump()).contains("text \"" + uses + " references in 6 files\"");
    assertThat(app.dump()).contains("References: EzyPacket");
  }

  @Example
  void theFilesAreGroupedTheCurrentOneFirstThenTheCodeThenTheTests() {
    var app = searched();
    var files =
        results(app).view().groups().stream().map(g -> g.file().getFileName().toString()).toList();
    assertThat(files.getFirst()).isEqualTo("EzyPacket.java");
    assertThat(files.getLast()).isEqualTo("EzyPacketTest.java");
    assertThat(files.subList(1, files.size() - 1)).isSorted();
    // each file once, a header each, with its count
    for (var f : files) {
      assertThat(app.dump().split("key=file:").length - 1).isEqualTo(files.size());
      assertThat(app.dump()).contains(f);
    }
  }

  @Example
  void anExcerptShowsLineNumbersAndTheCodeAroundThePlace() {
    var app = searched();
    var grids = ReferencesFixture.grids(app);
    assertThat(grids).isNotEmpty();
    var first = grids.getFirst().lines();
    assertThat(first.get(2)).contains("3").contains("public interface EzyPacket {");
    assertThat(first.get(0)).startsWith(" 1").contains("package com.tvd12.ezyfox.core;");
  }

  @Example
  void aPeekSplitsTheResultsOffToTheRightAndShowsThePlaceWhereTheyWere() {
    var app = searched();
    var tab = results(app);
    int first = app.state().panes().focusedLeaf().id();
    var before = tabs(app);
    ReferencesFixture.peekRow(app, "handle1(EzyPacket");
    assertThat(app.state().panes().split()).as("a pane for the results").isTrue();
    assertThat(app.state().tab()).as("the results stay the shown tab").contains(results(app));
    assertThat(tabs(app)).hasSize(before.size() + 1).contains("EzyAbstractResponseApi1.java*");
    var code = codePane(app);
    assertThat(code.id()).as("the file shows where the results were").isEqualTo(first);
    var shown = shownIn(app, code);
    assertThat(shown.name()).isEqualTo("EzyAbstractResponseApi1.java");
    assertThat(shown.preview()).isTrue();
    assertThat(resultsPane(app).tabs())
        .as("the results' pane holds them alone")
        .containsExactly(tab.id());
    assertThat(app.state().panes().leaves().getLast())
        .as("on the right")
        .isEqualTo(resultsPane(app));
    assertThat(app.state().panes().focusedLeaf()).isEqualTo(resultsPane(app));
    assertThat(results(app).view().selected().get().line()).isEqualTo(17);
    assertThat(results(app).id()).isEqualTo(tab.id());
  }

  @Example
  void anotherPeekReplacesThePreviewTabInPlaceAndStaysBeside() {
    var app = searched();
    ReferencesFixture.peekRow(app, "handle1(EzyPacket");
    int n = app.state().docs().size();
    ReferencesFixture.peekRow(app, "handle2(EzyPacket");
    assertThat(app.state().docs()).hasSize(n);
    assertThat(app.state().panes().leaves()).hasSize(2);
    assertThat(results(app).view().selected().get().line()).isEqualTo(25);
  }

  @Example
  void aPeekAtAPlaceInAFileOpenBesideTheResultsShowsThatTabNotASecondOne() {
    var app = searched(); // EzyPacket.java and the results share the one pane
    var file =
        app.state().docs().stream()
            .filter(d -> d.name().equals("EzyPacket.java"))
            .findFirst()
            .orElseThrow();
    ReferencesFixture.peekRow(app, "public interface EzyPacket");
    assertThat(app.state().panes().split()).isTrue();
    assertThat(app.state().panes().holding(file.id())).as("the file in one pane only").hasSize(1);
    assertThat(shownIn(app, codePane(app)).id()).isEqualTo(file.id());
    assertThat(resultsPane(app).tabs()).containsExactly(results(app).id());
    assertThat(app.state().docs().stream().filter(d -> d.name().equals("EzyPacket.java")))
        .hasSize(1);
    var peek = References.peeked(app.state(), (Pad.Doc) file).orElseThrow();
    assertThat(covered(app, file.id(), peek.range())).isEqualTo(ReferencesFixture.SYMBOL);
    // the next place in another file opens beside the results too, and the results' pane stays
    // theirs
    ReferencesFixture.peekRow(app, "handle1(EzyPacket");
    assertThat(app.state().panes().leaves()).hasSize(2);
    assertThat(shownIn(app, codePane(app)).name()).isEqualTo("EzyAbstractResponseApi1.java");
    assertThat(resultsPane(app).tabs()).containsExactly(results(app).id());
  }

  @Example
  void theNextSearchGoesToTheResultsOwnPane() {
    var app = searched();
    ReferencesFixture.peekRow(app, "public interface EzyPacket");
    int own = resultsPane(app).id();
    var code = codePane(app);
    app.send(new Panes.Focus(code.id())).settle();
    app.send(new Code.FindReferences()).settle();
    assertThat(resultsPane(app).id()).as("reused").isEqualTo(own);
    assertThat(resultsPane(app).tabs()).containsExactly(results(app).id());
    assertThat(app.state().panes().focusedLeaf().id()).isEqualTo(own);
    assertThat(app.state().tab()).contains(results(app));
    assertThat(app.state().panes().leaf(code.id()).orElseThrow().tabs()).isEqualTo(code.tabs());
  }

  @Example
  void aClickFromTheResultsOwnPaneOpensThePlaceInThePaneBeside() {
    var app = searched();
    ReferencesFixture.peekRow(app, "public interface EzyPacket");
    int own = resultsPane(app).id();
    var at = ReferencesFixture.spot(app, "handle2(EzyPacket");
    app.click(at[0], at[1]).settle();
    var d = app.state().doc().orElseThrow();
    assertThat(d.name()).isEqualTo("EzyAbstractResponseApi1.java");
    assertThat(app.state().panes().focusedLeaf().id()).isNotEqualTo(own);
    assertThat(app.state().panes().leaf(own).orElseThrow().tabs())
        .as("the results' pane stays theirs")
        .allMatch(id ->
            app.state().docs().stream().anyMatch(t -> t.id() == id && t instanceof Pad.Results));
    assertThat(covered(app, d.id(), app.state().found().orElseThrow()))
        .isEqualTo(ReferencesFixture.SYMBOL);
  }

  private Path core(String name) {
    return root.resolve("core/src/main/java/com/tvd12/ezyfox/core/" + name);
  }

  /** The first place in {@code file} of the newest results. */
  private static References.Hit firstIn(Headless<Pad.Model, Pad.Msg> app, Path file) {
    return results(app).view().groups().stream()
        .filter(g -> g.file().equals(file))
        .findFirst()
        .orElseThrow()
        .hits()
        .stream()
        .filter(h -> h.span().start().line() > 7)
        .findFirst()
        .orElseThrow();
  }

  /** The text {@code range} covers in the document {@code doc}. */
  private static String covered(Headless<Pad.Model, Pad.Msg> app, int doc, TextRange range) {
    var d = app.state().texts().stream().filter(t -> t.id() == doc).findFirst().orElseThrow();
    return d.text().toString().substring(range.start(), range.end());
  }

  /**
   * The left pane holds two files and EzyPacket.java, the right one EzyPacket.java and then the
   * results: as when the search is asked in a pane beside the one the files are open in.
   */
  private Headless<Pad.Model, Pad.Msg> searchedBesideTheFiles() {
    var app = fx.pad();
    app.send(new Pad.Open(declaration(), true)).settle();
    app.send(new Panes.SplitPane(Axis.ROW)).settle();
    int right = app.state().panes().focusedLeaf().id();
    app.send(new Panes.Focus(app.state().panes().leaves().getFirst().id())).settle();
    app.send(new Pad.Open(core("EzyAbstractResponseApi1.java"), true)).settle();
    app.send(new Pad.Open(core("EzyAbstractResponseApi2.java"), true)).settle();
    app.send(new Panes.Focus(right)).settle();
    return fx.searched(app);
  }

  @Example
  void openingAPlaceInAFileAnotherPaneHoldsGoesToThatTabAtThePlace() {
    var app = searchedBesideTheFiles();
    var left = app.state().panes().leaves().getFirst();
    var right = app.state().panes().focusedLeaf();
    int n = app.state().docs().size();
    var a1 = core("EzyAbstractResponseApi1.java");
    var hit = firstIn(app, a1);
    app.send(new References.Select(results(app).id(), hit, References.How.OPEN)).settle();
    assertThat(app.state().docs()).as("no second tab of the file").hasSize(n);
    assertThat(app.state().panes().focusedLeaf().id())
        .as("the pane that holds it takes the focus")
        .isEqualTo(left.id());
    assertThat(app.state().panes().leaf(right.id()).orElseThrow().tabs()).isEqualTo(right.tabs());
    var d = app.state().doc().orElseThrow();
    assertThat(d.path()).contains(a1);
    assertThat(app.state().panes().focusedLeaf().shown()).isEqualTo(d.id());
    assertThat(covered(app, d.id(), app.state().found().orElseThrow()))
        .isEqualTo(ReferencesFixture.SYMBOL);
    assertThat(Lsp.pos(d.text(), app.state().found().get().start())).isEqualTo(hit.span().start());
    assertThat(app.state().code().back())
        .as("Go Back returns to where the search began")
        .isNotEmpty();
  }

  @Example
  void aClickShowsThePlaceInThePaneThatHoldsTheFileNotTheFirstBeside() {
    var app = fx.pad();
    app.send(new Pad.Open(declaration(), true)).settle();
    int first = app.state().panes().focusedLeaf().id();
    app.send(new Panes.SplitPane(Axis.ROW)).settle();
    app.send(new Panes.SplitPane(Axis.ROW)).settle();
    var a2 = core("EzyAbstractResponseApi2.java");
    app.send(new Pad.Open(a2, true)).settle();
    var third = app.state().panes().focusedLeaf();
    var middle = app.state().panes().leaves().get(1);
    app.send(new Panes.Focus(first)).settle();
    fx.searched(app);
    var hit = firstIn(app, a2);
    app.send(new References.Select(results(app).id(), hit, References.How.PEEK)).settle();
    assertThat(app.state().tab()).as("the results stay the shown tab").contains(results(app));
    assertThat(app.state().panes().leaf(middle.id()).orElseThrow())
        .as("the first pane beside is left alone")
        .isEqualTo(middle);
    var shown = app.state().panes().leaf(third.id()).orElseThrow().shown();
    var d = app.state().texts().stream().filter(t -> t.id() == shown).findFirst().orElseThrow();
    assertThat(d.path()).contains(a2);
    var peek = References.peeked(app.state(), d).orElseThrow();
    assertThat(covered(app, d.id(), peek.range())).isEqualTo(ReferencesFixture.SYMBOL);
    assertThat(Lsp.pos(d.text(), peek.range().start())).isEqualTo(hit.span().start());
  }

  @Example
  void aClickShowsTheTabOfTheFileInThePaneBesideAtThePlace() {
    var app = searchedBesideTheFiles();
    var left = app.state().panes().leaves().getFirst();
    int n = app.state().docs().size();
    var a1 = core("EzyAbstractResponseApi1.java");
    var hit = firstIn(app, a1);
    app.send(new References.Select(results(app).id(), hit, References.How.PEEK)).settle();
    assertThat(app.state().docs()).hasSize(n);
    var now = app.state().panes().leaf(left.id()).orElseThrow();
    assertThat(now.tabs()).isEqualTo(left.tabs());
    var d =
        app.state().texts().stream().filter(t -> t.id() == now.shown()).findFirst().orElseThrow();
    assertThat(d.path()).contains(a1);
    var peek = References.peeked(app.state(), d).orElseThrow();
    assertThat(covered(app, d.id(), peek.range())).isEqualTo(ReferencesFixture.SYMBOL);
    assertThat(Lsp.pos(d.text(), peek.range().start())).isEqualTo(hit.span().start());
  }

  @Example
  void aClickKeepsTheOpenedFileAndLeavesTheResultsAsAPreview() {
    var app = searched();
    int panes = app.state().panes().leaves().size();
    ReferencesFixture.clickRow(app, "handle1(EzyPacket");
    var d = app.state().doc().orElseThrow();
    assertThat(d.name()).isEqualTo("EzyAbstractResponseApi1.java");
    assertThat(d.preview()).as("kept").isFalse();
    assertThat(app.state().panes().leaves()).as("no pane split off").hasSize(panes);
    assertThat(app.state().found()).isPresent();
    assertThat(results(app).preview()).isTrue();
    assertThat(app.state().code().back())
        .as("Go Back returns to where the search began")
        .isNotEmpty();
  }

  @Example
  void aClickOpensATabAndACommandClickOpensBeside() {
    var app = searched();
    app.holdCommand();
    ReferencesFixture.clickRow(app, "handle1(EzyPacket");
    app.release();
    assertThat(app.state().panes().split()).as("a pane beside the results").isTrue();
    assertThat(app.state().doc().orElseThrow().name()).isEqualTo("EzyAbstractResponseApi1.java");
    assertThat(app.state().panes().focusedLeaf()).isNotEqualTo(resultsPane(app));
  }

  @Example
  void oneClickStillAnswersEnterOpensAndEscapeGoesBack() {
    var app = searched();
    var id = results(app).id();
    app.key("down").settle();
    assertThat(results(app).view().selected().get().line()).isEqualTo(4);
    app.key("enter").settle();
    assertThat(app.state().doc().orElseThrow().name()).isEqualTo("EzyPacket.java");
    assertThat(app.state().found()).isPresent();
    app.send(new References.Escape(id)).settle();
    assertThat(app.state().docs()).anyMatch(t -> t instanceof Pad.Results);
  }

  @Example
  void escapeInTheResultsGoesBackToTheEditorTheSearchCameFrom() {
    var app = searched();
    var origin = results(app).view().origin();
    app.key("escape").settle();
    assertThat(app.state().tab().orElseThrow().id()).isEqualTo(origin);
    assertThat(app.state().docs())
        .as("the results stay open")
        .anyMatch(t -> t instanceof Pad.Results);
  }

  // ---- the keyboard
  // -------------------------------------------------------------------------------------

  @Example
  void theArrowsWalkThePlacesAndWrapAround() {
    var app = searched();
    var walk = References.navigable(results(app).view());
    assertThat(results(app).view().selected()).contains(walk.getFirst());
    app.key("down").settle();
    assertThat(results(app).view().selected()).contains(walk.get(1));
    app.key("up").settle().key("up").settle();
    assertThat(results(app).view().selected()).as("wraps to the last").contains(walk.getLast());
    app.key("down").settle();
    assertThat(results(app).view().selected()).contains(walk.getFirst());
  }

  @Example
  void anArrowAlsoShowsThePlaceBesideTheResults() {
    var app = searched();
    app.key("down").settle();
    assertThat(app.state().panes().split()).isTrue();
    assertThat(app.state().tab()).contains(results(app));
  }

  @Example
  void theChosenExcerptScrollsIntoViewWhenTheKeyboardChoosesIt() throws IOException {
    fx = new ReferencesFixture(root).write(30, 12);
    var app = searched();
    for (int i = 0; i < 90; i++) {
      app.key("down");
    }
    app.settle().idle();
    var chosen = results(app).view().selected().get();
    var shown =
        ReferencesFixture.grids(app).stream()
            .filter(g -> g.y() + g.height() > 0 && g.y() < 800)
            .toList();
    assertThat(shown)
        .as("the chosen place is on screen")
        .anyMatch(g ->
            g.lines().stream()
                .anyMatch(l ->
                    l.strip().startsWith((chosen.line() + 1) + " ") && l.contains("EzyPacket")));
    assertThat(app.dump()).contains("scroll ");
  }

  @Example
  void aKeyHeldDownLeavesTheNewestPlaceBesideTheResultsNotAnOlderOne() throws IOException {
    fx = new ReferencesFixture(root).write(12, 3);
    var app = searched();
    for (int i = 0; i < 25; i++) {
      app.key("down");
    }
    app.settle();
    var chosen = results(app).view().selected().get();
    assertThat(app.state().tab()).as("the results stay shown").contains(results(app));
    assertThat(shownIn(app, codePane(app)).path()).contains(chosen.file());
    assertThat(app.dump()).contains("focus ").contains("references-filter");
  }

  @Example
  void commandEnterOpensThePlaceInThePaneBesideAndKeepsTheTab() {
    var app = searched();
    app.key("down").settle();
    app.key("mod-enter").settle();
    assertThat(app.state().panes().split()).isTrue();
    var d = app.state().doc().orElseThrow();
    assertThat(d.preview()).isFalse();
    assertThat(results(app).preview()).isTrue();
    assertThat(d.name()).isEqualTo("EzyPacket.java");
    assertThat(app.state().panes().focusedLeaf())
        .as("the editor beside has the keyboard")
        .isEqualTo(codePane(app));
    assertThat(resultsPane(app).tabs()).containsExactly(results(app).id());
  }

  @Example
  void theKeyboardIsStillOnTheListAfterAPeekAndCommandFFocusesTheFilter() {
    var app = searched();
    ReferencesFixture.peekRow(app, "handle1(EzyPacket");
    var at = results(app).view().selected().get();
    app.key("down").settle();
    assertThat(results(app).view().selected().get())
        .as("the arrows still walk the list after a peek")
        .isNotEqualTo(at);
    app.key("mod-f").settle();
    assertThat(app.dump()).contains("references-filter-2-1");
    app.type("Api2").settle();
    assertThat(results(app).view().filter()).isEqualTo("Api2");
  }

  @Example
  void typingAndArrowingMixInTheFilter() {
    var app = searched();
    app.type("handle").key("down").type("1").settle();
    assertThat(results(app).view().filter()).isEqualTo("handle1");
    assertThat(results(app).view().selected()).isPresent();
    assertThat(References.shown(results(app).view()).matching()).isGreaterThan(0);
  }

  @Example
  void leftAndRightFoldAndUnfoldTheFileOfTheChosenPlace() {
    var app = searched();
    var file = results(app).view().selected().get().file();
    app.key("left").settle();
    assertThat(results(app).view().folded()).contains(file);
    app.key("right").settle();
    assertThat(results(app).view().folded()).doesNotContain(file);
  }

  @Example
  void f4WalksTheReferencesFromTheEditor() {
    var app = searched();
    app.send(new References.Escape(results(app).id())).settle();
    assertThat(app.state().doc().orElseThrow().name()).isEqualTo("EzyPacket.java");
    app.key("f4").settle();
    assertThat(app.state().doc().orElseThrow().name()).isEqualTo("EzyPacket.java");
    assertThat(results(app).view().selected().get().line()).isEqualTo(4);
    app.key("f4").settle();
    assertThat(app.state().doc().orElseThrow().name()).isEqualTo("EzyAbstractResponseApi1.java");
    app.key("shift-f4").settle();
    assertThat(app.state().doc().orElseThrow().name()).isEqualTo("EzyPacket.java");
  }

  // ---- folding, filtering, modes
  // ------------------------------------------------------------------------

  @Example
  void aHeaderFoldsItsGroupAndTheCountsStay() {
    var app = searched();
    var before = ReferencesFixture.grids(app).size();
    app.press("EzyAbstractResponseApi2.java").settle();
    assertThat(results(app).view().folded()).hasSize(1);
    assertThat(ReferencesFixture.grids(app).size()).isLessThan(before);
    assertThat(app.dump()).contains("EzyAbstractResponseApi2.java");
    app.press("EzyAbstractResponseApi2.java").settle();
    assertThat(results(app).view().folded()).isEmpty();
  }

  @Example
  void foldAllAndExpandAll() {
    var app = searched();
    var id = results(app).id();
    app.send(new References.FoldAll(id, true)).settle();
    assertThat(ReferencesFixture.grids(app)).isEmpty();
    assertThat(results(app).view().folded()).hasSize(6);
    app.send(new References.FoldAll(id, false)).settle();
    assertThat(ReferencesFixture.grids(app)).isNotEmpty();
  }

  @Example
  void theFilterNarrowsByPathAndTextAndTheCountFollows() throws IOException {
    var app = searched();
    int all = fx.uses().size();
    app.type("handle1 Api2").settle();
    var tab = results(app);
    assertThat(tab.view().filter()).isEqualTo("handle1 Api2");
    var shown = References.shown(tab.view());
    assertThat(shown.matching()).isEqualTo(1);
    assertThat(shown.files()).isEqualTo(1);
    assertThat(app.dump()).contains("text \"1 reference in 1 file (of " + all + ")\"");
  }

  @Example
  void compactShowsOneRowAPlaceAndExcerptsShowTheContext() {
    var app = searched();
    var id = results(app).id();
    int excerpts =
        ReferencesFixture.grids(app).stream().mapToInt(ReferencesFixture.Grid::rows).sum();
    app.send(new References.Context(id, 0)).settle();
    var rows = ReferencesFixture.grids(app).stream().mapToInt(ReferencesFixture.Grid::rows).sum();
    assertThat(rows).isEqualTo(results(app).view().size());
    assertThat(rows).isLessThan(excerpts);
    assertThat(ReferencesFixture.grids(app).getFirst().lines().getFirst())
        .contains("public interface EzyPacket");
  }

  // ---- reuse, pin, refresh
  // ------------------------------------------------------------------------------

  @Example
  void aDifferentSearchInTheSameFileReplacesAReferencePreviewAfterFollowingAPlace() {
    var app = searched();
    var first = results(app);
    app.key("enter").settle();
    assertThat(app.state().doc().orElseThrow().path()).contains(declaration());
    findAt(app, "send");
    assertThat(allResults(app)).hasSize(1);
    assertThat(results(app).name()).isEqualTo("References: send");
    assertThat(results(app).id()).isNotEqualTo(first.id());
    assertThat(results(app).preview()).isTrue();
  }

  @Example
  void theSameReferencesFromAnotherFileReuseThePinnedTabAndItsPane() {
    var app = searched();
    var first = results(app);
    var other = core("EzyAbstractResponseApi1.java");
    var hit = firstIn(app, other);
    app.send(new References.TogglePin(first.id()))
        .send(new References.Fold(first.id(), declaration()))
        .send(new References.Filter(first.id(), "handle"))
        .settle();
    app.send(new References.Select(first.id(), hit, References.How.SIDE)).settle();
    int pane = resultsPane(app).id();
    int origin = app.state().doc().orElseThrow().id();
    findAt(app, ReferencesFixture.SYMBOL);
    assertThat(allResults(app)).hasSize(1);
    var reused = results(app);
    assertThat(reused.id()).isEqualTo(first.id());
    assertThat(reused.pinned()).isTrue();
    assertThat(reused.view().filter()).isEqualTo("handle");
    assertThat(reused.view().folded()).containsExactly(declaration());
    assertThat(reused.view().query().file()).isEqualTo(other);
    assertThat(reused.view().groups().getFirst().file()).isEqualTo(other);
    assertThat(app.state().panes().focusedLeaf().id()).isEqualTo(pane);
    assertThat(app.state().panes().holding(reused.id())).hasSize(1);
    app.send(new References.Escape(reused.id())).settle();
    assertThat(app.state().doc().orElseThrow().id()).isEqualTo(origin);
  }

  @Example
  void aDifferentSymbolLeavesExplicitlyKeptAndPinnedResultsOpen() {
    var app = searched();
    var first = results(app);
    app.send(new Pad.Keep(app.state().docs().indexOf(first)))
        .send(new References.Escape(first.id()))
        .settle();
    findAt(app, "send");
    var second = results(app);
    app.send(new References.TogglePin(second.id()))
        .send(new References.Escape(second.id()))
        .settle();
    findAt(app, "String");
    assertThat(allResults(app))
        .extracting(Pad.Results::name)
        .containsExactly("References: EzyPacket", "References: send", "References: String");
    assertThat(References.find(app.state(), first.id()).orElseThrow().preview()).isFalse();
    assertThat(References.find(app.state(), second.id()).orElseThrow().pinned()).isTrue();
  }

  @Example
  void aDifferentSetOfLocationsDoesNotReuseAKeptTabWithTheSameTitle() throws IOException {
    var app = searched();
    var first = results(app);
    app.send(new Pad.Keep(app.state().docs().indexOf(first)))
        .send(new References.Escape(first.id()))
        .settle();
    var other = core("EzyAbstractResponseApi1.java");
    Files.writeString(other, "\n" + Files.readString(other));
    findAt(app, ReferencesFixture.SYMBOL);
    assertThat(allResults(app)).hasSize(2);
    assertThat(results(app).name()).isEqualTo(first.name());
    assertThat(results(app).view().found()).isEqualTo(first.view().found());
    assertThat(results(app).id()).isNotEqualTo(first.id());
  }

  private static void findAt(Headless<Pad.Model, Pad.Msg> app, String symbol) {
    var text = app.state().doc().orElseThrow().text();
    int index = text.toString().indexOf(symbol);
    assertThat(index).isNotNegative();
    var pos = Lsp.pos(text, index);
    app.send(new Pad.Caret(new Position(pos.line() + 1, pos.character() + 1, index, 0)))
        .send(new Code.FindReferences())
        .settle();
  }

  @Example
  void refreshAsksTheServerAgainAndKeepsTheFoldsAndTheFilter() {
    var app = searched();
    var id = results(app).id();
    app.send(new References.Fold(id, results(app).view().groups().get(1).file())).settle();
    app.type("handle").settle();
    int asked = fx.port.references;
    app.send(new References.Refresh(id)).settle();
    assertThat(fx.port.references).isEqualTo(asked + 1);
    assertThat(results(app).view().folded()).hasSize(1);
    assertThat(results(app).view().filter()).isEqualTo("handle");
    assertThat(results(app).view().loading()).isFalse();
  }

  @Example
  void aTabClosesLikeAnyTab() {
    var app = searched();
    app.send(new Pad.Close(app.state().docs().indexOf(results(app)))).settle();
    assertThat(allResults(app)).isEmpty();
    assertThat(app.state().doc().orElseThrow().name()).isEqualTo("EzyPacket.java");
  }

  // ---- other answers
  // -----------------------------------------------------------------------------------

  @Example
  void incomingCallsOpenTheSameKindOfTab() {
    var app = fx.pad().send(new Pad.Open(declaration())).settle();
    app.send(new Code.ShowCalls(true)).settle();
    var tab = results(app);
    assertThat(tab.name()).startsWith("Incoming calls");
    assertThat(tab.view().query().kind()).isEqualTo(References.Kind.INCOMING);
    assertThat(app.dump()).contains("incoming calls");
    assertThat(tab.view().groups().stream().flatMap(g -> g.hits().stream()))
        .allMatch(h -> h.name().equals("handle"));
  }

  @Example
  void noReferencesIsAToast() {
    fx.port.none = true;
    var app = searched();
    assertThat(allResults(app)).isEmpty();
    assertThat(app.dump()).contains("No references found");
  }

  @Example
  void severalDefinitionsOpenAPopupAtTheCaretThatTheKeysWalk() {
    var port = fx.port;
    var main = root.resolve("core/src/main/java/com/tvd12/ezyfox/core");
    port.definitions =
        List.of(
            location(main.resolve("EzyAbstractResponseApi1.java"), 5),
            location(main.resolve("EzyAbstractResponseApi2.java"), 5),
            location(main.resolve("EzyAbstractResponseApi3.java"), 5));
    var app = fx.pad().send(new Pad.Open(declaration())).settle();
    app.send(new Code.Define()).settle();
    assertThat(allResults(app)).as("no tab for a short choice").isEmpty();
    var menu = app.state().menu().orElseThrow();
    assertThat(menu.target()).isInstanceOf(Menus.Choose.class);
    assertThat(app.dump())
        .contains("EzyAbstractResponseApi1.java:6")
        .contains("EzyAbstractResponseApi3.java:6")
        .contains("public class EzyAbstractResponseApi2");
    app.key("down").key("down").settle();
    assertThat(((Menus.Choose) app.state().menu().orElseThrow().target()).choice().selected())
        .isEqualTo(2);
    app.key("enter").settle();
    assertThat(app.state().menu()).isEmpty();
    assertThat(app.state().doc().orElseThrow().name()).isEqualTo("EzyAbstractResponseApi3.java");
  }

  @Example
  void escapeClosesThePopupAndTypingFiltersIt() {
    var main = root.resolve("core/src/main/java/com/tvd12/ezyfox/core");
    fx.port.definitions =
        List.of(
            location(main.resolve("EzyAbstractResponseApi1.java"), 5),
            location(main.resolve("EzyAbstractResponseApi2.java"), 5));
    var app = fx.pad().send(new Pad.Open(declaration())).settle();
    app.send(new Code.Define()).settle();
    app.type("Api2").settle();
    assertThat(((Menus.Choose) app.state().menu().orElseThrow().target()).choice().rows())
        .hasSize(1);
    app.key("escape").settle();
    assertThat(app.state().menu()).isEmpty();
    assertThat(app.state().doc().orElseThrow().name()).isEqualTo("EzyPacket.java");
  }

  @Example
  void oneDefinitionJumpsAndManyOpenATab() throws IOException {
    var main = root.resolve("core/src/main/java/com/tvd12/ezyfox/core");
    fx.port.definitions = List.of(location(main.resolve("EzyAbstractResponseApi1.java"), 5));
    var app = fx.pad().send(new Pad.Open(declaration())).settle();
    app.send(new Code.Define()).settle();
    assertThat(app.state().doc().orElseThrow().name()).isEqualTo("EzyAbstractResponseApi1.java");
    var many = new ArrayList<Lsp.Location>();
    for (int i = 1; i <= 5; i++) {
      many.add(location(main.resolve("EzyAbstractResponseApi" + i + ".java"), 5));
    }
    many.add(location(declaration(), 2));
    many.add(location(declaration(), 4));
    many.add(location(main.resolve("EzyAbstractResponseApi1.java"), 9));
    many.add(location(main.resolve("EzyAbstractResponseApi2.java"), 9));
    fx.port.definitions = many;
    app.send(new Pad.Show(0)).settle();
    app.send(new Code.Define()).settle();
    assertThat(app.state().menu()).as("nine places are too many for a popup").isEmpty();
    assertThat(results(app).name()).startsWith("Definitions");
    assertThat(results(app).view().query().kind()).isEqualTo(References.Kind.PLACES);
    assertThat(results(app).view().query().refreshable()).isFalse();
  }

  private static Lsp.Location location(Path file, int line) {
    return new Lsp.Location(file, new Lsp.Span(new Lsp.Pos(line, 13), new Lsp.Pos(line, 20)));
  }

  // ---- the menu
  // ----------------------------------------------------------------------------------------

  @Example
  void theMenuOfAPlaceOpensItToTheSideAndCopies() {
    var app = searched();
    var hit = results(app).view().groups().get(1).hits().getFirst();
    var entries = ReferencesView.entries(app.state(), results(app).id(), hit);
    var labels =
        entries.stream()
            .filter(e -> e instanceof MenuEntry.Item<Pad.Msg>)
            .map(e -> ((MenuEntry.Item<Pad.Msg>) e).label())
            .toList();
    assertThat(labels)
        .containsExactly(
            "Open", "Open to the Side", "Copy Path", "Copy Relative Path", "Copy Line");
    app.send(
            new Menus.ShowMenu(
                new Menus.Reference(results(app).id(), hit), new Anchor(300, 300, 1200, 800)))
        .settle();
    assertThat(app.state().menu()).isPresent();
    app.send(new References.Select(results(app).id(), hit, References.How.SIDE)).settle();
    assertThat(app.state().panes().split()).isTrue();
    assertThat(app.state().doc().orElseThrow().name())
        .isEqualTo(hit.file().getFileName().toString());
    assertThat(app.state().doc().orElseThrow().preview()).isFalse();
  }

  // ---- what it costs
  // -------------------------------------------------------------------------------------

  @Example
  void twoThousandPlacesAreDrawnAndNoMore() throws IOException {
    fx = new ReferencesFixture(root).write(130, 20);
    var app = searched();
    var tab = results(app);
    assertThat(tab.view().found()).isGreaterThan(2_000);
    var shown = References.shown(tab.view());
    assertThat(shown.hits()).isEqualTo(2_000);
    assertThat(shown.more()).isTrue();
    assertThat(app.dump()).contains("Showing the first 2,000");
    assertThat(shown.files()).isLessThanOrEqualTo(References.MAX_FILES);
  }

  @Example
  void aTabOfTwoThousandPlacesStaysAFewNodesAPlaceAndOnlyWhatShowsReachesTheWindow()
      throws IOException {
    fx = new ReferencesFixture(root).write(130, 20);
    var app = searched();
    var shown = References.shown(results(app).view());
    long nodes = app.measured().root().children().size() + count(app.measured().root());
    assertThat(nodes)
        .as("nodes in the tree")
        .isLessThan(shown.hits() * 4L + shown.files() * 14L + 400);
    var all = ReferencesFixture.grids(app);
    var onScreen = all.stream().filter(g -> g.y() + g.height() > 0 && g.y() < 800).count();
    assertThat(all.size()).isGreaterThan(1_000);
    assertThat(onScreen).as("excerpts that reach the window").isLessThan(60);
  }

  @Example
  void theRowsOfAFileThatDidNotChangeAreTheSameNodesFromFrameToFrame() throws IOException {
    fx = new ReferencesFixture(root).write(30, 6);
    var app = searched();
    var before = grids(app.measured().root(), new ArrayList<>());
    app.send(new References.Move(results(app).id(), 1)).settle();
    var after = grids(app.measured().root(), new ArrayList<>());
    long same = after.stream().filter(g -> before.stream().anyMatch(b -> b == g)).count();
    assertThat(same).as("excerpts built again").isGreaterThan(after.size() - 8);
  }

  private static long count(LayoutBox<?> box) {
    long n = 1;
    for (var c : box.children()) {
      n += count(c);
    }
    return n;
  }

  private static List<Node<?>> grids(LayoutBox<?> box, List<Node<?>> out) {
    if (box.content() instanceof Node.Grid<?>) {
      out.add(box.content());
    }
    for (var c : box.children()) {
      grids(c, out);
    }
    return out;
  }

  @Example
  void aLibrarySourceIsShownByItsLabel() throws IOException {
    var home = Files.createTempDirectory("references-home").toRealPath();
    try {
      var copy =
          new LibraryStore(home)
              .keep(
                  "java",
                  "jdt://contents/java.base/java.lang/String.class?=app/x",
                  "package java.lang;\npublic final class String {\n}\n");
      var tab =
          References.View.of(
              new References.Query(
                  References.Kind.PLACES,
                  "definition",
                  "Definitions",
                  "String",
                  declaration(),
                  new Lsp.Pos(0, 0)),
              new References.Loaded(
                  List.of(
                      new References.Hit(
                          copy, new Lsp.Span(new Lsp.Pos(1, 19), new Lsp.Pos(1, 25)), "")),
                  Map.of(copy, List.of("package java.lang;", "public final class String {", "}")),
                  1),
              root,
              -1);
      assertThat(References.shown(tab).groups()).hasSize(1);
      assertThat(References.shown(root, copy)).contains("String.java").contains("java.base");
    } finally {
      try (var walk = Files.walk(home)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  @Example
  void everyWindowSizeKeepsTheHeaderInReach() {
    for (int width : new int[] {700, 1000, 1600}) {
      var app = fx.searched(fx.pad(Theme.light(), Size.of(width, 800), TextMeasurer.monospace()));
      assertThat(app.dump()).contains("references in");
      assertThat(Optional.of(app.measured())).isPresent();
    }
  }
}
