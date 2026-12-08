package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import lotus.api.Axis;
import lotus.api.Cells;
import lotus.api.Drag;
import lotus.api.Keystroke;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Rect;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.core.vt.TermCells;
import lotus.core.vt.TermFind;
import lotus.git.GitPort;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import lotus.pad.terminal.TermPrefs;
import lotus.process.Exit;
import lotus.process.Launch;
import lotus.process.ProcessEvent;
import lotus.process.ProcessId;
import lotus.process.ProcessPort;
import lotus.process.WindowSize;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The terminal panel: tabs of shells, output on screen, input written in order, its size and the
 * clipboard.
 */
class TerminalsTest {

  /** A port that records what it is asked; a test plays the program's side by sending events. */
  static final class Recorded implements ProcessPort {
    final List<Launch> launches = Collections.synchronizedList(new ArrayList<>());
    final StringBuffer written = new StringBuffer();
    final List<WindowSize> sizes = Collections.synchronizedList(new ArrayList<>());
    final List<ProcessId> stopped = Collections.synchronizedList(new ArrayList<>());
    final Map<ProcessId, Consumer<? super ProcessEvent>> programs = new ConcurrentHashMap<>();

    @Override
    public void run(ProcessId id, Launch launch, Consumer<? super ProcessEvent> emit) {
      launches.add(launch);
      programs.put(id, emit);
      emit.accept(new ProcessEvent.Started(id, 42));
    }

    /** The program {@code id} does {@code event}, as the port's reader would report it. */
    void emit(ProcessId id, ProcessEvent event) {
      programs.get(id).accept(event);
    }

    @Override
    public void write(ProcessId id, byte[] bytes) {
      written.append(new String(bytes, StandardCharsets.UTF_8));
    }

    @Override
    public void resize(ProcessId id, WindowSize size) {
      sizes.add(size);
    }

    @Override
    public void stop(ProcessId id) {
      stopped.add(id);
    }

    @Override
    public List<Running> running() {
      return List.of();
    }
  }

