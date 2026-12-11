package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Role;
import lotus.core.Binds;
import lotus.core.Headless;
import lotus.core.Rect;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.SessionFiles;
import lotus.pad.agent.SessionRows;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The Agent view's sidebar (ADR 0124): places, Needs you, the Projects heading's search, filter and
 * add, session rows with their marks, pins, menus and started sessions under their parent, and the
 * provider at the bottom. The window holds {@link TabGroupsTest#crew}: "Ship the feature" (idle)
 * started "Review the diff" (waiting), "Run the test suite" (running) and "Write the changelog" (in
 * a worktree since removed); "Notes" is its own.
 */
class AgentSidebarTest {

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createDirectories(Files.createTempDirectory("agent-sidebar").resolve("acme-shop"));
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root.getParent())) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  static Program<Pad.Model, Pad.Msg> program(Path root, Theme theme) {
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, new TabGroupsTest.Grouping());
    var base = Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN);
    return new Program<>(
        TabGroupsTest.crew(base.init()), base.initCmd(), base.view(), base.update());
  }

  static Headless<Pad.Model, Pad.Msg> app(Path root, Theme theme, TextMeasurer text) {
    return Headless.start(program(root, theme), Size.of(1920, 1080), text, Platform.MAC, true)
        .settle();
  }

  private Headless<Pad.Model, Pad.Msg> app() {
    return app(root, Theme.light(), TextMeasurer.monospace());
  }

  @Example
  void theSidebarListsPlacesNeedsYouAndTheProjectsSessions() {
    var app = app();
    var dump = app.dump();
    assertThat(dump)
        .contains("text \"New Session\"")
        .contains("text \"Review changes\"")
        .contains("text \"Skills & MCP\"")
        .contains("text \"Bots\"")
        .contains("text \"Settings\"")
        .contains("text \"Needs you\"")
        .contains("text \"Projects\"")
        .doesNotContain("Bots run the sessions an agent starts");
    assertThat(titles(app))
        .containsExactly("Ship the feature", "Review the diff", "Run the test suite", "Notes");
  }

  @Example
  void needsYouIsHiddenWhileNobodyWaits() {
    var app = app();
    app.send(new Harness.Event("s2", new AgentEvent.Finished("", true))).settle();
    assertThat(app.state().harness().byId("s2").orElseThrow().phase())
        .isNotEqualTo(Session.Phase.ASKING);
    assertThat(app.dump()).doesNotContain("text \"Needs you\"");
  }

  @Example
  void aNeedsYouRowOpensTheSessionAtItsWaitingCard() {
    var app = app();
    click(app, "Review the diff waits for you");
    var h = app.state().harness();
    assertThat(h.session().id()).isEqualTo("s2");
    assertThat(h.view()).isEqualTo(Harness.View.AGENT);
    assertThat(app.dump()).contains("key=asking");
  }

  @Example
  void aStartedSessionSitsUnderItsParentWhichCountsWhatRuns() {
    var app = app();
    assertThat(titleX(app, "s3")).as("indented").isGreaterThan(titleX(app, "s5"));
    assertThat(app.dump()).contains("text \"1 running\"");

    click(app, "Hide the sessions it started");

    assertThat(titles(app)).containsExactly("Ship the feature", "Notes");
    click(app, "Show the sessions it started");
    assertThat(titles(app))
        .containsExactly("Ship the feature", "Review the diff", "Run the test suite", "Notes");
  }

  @Example
  void theRowMarksTellRunningWaitingAndAnUnseenReply() {
    var app = app();
    assertThat(label(app, "Run the test suite")).isEqualTo("Run the test suite, running");
    assertThat(label(app, "Review the diff")).isEqualTo("Review the diff, waiting for you");
    assertThat(label(app, "Notes")).isEqualTo("Notes");

    app.send(new Harness.Event("s3", new AgentEvent.Text("b1", "All green.")))
        .send(new Harness.Event("s3", new AgentEvent.Finished("", false)))
        .settle();

    assertThat(label(app, "Run the test suite")).isEqualTo("Run the test suite, new reply");
    assertThat(app.dump()).doesNotContain("text \"1 running\"");

    click(app, "Run the test suite, new reply");

    assertThat(app.state().harness().session().id()).isEqualTo("s3");
    assertThat(label(app, "Run the test suite")).isEqualTo("Run the test suite");
    assertThat(app.state().projects().sidebar().unseen()).isEmpty();
  }

  @Example
  void searchFiltersByTitleAsOneTypesAndEscapeClosesIt() {
    var app = app();
    click(app, "Search Sessions");
    app.type("REVIEW").settle();

    assertThat(titles(app)).containsExactly("Review the diff");

    app.key("escape").settle();

    assertThat(app.state().projects().sidebar().searching()).isFalse();
    assertThat(app.state().projects().sidebar().query()).isEmpty();
    assertThat(titles(app)).hasSize(4);
  }

  @Example
  void aSearchThatFindsNothingSaysSo() {
    var app = app();
    click(app, "Search Sessions");
    app.type("zzz").settle();
    assertThat(titles(app)).isEmpty();
    assertThat(app.dump()).contains("text \"No sessions match.\"");
  }

  @Example
  void theFilterMenuKeepsRunningNeedsMeOrPinned() {
    var app = app();
    click(app, "Filter Sessions");
    app.press("Running").settle();
    assertThat(titles(app)).containsExactly("Run the test suite");
    assertThat(app.dump()).contains("text \"· Running\"");

    click(app, "Filter Sessions");
    app.press("Needs me").settle();
    assertThat(titles(app)).containsExactly("Review the diff");

    click(app, "Filter Sessions");
    app.press("Pinned").settle();
    assertThat(titles(app)).isEmpty();

    click(app, "Filter Sessions");
    app.press("All").settle();
    assertThat(titles(app)).hasSize(4);
  }

  @Example
  void hoverShowsAPinThatPutsTheSessionFirst() {
    var app = app();
    assertThat(app.dump()).doesNotContain("tooltip=\"Pin\"");
    var notes = rowBounds(app, "Notes").center();
    app.hover(notes.x(), notes.y()).settle();
    assertThat(app.state().projects().sidebar().hot()).isPresent();

    click(app, "Pin");

    assertThat(app.state().projects().sidebar().pins()).containsExactly("s5");
    assertThat(titles(app).getFirst()).isEqualTo("Notes");
    assertThat(label(app, "Notes")).isEqualTo("Notes, pinned");

    click(app, "Filter Sessions");
    app.press("Pinned").settle();
    assertThat(titles(app)).containsExactly("Notes");
  }

  @Example
  void theRowMenuPinsCopiesRenamesAndDeletesWithAnAlert() {
    var app = app();
    var notes = rowBounds(app, "Notes").center();
    app.hover(notes.x(), notes.y()).settle();
    click(app, "More");
    var dump = app.dump();
    assertThat(dump)
        .contains("text \"Rename…\"")
        .contains("text \"Pin\"")
        .contains("text \"Copy Session ID\"")
        .contains("text \"Delete…\"");

    app.press("Pin").settle();
    assertThat(app.state().projects().sidebar().pins()).containsExactly("s5");

    rightClick(app, "Notes");
    app.press("Unpin").settle();
    assertThat(app.state().projects().sidebar().pins()).isEmpty();

    rightClick(app, "Notes");
    app.press("Copy Session ID").settle();
    assertThat(app.dump()).contains("text \"Copied\"");

    rightClick(app, "Notes");
    app.press("Rename…").settle();
    assertThat(app.state().harness().dialog()).containsInstanceOf(Harness.RenameView.class);
    app.key("escape").settle();

    int before = app.state().harness().sessions().size();
    rightClick(app, "Notes");
    app.press("Delete…").settle();
    assertThat(app.dump()).contains("text \"Delete this session?\"");
    app.press("Delete").settle();
    assertThat(app.state().harness().sessions()).hasSize(before - 1);
    assertThat(titles(app)).doesNotContain("Notes");
  }

  @Example
  void placesOpenTheirPageAndShowWhichIsShown() {
    var app = app();
    click(app, "Skills & MCP");
    assertThat(app.state().harness().dialog())
        .get()
        .isInstanceOfSatisfying(
            Settings.Open.class, o -> assertThat(o.section()).isEqualTo(Settings.Section.SETUP));
    assertThat(shown(app)).containsExactly(Sidebar.Where.SETUP);
    app.key("escape").settle();

    click(app, "Settings");
    assertThat(shown(app)).containsExactly(Sidebar.Where.SETTINGS);
    app.key("escape").settle();

    click(app, "Bots");
    assertThat(shown(app)).containsExactly(Sidebar.Where.BOTS);
    app.press("New Bot…").settle();
    assertThat(app.state().harness().dialog()).containsInstanceOf(Crews.Editing.class);
    assertThat(shown(app)).containsExactly(Sidebar.Where.BOTS);
  }

  @Example
  void theProviderAtTheBottomOpensItsSettings() {
    var app = app();
    var running = app.state().harness().layout().chat().running();
    assertThat(app.dump()).contains("text \"" + running.name() + "\"");
    var at = rowBounds(app, running.name()).center();
    app.click(at.x(), at.y()).settle();
    assertThat(app.state().harness().dialog())
        .get()
        .isInstanceOfSatisfying(
            Settings.Open.class, o -> assertThat(o.section()).isEqualTo(Settings.Section.MODEL));
  }

  @Example
  void theAddButtonAsksForAFolder() {
    var app = app();
    assertThat(access(app, "Add Project")).isPresent();
  }

  /** A streamed word in one session draws no row of the sidebar again; a hover draws one. */
  @Example
  void aStreamedWordDrawsNoSidebarRowAgain() {
    var program = program(root, Theme.light());
    var app =
        Headless.start(program, Size.of(1920, 1080), TextMeasurer.monospace(), Platform.MAC, true)
            .settle();
    var state = app.state();
    var binds = Binds.resolve(program.render(state), Binds.Table.EMPTY).table();
    binds = Binds.resolve(program.render(state), binds).table();
    int before = Sidebar.drawn;
    for (int word = 0; word < 20; word++) {
      var h = state.harness();
      var s = h.byId("s3").orElseThrow();
      state = state.harness(h.put(Session.apply(s, new AgentEvent.Text("b1", "word" + word))));
      binds = Binds.resolve(program.render(state), binds).table();
    }
    assertThat(Sidebar.drawn - before).as("sidebar rows drawn while s3 streams").isZero();

    var side = state.projects().sidebar();
    state = state.projects(state.projects().sidebar(side.hot(Optional.of(key(state, "s5")))));
    before = Sidebar.drawn;
    Binds.resolve(program.render(state), binds);
    assertThat(Sidebar.drawn - before).as("rows drawn when the pointer comes onto one").isOne();
  }

  /** The pins are kept in the folder's workspace, by file, and come back with it. */
  @Example
  void pinsAreKeptInTheWorkspace() {
    var app = app();
    app.send(new Sidebar.Pin("s1", "", true)).settle();
    var store = new SessionFiles(root.resolveSibling("sessions"), 0, () -> 0L);
    var w = Workspace.of(app.state(), store);
    assertThat(w.pins()).containsExactly(Harness.file(app.state().harness(), "s1", store));
    List<String> back = Workspace.decode(Workspace.encode(w)).fold(Workspace::pins, e -> List.of());
    assertThat(back).isEqualTo(w.pins());
  }

  @Example
  void theFiltersAreTheMenusChoices() {
    var app = app();
    click(app, "Filter Sessions");
    for (var f : SessionRows.Filter.values()) {
      assertThat(app.dump()).contains("text \"" + f.label() + "\"");
    }
  }

  // ---- helpers ----------------------------------------------------------------------------------

  private static String key(Pad.Model m, String id) {
    return "session:" + m.projects().roots().getFirst() + ":" + id;
  }

  private static List<Sidebar.Where> shown(Headless<Pad.Model, Pad.Msg> app) {
    return Sidebar.places(app.state()).stream()
        .filter(Sidebar.Place::selected)
        .map(Sidebar.Place::where)
        .toList();
  }

  /** The titles of the session rows, top to bottom. */
  static List<String> titles(Headless<Pad.Model, Pad.Msg> app) {
    var lines = app.dump().lines().toList();
    var out = new ArrayList<String>();
    for (int i = 0; i < lines.size(); i++) {
      if (lines.get(i).contains("key=session:")) {
        for (int j = i + 1; j < lines.size(); j++) {
          var title = Pattern.compile("text \"([^\"]*)\"").matcher(lines.get(j));
          if (title.find()) {
            out.add(title.group(1));
            break;
          }
        }
      }
    }
    return out;
  }

  private static float sidebarRight(Headless<Pad.Model, Pad.Msg> app) {
    var m = app.state();
    return m.prefs().sidebar(m.harness().view()) + 80;
  }

  /** The sidebar's node named {@code name}, if any. */
  private static Optional<Rect> access(Headless<Pad.Model, Pad.Msg> app, String name) {
    float right = sidebarRight(app);
    return app.access().nodes().stream()
        .filter(n -> n.access().label().equals(Optional.of(name)))
        .map(n -> app.access().screen(n.id()).orElseThrow())
        .filter(r -> r.right() <= right)
        .findFirst();
  }

  private static void click(Headless<Pad.Model, Pad.Msg> app, String name) {
    var at =
        access(app, name)
            .orElseThrow(() -> new AssertionError("no " + name + " in\n" + app.dump()))
            .center();
    app.click(at.x(), at.y()).settle();
  }

  /** The session row whose name begins with {@code title}. */
  private static Rect rowBounds(Headless<Pad.Model, Pad.Msg> app, String title) {
    float right = sidebarRight(app);
    return app.access().nodes().stream()
        .filter(n -> n.access().role().equals(Optional.of(Role.BUTTON)))
        .filter(n ->
            n.access()
                .label()
                .filter(l -> l.equals(title) || l.startsWith(title + ","))
                .isPresent())
        .map(n -> app.access().screen(n.id()).orElseThrow())
        .filter(r -> r.right() <= right)
        .findFirst()
        .orElseThrow(() -> new AssertionError("no row " + title));
  }

  /** Where the title of session {@code id}'s row begins. */
  private static float titleX(Headless<Pad.Model, Pad.Msg> app, String id) {
    var lines = app.dump().lines().toList();
    var text = Pattern.compile("text \"[^\"]*\" \\[(-?[0-9.]+),");
    for (int i = 0; i < lines.size(); i++) {
      if (lines.get(i).contains("key=session:") && lines.get(i).contains(":" + id + " ")) {
        for (int j = i + 1; j < lines.size(); j++) {
          var at = text.matcher(lines.get(j));
          if (at.find()) {
            return Float.parseFloat(at.group(1));
          }
        }
      }
    }
    throw new AssertionError("no row " + id);
  }

  private static void rightClick(Headless<Pad.Model, Pad.Msg> app, String title) {
    var at = rowBounds(app, title).center();
    app.rightClick(at.x(), at.y()).settle();
  }

  private static String label(Headless<Pad.Model, Pad.Msg> app, String title) {
    float right = sidebarRight(app);
    return app.access().nodes().stream()
        .filter(n -> n.access().role().equals(Optional.of(Role.BUTTON)))
        .filter(n -> app.access().screen(n.id()).map(r -> r.right() <= right).orElse(false))
        .map(n -> n.access().label().orElse(""))
        .filter(l -> l.equals(title) || l.startsWith(title + ","))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no row " + title));
  }
}
