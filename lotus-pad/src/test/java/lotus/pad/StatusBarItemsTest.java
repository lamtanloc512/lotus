package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lotus.api.Cycle;
import lotus.api.Handler;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitPort;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.commands.Command;
import lotus.pad.lsp.LanguagePort;
import lotus.pad.lsp.Lsp;
import lotus.pad.lsp.LspPolicy;
import lotus.pad.lsp.Managed;
import lotus.process.ProcessPort;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Each item of the status bar is there when it should be, says what is true, and does what a press
 * promises.
 */
class StatusBarItemsTest {

  private static final TextMeasurer TEXT = TextMeasurer.monospace();
  private Path root;
  private Path file;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("statusitems").toRealPath();
    file = root.resolve("A.java");
    var text = new StringBuilder("public class A {\n");
    for (int i = 0; i < 20; i++) {
      text.append("    int f").append(i).append("() { return ").append(i).append("; }\n");
    }
    Files.writeString(file, text + "}\n");
    Files.createDirectories(root.resolve(".lotuspad/sources/jdk"));
    Files.writeString(root.resolve(".lotuspad/sources/jdk/String.java"), "class String {}\n");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Pad.Model, Pad.Msg> editor() {
    return editor(Pad.Env.quitting(() -> {}));
  }

  private Headless<Pad.Model, Pad.Msg> editor(Pad.Env env) {
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 800),
                TEXT,
                Platform.MAC)
            .send(new Harness.ShowView(Harness.View.EDITOR))
            .settle();
    return app.send(new Pad.Open(file, true)).settle();
  }

  private static Lsp.Diagnostic problem(int line, Lsp.Severity severity) {
    return new Lsp.Diagnostic(
        new Lsp.Span(new Lsp.Pos(line, 0), new Lsp.Pos(line, 4)),
        severity,
        "message of line " + line + "\nsecond line",
        "jdtls");
  }

  private static LayoutBox<Pad.Msg> item(Headless<Pad.Model, Pad.Msg> app, String key) {
    return StatusBarTest.items(StatusBarTest.bar(app)).get(key);
  }

  private static void click(Headless<Pad.Model, Pad.Msg> app, LayoutBox<Pad.Msg> box) {
    var r = box.bounds();
    app.click(r.x() + r.width() / 2, r.y() + r.height() / 2).settle();
  }

  /** The text under {@code box}. */
  private static String text(LayoutBox<Pad.Msg> box) {
    var out = new StringBuilder();
    collect(box, out);
    return out.toString();
  }

  private static void collect(LayoutBox<Pad.Msg> box, StringBuilder out) {
    if (box.content() instanceof Node.Text<Pad.Msg> t) {
      out.append(t.content());
    }
    box.children().forEach(c -> collect(c, out));
  }

  private static boolean spins(LayoutBox<Pad.Msg> box) {
    return box.content() instanceof Node.Box<Pad.Msg> b
            && b.style().cycle().filter(c -> c instanceof Cycle.Spin).isPresent()
        || box.children().stream().anyMatch(StatusBarItemsTest::spins);
  }

  private static boolean tinted(Headless<Pad.Model, Pad.Msg> app, LayoutBox<Pad.Msg> box) {
    var selected = StatusBarTest.theme(app).selected();
    return box.content() instanceof Node.Box<Pad.Msg> b
        && b.style().background().filter(selected::equals).isPresent();
  }

  // ---- the activity bar
  // ---------------------------------------------------------------------------

  /** The box keyed {@code key} under {@code box}, the first found going down. */
  private static LayoutBox<Pad.Msg> keyed(LayoutBox<Pad.Msg> box, String key) {
    if (StatusBarTest.key(box).equals(key)) {
      return box;
    }
    for (var c : box.children()) {
      var found = keyed(c, key);
      if (found != null) {
        return found;
      }
    }
    return null;
  }

  /** The activity bar's page icons: Files, Git, Search. */
  private static List<LayoutBox<Pad.Msg>> pages(Headless<Pad.Model, Pad.Msg> app) {
    return keyed(app.laidOut().root(), "activity").children().subList(0, ActivityBar.ITEMS.size());
  }

  /**
   * Settings sit at the foot of the activity bar, below the pages; the title bar keeps neither it
   * nor quick open.
   */
  @Example
  void settingsAreAtTheFootOfTheActivityBar() {
    var app = editor();
    var bar = keyed(app.laidOut().root(), "activity");
    var gear = keyed(bar, "Settings");
    assertThat(gear).isNotNull();
    assertThat(bar.children().getLast()).isSameAs(gear);
    assertThat(gear.bounds().y())
        .as("at the foot")
        .isGreaterThan(bar.bounds().bottom() - 3 * gear.bounds().height());
    assertThat(app.dump()).doesNotContain("onPress=QuickShow");
    click(app, gear);
    assertThat(app.dump()).contains("key=dialog");
  }

  @Example
  void theActivityBarShowsThePageThatShowsAndAPressSwitchesOrCloses() {
    var app = editor();
    assertThat(item(app, "pages"))
        .as("the Editor view's pages are on the activity bar, not here")
        .isNull();
    assertThat(app.state().sidebar()).isTrue();
    assertThat(StatusBar.page(app.state())).isEqualTo(Workspace.Page.FILES);
    assertThat(pages(app))
        .extracting(StatusBarTest::key)
        .containsExactly("Files", "Git", "Search", "Outline");
    assertThat(pages(app).stream().map(p -> tinted(app, p)).toList())
        .containsExactly(true, false, false, false);

    click(app, pages(app).get(1)); // git
    assertThat(app.state().sidebar()).isTrue();
    assertThat(StatusBar.page(app.state())).isEqualTo(Workspace.Page.GIT);
    assertThat(pages(app).stream().map(p -> tinted(app, p)).toList())
        .containsExactly(false, true, false, false);

    click(app, pages(app).get(2)); // search
    assertThat(StatusBar.page(app.state())).isEqualTo(Workspace.Page.SEARCH);
    assertThat(app.state().sidebar()).isTrue();

    click(app, pages(app).get(3)); // outline
    assertThat(StatusBar.page(app.state())).isEqualTo(Workspace.Page.OUTLINE);
    assertThat(pages(app).stream().map(p -> tinted(app, p)).toList())
        .containsExactly(false, false, false, true);
    click(app, pages(app).get(2)); // search again
    assertThat(StatusBar.page(app.state())).isEqualTo(Workspace.Page.SEARCH);

    click(app, pages(app).get(2)); // the shown page again: the sidebar closes, the bar stays
    assertThat(app.state().sidebar()).isFalse();
    assertThat(pages(app).stream().map(p -> tinted(app, p)).toList())
        .containsExactly(false, false, false, false);
    assertThat(pages(app).getFirst().bounds().x()).as("at the window's left edge").isLessThan(12);

    click(app, pages(app).get(0)); // files, from closed: opens on files
    assertThat(app.state().sidebar()).isTrue();
    assertThat(StatusBar.page(app.state())).isEqualTo(Workspace.Page.FILES);

    app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
    assertThat(keyed(app.laidOut().root(), "activity"))
        .as("the Agent view has its own sidebar")
        .isNull();
    assertThat(item(app, "pages")).as("and its toggle on the status bar").isNotNull();
  }

  @Example
  void theRightPanelToggleIsTintedWhileThePanelIsOpen() {
    var app = editor();
    assertThat(tinted(app, item(app, "right"))).isFalse();
    click(app, item(app, "right"));
    assertThat(app.state().harness().layout().right()).isTrue();
    assertThat(tinted(app, item(app, "right"))).isTrue();
    click(app, item(app, "right"));
    assertThat(app.state().harness().layout().right()).isFalse();
  }

  @Example
  void theTerminalToggleOpensAndClosesThePanelAndIsTintedWhileItShows() {
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            SessionStore.NONE,
            GitPort.NONE,
            new TerminalsTest.Recorded());
    var app = editor(env);
    assertThat(tinted(app, item(app, "terminal"))).isFalse();
    click(app, item(app, "terminal"));
    assertThat(app.state().terminals().open()).isTrue();
    assertThat(tinted(app, item(app, "terminal"))).isTrue();
    click(app, item(app, "terminal"));
    assertThat(app.state().terminals().open()).isFalse();
    assertThat(tinted(app, item(app, "terminal"))).isFalse();
  }

  // ---- problems
  // ------------------------------------------------------------------------------------------

  @Example
  void theProblemsShowAsColouredCountsAndAPressOpensTheirTab() {
    var app = editor();
    app.send(
            new Code.Event(
                new Lsp.Diagnostics(
                    file,
                    List.of(
                        problem(3, Lsp.Severity.ERROR),
                        problem(4, Lsp.Severity.ERROR),
                        problem(5, Lsp.Severity.WARNING),
                        problem(6, Lsp.Severity.HINT)))))
        .settle();
    assertThat(text(item(app, "problems"))).isEqualTo("21");
    assertThat(StatusBarTest.items(StatusBarTest.bar(app)))
        .doesNotContainKey("in-file"); // the file holds them all
    click(app, item(app, "problems"));
    app.settle();
    assertThat(Problems.tab(app.state())).isPresent();
    assertThat(app.state().tab()).isEqualTo(Problems.tab(app.state()).map(t -> (Pad.Tab) t));
  }

  @Example
  void whenTheOpenFileHoldsOnlySomeOfThemItsOwnCountsComeBesideThem() {
    var app = editor();
    app.send(new Code.Event(new Lsp.Diagnostics(file, List.of(problem(3, Lsp.Severity.ERROR)))))
        .settle();
    app.send(
            new Code.Event(
                new Lsp.Diagnostics(
                    root.resolve("B.java"),
                    List.of(problem(0, Lsp.Severity.WARNING), problem(1, Lsp.Severity.WARNING)))))
        .settle();
    assertThat(text(item(app, "problems"))).isEqualTo("12");
    assertThat(text(item(app, "in-file"))).isEqualTo("1");
  }

  @Example
  void withNoProblemsAQuietCheckShowsOnlyWhereAServerServesTheFile() {
    var app = editor();
    assertThat(StatusBarTest.items(StatusBarTest.bar(app)))
        .as("no server: nothing")
        .doesNotContainKey("problems");
    app.send(new Code.Event(Lsp.Status.ready("java", "jdtls"))).settle();
    var check = item(app, "problems");
    assertThat(check).isNotNull();
    assertThat(text(check)).isEmpty();
    assertThat(check.children()).hasSize(1);
    click(app, check);
    app.settle();
    assertThat(Problems.tab(app.state())).isPresent();
    app.send(new Code.Event(new Lsp.Diagnostics(file, List.of(problem(3, Lsp.Severity.WARNING)))))
        .settle();
    assertThat(text(item(app, "problems"))).isEqualTo("1");
  }

  @Example
  void theMostSevereProblemOnTheCaretsLineIsToldInItsFirstLine() {
    var app = editor();
    app.send(
            new Code.Event(
                new Lsp.Diagnostics(
                    file,
                    List.of(
                        problem(0, Lsp.Severity.WARNING),
                        problem(0, Lsp.Severity.ERROR),
                        problem(2, Lsp.Severity.WARNING)))))
        .settle();
    assertThat(text(item(app, "message"))).isEqualTo("message of line 0");
    app.send(new Pad.Caret(new Position(3, 1, 40, 0))).settle();
    assertThat(text(item(app, "message"))).isEqualTo("message of line 2");
    app.send(new Pad.Caret(new Position(2, 1, 20, 0))).settle();
    assertThat(StatusBarTest.items(StatusBarTest.bar(app)))
        .as("no problem on line 2")
        .doesNotContainKey("message");
    app.send(new Pad.Caret(new Position(1, 1, 0, 0))).settle();
    click(app, item(app, "message"));
    app.settle();
    assertThat(Problems.tab(app.state())).isPresent();
  }

  // ---- the caret, the selection, the file's facts
  // ------------------------------------------------------------

  @Example
  void theCaretIsLineColonColumnAndAPressAsksForALine() {
    var app = editor();
    app.send(new Pad.Caret(new Position(18, 52, 300, 0))).settle();
    assertThat(text(item(app, "caret"))).isEqualTo("18:52");
    click(app, item(app, "caret"));
    assertThat(app.state().panel()).isEqualTo(Pad.Panel.GO_TO_LINE);
  }

  @Example
  void aSelectionIsToldInLinesAndCharactersAndABareCaretSaysNothing() {
    var app = editor();
    assertThat(StatusBarTest.items(StatusBarTest.bar(app))).doesNotContainKey("selection");
    app.send(new Pad.Caret(new Position(1, 1, 8, 7, 1))).settle();
    assertThat(text(item(app, "selection"))).isEqualTo("7 chars");
    app.send(new Pad.Caret(new Position(1, 1, 8, 1, 7))).settle();
    assertThat(text(item(app, "selection"))).isEqualTo("1 char");
  }

  @Example
  void theFileFactsAreQuietUntilTheyAreUnusual() throws IOException {
    var app = editor();
    var items = StatusBarTest.items(StatusBarTest.bar(app));
    assertThat(items)
        .containsKeys("caret", "language", "indent")
        .doesNotContainKeys("encoding", "ends");
    assertThat(text(items.get("language"))).isEqualTo("Java");
    assertThat(text(items.get("indent"))).isEqualTo("Spaces: 4");
    Files.write(
        root.resolve("W.txt"), "caf\u00e9\r\nx\r\n".getBytes(Charset.forName("windows-1252")));
    app.send(new Pad.Open(root.resolve("W.txt"), true)).settle();
    items = StatusBarTest.items(StatusBarTest.bar(app));
    assertThat(text(items.get("encoding"))).isEqualTo("Windows 1252");
    assertThat(text(items.get("ends"))).isEqualTo("CRLF");
    click(app, items.get("encoding"));
    assertThat(app.state().panel()).isEqualTo(Pad.Panel.REOPEN_ENCODING);
    app.send(new Pad.PanelClose()).settle();
    var before = app.state().doc().orElseThrow().indent().label();
    click(app, item(app, "indent"));
    assertThat(app.state().doc().orElseThrow().indent().label()).isNotEqualTo(before);
  }

  @Example
  void aLibraryFileIsReadOnlyWithALock() {
    var app = editor();
    app.send(new Pad.Open(root.resolve(".lotuspad/sources/jdk/String.java"), true)).settle();
    var readOnly = item(app, "read-only");
    assertThat(text(readOnly)).isEqualTo("Read-only");
    assertThat(
            readOnly.children().stream()
                .anyMatch(c -> c.content() instanceof Node.Graphic<Pad.Msg>))
        .isTrue();
    app.send(new Pad.Open(file, true)).settle();
    assertThat(StatusBarTest.items(StatusBarTest.bar(app))).doesNotContainKey("read-only");
  }

  // ---- the servers
  // ---------------------------------------------------------------------------------------------

  @Example
  void aServerAtWorkShowsASpinnerAndItsOwnWordsAndNothingWhenItIsReady() {
    var app = editor();
    assertThat(StatusBarTest.items(StatusBarTest.bar(app))).doesNotContainKey("activity");
    app.send(new Code.Event(Lsp.Status.loading("java", "jdtls", "Building 98%"))).settle();
    var busy = item(app, "activity");
    assertThat(text(busy)).isEqualTo("jdtls: Building 98%");
    assertThat(spins(busy)).as("a spinner").isTrue();
    app.send(new Code.Event(Lsp.Status.starting("java", "jdtls"))).settle();
    assertThat(text(item(app, "activity"))).isEqualTo("Starting jdtls\u2026");
    app.send(new Code.Event(Lsp.Status.ready("java", "jdtls"))).settle();
    assertThat(StatusBarTest.items(StatusBarTest.bar(app))).doesNotContainKey("activity");
    assertThat(app.dump()).doesNotContain("jdtls ready");
  }

  @Example
  void aManagedServerBeingInstalledShowsItsPercent() {
    var port = new ServersInstallTest.Port();
    var manager = new ServersInstallTest.Manager(port);
    port.manager = manager;
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            port,
            SessionStore.NONE,
            GitPort.NONE,
            ProcessPort.NONE);
    var app = editor(env);
    var begun = Servers.update(app.state(), new Servers.Install("kotlin"), env).state();
    assertThat(StatusBar.activity(begun))
        .hasValueSatisfying(t -> assertThat(t).startsWith("Installing "));
    var half =
        Servers.update(
                begun,
                new Servers.Advanced(
                    "kotlin", new Managed.Progress(Managed.Phase.DOWNLOADING, 40, 100)),
                env)
            .state();
    assertThat(StatusBar.activity(half))
        .hasValueSatisfying(t -> assertThat(t).contains("Downloading 40%"));
  }

  @Example
  void aQuestionTheUserAskedForShowsItsProgressWithTheSpinner() {
    var app = editor();
    var asked = app.state().notice(LspPolicy.Kind.REFERENCES.progress());
    assertThat(StatusBar.activity(asked)).contains("Finding references\u2026");
    assertThat(StatusBar.activity(app.state().notice("Saved A.java"))).isEmpty();
  }

  @Example
  void aNoticeKeepsItsPlaceAfterTheActivityAndGivesWayToIt() {
    var app = editor();
    app.type("x").key("mod-s").settle();
    assertThat(text(item(app, "notice"))).startsWith("Saved ");
    app.send(new Code.Event(Lsp.Status.loading("java", "jdtls", "Building 98%"))).settle();
    assertThat(StatusBarTest.items(StatusBarTest.bar(app)))
        .containsKey("activity")
        .doesNotContainKey("notice");
  }

  @Example
  void aServerInTroubleShowsANameWithADotAndAMenuOfWaysOut() {
    var app = editor();
    assertThat(StatusBarTest.items(StatusBarTest.bar(app))).doesNotContainKey("trouble");
    app.send(new Code.Event(Lsp.Status.failed("java", "exit code 1"))).settle();
    var trouble = item(app, "trouble");
    assertThat(text(trouble)).isEqualTo("Java server");
    click(app, trouble);
    assertThat(app.state().menu()).isPresent();
    assertThat(app.dump())
        .contains("Restart Language Servers", "Open Log", "Language Servers\u2026")
        .contains("Java server");
    app.press("Language Servers\u2026").settle();
    assertThat(app.state().menu()).isEmpty();
    assertThat(app.dump()).contains("Languages & Tools");
  }

  /**
   * A server that is well has a bolt in the bar; it opens the servers' menu, whose Restart restarts
   * them.
   */
  @Example
  void aWellServerHasABoltThatOpensTheMenuWithRestart() {
    var app = editor();
    assertThat(StatusBarTest.items(StatusBarTest.bar(app))).doesNotContainKey("servers");
    app.send(new Code.Event(Lsp.Status.ready("java", "jdtls"))).settle();
    var bolt = item(app, "servers");
    click(app, bolt);
    assertThat(app.state().menu()).isPresent();
    assertThat(app.dump()).contains("Java server", "Restart Language Servers", "Open Log");
    app.press("Restart Language Servers").settle();
    assertThat(app.state().menu()).isEmpty();
    app.send(new Code.Event(Lsp.Status.failed("java", "exit code 1"))).settle();
    assertThat(StatusBarTest.items(StatusBarTest.bar(app)))
        .containsKey("trouble")
        .doesNotContainKey("servers");
  }

  @Example
  void aMissingServerIsTroubleOnlyForTheLanguageOfTheShownFile() {
    var app = editor();
    app.send(new Code.Event(Lsp.Status.missing("rust", "rustup component add rust-analyzer")))
        .settle();
    assertThat(StatusBarTest.items(StatusBarTest.bar(app)))
        .as("a language nobody edits")
        .doesNotContainKey("trouble");
    app.send(new Code.Event(Lsp.Status.missing("java", "install jdtls"))).settle();
    assertThat(text(item(app, "trouble"))).isEqualTo("Java server");
  }

  // ---- the agent view
  // -------------------------------------------------------------------------------------------

  @Example
  void theAgentViewKeepsTheTogglesAndTheActivityAndNothingOfTheFile() {
    var app = editor();
    app.send(new Code.Event(Lsp.Status.loading("java", "jdtls", "Building 98%"))).settle();
    app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
    var items = StatusBarTest.items(StatusBarTest.bar(app));
    assertThat(items.keySet())
        .contains("pages", "activity", "terminal", "right")
        .doesNotContain("caret", "language", "indent", "problems", "message", "selection");
    assertThat(tinted(app, item(app, "pages")))
        .as("the projects' toggle, tinted while the sidebar shows")
        .isTrue();
    click(app, item(app, "pages"));
    assertThat(app.state().sidebar()).isFalse();
    click(app, item(app, "right"));
    assertThat(app.state().harness().layout().right()).isTrue();
    assertThat(tinted(app, item(app, "right"))).isTrue();
  }

  // ---- what a press sends
  // ----------------------------------------------------------------------------------------

  @Example
  void everyPressInTheBarIsACommandOfTheAppOrTheBarsOwnToggle() {
    var app = editor();
    app.send(new Code.Event(new Lsp.Diagnostics(file, List.of(problem(0, Lsp.Severity.ERROR)))))
        .settle();
    app.send(new Code.Event(Lsp.Status.failed("java", "x"))).settle();
    var state = app.state();
    var commands = new ArrayList<Pad.Msg>();
    for (var command : PadCommands.REGISTRY.commands()) {
      if (command.action() instanceof Command.Send<Pad.Model, Pad.Msg> send) {
        send.message().apply(state).ifPresent(commands::add);
      }
    }
    var pressed = new ArrayList<Pad.Msg>();
    presses(app.laidOut().root(), StatusBarTest.bar(app), pressed);
    assertThat(pressed).isNotEmpty();
    for (var msg : pressed) {
      assertThat(
              msg instanceof StatusBar.Page
                  || msg instanceof Pad.CycleIndent
                  || commands.contains(msg))
          .as("%s is a command's message", msg)
          .isTrue();
    }
  }

  private static void presses(LayoutBox<Pad.Msg> box, LayoutBox<Pad.Msg> bar, List<Pad.Msg> out) {
    if (box == bar) {
      collectPresses(box, out);
      return;
    }
    box.children().forEach(c -> presses(c, bar, out));
  }

  private static void collectPresses(LayoutBox<Pad.Msg> box, List<Pad.Msg> out) {
    if (box.content() instanceof Node.Box<Pad.Msg> b) {
      b.handlers().stream()
          .filter(h -> h instanceof Handler.OnPress<Pad.Msg>)
          .forEach(h -> out.add(((Handler.OnPress<Pad.Msg>) h).message()));
    }
    box.children().forEach(c -> collectPresses(c, out));
  }
}
