package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Role;
import lotus.core.Headless;
import lotus.core.Interaction;
import lotus.core.LayoutBox;
import lotus.core.Scrolling;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The Agent view's title bar and header (ADR 0124): no session tabs, ⌃Tab and ⌘1 through the
 * sidebar's sessions, the sub-agent switcher, the Environment popover, the "…" menu, and the tabs
 * Chat, Trajectory and Statistics kept per session.
 */
class AgentHeaderTest {

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("agent-header").toRealPath();
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  /** Answers every request at once, at length, and finishes the turn. */
  private static final class Answering implements AgentPort {
    @Override
    public List<Catalog.Entry> models(AgentSettings s) {
      return List.of();
    }

    @Override
    public void run(
        Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
      var text = new StringBuilder("Done: " + request + "\n\n");
      for (int i = 1; i <= 80; i++) {
        text.append("Line ").append(i).append(" of the answer.\n\n");
      }
      emit.accept(new AgentEvent.Text("b1", text.toString()));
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
      return true;
    }

    @Override
    public String model() {
      return "scripted";
    }

    @Override
    public String saveKey(String key) {
      return "scripted";
    }
  }

  private Headless<Pad.Model, Pad.Msg> launch(AgentPort port) {
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, port);
    return Headless.start(
            Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1920, 1080),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle();
  }

  /** A run whose orchestrator has sent four sub-agents, one of them asking the user. */
  private Headless<Pad.Model, Pad.Msg> orchestrating() {
    var app = launch(new SubAgentShots.Orchestrator());
    app.type("Move checkout to the new payments API").key("enter").settle();
    app.advance(Duration.ofSeconds(3)).frame().settle();
    return app;
  }

  private static void ask(Headless<Pad.Model, Pad.Msg> app, String request) {
    app.type(request).key("enter").settle();
  }

  private static String shown(Headless<Pad.Model, Pad.Msg> app) {
    return app.state().harness().session().title();
  }

  private static SessionHeader.Reading reading(Headless<Pad.Model, Pad.Msg> app) {
    var m = app.state();
    return SessionHeader.reading(m, m.harness().session().id());
  }

  @Example
  void theTitleBarHasNoSessionTabsHistoryOrPickersInTheAgentView() {
    var app = launch(new Answering());
    ask(app, "First job");
    app.press("New Session").settle();
    ask(app, "Second job");

    assertThat(tabLists(app.measured().root(), "Sessions")).isZero();
    assertThat(Tooltips.boxes(app, "History")).isEmpty();
    var picker = "button \"Project " + root.getFileName() + "\"";
    assertThat(app.access().dump()).as("the project picker").doesNotContain(picker);

    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    assertThat(app.access().dump()).as("the Editor view keeps it").contains(picker);
  }

  @Example
  void controlTabGoesThroughTheSessionsInTheSidebarsOrder() {
    var app = launch(new Answering());
    ask(app, "Job 1");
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
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.AGENT);
  }

  @Example
  void stepGoesRoundTheEnds() {
    assertThat(SessionHeader.step(0, 1, 3)).isEqualTo(1);
    assertThat(SessionHeader.step(2, 1, 3)).isZero();
    assertThat(SessionHeader.step(0, -1, 3)).isEqualTo(2);
    assertThat(SessionHeader.step(-1, 1, 3)).isZero();
    assertThat(SessionHeader.step(-1, -1, 3)).isEqualTo(2);
  }

  @Example
  void theSwitcherShowsASubAgentInTheColumnAndTheRootTitleGoesBack() {
    var app = orchestrating();
    var title = shown(app);

    Tooltips.press(app, "Subagents").settle();
    var dump = app.dump();
    assertThat(dump)
        .contains("text \"Port PaymentsClient to the v2 API\"")
        .contains("text \"Find every call to PaymentsClient v1\"")
        .contains("text \"Bo\"");

    Pressing.visible(app, "Port PaymentsClient to the v2 API").settle();

    assertThat(reading(app).agent()).contains("a2");
    assertThat(reading(app).tab()).isEqualTo(SessionHeader.Tab.CHAT);
    dump = app.dump();
    assertThat(dump)
        .as("its own steps, its read-only line, and its approval card")
        .contains("Ported")
        .contains("Bo's own conversation, read-only")
        .contains("Allow");
    assertThat(app.state().menu()).isEmpty();

    Tooltips.press(app, "Subagents").settle();
    Pressing.visible(app, "Find every call to PaymentsClient v1").settle();
    assertThat(reading(app).agent()).contains("a1");
    assertThat(app.dump())
        .as("Ada asks nothing")
        .contains("Ada's own conversation, read-only")
        .contains("Seven calls in four files");

    Tooltips.press(app, "Back to the session").settle();
    assertThat(reading(app).agent()).isEmpty();
    assertThat(shown(app)).isEqualTo(title);
    assertThat(app.dump()).doesNotContain("own conversation, read-only");
  }

  @Example
  void theEnvironmentPopoverNamesTheProjectAndOpensASubAgentAtWork() {
    var app = orchestrating();

    Tooltips.press(app, "Environment").settle();

    var dump = app.dump();
    assertThat(dump)
        .contains("text \"Environment\"")
        .contains("text \"" + root.getFileName() + "\"")
        .contains("text \"Subagents\"")
        .contains("text \"2 in progress\"")
        .contains("No local changes");

    Pressing.visible(app, "Write tests for refunds and retries").settle();

    assertThat(reading(app).agent()).contains("a3");
    assertThat(app.state().menu()).isEmpty();
  }

  @Example
  void theMoreMenuRenamesCopiesTheIdAndDeletesAfterAsking() {
    var app = launch(new Answering());
    ask(app, "First job");
    app.press("New Session").settle();
    ask(app, "Second job");
    var id = app.state().harness().session().id();

    Tooltips.press(app, "More").settle();
    app.press("Copy Session ID").settle();
    assertThat(app.dump()).contains("text \"Copied\"").contains(id);

    Tooltips.press(app, "More").settle();
    app.press("Rename Session…").settle();
    assertThat(app.state().harness().dialog())
        .hasValueSatisfying(d -> assertThat(d).isInstanceOf(Harness.RenameView.class));
    app.key("escape").settle();

    int before = app.state().harness().sessions().size();
    Tooltips.press(app, "More").settle();
    app.press("Delete Session…").settle();
    assertThat(app.state().toasts().alert()).isPresent();
    assertThat(app.state().harness().sessions()).hasSize(before);
    app.press("Delete").settle();
    assertThat(app.state().harness().sessions()).hasSize(before - 1);
    assertThat(app.state().harness().sessions()).noneMatch(s -> s.id().equals(id));
  }

  @Example
  void pressingATrajectoryRowShowsItsSessionInChat() {
    var app = launch(new Answering());
    ask(app, "First job");
    var id = app.state().harness().session().id();
    app.press("Trajectory").settle();
    assertThat(reading(app).tab()).isEqualTo(SessionHeader.Tab.TRAJECTORY);

    app.send(new TrajectoryView.Open(id, 0)).settle();
    assertThat(reading(app).tab()).isEqualTo(SessionHeader.Tab.CHAT);
  }

  @Example
  void eachSessionKeepsItsTab() {
    var app = launch(new Answering());
    ask(app, "First job");
    var first = app.state().harness().session().id();

    app.press("Trajectory").settle();
    assertThat(reading(app).tab()).isEqualTo(SessionHeader.Tab.TRAJECTORY);
    assertThat(app.dump()).contains("text \"USER\"");

    app.press("New Session").settle();
    assertThat(reading(app).tab())
        .as("a new session starts in Chat")
        .isEqualTo(SessionHeader.Tab.CHAT);
    ask(app, "Second job");
    app.press("Statistics").settle();
    var second = app.state().harness().session().id();

    app.press("First job").settle();
    assertThat(app.state().harness().session().id()).isEqualTo(first);
    assertThat(reading(app).tab()).isEqualTo(SessionHeader.Tab.TRAJECTORY);
    app.press("Second job").settle();
    assertThat(app.state().harness().session().id()).isEqualTo(second);
    assertThat(reading(app).tab()).isEqualTo(SessionHeader.Tab.STATISTICS);
  }

  @Example
  void aTabKeepsItsScrollWhenAnotherIsShownAndBack() {
    var app = launch(new Answering());
    ask(app, "First job");
    var id = app.state().harness().session().id();
    app.scroll(900, 500, -600).settle();
    float scrolled = chatScroll(app, id);

    app.press("Trajectory").settle().press("Chat").settle();

    assertThat(chatScroll(app, id)).isEqualTo(scrolled);
  }

  /** How far the chat of session {@code id} is scrolled down. */
  private static float chatScroll(Headless<Pad.Model, Pad.Msg> app, String id) {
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
}
