package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lotus.api.Indent;
import lotus.api.Position;
import lotus.api.Rope;
import lotus.pad.files.Disk;
import lotus.pad.lsp.Lsp;
import lotus.pad.lsp.LspPolicy;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What the status bar says is worked out by pure functions of the model; these are their laws. */
class StatusBarLawsTest {

  private static final Path ROOT = Path.of("/tmp/statusbar-laws").toAbsolutePath();
  private static final Path FILE = ROOT.resolve("A.java");

  /** A text and a selection in it: start, end and whether it was made backwards. */
  record Selected(String text, int start, int end, boolean backwards) {}

  @Provide
  Arbitrary<Selected> selections() {
    return Arbitraries.strings()
        .withChars('a', 'b', ' ', '\n', '\n')
        .ofMaxLength(60)
        .flatMap(text ->
            Combinators.combine(
                    Arbitraries.integers().between(0, text.length()),
                    Arbitraries.integers().between(0, text.length()),
                    Arbitraries.of(true, false))
                .as((a, b, back) -> new Selected(text, Math.min(a, b), Math.max(a, b), back)));
  }

  private static Pad.Model model(String text, Position caret) {
    var doc =
        (Pad.Doc)
            Pad.tab(
                0,
                FILE,
                new Disk.Text(Rope.of(text), Disk.Eol.LF, "UTF-8"),
                false,
                Indent.spaces(4));
    return Pad.initial(ROOT).docs(List.of(doc.caret(caret)), 0);
  }

  private static Position position(Selected s) {
    int caret = s.backwards() ? s.start() : s.end();
    int anchor = s.backwards() ? s.end() : s.start();
    return new Position(1, 1, caret, s.end() - s.start(), anchor);
  }

  @Property
  void aSelectionIsToldAsTheLinesItTouchesAndTheCharactersItHolds(
      @ForAll("selections") Selected s) {
    var doc = model(s.text(), position(s)).doc().orElseThrow();
    var told = StatusBar.selection(doc);
    if (s.start() == s.end()) {
      assertThat(told).as("a bare caret says nothing").isEmpty();
      return;
    }
    var chosen = s.text().substring(s.start(), s.end());
    var trimmed = chosen.endsWith("\n") ? chosen.substring(0, chosen.length() - 1) : chosen;
    long lines = trimmed.chars().filter(c -> c == '\n').count() + 1;
    var chars = chosen.length() + (chosen.length() == 1 ? " char" : " chars");
    assertThat(told).isEqualTo(lines > 1 ? lines + " lines, " + chars : chars);
  }

  private static Lsp.Diagnostic problem(int from, int to, Lsp.Severity severity, String message) {
    return new Lsp.Diagnostic(
        new Lsp.Span(new Lsp.Pos(from, 0), new Lsp.Pos(to, 3)), severity, message, "x");
  }

  @Provide
  Arbitrary<List<Lsp.Diagnostic>> problems() {
    return Combinators.combine(
            Arbitraries.integers().between(0, 6),
            Arbitraries.integers().between(0, 3),
            Arbitraries.of(Lsp.Severity.values()),
            Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(5))
        .as((from, len, severity, message) -> problem(from, from + len, severity, message))
        .list()
        .ofMaxSize(8);
  }

  private static Pad.Model withProblems(Pad.Model m, List<Lsp.Diagnostic> found) {
    return m.code(m.code().problems(FILE, found));
  }

  @Property
  void theMessageAtTheCaretIsAProblemOnItsLineAndNoneOnTheLineIsWorse(
      @ForAll("problems") List<Lsp.Diagnostic> found, @ForAll("lines") int line) {
    var m = withProblems(model("a\nb\nc\nd\ne\nf\ng\nh\n", new Position(line + 1, 1, 0, 0)), found);
    var told = StatusBar.atCaret(m, m.doc().orElseThrow());
    var here =
        found.stream()
            .filter(p -> p.severity() != Lsp.Severity.HINT)
            .filter(p -> p.span().start().line() <= line && line <= p.span().end().line())
            .toList();
    if (here.isEmpty()) {
      assertThat(told).isEmpty();
    } else {
      assertThat(told).isPresent();
      assertThat(here).contains(told.get());
      assertThat(here)
          .allSatisfy(p ->
              assertThat(p.severity().compareTo(told.get().severity())).isGreaterThanOrEqualTo(0));
    }
  }

  @Provide
  Arbitrary<Integer> lines() {
    return Arbitraries.integers().between(0, 7);
  }

