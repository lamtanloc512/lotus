package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.api.Anchor;
import lotus.api.Axis;
import lotus.api.Drag;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Viewport;
import lotus.core.Headless;
import lotus.core.Interaction;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitPort;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.CrewDesk;
import lotus.pad.agent.SessionFiles;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import lotus.process.ProcessPort;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The window comes back as it was left: session tabs, the editor's tabs and panes with their
 * carets, scroll and folds, the panels. What is gone is skipped; {@code --fresh} and the setting
 * leave it alone; it is written once the window rests, not while the pointer moves.
 */
class WorkspaceTest {

  /** Workspaces in memory, counting writes. */
  static final class Memory implements HotExit.Backups {
    final Map<Path, String> kept = new HashMap<>();
    final List<String> writes = new ArrayList<>();

    @Override
    public Optional<String> read(Path root) {
      return Optional.ofNullable(kept.get(root));
    }

    @Override
    public void write(Path root, String text) {
      kept.put(root, text);
      writes.add(text);
    }

    @Override
    public void clear(Path root) {
      kept.remove(root);
    }
  }

  /** Answers every request with a line and ends the turn, or stops to ask when {@code pause}. */
  private static final class Quick implements AgentPort {
    @Override
    public List<Catalog.Entry> models(AgentSettings s) {
      return List.of();
    }

    final boolean pause;
    final boolean ready;

    Quick(boolean pause) {
      this(pause, true);
    }

    Quick(boolean pause, boolean ready) {
      this.pause = pause;
      this.ready = ready;
    }

    @Override
    public void run(
        Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
      emit.accept(new AgentEvent.Text("b1", "Done: " + request));
      if (pause) {
        emit.accept(new AgentEvent.ToolCall("c1", "edit_file", "{\"path\":\"a.txt\"}", "a.txt"));
        emit.accept(new AgentEvent.Approval("r1", List.of("c1")));
        return;
      }
      emit.accept(new AgentEvent.Finished("", false));
    }

    @Override
    public void answer(
        Path folder,
        String session,
        Map<String, Boolean> allowed,
        Session.Mode mode,
        Consumer<AgentEvent> emit) {}

    @Override
    public void stop(String session) {}

    @Override
    public boolean ready() {
      return ready;
    }

    @Override
    public String model() {
      return "quick";
    }

    @Override
    public String saveKey(String key) {
      return "quick";
    }
  }

  private Path root;
  private Path sessions;
  private Memory store;
  private final AtomicInteger quits = new AtomicInteger();
  private long now = 1_700_000_000_000L;
  private ProcessPort port = ProcessPort.NONE;
  private Optional<Path> chosen = Optional.empty();
  private boolean pausing;
  private HotExit.Backups unsaved = HotExit.Backups.NONE;
  private LanguagePort language = LanguagePort.NONE;

  @BeforeTry
  void folders() throws IOException {
    root = Files.createTempDirectory("workspace").toAbsolutePath().normalize();
    sessions = Files.createTempDirectory("workspace-sessions").resolve("sessions");
    store = new Memory();
    var long1 = new StringBuilder();
    for (int i = 0; i < 120; i++) {
      long1.append(i % 10 == 0 ? "block " + i + " {\n" : "    line " + i + "\n");
    }
    Files.writeString(root.resolve("a.txt"), long1.toString());
    Files.writeString(root.resolve("b.txt"), long1.toString().replace("line", "row"));
    Files.writeString(root.resolve("c.txt"), "short\nfile\n");
  }

