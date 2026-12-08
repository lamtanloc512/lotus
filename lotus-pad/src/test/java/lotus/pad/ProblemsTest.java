package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import lotus.core.Headless;
import lotus.pad.lsp.Lsp;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The Problems tab, headless: opened from Show Problems, titled by its counts, following the
 * servers.
 */
class ProblemsTest {

  private Path root;
  private ReferencesFixture fx;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("problems").toRealPath();
    fx = new ReferencesFixture(root).write(4, 2);
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Path core(String name) {
    return root.resolve("core/src/main/java/com/tvd12/ezyfox/core/" + name);
  }

  private static Lsp.Diagnostic problem(int line, Lsp.Severity level, String message) {
    return new Lsp.Diagnostic(
        new Lsp.Span(new Lsp.Pos(line, 4), new Lsp.Pos(line, 10)), level, message, "javac");
  }

  private Headless<Pad.Model, Pad.Msg> withProblems() {
    var app = fx.pad();
    app.send(new Pad.Open(core("EzyPacket.java"), true)).settle();
    app.send(
            new Code.Event(
                new Lsp.Diagnostics(
                    core("EzyAbstractResponseApi1.java"),
                    List.of(
                        problem(
                            9, Lsp.Severity.ERROR, "cannot find symbol\n  symbol: class Missing"),
                        problem(13, Lsp.Severity.WARNING, "the value of id is not used")))))
        .settle();
    app.send(
            new Code.Event(
                new Lsp.Diagnostics(
                    core("EzyAbstractResponseApi2.java"),
                    List.of(problem(7, Lsp.Severity.ERROR, "incompatible types")))))
        .settle();
    return app;
  }

  private static Pad.Results tab(Headless<Pad.Model, Pad.Msg> app) {
    return Problems.tab(app.state()).orElseThrow();
  }

  @Example
  void showProblemsOpensOneTabTitledByTheCountsWithEachMessageUnderItsLine() {
    var app = withProblems();
    app.send(new Code.ShowProblems()).settle();
    var tab = tab(app);
    assertThat(app.state().tab()).contains(tab);
    assertThat(tab.preview()).as("kept: a search never replaces it").isFalse();
    var dump = app.dump();
    assertThat(dump).contains("2 errors, 1 warning in 2 files");
    assertThat(dump)
        .contains("key=errors")
        .contains("key=warnings"); // the pill: the counts, not a name
    var grids = ReferencesFixture.grids(app);
    var lines = grids.stream().flatMap(g -> g.lines().stream()).toList();
    int code = -1;
    for (int i = 0; i < lines.size(); i++) {
      if (code < 0 && lines.get(i).contains("public void handle0(EzyPacket next)")) {
        code = i;
      }
    }
    assertThat(code).isNotNegative();
    assertThat(lines.get(code + 1))
        .as("the message under its line")
        .contains("\u25cf cannot find symbol")
        .contains("javac");
    assertThat(lines.get(code + 2)).contains("symbol: class Missing");
    app.send(new Code.ShowProblems()).settle();
    assertThat(app.state().docs().stream().filter(t -> t instanceof Pad.Results)).hasSize(1);
  }

  @Example
  void theTabFollowsTheServersOnceTheyRest() {
    var app = withProblems();
    app.send(new Code.ShowProblems()).settle();
    app.send(new Code.Event(new Lsp.Diagnostics(core("EzyAbstractResponseApi2.java"), List.of())))
        .settle();
    assertThat(tab(app).view().size()).as("not yet").isEqualTo(3);
    app.advance(Problems.REST).settle();
    assertThat(tab(app).view().size()).isEqualTo(2);
    assertThat(app.dump()).contains("1 error, 1 warning in 1 file");
    app.send(new Code.Event(new Lsp.Diagnostics(core("EzyAbstractResponseApi1.java"), List.of())))
        .settle();
    app.advance(Problems.REST).settle();
    assertThat(app.dump()).contains("No problems found").contains("\"No problems\"");
  }

  @Example
  void aClickOnAMessageOpensItsPlaceAndACommandClickOpensItBeside() {
    var app = withProblems();
    app.send(new Code.ShowProblems()).settle();
    var at = ReferencesFixture.spot(app, "incompatible types");
    app.click(at[0], at[1]).settle();
    var d = app.state().doc().orElseThrow();
    assertThat(d.path()).contains(core("EzyAbstractResponseApi2.java"));
    assertThat(Lsp.pos(d.text(), app.state().found().orElseThrow().start()))
        .isEqualTo(new Lsp.Pos(7, 4));
    assertThat(app.state().panes().split()).as("a click splits nothing").isFalse();

    var other = withProblems();
    other.send(new Code.ShowProblems()).settle();
    var spot = ReferencesFixture.spot(other, "incompatible types");
    other.holdCommand().click(spot[0], spot[1]).settle();
    other.release();
    assertThat(other.state().panes().split()).as("a command-click opens beside").isTrue();
    assertThat(other.state().doc().orElseThrow().path())
        .contains(core("EzyAbstractResponseApi2.java"));
  }

  @Example
  void aSearchForReferencesLeavesTheProblemsTab() {
    var app = withProblems();
    app.send(new Code.ShowProblems()).settle();
    int id = tab(app).id();
    fx.searched(app);
    assertThat(Problems.tab(app.state()).map(Pad.Results::id)).contains(id);
    assertThat(References.newest(app.state()).orElseThrow().view().query().kind())
        .isEqualTo(References.Kind.REFERENCES);
  }

  @Example
  void theFilterMatchesTheMessages() {
    var app = withProblems();
    app.send(new Code.ShowProblems()).settle();
    app.send(new References.Filter(tab(app).id(), "incompatible")).settle();
    assertThat(app.dump()).contains("1 error in 1 file");
  }

  @Example
  void severityAndTextFiltersWorkTogetherAndSurviveDiagnosticUpdates() {
    var app = withProblems();
    app.send(new Code.ShowProblems()).settle();
    app.press("Warnings").settle();
    assertThat(app.dump()).contains("1 warning in 1 file");
    assertThat(References.navigable(tab(app).view()))
        .extracting(h -> h.problem().orElseThrow().message())
        .containsExactly("the value of id is not used");

    app.press("Compact").settle();
    app.send(new References.Filter(tab(app).id(), "incompatible")).settle();
    assertThat(app.dump()).contains("No problems match");
    assertThat(References.current(tab(app).view())).isEmpty();
    app.press("Errors").settle();
    assertThat(app.dump()).contains("1 error in 1 file");

    var file = core("EzyAbstractResponseApi2.java");
    app.send(
            new Code.Event(
                new Lsp.Diagnostics(
                    file,
                    List.of(
                        problem(7, Lsp.Severity.WARNING, "incompatible types"),
                        problem(9, Lsp.Severity.INFO, "incompatible declaration"),
                        problem(13, Lsp.Severity.HINT, "incompatible argument")))))
        .settle();
    app.advance(Problems.REST).settle();
    assertThat(app.dump()).contains("No problems match");
    assertThat(tab(app).view().filter()).isEqualTo("incompatible");
    assertThat(tab(app).view().narrowing().severity()).isEqualTo(Problems.SeverityFilter.ERRORS);

    app.press("Notes").settle();
    assertThat(app.dump()).contains("2 notes in 1 file");
    app.press("All").settle();
    assertThat(app.dump()).contains("1 warning, 2 notes in 1 file");
  }
}