  private Path root;
  private Recorded port;
  private final List<String> copied = new ArrayList<>();

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("terminals");
    port = new Recorded();
    copied.clear();
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      for (var p : walk.sorted(Comparator.reverseOrder()).toList()) {
        Files.deleteIfExists(p);
      }
    }
  }

  private Headless<Pad.Model, Pad.Msg> pad() {
    return pad(Consoles.immediate(port));
  }

  private Headless<Pad.Model, Pad.Msg> pad(Consoles consoles) {
    var shell =
        new Pad.Shell() {
          @Override
          public void reveal(Path file) {}

          @Override
          public void trash(Path file) {}

          @Override
          public void copy(String text) {
            copied.add(text);
          }
        };
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            shell,
            List::of,
            LanguagePort.NONE,
            SessionStore.NONE,
            GitPort.NONE,
            port,
            HotExit.Backups.NONE,
            consoles);
    return Headless.start(
            Lotuspad.program(root, Theme.dark(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1200, 800),
            TextMeasurer.monospace(),
            Platform.LINUX)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .settle();
  }

  /** Tab {@code id}'s program writes {@code text}. */
  private void out(Headless<Pad.Model, Pad.Msg> app, int id, String text) {
    port.emit(
        Terminals.Tab.pid(id),
        new ProcessEvent.Output(Terminals.Tab.pid(id), text.getBytes(StandardCharsets.UTF_8)));
    app.settle();
  }

  /** Tab {@code id}'s program ends with {@code exit}. */
  private void end(Headless<Pad.Model, Pad.Msg> app, int id, Exit exit) {
    port.emit(Terminals.Tab.pid(id), new ProcessEvent.Ended(Terminals.Tab.pid(id), exit));
    app.settle();
  }

  private static Terminals.Tab shown(Headless<Pad.Model, Pad.Msg> app) {
    return app.state().terminals().shown().orElseThrow();
  }

  /** The editor tabs that show a terminal. */
  private static List<Pad.Term> terms(Headless<Pad.Model, Pad.Msg> app) {
    return app.state().docs().stream()
        .filter(d -> d instanceof Pad.Term)
        .map(d -> (Pad.Term) d)
        .toList();
  }

  /**
   * A terminal moves to the editor area as a tab and leaves the panel, keeps its program and takes
   * its input there; Move to Bottom Panel gives it back, still running; closing its editor tab ends
   * it.
   */
  @Example
  void aTerminalMovesToTheEditorAreaAndBack() {
    var app = pad().send(new Terminals.Toggle()).settle();
    int id = shown(app).id();
    out(app, id, "hello from the shell");
    app.send(new Terminals.ToEditor(id)).settle();
    assertThat(terms(app)).singleElement().satisfies(t -> assertThat(t.terminal()).isEqualTo(id));
    assertThat(Terminals.inPanel(app.state())).isEmpty();
    assertThat(app.state().terminals().open()).as("the panel had nothing else").isFalse();
    assertThat(app.dump()).contains("hello from the shell");
    app.send(new Terminals.Typed(id, "ls\n")).settle();
    assertThat(port.written.toString()).contains("ls");
    app.send(new Terminals.ToPanel(id)).settle();
    assertThat(terms(app)).isEmpty();
    assertThat(app.state().terminals().open()).isTrue();
    assertThat(Terminals.panelShown(app.state()).map(Terminals.Tab::id)).contains(id);
    assertThat(port.stopped).isEmpty();
    app.send(new Terminals.ToEditor(id)).settle();
    app.send(new Pad.CloseActive()).settle();
    assertThat(terms(app)).isEmpty();
    assertThat(app.state().terminals().tab(id)).as("closing its tab ends it").isEmpty();
    assertThat(port.stopped).containsExactly(Terminals.Tab.pid(id));
  }

  /**
   * A terminal moved to the editor area takes the editor's height: its program is told the larger
   * size once it rests.
   */
  @Example
  void aTerminalMovedToTheEditorAreaTakesItsSize() {
    var app = pad().send(new Terminals.Toggle()).settle();
    int id = shown(app).id();
    app.advance(Terminals.SIZE_REST).settle();
    var panel = port.sizes.getLast();
    app.send(new Terminals.ToEditor(id)).settle();
    assertThat(port.sizes).as("told once the size rests").last().isEqualTo(panel);
    app.advance(Terminals.SIZE_REST).settle();
    assertThat(port.sizes.getLast().rows()).isGreaterThan(panel.rows() * 2);
  }

  /**
   * A full-screen program in the editor area follows every resize of its pane, the window's or a
   * split's: once the size rests, the screen, the size the grid asked for and the program's size
   * are one.
   */
  @Example
  void aFullScreenProgramFollowsEveryResize() {
    var app = pad().send(new Terminals.NewInEditor()).settle();
    int id = terms(app).getFirst().terminal();
    app.advance(Terminals.SIZE_REST).settle();
    out(app, id, "\u001b[?1049h\u001b[?2026h\u001b[2J\u001b[Hframe\u001b[?2026l");
    Consumer<String> rested =
        what -> {
          app.settle().advance(Terminals.SIZE_REST).settle();
          var tab = app.state().terminals().tab(id).orElseThrow();
          var screen = new WindowSize(tab.term().screen().cols(), tab.term().screen().rows());
          assertThat(tab.asked()).as("asked, %s", what).isEqualTo(screen);
          assertThat(port.sizes.getLast()).as("told, %s", what).isEqualTo(screen);
          assertThat(app.dump())
              .as("drawn, %s", what)
              .contains("grid " + screen.columns() + "x" + screen.rows());
        };
    rested.accept("at first");
    app.resize(Size.of(1600, 900));
    rested.accept("a wider window");
    app.send(new Panes.SplitPane(Axis.ROW));
    rested.accept("split");
    app.send(new Panes.SplitPane(Axis.COLUMN));
    rested.accept("shown in panes of three sizes");
    int told = port.sizes.size();
    for (int i = 0; i < 5; i++) {
      app.advance(Terminals.SIZE_REST).settle();
    }
    assertThat(port.sizes).as("a terminal shown twice settles on one size").hasSize(told);
    app.send(new Panes.ClosePane());
    rested.accept("the split closed");
    app.resize(Size.of(900, 600));
    rested.accept("a narrower window");
    for (int w = 900; w <= 1500; w += 37) {
      app.resize(Size.of(w, 700)).frame();
    }
    rested.accept("dragged wider");
  }

  /** The id of the open tab named {@code name}. */
  private static int idOf(Headless<Pad.Model, Pad.Msg> app, String name) {
    return app.state().docs().stream()
        .filter(d -> d.name().equals(name))
        .findFirst()
        .orElseThrow()
        .id();
  }

  /**
   * A file moves to the bottom panel beside the terminals: it leaves the panes, shows in the panel
   * and is the active tab, edited and saved as any; another file opens in the editor area, not in
   * the panel; Move to Editor Area puts it back in the focused pane.
   */
  @Example
  void aFileMovesToTheBottomPanelAndBack() throws IOException {
    Files.writeString(root.resolve("a.txt"), "alpha\n");
    Files.writeString(root.resolve("b.txt"), "beta\n");
    var app = pad().send(new Pad.Open(root.resolve("a.txt"), true)).settle();
    int a = idOf(app, "a.txt");
    app.send(new Panes.ToDock(a)).settle();
    var p = app.state().panes();
    assertThat(p.dock().tabs()).containsExactly(a);
    assertThat(p.holding(a)).isEmpty();
    assertThat(app.state().terminals().open()).isTrue();
    assertThat(app.state().tab().map(Pad.Tab::id)).contains(a);
    assertThat(app.dump()).contains("alpha");
    assertThat(app.state().doc().map(Pad.Doc::id)).as("text commands act on it").contains(a);
    app.send(new Pad.Open(root.resolve("b.txt"), true)).settle();
    int b = idOf(app, "b.txt");
    assertThat(app.state().panes().focusedLeaf().tabs()).contains(b).doesNotContain(a);
    assertThat(app.state().panes().dock().tabs()).containsExactly(a);
    app.send(new Panes.FromDock(a)).settle();
    assertThat(app.state().panes().dock().tabs()).isEmpty();
    assertThat(app.state().panes().focusedLeaf().tabs()).contains(a, b);
    assertThat(app.state().tab().map(Pad.Tab::id)).contains(a);
  }

  /**
   * The panel shows a terminal or a file at a time; closing the file's tab there closes it; a
   * dragged tab lands there.
   */
  @Example
  void thePanelHoldsTerminalsAndFilesAndATabDraggedOntoItMovesThere() throws IOException {
    Files.writeString(root.resolve("a.txt"), "alpha\n");
    var app = pad().send(new Terminals.Toggle()).settle();
    app.send(new Pad.Open(root.resolve("a.txt"), true)).settle();
    int a = idOf(app, "a.txt");
    int leaf = app.state().panes().focusedLeaf().id();
    app.send(
            new Panes.DragTab(
                leaf,
                a,
                new Drag(
                    Drag.Phase.END,
                    0,
                    400,
                    300,
                    700,
                    new Drag.Room(0, 0, 1200, 800),
                    List.of(Panes.DOCK_KEY))))
        .settle();
    assertThat(app.state().panes().dock().tabs()).containsExactly(a);
    assertThat(app.dump()).contains("alpha");
    app.send(new Terminals.Pick(shown(app).id())).settle();
    assertThat(app.state().panes().dock().shown()).isEqualTo(-1);
    assertThat(app.state().panes().dock().tabs()).containsExactly(a);
    app.send(new Panes.DockShow(a)).settle();
    assertThat(app.state().tab().map(Pad.Tab::id)).contains(a);
    app.send(new Pad.CloseActive()).settle();
    assertThat(app.state().docs()).noneMatch(d -> d.id() == a);
    assertThat(app.state().panes().dock().tabs()).isEmpty();
  }

  /**
   * A tab dragged over the panel lights it, as a pane lights where a tab would land, and only while
   * it is over it.
   */
  @Example
  void thePanelLightsWhileATabIsDraggedOverIt() throws IOException {
    Files.writeString(root.resolve("a.txt"), "alpha\n");
    var app = pad().send(new Terminals.Toggle()).settle();
    app.send(new Pad.Open(root.resolve("a.txt"), true)).settle();
    int a = idOf(app, "a.txt");
    int leaf = app.state().panes().focusedLeaf().id();
    var room = new Drag.Room(0, 0, 1200, 800);
    app.send(
            new Panes.DragTab(
                leaf,
                a,
                new Drag(Drag.Phase.MOVE, 0, 400, 300, 700, room, List.of(Panes.DOCK_KEY))))
        .settle();
    assertThat(app.state().panes().drop()).hasValueSatisfying(d -> assertThat(d.dock()).isTrue());
    assertThat(app.dump()).contains("dock-drop");
    app.send(
            new Panes.DragTab(
                leaf, a, new Drag(Drag.Phase.MOVE, 0, 100, 300, 400, room, List.of())))
        .settle();
    assertThat(app.state().panes().drop()).hasValueSatisfying(d -> assertThat(d.dock()).isFalse());
    assertThat(app.dump()).doesNotContain("dock-drop");
    app.send(
            new Panes.DragTab(
                Panes.DOCK,
                a,
                new Drag(Drag.Phase.MOVE, 0, 0, 300, 700, room, List.of(Panes.DOCK_KEY))))
        .settle();
    assertThat(app.dump())
        .as("a tab of the panel dragged over it changes nothing")
        .doesNotContain("dock-drop");
  }

  /**
   * A drag between the panel's strip and a pane's strip shows where the tab would go in, and puts
   * it there.
   */
  @Example
  void aTabDraggedBetweenThePanelAndAStripShowsAndTakesItsPlace() throws IOException {
    for (var f : List.of("a.txt", "b.txt", "c.txt")) {
      Files.writeString(root.resolve(f), f + "\n");
    }
    var app = pad().send(new Terminals.Toggle()).settle();
    for (var f : List.of("a.txt", "b.txt", "c.txt")) {
      app.send(new Pad.Open(root.resolve(f), true)).settle();
    }
    int a = idOf(app, "a.txt");
    int b = idOf(app, "b.txt");
    int c = idOf(app, "c.txt");
    int leaf = app.state().panes().focusedLeaf().id();
    var room = new Drag.Room(0, 0, 1200, 800);
    app.send(new Panes.ToDock(a)).settle();
    // c dragged onto a's pill in the panel: a bar before a, then c goes in before it
    app.send(
            new Panes.DragTab(
                leaf,
                c,
                new Drag(
                    Drag.Phase.MOVE,
                    0,
                    400,
                    300,
                    700,
                    room,
                    List.of(Panes.dockedKey(a), Panes.DOCK_KEY))))
        .settle();
    assertThat(app.state().panes().drop())
        .hasValueSatisfying(d -> assertThat(d.dockBefore()).contains(a));
    assertThat(app.dump()).contains("dock-drop-bar");
    app.send(
            new Panes.DragTab(
                leaf,
                c,
                new Drag(
                    Drag.Phase.END,
                    0,
                    400,
                    300,
                    700,
                    room,
                    List.of(Panes.dockedKey(a), Panes.DOCK_KEY))))
        .settle();
    assertThat(app.state().panes().dock().tabs())
        .as("c takes a's place: before it, as it came from after it")
        .containsExactly(c, a);
    assertThat(app.dump()).doesNotContain("dock-drop-bar");
    // the panel's a dragged onto b's pill in the pane's strip: the strip shows the bar, then a goes
    // in by b
    leaf = app.state().panes().focusedLeaf().id();
    app.send(
            new Panes.DragTab(
                Panes.DOCK,
                a,
                new Drag(Drag.Phase.MOVE, 0, -400, 300, 30, room, List.of(Panes.tabKey(leaf, b)))))
        .settle();
    assertThat(app.state().panes().drop())
        .hasValueSatisfying(d -> assertThat(d.strip()).isPresent());
    app.send(
            new Panes.DragTab(
                Panes.DOCK,
                a,
                new Drag(Drag.Phase.END, 0, -400, 300, 30, room, List.of(Panes.tabKey(leaf, b)))))
        .settle();
    assertThat(app.state().panes().dock().tabs()).containsExactly(c);
    assertThat(app.state().panes().focusedLeaf().tabs()).contains(a, b);
    assertThat(
            app.state().docs().stream()
                .filter(d -> d.id() == a || d.id() == b)
                .map(Pad.Tab::id)
                .toList())
        .as("a takes b's place: after it, as it came from before it")
        .containsExactly(b, a);
    assertThat(app.state().panes().drop()).isEmpty();
  }

  /** A tab dragged past the window's top edge shows its ghost at the edge. */
  @Example
  void aTerminalTabDraggedPastTheWindowsEdgeKeepsItsGhostInside() {
    var app = pad().send(new Terminals.Toggle()).settle();
    int id = Terminals.inPanel(app.state()).getFirst().id();
    var room = new Drag.Room(0, 0, 1200, 800);
    app.send(
            new Terminals.DragTerminal(
                id, new Drag(Drag.Phase.MOVE, -300, -720, 140, -20, room, List.of())))
        .settle();
    assertThat(app.faults()).isEmpty();
    assertThat(app.state().panes().drop()).isPresent();
    assertThat(app.dump()).doesNotContain("padding=-");
  }

  /**
   * The panel's terminal tabs drag too: among themselves to another place, and up into a pane's
   * strip.
   */
  @Example
  void aTerminalTabDragsToAnotherPlaceAndIntoTheEditorArea() throws IOException {
    Files.writeString(root.resolve("a.txt"), "alpha\n");
    var app = pad().send(new Terminals.Toggle()).settle();
    app.send(new Terminals.NewShell(Optional.empty())).settle();
    var ids = Terminals.inPanel(app.state()).stream().map(Terminals.Tab::id).toList();
    assertThat(ids).hasSize(2);
    int first = ids.get(0);
    int second = ids.get(1);
    var room = new Drag.Room(0, 0, 1200, 800);
    app.send(
            new Terminals.DragTerminal(
                second,
                new Drag(
                    Drag.Phase.MOVE,
                    -100,
                    0,
                    100,
                    700,
                    room,
                    List.of("terminal-" + first, Panes.DOCK_KEY))))
        .settle();
    assertThat(app.dump()).contains("terminal-drop-bar");
    app.send(
            new Terminals.DragTerminal(
                second,
                new Drag(
                    Drag.Phase.END,
                    -100,
                    0,
                    100,
                    700,
                    room,
                    List.of("terminal-" + first, Panes.DOCK_KEY))))
        .settle();
    assertThat(Terminals.inPanel(app.state()).stream().map(Terminals.Tab::id).toList())
        .containsExactly(second, first);
    assertThat(app.dump()).doesNotContain("terminal-drop-bar");

    app.send(new Pad.Open(root.resolve("a.txt"), true)).settle();
    int a = idOf(app, "a.txt");
    int leaf = app.state().panes().focusedLeaf().id();
    app.send(
            new Terminals.DragTerminal(
                first,
                new Drag(Drag.Phase.MOVE, 0, -600, 300, 30, room, List.of(Panes.tabKey(leaf, a)))))
        .settle();
    assertThat(app.state().panes().drop())
        .hasValueSatisfying(d -> assertThat(d.strip()).isPresent());
    app.send(
            new Terminals.DragTerminal(
                first,
                new Drag(Drag.Phase.END, 0, -600, 300, 30, room, List.of(Panes.tabKey(leaf, a)))))
        .settle();
    assertThat(Terminals.inPanel(app.state()).stream().map(Terminals.Tab::id).toList())
        .containsExactly(second);
    assertThat(app.state().docs())
        .anySatisfy(d ->
            assertThat(d)
                .isInstanceOfSatisfying(
                    Pad.Term.class, t -> assertThat(t.terminal()).isEqualTo(first)));
    assertThat(app.state().panes().drop()).isEmpty();
  }

  /** A new terminal can start in the editor area; the panel's own terminals stay in it. */
  @Example
  void aNewTerminalCanStartInTheEditorArea() {
    var app = pad().send(new Terminals.Toggle()).settle();
    int panel = shown(app).id();
    app.send(new Terminals.NewInEditor()).settle();
    assertThat(terms(app)).hasSize(1);
    assertThat(terms(app).getFirst().terminal()).isNotEqualTo(panel);
    assertThat(Terminals.inPanel(app.state())).extracting(Terminals.Tab::id).containsExactly(panel);
    assertThat(app.state().tab()).containsInstanceOf(Pad.Term.class);
  }

  @Example
  void theKeyOpensAShellInTheProjectSizedToThePanel() {
    var app = pad();
    app.key("ctrl-backquote").settle().advance(Terminals.SIZE_REST).settle();
    var s = app.state().terminals();
    assertThat(s.open()).isTrue();
    assertThat(port.launches).hasSize(1);
    var launch = port.launches.getFirst();
    assertThat(launch.directory()).isEqualTo(root.toAbsolutePath().normalize());
    assertThat(launch.environment()).containsEntry("TERM", "xterm-256color");
    assertThat(launch.command().getLast()).isEqualTo("-l");
    // the panel's grid told its size: the screen and the program follow it
    var screen = shown(app).term().screen();
    assertThat(screen.cols()).isGreaterThan(80);
    assertThat(port.sizes).isNotEmpty();
    assertThat(port.sizes.getLast()).isEqualTo(new WindowSize(screen.cols(), screen.rows()));
    assertThat(app.dump()).contains("grid " + screen.cols() + "x" + screen.rows());
    assertThat(app.focused()).isPresent(); // the grid took focus
    app.key("ctrl-backquote").settle();
    assertThat(app.state().terminals().open()).isFalse();
    assertThat(app.state().terminals().tabs()).hasSize(1); // hidden, still running
    app.key("ctrl-backquote").settle();
    assertThat(port.launches).hasSize(1);
  }

  /**
   * The find key opens a find bar over the terminal that takes the typing: the newest hit shows and
   * is counted, Enter and Shift+Enter step round the hits, scrolling back to one out of view, and
   * Escape gives the keys back.
   */
  @Example
  void theFindBarFindsTextInTheScrollbackAndStepsRoundIt() {
    var app = pad();
    app.key("ctrl-backquote").settle();
    int id = shown(app).id();
    var lines = new StringBuilder();
    for (int i = 0; i < 120; i++) {
      lines
          .append(i == 5 ? "a Needle here" : i == 110 ? "another needle" : "line " + i)
          .append("\r\n");
    }
    out(app, id, lines.toString());
    app.key("cmd-f").settle();
    assertThat(shown(app).find()).contains(Terminals.Find.EMPTY);
    app.type("needle").settle();
    assertThat(port.written.toString()).doesNotContain("needle");
    var find = shown(app).find().orElseThrow();
    assertThat(find.tally()).isEqualTo(new TermFind.Tally(2, 2, false));
    assertThat(app.dump()).contains("2 of 2");
    long newest = find.at().orElseThrow().row();
    app.key("enter").settle();
    var first = shown(app).find().orElseThrow();
    assertThat(first.at().orElseThrow().row()).isLessThan(newest);
    assertThat(first.tally().index()).isEqualTo(1);
    assertThat(shown(app).scroll()).as("scrolled back to it").isPositive();
    assertThat(app.dump()).contains("a Needle here").contains("1 of 2");
    app.key("shift-enter").settle();
    assertThat(shown(app).find().orElseThrow().at().orElseThrow().row()).isEqualTo(newest);
    app.type("N").settle();
    assertThat(shown(app).find().orElseThrow().tally().total())
        .as("a capital matches with case")
        .isZero();
    assertThat(app.dump()).contains("No results");
    app.key("escape").settle();
    assertThat(shown(app).find()).isEmpty();
    app.type("x");
    app.settle();
    assertThat(port.written.toString()).as("the grid has the keys again").endsWith("x");
  }

  @Example
  void outputIsShownAndInputIsWrittenInOrder() {
    var app = pad();
    app.key("ctrl-backquote").settle();
    int id = shown(app).id();
    out(app, id, "\u001b[32muser@host\u001b[0m:~$ ");
    assertThat(app.dump()).contains("user@host:~$");
    app.type("ls -la");
    app.key("enter");
    app.key("ctrl-c");
    app.key("up");
    app.settle();
    assertThat(port.written.toString()).isEqualTo("ls -la\r\u0003\u001b[A");
    // the program asks where the cursor is: the terminal answers
    out(app, id, "\u001b[6n");
    assertThat(port.written.toString()).endsWith("\u001b[1;14R");
  }

  @Example
  void aFloodBetweenTwoFramesIsOneMessageAndOneView() {
    var app = pad(new Consoles(port, Duration.ofHours(1)));
    app.key("ctrl-backquote").settle().advance(Terminals.SIZE_REST).settle();
    int id = shown(app).id();
    var pid = Terminals.Tab.pid(id);
    for (int i = 0; i < 5000; i++) {
      port.emit(
          pid,
          new ProcessEvent.Output(pid, ("line " + i + "\r\n").getBytes(StandardCharsets.UTF_8)));
    }
    assertThat(app.pending())
        .isZero(); // the resize's screen went out just now: these wait for the interval
    port.emit(pid, new ProcessEvent.Output(pid, "done\r\n".getBytes(StandardCharsets.UTF_8)));
    port.emit(pid, new ProcessEvent.Ended(pid, new Exit.Exited(1)));
    assertThat(app.pending())
        .isEqualTo(2); // the last screen, handed over as the program ends, then Ended
    app.frame();
    assertThat(app.pending()).isZero();
    assertThat(shown(app).term().screen().text()).contains("line 4999").contains("done");
    assertThat(shown(app).term().screen().scrollbackSize()).isPositive();
  }

  @Example
  void pastesAreBracketedWhenTheProgramAsks() {
    var app = pad();
    app.key("ctrl-backquote").settle();
    int id = shown(app).id();
    out(app, id, "\u001b[?2004h");
    app.clipboard("echo a\necho b");
    app.key("ctrl-v").settle();
    assertThat(port.written.toString()).isEqualTo("\u001b[200~echo a\recho b\u001b[201~");
  }

  @Example
  void aSelectionIsCopiedAndTheWheelScrollsBack() {
    var app = pad();
    app.key("ctrl-backquote").settle();
    int id = shown(app).id();
    var lines = new StringBuilder();
    for (int i = 0; i < 60; i++) {
      lines.append("line ").append(i).append("\r\n");
    }
    out(app, id, lines.toString());
    var tab = shown(app);
    long top = TermCells.absolute(tab.term().screen(), 0, 0);
    var sel = new TermCells.Selection(new TermCells.Spot(top, 0), new TermCells.Spot(top, 4));
    app.send(new Terminals.Mouse(id, new Cells.Mouse.Press(0, 0, 2, Set.of()))).settle();
    assertThat(shown(app).selection()).isPresent();
    app.send(new Terminals.Copy()).settle();
    assertThat(copied).hasSize(1);
    assertThat(copied.getFirst()).startsWith("line");
    assertThat(TermCells.text(tab.term().screen(), sel)).startsWith("line");
    app.send(new Terminals.Mouse(id, new Cells.Mouse.Wheel(0, 0, -3.5f))).settle();
    assertThat(shown(app).scroll()).isEqualTo(3);
    assertThat(app.dump()).contains("lines back");
    app.type("x").settle(); // typing goes back to the bottom
    assertThat(shown(app).scroll()).isZero();
  }

  @Example
  void tabsOpenCloseAndShowHowTheyEnded() {
    var app = pad();
    app.key("ctrl-backquote").settle();
    app.key("ctrl-shift-backquote").settle();
    var s = app.state().terminals();
    assertThat(s.tabs()).hasSize(2);
    int first = s.tabs().get(0).id();
    int second = s.tabs().get(1).id();
    assertThat(s.active()).isEqualTo(second);
    app.send(new Terminals.Run("test", root, List.of("make", "test"))).settle();
    int task = app.state().terminals().active();
    end(app, task, new Exit.Exited(2));
    assertThat(shown(app).status()).isEqualTo(new Terminals.Ended(new Exit.Exited(2)));
    assertThat(app.dump()).contains("Exited with code 2");
    // a shell that ends well closes its tab
    end(app, second, new Exit.Exited(0));
    assertThat(app.state().terminals().tabs())
        .extracting(Terminals.Tab::id)
        .containsExactly(first, task);
    app.send(new Terminals.Close(first)).settle();
    assertThat(port.stopped).containsExactly(Terminals.Tab.pid(first));
    app.send(new Terminals.Close(task)).settle();
    assertThat(app.state().terminals().open()).isFalse();
    assertThat(port.stopped).hasSize(1); // the task had ended: nothing to stop
  }

  /**
   * A command's screen starts with its folder and command line and ends with its exit code; while
   * it runs its tab spins, its bar says Running with Stop, and a program's own title does not
   * rename it. Stop keeps the tab.
   */
  @Example
  void aCommandShowsWhereAndWhatItRunsThatItRunsAndStops() {
    var app = pad();
    app.send(
            new Terminals.Run("Test adds", root, Tasks.command("mvn test", Map.of(), Platform.MAC)))
        .settle();
    int task = app.state().terminals().active();
    out(app, task, "\u001b]0;mvn\u0007building\r\n");
    assertThat(shown(app).term().screen().text())
        .contains(root.getFileName().toString())
        .contains("$ mvn test")
        .contains("building");
    assertThat(shown(app).title()).isEqualTo("Test adds");
    assertThat(app.dump()).contains("Running").contains("Stop");
    app.send(new Terminals.Stop(task)).settle();
    assertThat(port.stopped).containsExactly(Terminals.Tab.pid(task));
    end(app, task, new Exit.Exited(0));
    assertThat(app.state().terminals().tab(task)).isPresent();
    assertThat(shown(app).term().screen().text()).contains("Process finished with exit code 0");
    assertThat(app.dump()).doesNotContain("Running");
  }

  @Example
  void theHeaderLeavesTheShellWrapperOutAndShortensHome() {
    var home = Path.of(System.getProperty("user.home"));
    assertThat(Terminals.header(home.resolve("app"), List.of("/bin/zsh", "-lc", "go run .")))
        .isEqualTo(
            "\u001b[2m~" + File.separator + "app\u001b[0m\r\n\u001b[1m$ go run .\u001b[0m\r\n");
    assertThat(Terminals.header(Path.of("/srv"), List.of("make", "all")))
        .contains("/srv")
        .contains("$ make all");
  }

  @Example
  void theEdgeDragsItsHeight() {
    var app = pad();
    app.key("ctrl-backquote").settle();
    float h = app.state().terminals().height();
    app.send(new Terminals.Resize(new Drag(Drag.Phase.START, 0, 0, 0, 500))).settle();
    app.send(new Terminals.Resize(new Drag(Drag.Phase.MOVE, 0, -100, 0, 400))).settle();
    app.send(new Terminals.Resize(new Drag(Drag.Phase.END, 0, -100, 0, 400))).settle();
    assertThat(app.state().terminals().height()).isEqualTo(h + 100);
    assertThat(app.state().terminals().grab()).isEmpty();
  }

  /** The laid-out box of the shown terminal's grid. */
  private static Rect gridBox(Headless<Pad.Model, Pad.Msg> app) {
    var stack = new ArrayDeque<LayoutBox<Pad.Msg>>();
    stack.push(app.laidOut().root());
    while (!stack.isEmpty()) {
      var box = stack.pop();
      if (box.content() instanceof Node.Grid<Pad.Msg>) {
        return box.bounds();
      }
      box.children().forEach(stack::push);
    }
    throw new AssertionError("no grid");
  }

  @Example
  void thePanelStaysInsideAShortWindowAndItsEdgeFollowsThePointerOneForOne() {
    var app = pad();
    app.key("ctrl-backquote").settle();
    app.send(new Terminals.Resize(new Drag(Drag.Phase.START, 0, 0, 0, 500))).settle();
    app.send(new Terminals.Resize(new Drag(Drag.Phase.END, 0, -400, 0, 100))).settle();
    float tall = app.state().terminals().height();
    app.resize(Size.of(1200, 420)).settle();
    var grid = gridBox(app);
    assertThat(grid.y() + grid.height())
        .as("the grid ends inside the window")
        .isLessThanOrEqualTo(420f);
    assertThat(grid.height()).isPositive();
    // a drag starts from the height shown, not the height asked for, and moves with the pointer
    var panel = gridBox(app);
    var room = new Drag.Room(0, panel.y() - 40, 1200, panel.height() + 40);
    float shownBefore = room.height();
    app.send(new Terminals.Resize(new Drag(Drag.Phase.START, 0, 0, 0, 300, room))).settle();
    app.send(new Terminals.Resize(new Drag(Drag.Phase.MOVE, 0, 30, 0, 330, room))).settle();
    assertThat(app.state().terminals().height())
        .isEqualTo(Math.max(Terminals.MIN, Math.min(tall, shownBefore) - 30));
  }

  @Example
  void aUtf8LocaleIsSetOnlyWhenNoneIs() {
    assertThat(Terminals.environment(Map.of()))
        .containsEntry("LANG", "en_US.UTF-8")
        .containsEntry("TERM", "xterm-256color")
        .containsEntry("COLORTERM", "truecolor")
        .containsEntry("TERM_PROGRAM", "Lotuspad");
    assertThat(Terminals.environment(Map.of("LANG", "vi_VN.UTF-8"))).doesNotContainKey("LANG");
    assertThat(Terminals.environment(Map.of("LC_ALL", "C.UTF-8"))).doesNotContainKey("LANG");
  }

  /**
   * Law: a task's environment holds every variable of the login shell, under the terminal's own
   * ({@code TERM}...) and under those the user adds; a locale from the login shell is kept.
   */
  @Property
  void theLoginShellsVariablesLieUnderTheTerminalsAndTheUsers(
      @ForAll("variables") Map<String, String> login,
      @ForAll("variables") Map<String, String> extra) {
    var env = Terminals.environment(Map.of(), login, extra);
    for (var e : login.entrySet()) {
      if (!extra.containsKey(e.getKey()) && !Terminals.ENVIRONMENT.containsKey(e.getKey())) {
        assertThat(env).containsEntry(e.getKey(), e.getValue());
      }
    }
    Terminals.ENVIRONMENT.forEach(
        (k, v) -> assertThat(env).containsEntry(k, extra.getOrDefault(k, v)));
    assertThat(env).containsAllEntriesOf(extra);
  }

  @Provide
  Arbitrary<Map<String, String>> variables() {
    return Arbitraries.maps(
            Arbitraries.of("PATH", "JAVA_HOME", "TERM", "LANG", "GOPATH", "COLORTERM"),
            Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(8))
        .ofMaxSize(5);
  }

  @Example
  void aTaskFindsTheJavaHomeTheShellSetAndItsLocale() {
    var env =
        Terminals.environment(
            Map.of("PATH", "/usr/bin"),
            Map.of(
                "JAVA_HOME", "/sdk/java", "PATH", "/sdk/java/bin:/usr/bin", "LANG", "vi_VN.UTF-8"),
            Map.of());
    assertThat(env)
        .containsEntry("JAVA_HOME", "/sdk/java")
        .containsEntry("PATH", "/sdk/java/bin:/usr/bin")
        .containsEntry("LANG", "vi_VN.UTF-8");
  }

  @Example
  void aNewShellOpensWhereTheShownOneSaysItIs() {
    assertThat(Terminals.folder("file://mac.local/Users/me/My%20Dir"))
        .contains(Path.of("/Users/me/My Dir"));
    assertThat(Terminals.folder("file:///tmp/a+b")).contains(Path.of("/tmp/a+b"));
    assertThat(Terminals.folder("http://x/y")).isEmpty();
    var app = pad();
    app.key("ctrl-backquote").settle();
    int id = shown(app).id();
    out(app, id, "\u001b]7;file://host" + root.toAbsolutePath() + "/sub\u0007$ ");
    app.send(new Terminals.NewShell(Optional.empty())).settle();
    assertThat(port.launches.getLast().directory()).isEqualTo(root.toAbsolutePath().resolve("sub"));
  }

  @Example
  void aTabThatPrintsWhileHiddenShowsADotUntilPicked() {
    var app = pad();
    app.key("ctrl-backquote").settle();
    int first = shown(app).id();
    app.send(new Terminals.NewShell(Optional.empty())).settle();
    int second = shown(app).id();
    out(app, first, "build done\r\n");
    assertThat(app.state().terminals().tab(first).orElseThrow().unseen()).isTrue();
    assertThat(app.state().terminals().tab(second).orElseThrow().unseen()).isFalse();
    app.send(new Terminals.Pick(first)).settle();
    assertThat(app.state().terminals().tab(first).orElseThrow().unseen()).isFalse();
  }

  @Example
  void commandKClearsTheScrollbackAndKeepsThePrompt() {
    var app = pad();
    app.key("ctrl-backquote").settle();
    int id = shown(app).id();
    var lines = new StringBuilder();
    for (int i = 0; i < 80; i++) {
      lines.append("line ").append(i).append("\r\n");
    }
    out(app, id, lines + "$ ls");
    app.send(new Terminals.Clear(id)).settle();
    var screen = shown(app).term().screen();
    assertThat(screen.scrollbackSize()).isZero();
    assertThat(screen.text()).isEqualTo("$ ls");
    assertThat(screen.cursor().row()).isZero();
    assertThat(port.written.toString()).isEmpty(); // the program is not told
  }

  @Example
  void scrolledBackAButtonGoesToTheNewestOutput() {
    var app = pad();
    app.key("ctrl-backquote").settle();
    int id = shown(app).id();
    var lines = new StringBuilder();
    for (int i = 0; i < 80; i++) {
      lines.append("line ").append(i).append("\r\n");
    }
    out(app, id, lines.toString());
    app.send(new Terminals.Scroll(id, 10)).settle();
    assertThat(app.dump()).contains("10 lines back");
    out(app, id, "more\r\n"); // output below keeps the rows in view
    assertThat(shown(app).scroll()).isEqualTo(11);
    app.clickOn("11 lines back").settle();
    assertThat(shown(app).scroll()).isZero();
  }

  @Example
  void vietnameseFormsAtTheCursorAndOnlyTheCommitIsWritten() {
    var app = pad();
    app.key("ctrl-backquote").settle();
    int id = shown(app).id();
    out(app, id, "$ ");
    app.compose("tie").compose("tiê").compose("tiế").settle();
    assertThat(shown(app).preedit()).isEqualTo("tiế");
    assertThat(app.dump()).contains("$ tiế");
    assertThat(port.written.toString()).isEmpty();
    app.type("tiếng ").settle();
    assertThat(shown(app).preedit()).isEmpty();
    assertThat(port.written.toString()).isEqualTo("tiếng ");
  }

  @Example
  void anUnfocusedTerminalHasAnOutlinedCursorAndAProgramThatAskedHearsTheFocus() {
    var app = pad();
    app.key("ctrl-backquote").settle();
    int id = shown(app).id();
    out(app, id, "\u001b[?1004h$ ");
    app.send(new Terminals.Focused(id, false)).settle();
    assertThat(port.written.toString()).isEqualTo("\u001b[O");
    assertThat(shown(app).focused()).isFalse();
    app.send(new Terminals.Focused(id, true)).settle();
    assertThat(port.written.toString()).isEqualTo("\u001b[O\u001b[I");
  }

  @Example
  void aLinkIsAnAddressOrAFileAtItsLineInTheTerminalsFolder() {
    var here = Path.of("/w/p");
    assertThat(Terminals.target(here, "https://x.dev/a")).isEqualTo("https://x.dev/a");
    assertThat(Terminals.target(here, "Main.java:3:7")).isEqualTo("file:///w/p/Main.java#L3");
    assertThat(Terminals.target(here, "../q/A.kt:12")).isEqualTo("file:///w/q/A.kt#L12");
    assertThat(Terminals.target(here, "/abs/B.go")).isEqualTo("file:///abs/B.go");
  }

  @Example
  void aCommandClickOnAFileReferenceOpensItAtItsLine() throws IOException {
    Files.writeString(root.resolve("Main.java"), "class Main {\n  int a;\n  int b;\n}\n");
    var app = pad();
    app.key("ctrl-backquote").settle();
    int id = shown(app).id();
    out(app, id, "error: Main.java:3:7 expected ;\r\n$ ");
    app.send(new Terminals.Mouse(id, new Cells.Mouse.Press(0, 10, 1, Set.of(Terminals.COMMAND))))
        .settle();
    assertThat(app.state().docs())
        .anyMatch(t -> t.path().filter(p -> p.endsWith("Main.java")).isPresent());
    assertThat(shown(app).selection()).isEmpty(); // a link click selects nothing
  }

  @Example
  void aProgramWritesTheClipboardOnlyWhenSettingsAllowIt() {
    var app = pad();
    app.key("ctrl-backquote").settle();
    int id = shown(app).id();
    out(app, id, "\u001b]52;c;aGVsbG8=\u0007");
    assertThat(copied).isEmpty(); // off by default
    app.send(new Settings.SetTerminal(app.state().prefs().terminal().clipboard(true))).settle();
    out(app, id, "\u001b]52;c;d29ybGQ=\u0007");
    assertThat(copied).containsExactly("world");
  }

  @Example
  void optionAsMetaSendsEscapeFirstAndTheScrollbackSettingReachesNewTerminals() {
    var app = pad();
    app.send(new Settings.SetTerminal(new TermPrefs(1_000, true, false))).settle();
    app.key("ctrl-backquote").settle();
    var tab = shown(app);
    assertThat(Terminals.key(tab, Keystroke.parse("alt-b"), Platform.MAC, true))
        .contains(new Terminals.Input(tab.id(), "\u001bb"));
    assertThat(Terminals.key(tab, Keystroke.parse("alt-b"), Platform.MAC, false))
        .isNotEqualTo(Optional.of(new Terminals.Input(tab.id(), "\u001bb")));
    var lines = new StringBuilder();
    for (int i = 0; i < 1500; i++) {
      lines.append(i).append("\r\n");
    }
    out(app, tab.id(), lines.toString());
    assertThat(shown(app).term().screen().scrollbackSize()).isEqualTo(1_000);
  }
}