  @AfterTry
  void clean() throws IOException {
    for (var dir : List.of(root, sessions.getParent())) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private Headless<Pad.Model, Pad.Msg> launch(boolean fresh, Prefs prefs) {
    return launch(fresh, prefs, new Quick(pausing));
  }

  private Headless<Pad.Model, Pad.Msg> launch(boolean fresh, Prefs prefs, AgentPort agent) {
    now += 100_000;
    long at = now;
    var env =
        new Pad.Env(
            quits::incrementAndGet,
            () -> chosen,
            p -> {},
            agent,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            language,
            new SessionFiles(sessions, at, () -> at),
            GitPort.NONE,
            port,
            unsaved,
            store);
    return Headless.start(
            Lotuspad.program(
                root,
                Theme.light(),
                Optional.empty(),
                env,
                PadView.Chrome.PLAIN,
                prefs,
                UserKeys.NONE,
                fresh),
            Size.of(1400, 900),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle();
  }

  private Headless<Pad.Model, Pad.Msg> launch() {
    return launch(false, Prefs.DEFAULT);
  }

  /** The first run of the day: two sessions, three files in two panes with carets and scroll. */
  private Headless<Pad.Model, Pad.Msg> worked() {
    var app = launch();
    app.type("first request").key("enter").settle();
    app.send(new Harness.NewSession()).settle();
    app.type("second request").key("enter").settle();
    app.send(new Harness.PickSession(0)).settle();
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    for (var f : List.of("a.txt", "b.txt", "c.txt")) {
      app.send(new Pad.Open(root.resolve(f))).settle();
    }
    app.send(new Pad.Show(0)).settle();
    app.send(new Panes.SplitPane(Axis.ROW)).settle();
    app.send(new Pad.Show(1)).settle(); // the new pane shows b.txt
    return app;
  }

  private static List<Interaction.EditorView> editors(Headless<Pad.Model, Pad.Msg> app) {
    return app.overlay().editors().values().stream()
        .sorted(Comparator.comparingDouble(v -> v.box().bounds().x()))
        .toList();
  }

  /**
   * The number of the first row that shows in {@code v}: one that ends at its top edge is above it.
   */
  private static int topRow(Interaction.EditorView v) {
    float top = v.box().bounds().y();
    return v.rows().stream()
        .filter(r -> r.y() + v.lineHeight() > top + 0.5f)
        .findFirst()
        .orElseThrow()
        .number();
  }

  private static void click(Headless<Pad.Model, Pad.Msg> app, Interaction.EditorView v) {
    var b = v.box().bounds();
    app.click(b.x() + v.gutter() + 40, b.y() + 30).settle();
  }

  private static List<String> names(Headless<Pad.Model, Pad.Msg> app) {
    return app.state().docs().stream().map(Pad.Tab::name).toList();
  }

  @Example
  void theWindowComesBackAsItWasLeft() {
    var app = worked();
    var left = editors(app).getFirst();
    click(app, left);
    app.key("mod-down")
        .key("up")
        .key("up")
        .key("shift-left")
        .key("shift-left")
        .settle(); // a selection made backwards
    app.scroll(left.box().bounds().x() + 100, left.box().bounds().y() + 100, 17.5f * 22).settle();
    var right = editors(app).getLast();
    click(app, right);
    app.key("mod-down").key("up").settle();
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    var was = app.state();
    var a = was.docs().get(0).asText().orElseThrow();
    var b = was.docs().get(1).asText().orElseThrow();
    assertThat(a.caret().selected()).isEqualTo(2);
    assertThat(a.caret().backwards()).isTrue();
    assertThat(was.live().views().get(a.id()).top()).isGreaterThan(0);
    var firstLine = topRow(editors(app).getFirst());
    assertThat(firstLine).as("the left editor is scrolled").isGreaterThan(1);

    app.send(new Pad.Quit()).settle();
    assertThat(quits.get()).isEqualTo(1);
    assertThat(store.kept).containsKey(root);

    var again = launch();
    var now = again.state();
    assertThat(names(again)).containsExactly("a.txt", "b.txt", "c.txt");
    assertThat(now.harness().view()).isEqualTo(Harness.View.EDITOR);
    assertThat(now.panes().split()).isTrue();
    assertThat(now.panes().root()).isInstanceOf(Panes.Split.class);
    var panes = (Panes.Split) now.panes().root();
    assertThat(panes.axis()).isEqualTo(Axis.ROW);
    assertThat(panes.ratio()).isEqualTo(((Panes.Split) was.panes().root()).ratio());
    assertThat(now.tab().orElseThrow().name()).isEqualTo(was.tab().orElseThrow().name());
    var a2 = now.docs().get(0).asText().orElseThrow();
    var b2 = now.docs().get(1).asText().orElseThrow();
    assertThat(a2.caret().index()).isEqualTo(a.caret().index());
    assertThat(a2.caret().anchor()).isEqualTo(a.caret().anchor());
    assertThat(b2.caret().index()).isEqualTo(b.caret().index());
    assertThat(topRow(editors(again).getFirst())).isEqualTo(firstLine);
    assertThat(editors(again)).hasSize(2);
  }

  /** The Search page's query and file filters come back with the folder, nothing found yet. */
  @Example
  void theSearchQueryAndFiltersComeBack() {
    var app = launch();
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    app.send(new ProjectSearch.Show()).settle();
    app.send(new ProjectSearch.Query("alpha"))
        .send(new ProjectSearch.Include("src/**, *.md"))
        .send(new ProjectSearch.Exclude("**/generated"))
        .settle();
    app.send(new Pad.Quit()).settle();
    assertThat(store.kept).containsKey(root);

    var again = launch();
    var s = ProjectSearch.state(again.state());
    assertThat(s.query()).isEqualTo("alpha");
    assertThat(s.include()).isEqualTo("src/**, *.md");
    assertThat(s.exclude()).isEqualTo("**/generated");
    assertThat(s.results()).isEmpty();
    assertThat(s.shown()).isTrue();
  }

  /**
   * A results tab is a search's answer, not a file: it is left out of what is kept, even when it is
   * the shown tab.
   */
  @Example
  void aResultsTabIsNotKeptAndDoesNotBreakTheQuit() throws IOException {
    var fx = new ReferencesFixture(root).write(3, 2);
    language = fx.port;
    var app = launch();
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    app.send(new Pad.Open(root.resolve("a.txt"))).settle();
    fx.searched(app);
    assertThat(app.state().tab().orElseThrow()).isInstanceOf(Pad.Results.class);
    var files =
        app.state().docs().stream().filter(t -> t instanceof Pad.Doc).map(Pad.Tab::name).toList();
    assertThat(Workspace.of(app.state(), SessionStore.NONE).files()).hasSize(files.size());
    app.send(new Pad.Quit()).settle();
    assertThat(store.kept).containsKey(root);

    var again = launch();
    assertThat(again.state().docs()).noneMatch(t -> t instanceof Pad.Results);
    assertThat(names(again)).containsExactlyElementsOf(files);
    assertThat(again.state().tab()).isPresent();
  }

  /**
   * A file in the bottom panel comes back there, the panel showing it, and the editor area keeps
   * its own tabs.
   */
  @Example
  void aFileInTheBottomPanelComesBackThere() {
    var app = worked();
    int c =
        app.state().docs().stream()
            .filter(d -> d.name().equals("c.txt"))
            .findFirst()
            .orElseThrow()
            .id();
    app.send(new Panes.ToDock(c)).settle();
    app.send(new Pad.Quit()).settle();

    var again = launch();
    var m = again.state();
    var dock = m.panes().dock();
    assertThat(dock.tabs()).hasSize(1);
    int back = dock.tabs().getFirst();
    assertThat(m.docs().stream().filter(d -> d.id() == back).map(Pad.Tab::name))
        .containsExactly("c.txt");
    assertThat(dock.shown()).isEqualTo(back);
    assertThat(m.panes().holding(back)).isEmpty();
    assertThat(m.terminals().open()).isTrue();
    assertThat(m.panes().leaves()).as("the editor area's panes come back too").hasSize(2);
  }

  /**
   * Each view keeps its own right-hand panel: open in one, closed in the other, as left, and after
   * a relaunch.
   */
  @Example
  void eachViewKeepsItsOwnRightPanel() {
    var app = launch();
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    assertThat(app.state().harness().layout().right()).isFalse();
    app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
    app.send(new Harness.ToggleRight()).settle();
    assertThat(app.state().harness().layout().right()).isTrue();
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    assertThat(app.state().harness().layout().right()).as("the editor's stays closed").isFalse();
    app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
    assertThat(app.state().harness().layout().right()).as("the agent's comes back open").isTrue();
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    app.send(new Harness.ToggleRight()).settle();
    app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
    app.send(new Harness.ToggleRight()).settle(); // agent's closed, editor's open
    app.send(new Pad.Quit()).settle();

    var again = launch();
    assertThat(again.state().harness().view()).isEqualTo(Harness.View.AGENT);
    assertThat(again.state().harness().layout().right()).isFalse();
    again.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    assertThat(again.state().harness().layout().right()).as("kept across a launch").isTrue();
  }

  /**
   * A window left in the Agent view comes back in the Editor when no model is ready any more, and
   * asks nothing (ADR 0106).
   */
  @Example
  void theAgentViewComesBackAsTheEditorWithNoModel() {
    var app = launch();
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.AGENT);
    app.send(new Pad.Quit()).settle();

    var again = launch(false, Prefs.DEFAULT, new Quick(false, false));
    assertThat(again.state().harness().view()).isEqualTo(Harness.View.EDITOR);
    assertThat(again.state().harness().dialog()).isEmpty();
  }

  @Example
  void sessionTabsComeBackInOrderWithTheShownOne() {
    var app = worked();
    app.send(new Harness.PickSession(1)).settle();
    var titles = app.state().harness().sessions().stream().map(Session::title).toList();
    app.send(new Pad.Quit()).settle();

    var again = launch();
    var h = again.state().harness();
    assertThat(h.sessions()).hasSize(2);
    assertThat(h.layout().tabs()).hasSize(2);
    assertThat(h.sessions().stream().map(Session::title).toList()).isEqualTo(titles);
    assertThat(h.session().title()).isEqualTo(titles.get(1));
    assertThat(h.session().items()).isNotEmpty();
  }

  @Example
  void sessionTabsDraggedToAnotherOrderComeBackInIt() {
    var app = worked();
    var before = app.state().harness().layout().tabs();
    var over = List.<Object>of(PadView.sessionKey(before.get(0)));
    app.send(
            new Harness.DragSession(
                before.get(1), new Drag(Drag.Phase.END, -40, 0, 10, 5, Drag.Room.NONE, over)))
        .settle();
    var title =
        (Function<Harness.State, List<String>>)
            h -> h.layout().tabs().stream().map(id -> h.byId(id).orElseThrow().title()).toList();
    var order = title.apply(app.state().harness());
    assertThat(app.state().harness().layout().tabs()).containsExactly(before.get(1), before.get(0));
    var shown = app.state().harness().session().title();
    app.send(new Pad.Quit()).settle();

    var h = launch().state().harness();
    assertThat(title.apply(h)).isEqualTo(order);
    assertThat(h.session().title()).isEqualTo(shown);
  }

  @Example
  void whatIsTypedAndNotSentComesBackWithEachSession() {
    var app = launch();
    app.type("first request").key("enter").settle();
    app.type("not sent yet, second part").settle();
    app.send(new Harness.NewSession()).settle();
    app.type("in a blank one").settle();
    app.send(new Harness.NewSession()).settle();
    app.send(new Harness.PickSession(0)).settle();
    app.send(new Pad.Quit()).settle();

    var h = launch().state().harness();
    assertThat(h.layout().tabs())
        .as("a blank tab with a draft is kept, the empty one is not")
        .hasSize(2);
    assertThat(h.draft()).isEqualTo("not sent yet, second part");
    var other =
        h.layout().tabs().stream()
            .filter(id -> !id.equals(h.session().id()))
            .findFirst()
            .orElseThrow();
    assertThat(h.drafts()).containsEntry(other, "in a blank one");
  }

  @Example
  void aFileThatIsGoneIsSkippedAndOneThatChangedOpensAsItIsNow() throws IOException {
    var app = worked();
    app.send(new Pad.Quit()).settle();
    Files.delete(root.resolve("b.txt"));
    Files.writeString(root.resolve("c.txt"), "changed\non disk\n");

    var again = launch();
    assertThat(names(again)).containsExactly("a.txt", "c.txt");
    assertThat(again.state().docs().get(1).asText().orElseThrow().text().toString())
        .isEqualTo("changed\non disk\n");
    assertThat(
            again.state().panes().leaves().stream()
                .flatMap(l -> l.tabs().stream())
                .distinct()
                .toList())
        .containsExactlyInAnyOrderElementsOf(
            again.state().docs().stream().map(Pad.Tab::id).toList());
  }

  @Example
  void freshIgnoresTheSavedWindowAndTheSettingToo() {
    worked().send(new Pad.Quit()).settle();
    var fresh = launch(true, Prefs.DEFAULT);
    assertThat(fresh.state().docs()).isEmpty();
    assertThat(fresh.state().harness().sessions()).hasSize(1);
    var off = launch(false, Prefs.DEFAULT.saving(Prefs.Saving.NONE.restore(false)));
    assertThat(off.state().docs()).isEmpty();
    assertThat(off.state().harness().sessions()).hasSize(1);
    var on = launch();
    assertThat(names(on)).hasSize(3);
  }

  @Example
  void nothingIsWrittenWhilePointerMovesAndOneWriteComesAfterARest() {
    var app = launch();
    for (int i = 0; i < 40; i++) {
      app.hover(100 + i * 10, 100 + i * 5).frame();
    }
    app.advance(Duration.ofSeconds(10)).settle();
    assertThat(store.writes).isEmpty();

    app.send(new Pad.Open(root.resolve("a.txt"))).settle();
    app.advance(Duration.ofMillis(500));
    app.send(new Pad.Open(root.resolve("b.txt"))).settle();
    assertThat(store.writes).isEmpty();
    app.advance(Duration.ofSeconds(1)).settle();
    assertThat(store.writes).as("still within the rest of the last change").isEmpty();
    app.advance(Duration.ofSeconds(2)).settle();
    assertThat(store.writes).hasSize(1);
    int files = Workspace.decode(store.writes.getFirst()).fold(w -> w.files().size(), e -> -1);
    assertThat(files).isEqualTo(2);
    app.advance(Duration.ofSeconds(30)).settle();
    assertThat(store.writes).hasSize(1);
  }

  @Example
  void aSavedWindowIsNotWrittenOverBeforeItHasBeenRead() {
    worked().send(new Pad.Quit()).settle();
    var kept = store.kept.get(root);
    store.writes.clear();
    var app = launch();
    app.advance(Duration.ofSeconds(10)).settle();
    assertThat(store.writes).as("a restored window changes nothing").isEmpty();
    assertThat(store.kept.get(root)).isEqualTo(kept);
  }

  @Example
  void closedFoldsAndTheSidebarPageComeBack() {
    var app = launch();
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    app.send(new Pad.Open(root.resolve("a.txt"))).settle();
    click(app, editors(app).getFirst());
    app.key("mod-alt-bracketleft").settle();
    app.send(new GitPanel.Show(true)).settle();
    var folds = app.state().live().views().get(app.state().docs().getFirst().id()).folds();
    assertThat(folds).isNotEmpty();
    app.send(new Pad.Quit()).settle();

    var again = launch();
    assertThat(again.state().projects().panel().shown()).isTrue();
    assertThat(again.state().live().views().get(again.state().docs().getFirst().id()).folds())
        .isEqualTo(folds);
  }

  @Example
  void terminalsComeBackAsNewShellsInTheSameFolders() throws IOException {
    var sub = Files.createDirectories(root.resolve("sub"));
    port = new TerminalsTest.Recorded();
    var app = launch();
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    app.send(new Terminals.NewShell(Optional.of(root))).settle();
    app.send(new Terminals.NewShell(Optional.of(sub))).settle();
    app.send(new Terminals.Pick(app.state().terminals().tabs().getFirst().id())).settle();
    app.send(new Pad.Quit()).settle();

    var again = new TerminalsTest.Recorded();
    port = again;
    var back = launch();
    assertThat(again.launches).extracting(l -> l.directory()).containsExactly(root, sub);
    var s = back.state().terminals();
    assertThat(s.open()).isTrue();
    assertThat(s.tabs()).extracting(Terminals.Tab::folder).containsExactly(root, sub);
    assertThat(s.shown().orElseThrow().folder()).isEqualTo(root);
  }

  /**
   * A terminal moved into a split pane comes back there, a new shell in its folder, as the tab the
   * pane shows.
   */
  @Example
  void aTerminalInASplitPaneComesBackInItsPane() throws IOException {
    var sub = Files.createDirectories(root.resolve("sub"));
    port = new TerminalsTest.Recorded();
    var app = launch();
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    app.send(new Pad.Open(root.resolve("a.txt"))).settle();
    app.send(new Panes.SplitPane(Axis.ROW)).settle();
    app.send(new Terminals.NewShell(Optional.of(root))).settle();
    app.send(new Terminals.NewShell(Optional.of(sub))).settle();
    int moved = app.state().terminals().tabs().getLast().id();
    app.send(new Terminals.Resize(new Drag(Drag.Phase.START, 0, 0, 0, 500))).settle();
    app.send(new Terminals.Resize(new Drag(Drag.Phase.END, 0, -100, 0, 400))).settle();
    float tall = app.state().terminals().height();
    app.send(new Terminals.ToEditor(moved)).settle();
    var before = app.state().panes();
    assertThat(before.leaves()).hasSize(2);
    app.send(new Pad.Quit()).settle();

    var again = new TerminalsTest.Recorded();
    port = again;
    var back = launch();
    var m = back.state();
    assertThat(again.launches).extracting(l -> l.directory()).containsExactly(root, sub);
    var term =
        m.docs().stream()
            .filter(d -> d instanceof Pad.Term)
            .map(d -> (Pad.Term) d)
            .findFirst()
            .orElseThrow(() -> new AssertionError("the terminal's tab did not come back"));
    assertThat(m.terminals().tab(term.terminal()).orElseThrow().folder()).isEqualTo(sub);
    var leaves = m.panes().leaves();
    assertThat(leaves).hasSize(2);
    var holding = leaves.stream().filter(l -> l.tabs().contains(term.id())).toList();
    assertThat(holding)
        .as("in one pane, showing it")
        .singleElement()
        .satisfies(l -> assertThat(l.shown()).isEqualTo(term.id()));
    assertThat(leaves.indexOf(holding.getFirst()))
        .as("the pane it was in")
        .isEqualTo(
            before
                .leaves()
                .indexOf(
                    before.leaves().stream()
                        .filter(l ->
                            l.tabs().stream()
                                .anyMatch(id ->
                                    app.state().docs().stream()
                                        .anyMatch(d -> d.id() == id && d instanceof Pad.Term)))
                        .findFirst()
                        .orElseThrow()));
    assertThat(Terminals.inPanel(m)).extracting(Terminals.Tab::folder).containsExactly(root);
    assertThat(tall).isNotEqualTo(Terminals.State.EMPTY.height());
    assertThat(m.terminals().height()).as("the panel as tall as it was").isEqualTo(tall);
  }

  /** Each session comes back on its own model; the keys stay the agent settings'. */
  @Example
  void eachSessionComesBackOnItsOwnModel() {
    var app = launch();
    app.send(new Harness.PickModel("model-a")).settle();
    app.type("first request").key("enter").settle();
    app.send(new Harness.NewSession()).settle();
    app.send(new Harness.PickModel("model-b")).settle();
    app.type("second request").key("enter").settle();
    app.send(new Harness.PickSession(0)).settle();
    app.send(new Pad.Quit()).settle();

    var back = launch();
    var h = back.state().harness();
    assertThat(h.sessions()).hasSize(2);
    assertThat(h.layout().pick(h.sessions().get(0).id()).orElseThrow().model())
        .isEqualTo("model-a");
    assertThat(h.layout().pick(h.sessions().get(1).id()).orElseThrow().model())
        .isEqualTo("model-b");
    assertThat(h.model()).as("the shown session's").isEqualTo("model-a");
  }

  @Example
  void aTerminalFolderThatIsGoneIsNotStarted() throws IOException {
    var sub = Files.createDirectories(root.resolve("sub"));
    port = new TerminalsTest.Recorded();
    var app = launch();
    app.send(new Terminals.NewShell(Optional.of(sub))).settle();
    app.send(new Pad.Quit()).settle();
    Files.delete(sub);
    var again = new TerminalsTest.Recorded();
    port = again;
    launch();
    assertThat(again.launches).isEmpty();
  }

  @Example
  void anotherFoldersDraftNeverWritesOverABlankSessionsOwn() throws IOException {
    var other =
        Files.createDirectories(Files.createTempDirectory("workspace-other").resolve("proj"))
            .toAbsolutePath()
            .normalize();
    try {
      var app = launch();
      app.type("mine, not sent").settle();
      var mine = app.state().harness().session().id();
      chosen = Optional.of(other);
      var seeded =
          new Workspace(
              true,
              true,
              Workspace.Page.FILES,
              false,
              List.of(
                  new Workspace.SessionTab(
                      Optional.empty(),
                      Optional.empty(),
                      Map.of(),
                      Optional.empty(),
                      "theirs, not sent")),
              0,
              List.of(),
              -1,
              Optional.empty(),
              false,
              List.of(),
              -1,
              Workspace.GitLook.DEFAULT);
      store.kept.put(other, Workspace.encode(seeded));
      app.key("mod-o").settle();
      assertThat(app.state().root()).isEqualTo(other);
      var drafts = app.state().harness().drafts();
      assertThat(drafts).containsEntry(mine, "mine, not sent");
      assertThat(drafts.values()).contains("theirs, not sent");
    } finally {
      try (var walk = Files.walk(other.getParent())) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  @Example
  void openingAnotherFolderKeepsThisWindowAndBringsBackThatOne() throws IOException {
    var other =
        Files.createDirectories(Files.createTempDirectory("workspace-other").resolve("proj"))
            .toAbsolutePath()
            .normalize();
    Files.writeString(other.resolve("o.txt"), "other\n");
    try {
      var app = worked();
      chosen = Optional.of(other);
      var oldRoot = root;
      var before = names(app);
      // the other folder had its own window the last time
      var seeded =
          new Workspace(
              false,
              true,
              Workspace.Page.FILES,
              false,
              List.of(),
              -1,
              List.of(
                  new Workspace.FileTab(
                      other.resolve("o.txt"), false, false, 2, 2, Viewport.START)),
              0,
              Optional.empty(),
              false,
              List.of(),
              -1,
              Workspace.GitLook.DEFAULT);
      store.kept.put(other, Workspace.encode(seeded));
      app.key("mod-o").settle();
      assertThat(app.state().root()).isEqualTo(other);
      assertThat(store.kept).as("this window was kept at once").containsKey(oldRoot);
      int kept = Workspace.decode(store.kept.get(oldRoot)).fold(w -> w.files().size(), e -> -1);
      assertThat(kept).isEqualTo(3);
      assertThat(names(app))
          .as("this folder's tabs are kept in its workspace, the other's come back")
          .containsExactly("o.txt");
      app.key("mod-o"); // and back: this folder's tabs again
      chosen = Optional.of(oldRoot);
      app.key("mod-o").settle();
      assertThat(names(app)).containsExactlyElementsOf(before);
      assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
    } finally {
      try (var walk = Files.walk(other.getParent())) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  @Example
  void switchingBetweenProjectsAddsNoTabs() throws IOException {
    var other =
        Files.createDirectories(Files.createTempDirectory("workspace-other").resolve("proj"))
            .toAbsolutePath()
            .normalize();
    try {
      var app = launch();
      app.type("first request").key("enter").settle();
      app.send(new Harness.NewSession()).settle(); // and one nothing was asked in
      var home = root;
      app.send(new Projects.Open(other)).settle();
      int tabs = app.state().harness().layout().tabs().size();
      int open = app.state().harness().sessions().size();
      for (int i = 0; i < 4; i++) {
        app.send(new Projects.Open(home)).settle();
        app.send(new Projects.Open(other)).settle();
      }
      assertThat(app.state().harness().layout().tabs()).hasSize(tabs);
      assertThat(app.state().harness().sessions()).hasSize(open);
      assertThat(tabs).isEqualTo(2);
    } finally {
      try (var walk = Files.walk(other.getParent())) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /**
   * Tabs a window carried into another folder stay open, but that folder neither keeps them nor
   * brings them back.
   */
  @Example
  void aFolderKeepsAndBringsBackOnlyItsOwnFiles() throws IOException {
    var home = root;
    var other =
        Files.createDirectories(Files.createTempDirectory("workspace-other").resolve("proj"))
            .toAbsolutePath()
            .normalize();
    var otherFile = Files.writeString(other.resolve("o.txt"), "other\n");
    var stray =
        Files.writeString(
            Files.createTempDirectory("workspace-stray").resolve("stray.txt"), "stray\n");
    try {
      var app = launch();
      app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
      app.send(new Pad.Open(home.resolve("a.txt"))).settle();
      app.send(new Projects.Open(other)).settle();
      app.send(new Pad.Open(otherFile)).settle();
      assertThat(names(app)).as("the tabs are the folder's").containsExactly("o.txt");
      assertThat(Workspace.of(app.state(), SessionStore.NONE).files())
          .extracting(Workspace.FileTab::path)
          .containsExactly(otherFile);

      // a window written before, holding a file of no folder of its own, brings back only what is
      // inside
      var written =
          new Workspace(
              false,
              true,
              Workspace.Page.FILES,
              false,
              List.of(),
              -1,
              List.of(
                  new Workspace.FileTab(stray, false, false, 0, 0, Viewport.START),
                  new Workspace.FileTab(home.resolve("b.txt"), false, false, 0, 0, Viewport.START)),
              1,
              Optional.empty(),
              false,
              List.of(),
              -1,
              Workspace.GitLook.DEFAULT);
      store.kept.put(home, Workspace.encode(written));
      app.send(new Projects.Open(home)).settle();
      assertThat(names(app)).contains("b.txt").doesNotContain("stray.txt");
      List<Path> keptForOther =
          Workspace.decode(store.kept.get(other))
              .fold(w -> w.files().stream().map(Workspace.FileTab::path).toList(), e -> List.of());
      assertThat(keptForOther).containsExactly(otherFile);
    } finally {
      for (var dir : List.of(other.getParent(), stray.getParent())) {
        try (var walk = Files.walk(dir)) {
          walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
      }
    }
  }

  private List<String> titles(Headless<Pad.Model, Pad.Msg> app) {
    var h = app.state().harness();
    return h.layout().tabs().stream()
        .flatMap(id -> h.byId(id).stream())
        .map(Session::title)
        .toList();
  }

  /**
   * A session tab closed in one folder stays closed after a visit to another: each folder keeps
   * only its own sessions, so another folder's window cannot bring the closed one back.
   */
  @Example
  void aSessionClosedInOneFolderStaysClosedAfterVisitingAnother() throws IOException {
    var home = root;
    var other =
        Files.createDirectories(Files.createTempDirectory("workspace-other").resolve("proj"))
            .toAbsolutePath()
            .normalize();
    try {
      var app = launch();
      app.type("Home request").key("enter").settle();
      var homeSession = app.state().harness().session().id();
      chosen = Optional.of(other);
      app.key("mod-o").settle();
      app.type("Other request").key("enter").settle();
      chosen = Optional.of(home);
      app.key("mod-o").settle();
      assertThat(app.state().root()).isEqualTo(home);
      int kept = Workspace.decode(store.kept.get(other)).fold(w -> w.sessions().size(), e -> -1);
      assertThat(kept).as("the other folder keeps only its own session").isEqualTo(1);

      app.send(new Harness.CloseTab(homeSession)).settle();
      chosen = Optional.of(other);
      app.key("mod-o").settle();
      chosen = Optional.of(home);
      app.key("mod-o").settle();
      assertThat(titles(app)).doesNotContain("Home request");
    } finally {
      try (var walk = Files.walk(other.getParent())) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /**
   * A window written before each folder kept only its own sessions brings back none of another
   * project's, nor the sessions those started.
   */
  @Example
  void aWindowBringsBackNoSessionOfAnotherProject() throws IOException {
    var home = root;
    var other =
        Files.createDirectories(Files.createTempDirectory("workspace-other").resolve("proj"))
            .toAbsolutePath()
            .normalize();
    try {
      var files = new SessionFiles(sessions, 0, () -> now);
      files.save("home-old", Session.start("home-old", Session.Mode.ASK).titled("Home old"), home);
      files.save("bot-old", Session.start("bot-old", Session.Mode.ASK).titled("Bot old"), home);
      files.save("mine", Session.start("mine", Session.Mode.ASK).titled("Other own"), other);
      var app = launch();
      app.type("Home request").key("enter").settle();
      store.kept.put(
          other,
          Workspace.encode(
              new Workspace(
                  true,
                  true,
                  Workspace.Page.FILES,
                  false,
                  List.of(
                      new Workspace.SessionTab(Optional.of("home-old")),
                      new Workspace.SessionTab(
                          Optional.of("bot-old"),
                          Optional.empty(),
                          Map.of(),
                          Optional.of(new Workspace.By(0, "dev"))),
                      new Workspace.SessionTab(Optional.of("mine"))),
                  2,
                  List.of(),
                  -1,
                  Optional.empty(),
                  false,
                  List.of(),
                  -1,
                  Workspace.GitLook.DEFAULT)));
      chosen = Optional.of(other);
      app.key("mod-o").settle();
      assertThat(titles(app)).contains("Other own").doesNotContain("Home old", "Bot old");
    } finally {
      try (var walk = Files.walk(other.getParent())) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /**
   * The working project shows only its own session tabs; choosing another project shows one of its
   * sessions.
   */
  @Example
  void theWorkingProjectShowsItsOwnSessions() throws IOException {
    var home = root;
    var other = Files.createDirectory(root.resolve("other-project"));
    var otherFile = Files.writeString(other.resolve("other.txt"), "other");
    var app = launch();
    app.type("Home request").key("enter").settle();
    var homeSession = app.state().harness().session().id();
    app.send(new Pad.Open(home.resolve("a.txt"))).settle();
    var savedWindow =
        new Workspace(
            true,
            false,
            Workspace.Page.FILES,
            false,
            List.of(),
            -1,
            List.of(new Workspace.FileTab(otherFile, false, false, 0, 0, Viewport.START)),
            0,
            Optional.empty(),
            false,
            List.of(),
            -1,
            Workspace.GitLook.DEFAULT);
    store.kept.put(other, Workspace.encode(savedWindow));

    app.send(new Projects.Open(other)).settle();
    assertThat(app.state().root()).isEqualTo(other);
    assertThat(app.state().harness().session().id())
        .as("a new session for a project with none")
        .isNotEqualTo(homeSession);
    assertThat(Harness.shownTabs(app.state())).doesNotContain(homeSession);
    assertThat(names(app)).as("the editor's tabs follow the folder").containsExactly("other.txt");
    app.type("Other request").key("enter").settle();
    var otherSession = app.state().harness().session().id();
    assertThat(Harness.shownTabs(app.state())).containsExactly(otherSession);

    app.send(new Projects.Open(home)).settle();
    assertThat(app.state().root()).isEqualTo(home);
    assertThat(app.state().harness().session().id()).isEqualTo(homeSession);
    assertThat(Harness.shownTabs(app.state())).containsExactly(homeSession);
    assertThat(app.state().harness().layout().tabs())
        .as("the other project's tab is kept, not shown")
        .contains(otherSession);
    assertThat(names(app)).as("home's tabs come back with it").containsExactly("a.txt");

    app.send(new Harness.CloseTab(homeSession)).settle();
    assertThat(app.state().root())
        .as("closing the project's last tab stays in the project")
        .isEqualTo(home);
    assertThat(app.state().harness().session().id()).isNotIn(homeSession, otherSession);
  }

  @Example
  void aPinnedSessionIsVisibleFromAnotherProjectAndOpensItsOwnFolder() throws IOException {
    var other = Files.createDirectory(sessions.getParent().resolve("other-project"));
    var app = launch();
    app.type("Home request").key("enter").settle();
    var home = app.state().harness().session().id();
    var menu = new Menus.ShowMenu(new Menus.Session(0), new Anchor(500, 10, 1300, 820, 28, 28));
    app.send(menu).settle().press("Pin Session Tab").settle();

    app.send(new Projects.Open(other)).settle();
    var away = app.state().harness().session().id();
    assertThat(away).isNotEqualTo(home);
    assertThat(Harness.projectTabs(app.state())).containsExactly(away);
    assertThat(Harness.shownTabs(app.state())).containsExactly(home, away);
    assertThat(app.dump()).contains(PadView.sessionKey(home), PadView.sessionKey(away));

    app.send(new Harness.ShowView(Harness.View.EDITOR))
        .send(new Harness.ShowBeside(false))
        .settle();
    assertThat(app.dump()).contains(PadView.sessionKey(home), PadView.sessionKey(away));
    app.press("Home request").settle();
    assertThat(app.state().root()).isEqualTo(root);
    assertThat(app.state().harness().session().id()).isEqualTo(home);
    var saved = Workspace.decode(store.kept.get(other)).fold(Workspace::sessions, e -> List.of());
    assertThat(saved).hasSize(1);

    app.send(new Projects.Open(other)).settle();
    app.send(menu).settle().press("Unpin Session Tab").settle();
    assertThat(Harness.shownTabs(app.state())).doesNotContain(home);
    assertThat(app.state().harness().layout().tabs()).contains(home);
    assertThat(app.state().root()).isEqualTo(other);
    assertThat(app.dump()).doesNotContain(PadView.sessionKey(home));

    app.send(new Projects.Open(root)).settle();
    app.send(new Harness.PinSession(home, true)).send(new Harness.CloseTab(home)).settle();
    assertThat(app.state().harness().layout().pinned()).doesNotContain(home);
    assertThat(Harness.shownTabs(app.state())).doesNotContain(home);
  }

  @Example
  void aPinnedBlankSessionKeepsItsFolderAndDraftWhenAnotherProjectIsRestored() throws IOException {
    var other = Files.createDirectory(sessions.getParent().resolve("other-project"));
    var app = launch();
    app.type("Draft for home").settle();
    var home = app.state().harness().session().id();
    app.send(new Harness.PinSession(home, true)).settle();
    var saved =
        new Workspace.SessionTab(
            Optional.empty(), Optional.empty(), Map.of(), Optional.empty(), "Draft for other");
    store.kept.put(
        other,
        Workspace.encode(
            new Workspace(
                true,
                true,
                Workspace.Page.FILES,
                false,
                List.of(saved),
                0,
                List.of(),
                -1,
                Optional.empty(),
                false,
                List.of(),
                -1,
                Workspace.GitLook.DEFAULT)));

    app.send(new Projects.Open(other)).settle();
    var h = app.state().harness();
    assertThat(h.session().id()).isNotEqualTo(home);
    assertThat(h.draft()).isEqualTo("Draft for other");
    assertThat(h.drafts()).containsEntry(home, "Draft for home");
    assertThat(h.layout().root(home, other)).isEqualTo(root);
    assertThat(Harness.shownTabs(app.state())).containsExactlyInAnyOrder(home, h.session().id());
  }

  @Example
  void reopeningHistoryFollowsTheSavedWorkingFolder() throws IOException {
    var other = Files.createDirectory(root.resolve("history-project"));
    var files = new SessionFiles(sessions, 0, () -> now);
    files.save("older", Session.start("older", Session.Mode.ASK).titled("Saved session"), other);
    var app = launch();
    app.send(new Harness.Reopen("older")).settle();
    assertThat(app.state().root()).isEqualTo(other);
    assertThat(app.state().harness().session().title()).isEqualTo("Saved session");

    app.send(new Projects.Open(root)).settle();
    app.send(new Harness.Reopen("older")).settle();
    assertThat(app.state().root()).isEqualTo(other);
    assertThat(app.state().harness().sessions()).hasSize(2);
  }

  @Example
  void aWorkspaceOfManyEmptyTabsBringsBackOne() {
    var blanks = Collections.nCopies(20, new Workspace.SessionTab(Optional.empty()));
    store.kept.put(
        root,
        Workspace.encode(
            new Workspace(
                true,
                true,
                Workspace.Page.FILES,
                false,
                blanks,
                7,
                List.of(),
                -1,
                Optional.empty(),
                false,
                List.of(),
                -1,
                Workspace.GitLook.DEFAULT)));
    var app = launch();
    assertThat(app.state().harness().sessions()).hasSize(1);
    assertThat(app.state().harness().layout().tabs()).hasSize(1);
  }

  @Example
  void aSessionThatWasWaitingComesBackIdleWithItsNotice() {
    pausing = true;
    var app = launch();
    app.type("Say hello").key("enter").settle(); // never answered
    assertThat(app.state().harness().session().phase()).isEqualTo(Session.Phase.ASKING);
    app.send(new Pad.Quit()).settle();
    pausing = false;
    var again = launch();
    var s = again.state().harness().session();
    assertThat(s.phase()).isEqualTo(Session.Phase.IDLE);
    assertThat(s.items().getLast()).isEqualTo(new Session.Notice(Session.INTERRUPTED, true));
    assertThat(again.state().harness().sessions()).hasSize(1);
  }

  @Example
  void aLibraryTabAndAPictureComeBackAsWhatTheyAre() throws IOException {
    var source = Files.createDirectories(root.resolve(".lotuspad/sources/jdt/java.base/abc"));
    Files.writeString(
        source.resolve("String.java"), "package java.lang;\npublic final class String {}\n");
    Files.write(
        root.resolve("dot.png"),
        Base64.getDecoder()
            .decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg=="));
    var app = launch();
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    app.send(new Pad.Open(source.resolve("String.java"))).settle();
    app.send(new Pad.Open(root.resolve("dot.png"))).settle();
    assertThat(app.state().docs().get(1)).isInstanceOf(Pad.Picture.class);
    app.send(new Pad.Quit()).settle();

    var again = launch();
    assertThat(again.state().docs()).hasSize(2);
    assertThat(again.state().docs().get(0).readOnly()).isTrue();
    assertThat(again.state().docs().get(1)).isInstanceOf(Pad.Picture.class);
    assertThat(again.state().tab().orElseThrow().name()).isEqualTo("dot.png");
  }

  @Example
  void unsavedFilesKeptAtQuitComeBackInTheWorkspacesOrder() {
    unsaved = new HotExitTest.Memory();
    var app = worked();
    app.send(new Pad.Show(1)).settle();
    app.send(Pad.Edit.of("changed in b\n")).settle();
    app.send(new Pad.Quit()).settle();

    var again = launch();
    assertThat(names(again)).containsExactly("a.txt", "b.txt", "c.txt");
    var b = again.state().docs().get(1).asText().orElseThrow();
    assertThat(b.text().toString()).isEqualTo("changed in b\n");
    assertThat(b.dirty()).isTrue();
    assertThat(again.state().docs().get(0).dirty()).isFalse();
    assertThat(again.state().panes().split()).isTrue();
  }

  /** A session brought back at launch whose worktree was removed meanwhile is read-only. */
  @Example
  void aSessionBroughtBackWhoseWorktreeIsGoneIsReadOnly() throws IOException {
    var agent = new CrewTest.Crewed();
    var app = launch(false, Prefs.DEFAULT, agent);
    app.type("Ship the feature").key("enter").settle();
    var main = app.state().harness().session().id();
    var request =
        new CrewDesk.Spawn(
            main, "reviewer", "Review", "Review the diff", new CompletableFuture<>());
    app.send(new Crews.Asked(request)).settle();
    var child = app.state().harness().layout().tabs().getLast();
    var tree = Files.createDirectories(root.resolve("trees").resolve(child));
    app.send(new Crews.TreeMade(request, child, "reviewer", Result.ok(tree))).settle();
    app.send(new Harness.NewSession()).settle();
    var h = app.state().harness();
    app.send(new Menus.DeleteSession(h.sessions().indexOf(h.byId(h.session().id()).orElseThrow())))
        .settle();
    assertThat(app.state().harness().session().id()).isEqualTo(child);
    assertThat(app.state().root()).isEqualTo(root);
    app.send(new Pad.Quit()).settle();
    Files.delete(tree);
    var requests = agent.requests.size();

    var again = launch(false, Prefs.DEFAULT, agent);

    var shown = again.state().harness().session();
    assertThat(shown.title()).isEqualTo("Review");
    assertThat(again.state().harness().layout().gone(shown.id())).isTrue();
    assertThat(again.dump()).contains("worktree was removed").doesNotContain("composer-text");
    again
        .send(new Harness.Draft(Optional.of(shown.id()), "Go on"))
        .send(new Harness.Send(Optional.of(shown.id())))
        .settle();
    assertThat(agent.requests).hasSize(requests);
  }
}
