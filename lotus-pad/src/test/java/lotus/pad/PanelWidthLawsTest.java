package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import lotus.api.Drag;
import lotus.api.Handler;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitPort;
import lotus.kit.Theme;
import lotus.pad.Pad.Model;
import lotus.pad.Pad.Msg;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import lotus.process.ProcessPort;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.lifecycle.AfterContainer;
import org.assertj.core.data.Offset;

/**
 * Laws of the side panels' widths: the window gives way before the text does. Whatever widths the
 * user chose and whatever the window, the content keeps its basis, the panels stay inside the
 * window between their least width and the chosen one, and a drag never asks for more than the
 * window leaves.
 */
class PanelWidthLawsTest {

  private static final Path ROOT = folder();

  private static Path folder() {
    try {
      var root = Files.createTempDirectory("lotuspad-widths");
      Files.writeString(root.resolve("A.java"), "class A {}\n");
      return root;
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @AfterContainer
  static void clean() throws IOException {
    try (var walk = Files.walk(ROOT)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  @Provide
  Arbitrary<Integer> windows() {
    return Arbitraries.integers().between(800, 2400);
  }

  private static Headless<Model, Msg> start(
      int window, int sidebar, int panel, boolean right, boolean editorView) {
    var prefs = Prefs.DEFAULT.sidebar(sidebar).panel(panel);
    var app =
        Headless.start(
                Lotuspad.program(
                    ROOT,
                    Theme.light(),
                    Optional.empty(),
                    Pad.Env.quitting(() -> {}),
                    PadView.Chrome.PLAIN,
                    prefs),
                Size.of(window, 700),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle();
    app.send(new Harness.ShowView(editorView ? Harness.View.EDITOR : Harness.View.AGENT)).settle();
    if (right) {
      app.send(new Harness.ToggleRight()).settle();
    }
    return app;
  }

  /** The boxes of the tree, in order, that {@code test} accepts. */
  private static List<LayoutBox<Msg>> find(LayoutBox<Msg> box, Predicate<LayoutBox<Msg>> test) {
    var out = new ArrayList<LayoutBox<Msg>>();
    if (test.test(box)) {
      out.add(box);
    }
    for (var c : box.children()) {
      out.addAll(find(c, test));
    }
    return out;
  }

  private static List<LayoutBox<Msg>> content(Headless<Model, Msg> app) {
    return find(
        app.measured().root(),
        b ->
            b.content() instanceof Node.Box<Msg> x
                && x.style().width().isPresent()
                && x.style().width().getAsDouble() == PadView.CONTENT_BASIS
                && x.style().grow().orElse(0)
                    > 0); // a panel set 360 wide that does not grow is not the content
  }

  private static List<LayoutBox<Msg>> shrinking(Headless<Model, Msg> app) {
    return find(
        app.measured().root(),
        b -> b.content() instanceof Node.Box<Msg> x && x.style().shrinkTo().isPresent());
  }

  @Property(tries = 60)
  void theContentKeepsItsBasisAndThePanelsStayInTheWindow(
      @ForAll("windows") int window,
      @ForAll @IntRange(min = Prefs.SIDEBAR_MIN, max = Prefs.SIDEBAR_MAX) int sidebar,
      @ForAll @IntRange(min = Prefs.PANEL_MIN, max = Prefs.PANEL_MAX) int panel,
      @ForAll boolean right,
      @ForAll boolean editorView) {
    var app = start(window, sidebar, panel, right, editorView);
    var content = content(app);
    assertThat(content).hasSize(1);
    assertThat(content.getFirst().bounds().width())
        .as("the content")
        .isGreaterThanOrEqualTo(PadView.CONTENT_BASIS - 0.5f);
    var panels = shrinking(app);
    assertThat(panels).hasSize(right ? 2 : 1);
    for (var p : panels) {
      var r = p.bounds();
      assertThat(r.x() + r.width())
          .as("%s inside the window", r)
          .isLessThanOrEqualTo(window + 0.5f);
      assertThat(r.width())
          .isGreaterThanOrEqualTo(Math.min(Prefs.SIDEBAR_MIN, Prefs.PANEL_MIN) - 0.5f);
    }
    var side = panels.getFirst().bounds().width();
    assertThat(side).isBetween(Prefs.SIDEBAR_MIN - 0.5f, sidebar + 0.5f);
    if (right) {
      assertThat(panels.getLast().bounds().width()).isBetween(Prefs.PANEL_MIN - 0.5f, panel + 0.5f);
    }
  }

  @Property(tries = 40)
  void aWindowThatHoldsEverythingShowsTheChosenWidths(
      @ForAll @IntRange(min = 140, max = 300) int sidebar,
      @ForAll @IntRange(min = 200, max = 400) int panel) {
    int window = sidebar + panel + 360 + 3 * 8 + 8 + 100; // room to spare
    var app = start(window, sidebar, panel, true, true);
    var panels = shrinking(app);
    assertThat(panels.getFirst().bounds().width()).isEqualTo((float) sidebar);
    assertThat(panels.getLast().bounds().width()).isEqualTo((float) panel);
  }

  @Property
  void aWiderWindowNeverMakesAPanelNarrower(
      @ForAll @IntRange(min = 800, max = 2000) int window,
      @ForAll @IntRange(min = 0, max = 300) int more,
      @ForAll @IntRange(min = Prefs.SIDEBAR_MIN, max = Prefs.SIDEBAR_MAX) int sidebar,
      @ForAll @IntRange(min = Prefs.PANEL_MIN, max = Prefs.PANEL_MAX) int panel) {
    var narrow = shrinking(start(window, sidebar, panel, true, true));
    var wide = shrinking(start(window + more, sidebar, panel, true, true));
    for (int i = 0; i < 2; i++) {
      assertThat(wide.get(i).bounds().width())
          .isGreaterThanOrEqualTo(narrow.get(i).bounds().width() - 0.01f);
    }
  }

  // ---- the panel while it shows a file
  // -------------------------------------------------------------

  private static Headless<Model, Msg> viewing(int window, int sidebar, int panel) {
    var app = start(window, sidebar, panel, true, false);
    return app.send(new Harness.OpenFile("A.java")).settle();
  }

  @Property(tries = 60)
  void aPanelThatShowsAFileLeavesTheContentItsBasisAndStaysInTheWindow(
      @ForAll("windows") int window,
      @ForAll @IntRange(min = Prefs.SIDEBAR_MIN, max = Prefs.SIDEBAR_MAX) int sidebar,
      @ForAll @IntRange(min = Prefs.PANEL_MIN, max = Prefs.PANEL_MAX) int panel) {
    var app = viewing(window, sidebar, panel);
    assertThat(content(app).getFirst().bounds().width())
        .isGreaterThanOrEqualTo(PadView.CONTENT_BASIS - 0.5f);
    var viewer = shrinking(app).getLast().bounds();
    assertThat(viewer.x() + viewer.width()).isLessThanOrEqualTo(window + 0.5f);
    assertThat(viewer.width()).isBetween(Prefs.PANEL_MIN - 0.5f, panel + 0.5f);
    assertThat(app.state().prefs().panel(Harness.View.AGENT)).isEqualTo(panel);
  }

  @Property(tries = 30)
  void switchingTabsMovesNeitherThePanelNorTheSidebar(
      @ForAll @IntRange(min = 900, max = 2400) int window,
      @ForAll @IntRange(min = Prefs.PANEL_MIN, max = Prefs.PANEL_MAX) int panel) {
    var app = viewing(window, 260, panel);
    var withFile = shrinking(app).stream().map(b -> b.bounds()).toList();
    float content = content(app).getFirst().bounds().width();
    app.press("Overview").settle();
    assertThat(shrinking(app).stream().map(b -> b.bounds()).toList()).isEqualTo(withFile);
    assertThat(content(app).getFirst().bounds().width()).isEqualTo(content);
    app.press("A.java").settle();
    assertThat(shrinking(app).stream().map(b -> b.bounds()).toList()).isEqualTo(withFile);
  }

  @Property(tries = 40)
  void aDragWhileAFileShowsNeverAsksForMoreThanTheWindowLeavesAndSetsTheOneWidth(
      @ForAll @IntRange(min = 900, max = 2200) int window,
      @ForAll @IntRange(min = -3000, max = 3000) int dx) {
    var app = viewing(window, 260, 400);
    var room = shrinking(app).getLast().bounds();
    var row =
        new Drag.Room(room.x() - 360 - Pad.SPLITTER, 0, 360 + Pad.SPLITTER + room.width(), 700);
    float at = room.x() - Pad.SPLITTER / 2;
    app.send(new Harness.ResizeRight(new Drag(Drag.Phase.START, 0, 0, at, 300, row)));
    app.send(new Harness.ResizeRight(new Drag(Drag.Phase.MOVE, dx, 0, at + dx, 300, row))).settle();
    if (app.state().harness().layout().right()) {
      int width = app.state().prefs().panel(Harness.View.AGENT);
      assertThat(width).isBetween(Prefs.PANEL_MIN, Prefs.PANEL_MAX);
      assertThat((float) width)
          .isLessThanOrEqualTo(
              Math.max(Prefs.PANEL_MIN, row.width() - PadView.CONTENT_BASIS - Pad.SPLITTER));
    }
  }

  // ---- each view's own width
  // -----------------------------------------------------------------------

  /** The right-hand panel's drawn width in view {@code v}, shown with its panel open. */
  private static float rightWidth(Headless<Model, Msg> app, Harness.View v) {
    app.send(new Harness.ShowView(v)).settle();
    if (!app.state().harness().layout().right()) {
      app.send(new Harness.ToggleRight()).settle();
    }
    return shrinking(app).getLast().bounds().width();
  }

  /** Drags the right-hand panel's divider of the shown view by {@code dx}, start to end. */
  private static void dragRight(Headless<Model, Msg> app, float dx) {
    var room = shrinking(app).getLast().bounds();
    var row =
        new Drag.Room(
            room.x() - 360 - Pad.SPLITTER,
            0,
            360 + Pad.SPLITTER + room.width() + Math.abs(dx),
            700);
    float at = room.x() - Pad.SPLITTER / 2;
    app.send(new Harness.ResizeRight(new Drag(Drag.Phase.START, 0, 0, at, 300, row)));
    app.send(new Harness.ResizeRight(new Drag(Drag.Phase.MOVE, dx, 0, at + dx, 300, row)));
    app.send(new Harness.ResizeRight(new Drag(Drag.Phase.END, dx, 0, at + dx, 300, row))).settle();
  }

  /**
   * The Agent view's Overview dragged wide leaves the conversation beside the code as narrow as it
   * was, and the Editor's dragged afterwards leaves the Agent's: each view keeps its own right-hand
   * panel's width.
   */
  @Example
  void eachViewKeepsItsOwnRightPanelWidth() {
    var app = start(2200, 260, 560, false, true);
    assertThat(rightWidth(app, Harness.View.EDITOR)).isEqualTo(560f);
    assertThat(rightWidth(app, Harness.View.AGENT)).isEqualTo(560f);
    dragRight(app, -790);
    assertThat(rightWidth(app, Harness.View.AGENT)).isEqualTo(1350f);
    assertThat(rightWidth(app, Harness.View.EDITOR))
        .as("the Editor's panel keeps its width")
        .isEqualTo(560f);
    dragRight(app, -100);
    assertThat(rightWidth(app, Harness.View.EDITOR)).isEqualTo(660f);
    assertThat(rightWidth(app, Harness.View.AGENT))
        .as("the Agent's panel keeps its width")
        .isEqualTo(1350f);
  }

  /**
   * Law: a drag of the right-hand panel in one view leaves the other view's panel as wide as it was
   * drawn.
   */
  @Property(tries = 25)
  void aDragInOneViewLeavesTheOtherViewsWidth(
      @ForAll @IntRange(min = 1600, max = 2400) int window,
      @ForAll @IntRange(min = Prefs.PANEL_MIN, max = 800) int panel,
      @ForAll @IntRange(min = -900, max = 300) int dx,
      @ForAll Harness.View dragged) {
    var other = dragged == Harness.View.AGENT ? Harness.View.EDITOR : Harness.View.AGENT;
    var app = start(window, 260, panel, false, false);
    float before = rightWidth(app, other);
    rightWidth(app, dragged);
    dragRight(app, dx);
    if (!app.state().harness().layout().right()) {
      app.send(new Harness.ToggleRight()).settle();
    }
    assertThat(rightWidth(app, other)).isEqualTo(before);
  }

  /**
   * Law: setting one view's width leaves the other's, and gives back what was set (within the
   * bounds).
   */
  @Property
  void settingOneViewsWidthLeavesTheOthers(
      @ForAll @IntRange(min = 0, max = 3000) int agent,
      @ForAll @IntRange(min = 0, max = 3000) int editor,
      @ForAll @IntRange(min = 0, max = 3000) int width,
      @ForAll Harness.View v) {
    var p = Prefs.DEFAULT.panel(Harness.View.AGENT, agent).panel(Harness.View.EDITOR, editor);
    var other = v == Harness.View.AGENT ? Harness.View.EDITOR : Harness.View.AGENT;
    var set = p.panel(v, width);
    assertThat(set.panel(other)).isEqualTo(p.panel(other));
    assertThat(set.panel(v)).isEqualTo(Math.clamp(width, Prefs.PANEL_MIN, Prefs.PANEL_MAX));
  }

  /**
   * A settings file written before the views had their own widths gives the Editor view the one
   * width it held.
   */
  @Example
  void anOlderSettingsFileGivesBothViewsItsOneWidth() {
    var p = Prefs.parse("panel=560\n");
    assertThat(p.panel(Harness.View.AGENT)).isEqualTo(560);
    assertThat(p.panel(Harness.View.EDITOR)).isEqualTo(560);
    var both = Prefs.DEFAULT.panel(Harness.View.AGENT, 1350).panel(Harness.View.EDITOR, 560);
    assertThat(Prefs.parse(both.print())).isEqualTo(both);
  }

  /**
   * Law: setting one view's sidebar width leaves the other's, and gives back what was set (within
   * the bounds).
   */
  @Property
  void settingOneViewsSidebarLeavesTheOthers(
      @ForAll @IntRange(min = 0, max = 3000) int agent,
      @ForAll @IntRange(min = 0, max = 3000) int editor,
      @ForAll @IntRange(min = 0, max = 3000) int width,
      @ForAll Harness.View v) {
    var p = Prefs.DEFAULT.sidebar(Harness.View.AGENT, agent).sidebar(Harness.View.EDITOR, editor);
    var other = v == Harness.View.AGENT ? Harness.View.EDITOR : Harness.View.AGENT;
    var set = p.sidebar(v, width);
    assertThat(set.sidebar(other)).isEqualTo(p.sidebar(other));
    assertThat(set.sidebar(v)).isEqualTo(Math.clamp(width, Prefs.SIDEBAR_MIN, Prefs.SIDEBAR_MAX));
  }

  /**
   * Law: the settings file keeps each view's sidebar width; one written before the views had their
   * own gives the Editor view the one width it held.
   */
  @Property
  void eachViewsSidebarWidthIsReadBack(
      @ForAll @IntRange(min = Prefs.SIDEBAR_MIN, max = Prefs.SIDEBAR_MAX) int agent,
      @ForAll @IntRange(min = Prefs.SIDEBAR_MIN, max = Prefs.SIDEBAR_MAX) int editor) {
    var both =
        Prefs.DEFAULT.sidebar(Harness.View.AGENT, agent).sidebar(Harness.View.EDITOR, editor);
    assertThat(Prefs.parse(both.print())).isEqualTo(both);
    var old = Prefs.parse("sidebar=" + agent + "\n");
    assertThat(old.sidebar(Harness.View.EDITOR)).isEqualTo(agent);
  }

  // ---- what a drag may ask for ------------------------------------------------------------------

  @Property
  void mostIsBetweenTheLeastAndTheGreatestAndLeavesTheOthersTheirRoom(
      @ForAll @IntRange(min = 100, max = 300) int min,
      @ForAll @IntRange(min = 300, max = 900) int max,
      @ForAll @IntRange(min = 1, max = 3000) int row,
      @ForAll @IntRange(min = 0, max = 800) int others) {
    int most = Prefs.most(max, min, row, others);
    assertThat(most).isBetween(min, max);
    if (row - others >= min) {
      assertThat((float) most).isLessThanOrEqualTo(row - others);
    }
    if (row - others >= max) {
      assertThat(most).isEqualTo(max);
    }
  }

  @Example
  void aRowOfNoKnownWidthLeavesTheGreatest() {
    assertThat(Prefs.most(720, 200, 0, 400)).isEqualTo(720);
    assertThat(Prefs.most(720, 200, -1, 400)).isEqualTo(720);
  }

  @Property
  void aDragNeverMakesThePanelWiderThanTheWindowLeaves(
      @ForAll @IntRange(min = 900, max = 2000) int window,
      @ForAll @IntRange(min = 0, max = 3000) int pull) {
    var app = start(window, 260, 400, true, true);
    var room = shrinking(app).getLast().bounds();
    var row =
        new Drag.Room(room.x() - 360 - Pad.SPLITTER, 0, 360 + Pad.SPLITTER + room.width(), 700);
    float at = room.x() - Pad.SPLITTER / 2;
    app.send(new Harness.ResizeRight(new Drag(Drag.Phase.START, 0, 0, at, 300, row)));
    app.send(new Harness.ResizeRight(new Drag(Drag.Phase.MOVE, -pull, 0, at - pull, 300, row)))
        .settle();
    int width = app.state().prefs().panel(Harness.View.EDITOR);
    assertThat((float) width)
        .isLessThanOrEqualTo(
            Math.max(Prefs.PANEL_MIN, row.width() - PadView.CONTENT_BASIS - Pad.SPLITTER));
    assertThat(width).isBetween(Prefs.PANEL_MIN, Prefs.PANEL_MAX);
  }

  @Property
  void aDragNeverMakesTheSidebarWiderThanTheWindowLeaves(
      @ForAll @IntRange(min = 900, max = 2000) int window,
      @ForAll @IntRange(min = 0, max = 3000) int to,
      @ForAll boolean right) {
    var app = start(window, 260, 400, right, true);
    var row = new Drag.Room(0, 0, window - 8, 700);
    app.send(new Pad.ResizeSidebar(new Drag(Drag.Phase.START, 0, 0, 264, 300, row)));
    app.send(new Pad.ResizeSidebar(new Drag(Drag.Phase.MOVE, to - 264, 0, to, 300, row))).settle();
    if (app.state().sidebar()) {
      float left = right ? Prefs.PANEL_MIN + Pad.SPLITTER : 0;
      assertThat((float) app.state().prefs().sidebar())
          .isLessThanOrEqualTo(
              Math.max(
                  Prefs.SIDEBAR_MIN, row.width() - PadView.CONTENT_BASIS - Pad.SPLITTER - left));
    }
  }

  // ---- following the pointer --------------------------------------------------------------------

  /**
   * The splitters, left to right: boxes of the splitter's width with a drag handler along a row.
   */
  private static List<LayoutBox<Msg>> splitters(Headless<Model, Msg> app) {
    return find(
        app.measured().root(),
        b ->
            b.content() instanceof Node.Box<Msg> x
                && x.style().width().isPresent()
                && x.style().width().getAsDouble() == Pad.SPLITTER
                && x.handlers().stream().anyMatch(h -> h instanceof Handler.OnDrag<Msg>));
  }

  @Property(tries = 30)
  void aSplitterFollowsThePointerOnePixelForOne(
      @ForAll @IntRange(min = 1100, max = 1900) int window,
      @ForAll @IntRange(min = -60, max = 60) int dx,
      @ForAll boolean editorView,
      @ForAll boolean sidebar) {
    var app = start(window, 260, 400, true, editorView);
    var grip = splitters(app).get(sidebar ? 0 : 1).bounds();
    float y = 300;
    float from = grip.x() + grip.width() / 2;
    app.down(from, y).hover(from + 1, y).settle(); // the drag has begun
    for (int step = 2; step <= Math.abs(dx) + 1; step++) {
      app.hover(from + Math.signum(dx) * step, y).settle();
    }
    app.hover(from + dx, y).settle();
    var after = splitters(app).get(sidebar ? 0 : 1).bounds();
    float content = content(app).getFirst().bounds().width();
    app.up(from + dx, y).settle();
    float middle = after.x() + after.width() / 2;
    boolean widens = sidebar ? dx > 0 : dx < 0;
    if (widens
        && content < PadView.CONTENT_BASIS + 1) { // the panel took all the room the window leaves
      assertThat(Math.abs(middle - from))
          .as("the splitter stops short of the pointer, after a drag of %s", dx)
          .isLessThanOrEqualTo(Math.abs(dx) + 0.5f);
      return;
    }
    assertThat(middle)
        .as("the splitter's middle, after a drag of %s", dx)
        .isCloseTo(from + dx, Offset.offset(1.5f));
  }

  /**
   * The case a run found: in a 1100 px window the editor view's right panel can grow to 456 px, not
   * 458, so the splitter stops 2 px short of the pointer while the content keeps its basis.
   */
  @Example
  void theRightSplitterFollowsALongDragInANarrowWindow() {
    aSplitterFollowsThePointerOnePixelForOne(1100, -58, true, false);
  }

  // ---- what a drag costs ------------------------------------------------------------------------

  /**
   * One view per frame and no command at all while the button is down; the preferences are written
   * once, at the end.
   */
  @Example
  void aDragCostsOneViewAndNoCommandPerMoveAndOneWriteAtTheEnd() {
    for (boolean sidebar : new boolean[] {true, false}) {
      var saved = new AtomicInteger();
      var env =
          new Pad.Env(
              () -> {},
              Optional::empty,
              p -> {},
              AgentPort.NONE,
              p -> saved.incrementAndGet(),
              Pad.Watcher.NONE,
              Pad.Shell.NONE,
              () -> List.of(),
              LanguagePort.NONE,
              SessionStore.NONE,
              GitPort.NONE,
              ProcessPort.NONE);
      var base =
          Lotuspad.program(
              ROOT, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN, Prefs.DEFAULT);
      int[] views = {0};
      int[] commands = {0};
      var counting =
          new Program<Model, Msg>(
              base.init(),
              base.initCmd(),
              (state, ui) -> {
                views[0]++;
                return base.view().render(state, ui);
              },
              (state, message) -> {
                var next = base.update().apply(state, message);
                commands[0] += next.cmd().leaves().size();
                return next;
              });
      var app =
          Headless.start(counting, Size.of(1300, 800), TextMeasurer.monospace(), Platform.MAC)
              .settle();
      app.send(new Harness.ShowView(Harness.View.EDITOR)).send(new Harness.ToggleRight()).settle();
      var grip = splitters(app).get(sidebar ? 0 : 1).bounds();
      float from = grip.x() + grip.width() / 2;
      app.down(from, 300).hover(from + 1, 300).settle();
      int viewsBefore = views[0];
      int commandsBefore = commands[0];
      int savedBefore = saved.get();
      int moves = 30;
      for (int i = 2; i < 2 + moves; i++) {
        app.hover(from + (sidebar ? i : -i), 300)
            .settle(); // a frame for every move, as a window draws them
      }
      assertThat(views[0] - viewsBefore).as("views for %d moves", moves).isEqualTo(moves);
      assertThat(commands[0] - commandsBefore).as("commands").isZero();
      assertThat(saved.get() - savedBefore).as("writes while the button is down").isZero();
      app.up(from + (sidebar ? 31 : -31), 300).settle();
      assertThat(saved.get() - savedBefore).as("writes at the end").isEqualTo(1);
    }
  }
}
