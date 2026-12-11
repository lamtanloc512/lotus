package lotus.studio.boot;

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
import lotus.agent.AgentEvent;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;
import lotus.api.Role;
import lotus.core.Headless;
import lotus.core.Interaction;
import lotus.core.LayoutBox;
import lotus.core.Rect;
import lotus.core.Scrolling;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.HeaderMessage;
import lotus.studio.domain.agent.ProjectSessions;
import lotus.studio.domain.agent.SessionHeader;
import lotus.studio.domain.agent.TrajectoryFixtures;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The Agent view's title bar and header (ADR 0124), headless: no project or branch pickers in the
 * Agent view, ⌃Tab and ⌘1 through the sidebar's sessions, the sub-agent switcher, the Environment
 * popover, the "…" menu, and the tabs Chat, Trajectory and Statistics kept per session.
 */
@QuarkusTest
class StudioAgentHeaderTest {

  @Inject StudioHome home;
  @Inject Instance<Program<Studio, Message>> programs;

  private Path root;

  @BeforeEach
  void folder() throws IOException {
    wipe(home.root());
    root = Files.createTempDirectory("agent-header").toRealPath();
  }

  @AfterEach
  void clean() throws IOException {
    wipe(root);
  }

  private static void wipe(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /** Studio on {@link #root}, in the Agent view, at 1920 by 1080. */
  private Headless<Studio, Message> launch() {
    return Headless.start(
            programs.get(), Size.of(1920, 1080), TextMeasurer.monospace(), Platform.MAC)
        .settle()
        .send(new FilesMessage.Open(root))
        .settle()
        .send(new WindowMessage.ShowAgent())
        .settle();
  }

  /** {@code s} read back as session {@code s.id()} of the open folder. */
  private Headless<Studio, Message> load(Headless<Studio, Message> app, Session s) {
    var saved = new SavedSession(s, root.toString(), 0);
    return app.send(new AgentMessage.Loaded(Optional.of(root), s.id(), Result.ok(saved))).settle();
  }

  /** The session shown, asked {@code request} and answered at length. */
  private Headless<Studio, Message> ask(Headless<Studio, Message> app, String request) {
    var id = app.state().agent().session().id();
    var s = Session.start(id, Session.Mode.ASK).ask(request);
    var text = new StringBuilder("Done: " + request + "\n\n");
    for (int i = 1; i <= 80; i++) {
      text.append("Line ").append(i).append(" of the answer.\n\n");
    }
    s = Session.apply(s, new AgentEvent.Text("b1", text.toString()));
    s = Session.apply(s, new AgentEvent.Finished("", false));
    return load(app, s);
  }

  /** A run whose orchestrator has sent four sub-agents, one of them asking the user. */
  private Headless<Studio, Message> orchestrating() {
    var app = launch();
    var id = app.state().agent().session().id();
    var s = Session.start(id, Session.Mode.AUTO).ask("Move checkout to the new payments API");
    for (var e : TrajectoryFixtures.orchestrating(id)) {
      s = Session.apply(s, e);
    }
    return load(app, s);
  }

  private static String shown(Headless<Studio, Message> app) {
    return app.state().agent().session().title();
  }

  private static SessionHeader.Reading reading(Headless<Studio, Message> app) {
    return SessionHeader.reading(app.state().agent());
  }

  @Test
  void theTitleBarHasNoPickersOrNewSessionInTheAgentView() {
    var app = ask(launch(), "First job");
    var picker = "button \"Project " + root.getFileName() + "\"";
    assertThat(app.access().dump()).as("the project picker").doesNotContain(picker);
    assertThat(tooltips(app, "New Session")).as("+ in the title bar").isEmpty();
    assertThat(tooltips(app, "History")).isEmpty();

    app.send(new WindowMessage.ShowEditor()).settle();
    assertThat(app.access().dump()).as("the Editor view keeps it").contains(picker);
  }

  @Test
  void controlTabGoesThroughTheSessionsInTheSidebarsOrder() {
    var app = ask(launch(), "Job 1");
    app.press("New Session").settle();
    ask(app, "Job 2");
    app.press("New Session").settle();
    ask(app, "Job 3");
    var order =
        SessionHeader.order(app.state()).stream().map(ProjectSessions.Entry::title).toList();
    assertThat(order).containsExactlyInAnyOrder("Job 1", "Job 2", "Job 3");
    int at = order.indexOf(shown(app));

    app.key("ctrl-tab").settle();
    assertThat(shown(app)).isEqualTo(order.get((at + 1) % 3));
    app.key("ctrl-tab").settle().key("ctrl-tab").settle();
    assertThat(shown(app)).as("round the end").isEqualTo(order.get(at));
    app.key("ctrl-shift-tab").settle();
    assertThat(shown(app)).isEqualTo(order.get((at + 2) % 3));

    app.key("cmd-1").settle();
    assertThat(shown(app)).isEqualTo(order.get(0));
    app.key("cmd-3").settle();
    assertThat(shown(app)).isEqualTo(order.get(2));
    app.key("cmd-9").settle();
    assertThat(shown(app)).as("no ninth row: nothing moves").isEqualTo(order.get(2));
    assertThat(app.state().agent().view()).isTrue();
  }

  @Test
  void stepGoesRoundTheEnds() {
    assertThat(SessionHeader.step(0, 1, 3)).isEqualTo(1);
    assertThat(SessionHeader.step(2, 1, 3)).isZero();
    assertThat(SessionHeader.step(0, -1, 3)).isEqualTo(2);
    assertThat(SessionHeader.step(-1, 1, 3)).isZero();
    assertThat(SessionHeader.step(-1, -1, 3)).isEqualTo(2);
  }

  @Test
  void theSwitcherShowsASubAgentInTheColumnAndTheRootTitleGoesBack() {
    var app = orchestrating();
    var title = shown(app);

    pressTooltip(app, "Subagents");
    var dump = app.dump();
    assertThat(dump)
        .contains("text \"Port PaymentsClient to the v2 API\"")
        .contains("text \"Find every call to PaymentsClient v1\"")
        .contains("text \"Bo\"");

    pressLast(app, "Port PaymentsClient to the v2 API");

    assertThat(reading(app).agent()).contains("a2");
    assertThat(reading(app).tab()).isEqualTo(SessionHeader.Tab.CHAT);
    dump = app.dump();
    assertThat(dump)
        .as("its own steps, its read-only line, and its approval card")
        .contains("Ported")
        .contains("Bo's own conversation, read-only")
        .contains("Allow");
    assertThat(app.state().menu()).isEmpty();

    pressTooltip(app, "Subagents");
    pressLast(app, "Find every call to PaymentsClient v1");
    assertThat(reading(app).agent()).contains("a1");
    assertThat(app.dump())
        .as("Ada asks nothing")
        .contains("Ada's own conversation, read-only")
        .contains("Seven calls in four files");

    pressTooltip(app, "Back to the session");
    assertThat(reading(app).agent()).isEmpty();
    assertThat(shown(app)).isEqualTo(title);
    assertThat(app.dump()).doesNotContain("own conversation, read-only");
  }

  @Test
  void theEnvironmentPopoverNamesTheProjectAndOpensASubAgentAtWork() {
    var app = orchestrating();

    pressTooltip(app, "Environment");

    var dump = app.dump();
    assertThat(dump)
        .contains("text \"Environment\"")
        .contains("text \"" + root.getFileName() + "\"")
        .contains("text \"Subagents\"")
        .contains("text \"2 in progress\"")
        .contains("No local changes");

    pressLast(app, "Write tests for refunds and retries");

    assertThat(reading(app).agent()).contains("a3");
    assertThat(app.state().menu()).isEmpty();
  }

  @Test
  void theMoreMenuRenamesCopiesTheIdAndDeletesAfterAsking() {
    var app = ask(launch(), "First job");
    app.press("New Session").settle();
    ask(app, "Second job");
    var id = app.state().agent().session().id();

    pressTooltip(app, "More");
    app.press("Copy Session ID").settle();
    assertThat(app.dump()).contains("text \"Copied\"").contains(id);

    pressTooltip(app, "More");
    app.press("Rename Session…").settle();
    assertThat(app.state().agent().renaming()).isPresent();
    app.key("escape").settle();

    int before = app.state().agent().sessions().size();
    pressTooltip(app, "More");
    app.press("Delete Session…").settle();
    assertThat(app.state().folder().panel().alert()).isPresent();
    assertThat(app.state().agent().sessions()).hasSize(before);
    app.press("Delete").settle();
    assertThat(app.state().agent().sessions()).hasSize(before - 1);
    assertThat(app.state().agent().sessions()).noneMatch(s -> s.id().equals(id));
  }

  @Test
  void pressingATrajectoryRowShowsItsSessionInChat() {
    var app = ask(launch(), "First job");
    var id = app.state().agent().session().id();
    app.press("Trajectory").settle();
    assertThat(reading(app).tab()).isEqualTo(SessionHeader.Tab.TRAJECTORY);

    app.send(new HeaderMessage.Open(id, 0)).settle();
    assertThat(reading(app).tab()).isEqualTo(SessionHeader.Tab.CHAT);
    assertThat(app.state().agent().inspect().opened()).isPresent();
  }

  @Test
  void eachSessionKeepsItsTab() {
    var app = ask(launch(), "First job");
    var first = app.state().agent().session().id();

    app.press("Trajectory").settle();
    assertThat(reading(app).tab()).isEqualTo(SessionHeader.Tab.TRAJECTORY);
    assertThat(app.dump()).contains("text \"USER\"");

    app.press("New Session").settle();
    assertThat(reading(app).tab())
        .as("a new session starts in Chat")
        .isEqualTo(SessionHeader.Tab.CHAT);
    ask(app, "Second job");
    app.press("Statistics").settle();
    var second = app.state().agent().session().id();

    app.press("First job").settle();
    assertThat(app.state().agent().session().id()).isEqualTo(first);
    assertThat(reading(app).tab()).isEqualTo(SessionHeader.Tab.TRAJECTORY);
    app.press("Second job").settle();
    assertThat(app.state().agent().session().id()).isEqualTo(second);
    assertThat(reading(app).tab()).isEqualTo(SessionHeader.Tab.STATISTICS);
  }

  @Test
  void aTabKeepsItsScrollWhenAnotherIsShownAndBack() {
    var app = ask(launch(), "First job");
    var id = app.state().agent().session().id();
    app.scroll(900, 500, -600).settle();
    float scrolled = chatScroll(app, id);

    app.press("Trajectory").settle().press("Chat").settle();

    assertThat(chatScroll(app, id)).isEqualTo(scrolled);
  }

  @Test
  void theHeaderTabsAreATabList() {
    var app = ask(launch(), "First job");
    assertThat(tabLists(app.measured().root(), "Read the session as")).isEqualTo(1);
  }

  /** How far the chat of session {@code id} is scrolled down. */
  private static float chatScroll(Headless<Studio, Message> app, String id) {
    var placed = Interaction.placed(app.interaction(), app.laidOut());
    var box =
        Scrolling.boxes(placed).entrySet().stream()
            .filter(e -> e.getKey().toString().contains("transcript-" + id))
            .findFirst()
            .orElseThrow()
            .getValue();
    return placed.offsets().y(box);
  }

  private static int tabLists(LayoutBox<?> box, String label) {
    int n =
        box.content() instanceof Node.Box<?> b
                && b.style()
                    .access()
                    .filter(a -> a.role().filter(Role.TAB_LIST::equals).isPresent())
                    .filter(a -> a.label().filter(label::equals).isPresent())
                    .isPresent()
            ? 1
            : 0;
    for (var c : box.children()) {
      n += tabLists(c, label);
    }
    return n;
  }

  /** Where every box whose tooltip is {@code tip} lies, in tree order. */
  private static List<Rect> tooltips(Headless<?, ?> app, String tip) {
    var found = new ArrayList<Rect>();
    tooltips(app.measured().root(), tip, found);
    return found;
  }

  private static void tooltips(LayoutBox<?> box, String tip, List<Rect> found) {
    if (box.content() instanceof Node.Box<?> b
        && b.style().tooltip().filter(tip::equals).isPresent()) {
      found.add(box.bounds());
    }
    for (var c : box.children()) {
      tooltips(c, tip, found);
    }
  }

  /** Presses the first box whose tooltip is {@code tip}, as a user who reads it would. */
  private static void pressTooltip(Headless<?, ?> app, String tip) {
    var found = tooltips(app, tip);
    assertThat(found).as("a button with the tooltip " + tip).isNotEmpty();
    var at = found.getFirst().center();
    app.click(at.x(), at.y()).settle();
  }

  /** Presses the last text {@code text} in tree order: the one on the layer over the page. */
  private static void pressLast(Headless<?, ?> app, String text) {
    var found = new ArrayList<Rect>();
    texts(app.measured().root(), text, found);
    assertThat(found).as("a text " + text).isNotEmpty();
    var at = found.getLast().center();
    app.click(at.x(), at.y()).settle();
  }

  private static void texts(LayoutBox<?> box, String text, List<Rect> found) {
    if (box.content() instanceof Node.Text<?> t && t.content().equals(text)) {
      found.add(box.bounds());
    }
    for (var c : box.children()) {
      texts(c, text, found);
    }
  }
}
