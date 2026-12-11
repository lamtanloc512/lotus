package lotus.studio.ui.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.agent.AgentEvent;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;
import lotus.api.Role;
import lotus.core.Binds;
import lotus.core.Headless;
import lotus.core.Rect;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.SessionRows;
import lotus.studio.domain.agent.SidebarLines;
import lotus.studio.domain.agent.SidebarMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.domain.workspace.Snapshot;
import lotus.studio.domain.workspace.WorkspaceRules;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The Agent view's sidebar (ADR 0124), headless: places, Needs you, the Projects heading's search,
 * filter and add, session rows with their marks, pins, menus and started sessions under their
 * parent, and the provider at the bottom. The window holds {@link #crew}: "Ship the feature" (idle)
 * started "Review the diff" (waiting) and "Run the test suite" (running); "Notes" is its own.
 */
@QuarkusTest
class AgentSidebarTest {

  @Inject StudioHome home;
  @Inject Instance<Program<Studio, Message>> programs;

  private Path root;

  @BeforeEach
  void folder() throws IOException {
    wipe(home.root());
    root =
        Files.createDirectories(
            Files.createTempDirectory("agent-sidebar").toRealPath().resolve("acme-shop"));
  }

  @AfterEach
  void clean() throws IOException {
    wipe(root.getParent());
  }

  private static void wipe(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /**
   * The messages that seed the crew in an app on {@code root} whose shown session is {@code s1}:
   * each session read back as it stands, the two it started said to be its, and the first shown.
   */
  static List<Message> crew(Path root) {
    var folder = Optional.of(root);
    var out = new ArrayList<Message>();
    var main =
        Session.apply(
            Session.apply(
                Session.start("s1", Session.Mode.ASK).ask("Ship the feature"),
                new AgentEvent.Text("b1", "Splitting it across the bots.")),
            new AgentEvent.Finished("", false));
    out.add(loaded(folder, main));
    var review =
        Session.apply(
            Session.apply(
                Session.start("s2", Session.Mode.AUTO).titled("Review the diff").ask("Review"),
                new AgentEvent.ToolCall("c1", "bash", "{\"command\":\"mvn test\"}", "mvn test")),
            new AgentEvent.Approval("r1", List.of("c1")));
    out.add(new AgentMessage.NewSession());
    out.add(loaded(folder, review));
    out.add(new SidebarMessage.Spawned("s2", "s1"));
    var tests =
        Session.start("s3", Session.Mode.AUTO).titled("Run the test suite").ask("Run the tests");
    out.add(new AgentMessage.NewSession());
    out.add(loaded(folder, tests));
    out.add(new SidebarMessage.Spawned("s3", "s1"));
    out.add(new AgentMessage.NewSession());
    out.add(loaded(folder, Session.start("s4", Session.Mode.AUTO).titled("Notes")));
    out.add(new AgentMessage.Select("s1"));
    return out;
  }

  private static Message loaded(Optional<Path> folder, Session s) {
    return new AgentMessage.Loaded(
        folder, s.id(), Result.ok(new SavedSession(s, folder.orElseThrow().toString(), 0)));
  }

  private Headless<Studio, Message> app() {
    return app(programs.get());
  }

  private Headless<Studio, Message> app(Program<Studio, Message> program) {
    var app =
        Headless.start(program, Size.of(1920, 1080), TextMeasurer.monospace(), Platform.MAC, true)
            .settle()
            .send(new FilesMessage.Open(root))
            .settle()
            .send(new WindowMessage.ShowAgent())
            .settle();
    for (var m : crew(root)) {
      app.send(m).settle();
    }
    return app;
  }

  @Test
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
        .contains("text \"Projects\"");
    assertThat(titles(app))
        .containsExactly("Ship the feature", "Review the diff", "Run the test suite", "Notes");
  }

  @Test
  void needsYouIsHiddenWhileNobodyWaits() {
    var app = app();
    app.send(new AgentMessage.Event("s2", new AgentEvent.Finished("", true))).settle();
    assertThat(app.state().agent().find("s2").orElseThrow().phase())
        .isNotEqualTo(Session.Phase.ASKING);
    assertThat(app.dump()).doesNotContain("text \"Needs you\"");
  }

  @Test
  void aNeedsYouRowOpensTheSessionAtItsWaitingCard() {
    var app = app();
    click(app, "Review the diff waits for you");
    var a = app.state().agent();
    assertThat(a.session().id()).isEqualTo("s2");
    assertThat(a.view()).isTrue();
    assertThat(app.dump()).contains("key=asking");
  }

  @Test
  void aStartedSessionSitsUnderItsParentWhichCountsWhatRuns() {
    var app = app();
    assertThat(titleX(app, "s3")).as("indented").isGreaterThan(titleX(app, "s4"));
    assertThat(app.dump()).contains("text \"1 running\"");

    click(app, "Hide the sessions it started");

    assertThat(titles(app)).containsExactly("Ship the feature", "Notes");
    click(app, "Show the sessions it started");
    assertThat(titles(app))
        .containsExactly("Ship the feature", "Review the diff", "Run the test suite", "Notes");
  }

  @Test
  void theRowMarksTellRunningWaitingAndAnUnseenReply() {
    var app = app();
    assertThat(label(app, "Run the test suite")).isEqualTo("Run the test suite, running");
    assertThat(label(app, "Review the diff")).isEqualTo("Review the diff, waiting for you");
    assertThat(label(app, "Notes")).isEqualTo("Notes");

    app.send(new AgentMessage.Event("s3", new AgentEvent.Text("b1", "All green.")))
        .send(new AgentMessage.Event("s3", new AgentEvent.Finished("", false)))
        .settle();

    assertThat(label(app, "Run the test suite")).isEqualTo("Run the test suite, new reply");
    assertThat(app.dump()).doesNotContain("text \"1 running\"");

    click(app, "Run the test suite, new reply");

    assertThat(app.state().agent().session().id()).isEqualTo("s3");
    assertThat(label(app, "Run the test suite")).isEqualTo("Run the test suite");
    assertThat(app.state().pickers().sidebar().unseen()).isEmpty();
  }

  @Test
  void searchFiltersByTitleAsOneTypesAndEscapeClosesIt() {
    var app = app();
    click(app, "Search Sessions");
    app.type("REVIEW").settle();

    assertThat(titles(app)).containsExactly("Review the diff");

    app.key("escape").settle();

    assertThat(app.state().pickers().sidebar().searching()).isFalse();
    assertThat(app.state().pickers().sidebar().query()).isEmpty();
    assertThat(titles(app)).hasSize(4);
  }

  @Test
  void aSearchThatFindsNothingSaysSo() {
    var app = app();
    click(app, "Search Sessions");
    app.type("zzz").settle();
    assertThat(titles(app)).isEmpty();
    assertThat(app.dump()).contains("text \"No sessions match.\"");
  }

  @Test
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

  @Test
  void hoverShowsAPinThatPutsTheSessionFirst() {
    var app = app();
    assertThat(app.dump()).doesNotContain("tooltip=\"Pin\"");
    var notes = rowBounds(app, "Notes").center();
    app.hover(notes.x(), notes.y()).settle();
    assertThat(app.state().pickers().sidebar().hot()).isPresent();

    click(app, "Pin");

    assertThat(app.state().pickers().sidebar().pins()).containsExactly("s4");
    assertThat(titles(app).getFirst()).isEqualTo("Notes");
    assertThat(label(app, "Notes")).isEqualTo("Notes, pinned");

    click(app, "Filter Sessions");
    app.press("Pinned").settle();
    assertThat(titles(app)).containsExactly("Notes");
  }

  @Test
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
    assertThat(app.state().pickers().sidebar().pins()).containsExactly("s4");

    rightClick(app, "Notes");
    app.press("Unpin").settle();
    assertThat(app.state().pickers().sidebar().pins()).isEmpty();

    rightClick(app, "Notes");
    app.press("Copy Session ID").settle();
    assertThat(app.state().notice()).startsWith("Cop");

    rightClick(app, "Notes");
    app.press("Rename…").settle();
    assertThat(app.state().agent().renaming()).isPresent();
    app.key("escape").settle();

    int before = app.state().agent().sessions().size();
    rightClick(app, "Notes");
    app.press("Delete…").settle();
    assertThat(app.dump()).contains("text \"Delete this session?\"");
    app.press("Delete").settle();
    assertThat(app.state().agent().sessions()).hasSize(before - 1);
    assertThat(titles(app)).doesNotContain("Notes");
  }

  @Test
  void placesOpenTheirPageAndShowWhichIsShown() {
    var app = app();
    click(app, "Skills & MCP");
    assertThat(app.state().settingsPage())
        .get()
        .satisfies(p -> assertThat(p.section()).isEqualTo(Setting.Section.SETUP));
    assertThat(shown(app)).containsExactly(SidebarLines.Where.SETUP);
    app.key("escape").settle();

    click(app, "Settings");
    assertThat(shown(app)).containsExactly(SidebarLines.Where.SETTINGS);
    app.key("escape").settle();

    click(app, "Bots");
    assertThat(shown(app)).containsExactly(SidebarLines.Where.BOTS);
    assertThat(app.state().menu().map(m -> m.target()))
        .containsInstanceOf(ContextMenu.SidebarBots.class);
    assertThat(app.dump()).contains("text \"New Bot…\"");
  }

  @Test
  void theProviderAtTheBottomOpensItsSettings() {
    var app = app();
    var provider = SidebarLines.provider(app.state());
    assertThat(app.dump()).contains("text \"" + provider.name() + "\"");
    var at = rowBounds(app, provider.name()).center();
    app.click(at.x(), at.y()).settle();
    assertThat(app.state().settingsPage())
        .get()
        .satisfies(p -> assertThat(p.section()).isEqualTo(Setting.Section.MODEL));
  }

  @Test
  void theAddButtonAsksForAFolder() {
    var app = app();
    assertThat(access(app, "Add Project")).isPresent();
  }

  /** A streamed word in one session draws no row of the sidebar again; a hover draws one. */
  @Test
  void aStreamedWordDrawsNoSidebarRowAgain() {
    var program = programs.get();
    var app = app(program);
    var state = app.state();
    var binds = Binds.resolve(program.render(state), Binds.Table.EMPTY).table();
    binds = Binds.resolve(program.render(state), binds).table();
    int before = AgentSidebarView.drawn;
    for (int word = 0; word < 20; word++) {
      var a = state.agent();
      var s = a.find("s3").orElseThrow();
      state = state.agent(a.with(Session.apply(s, new AgentEvent.Text("b1", "word" + word))));
      binds = Binds.resolve(program.render(state), binds).table();
    }
    assertThat(AgentSidebarView.drawn - before).as("sidebar rows drawn while s3 streams").isZero();

    var p = state.pickers();
    state = state.pickers(p.sidebar(p.sidebar().hover("session:" + root + ":s4", true)));
    before = AgentSidebarView.drawn;
    Binds.resolve(program.render(state), binds);
    assertThat(AgentSidebarView.drawn - before)
        .as("rows drawn when the pointer comes onto one")
        .isOne();
  }

  /** The pins are kept in the folder's workspace, by the id that names the file, and come back. */
  @Test
  void pinsAreKeptInTheWorkspace() {
    var app = app();
    app.send(new SidebarMessage.Pin("s1", true)).settle();
    var w = WorkspaceRules.snapshot(app.state());
    assertThat(w.pins()).containsExactly("s1");
    assertThat(Snapshot.encode(w)).contains("\nsession-pin s1\n");
    List<String> back = Snapshot.decode(Snapshot.encode(w)).fold(Snapshot::pins, e -> List.of());
    assertThat(back).isEqualTo(w.pins());
  }

  @Test
  void theFiltersAreTheMenusChoices() {
    var app = app();
    click(app, "Filter Sessions");
    for (var f : SessionRows.Filter.values()) {
      assertThat(app.dump()).contains("text \"" + f.label() + "\"");
    }
  }

  // ---- helpers ----------------------------------------------------------------------------------

  private static List<SidebarLines.Where> shown(Headless<Studio, Message> app) {
    return SidebarLines.places(app.state()).stream()
        .filter(SidebarLines.Place::selected)
        .map(SidebarLines.Place::where)
        .toList();
  }

  /** The titles of the session rows, top to bottom. */
  static List<String> titles(Headless<Studio, Message> app) {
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

  private static float sidebarRight(Headless<Studio, Message> app) {
    return app.state().agent().sidebar() + 80;
  }

  /** The sidebar's node named {@code name}, if any. */
  private static Optional<Rect> access(Headless<Studio, Message> app, String name) {
    float right = sidebarRight(app);
    return app.access().nodes().stream()
        .filter(n -> n.access().label().equals(Optional.of(name)))
        .map(n -> app.access().screen(n.id()).orElseThrow())
        .filter(r -> r.right() <= right)
        .findFirst();
  }

  private static void click(Headless<Studio, Message> app, String name) {
    var at =
        access(app, name)
            .orElseThrow(() -> new AssertionError("no " + name + " in\n" + app.dump()))
            .center();
    app.click(at.x(), at.y()).settle();
  }

  /** The session row whose name begins with {@code title}. */
  private static Rect rowBounds(Headless<Studio, Message> app, String title) {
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
  private static float titleX(Headless<Studio, Message> app, String id) {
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

  private static void rightClick(Headless<Studio, Message> app, String title) {
    var at = rowBounds(app, title).center();
    app.rightClick(at.x(), at.y()).settle();
  }

  private static String label(Headless<Studio, Message> app, String title) {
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