  @Property
  void theProjectCountsAreTheErrorsAndWarningsOfEveryFile(
      @ForAll("problems") List<Lsp.Diagnostic> found) {
    var m = withProblems(model("x\n", new Position(1, 1, 0, 0)), found);
    m = m.code(m.code().problems(ROOT.resolve("B.java"), found));
    long errors = found.stream().filter(p -> p.severity() == Lsp.Severity.ERROR).count() * 2;
    long warnings = found.stream().filter(p -> p.severity() == Lsp.Severity.WARNING).count() * 2;
    assertThat(StatusBar.project(m)).isEqualTo(new StatusBar.Counts((int) errors, (int) warnings));
  }

  @Example
  void aViewCountsTheProblemsOncePerSetOfProblemsNotOncePerView() {
    var m =
        withProblems(
            model("x\n", new Position(1, 1, 0, 0)),
            List.of(problem(0, 0, Lsp.Severity.ERROR, "e")));
    StatusBar.project(m);
    long before = StatusBar.counted();
    for (int i = 0; i < 500; i++) {
      StatusBar.project(m);
      StatusBar.project(
          m.notice("Saved " + i)); // other changes of the model leave the problems alone
    }
    assertThat(StatusBar.counted()).as("counted again").isEqualTo(before);
    StatusBar.project(withProblems(m, List.of(problem(0, 0, Lsp.Severity.WARNING, "w"))));
    assertThat(StatusBar.counted()).isEqualTo(before + 1);
  }

  @Property
  void activityIsNothingWhenEveryServerIsReadyAndTheWordsOfABusyOneWhenOneIs(
      @ForAll("statuses") Map<String, String> statuses) {
    var m = model("x\n", new Position(1, 1, 0, 0));
    for (var e : statuses.entrySet()) {
      m = m.code(m.code().status(e.getKey(), e.getValue()));
    }
    var busy =
        statuses.values().stream()
            .filter(t -> {
              var s = Lsp.Status.stateOf(t);
              return s == Lsp.ServerState.STARTING || s == Lsp.ServerState.LOADING;
            })
            .toList();
    var told = StatusBar.activity(m);
    if (busy.isEmpty()) {
      assertThat(told).isEmpty();
    } else {
      assertThat(busy).contains(told.orElseThrow());
    }
    assertThat(StatusBar.activity(m.notice(LspPolicy.Kind.DEFINITION.progress())))
        .as("what the user asks for comes first")
        .contains(LspPolicy.Kind.DEFINITION.progress());
  }

  @Provide
  Arbitrary<Map<String, String>> statuses() {
    var texts =
        Arbitraries.of(
            "jdtls ready",
            "Starting jdtls\u2026",
            "jdtls: Building 40%",
            "Restarting jdtls (2)\u2026",
            "java server failed: x",
            "No java server (install it)",
            "jdtls stopped 3 times: restart them");
    return Arbitraries.maps(Arbitraries.of("java", "kotlin", "rust"), texts).ofMaxSize(3);
  }

  @Property
  void troubleIsAFailedServerOfAnyLanguageOrAMissingOneForTheShownFile(
      @ForAll("statuses") Map<String, String> statuses) {
    var m = model("x\n", new Position(1, 1, 0, 0));
    for (var e : statuses.entrySet()) {
      m = m.code(m.code().status(e.getKey(), e.getValue()));
    }
    var expected = new ArrayList<String>();
    statuses.forEach((language, text) -> {
      var state = Lsp.Status.stateOf(text);
      if (state == Lsp.ServerState.FAILED
          || state == Lsp.ServerState.MISSING && language.equals("java")) {
        expected.add(text);
      }
    });
    var told = StatusBar.trouble(m);
    assertThat(told.isPresent()).isEqualTo(!expected.isEmpty());
    told.ifPresent(t -> assertThat(expected).contains(t.text()));
  }

  @Example
  void aSidebarToggleOfTheShownPageClosesAndOfAnotherPageOpensIt() {
    var m = Pad.initial(ROOT);
    for (var page : Workspace.Page.values()) {
      var closed =
          StatusBar.update(
                  m.sidebar(true),
                  new StatusBar.Page(Workspace.Page.FILES),
                  Pad.Env.quitting(() -> {}))
              .state();
      assertThat(closed.sidebar()).as("files shown, files pressed").isFalse();
      var opened =
          StatusBar.update(m.sidebar(false), new StatusBar.Page(page), Pad.Env.quitting(() -> {}))
              .state();
      assertThat(opened.sidebar()).isTrue();
      assertThat(StatusBar.page(opened)).isEqualTo(page);
    }
  }
}
