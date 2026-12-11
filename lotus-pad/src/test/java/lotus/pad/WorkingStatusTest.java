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
import java.util.regex.Pattern;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.api.Cmd;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Interaction;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The agent view shows the agent working: a status line with a spinner, what it does now in a
 * shimmering label and the time since the request, tool cards that spin then ease to their result,
 * and a spinner in the session's tab.
 */
class WorkingStatusTest {

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("working");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  /** Lotuspad with its shown session working on "Fix the build" since the clock's zero. */
  private Headless<Pad.Model, Pad.Msg> working(boolean reduce) {
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, new IdleAgent());
    var base = Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN);
    var start = base.init();
    var h = start.harness();
    var s = h.session().ask("Fix the build");
    var running = start.harness(h.put(s).layout(h.layout().elapsed(s.id(), Optional.of(0))));
    var program =
        new Program<>(
            running,
            Cmd.batch(base.initCmd(), Cmd.after(Harness.SECOND, new Harness.Second(s.id(), 1))),
            base.view(),
            base.update());
    return Headless.start(
            program, Size.of(1300, 820), TextMeasurer.monospace(), Platform.MAC, reduce)
        .settle();
  }

  /**
   * {@code app} with the session beside the editor, where its tab is: the Agent view lists the
   * sessions in its sidebar (ADR 0124).
   */
  private static Headless<Pad.Model, Pad.Msg> beside(Headless<Pad.Model, Pad.Msg> app) {
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    if (!app.state().harness().layout().right()) {
      app.send(new Harness.ToggleRight()).settle();
    }
    return app;
  }

  private static String id(Headless<Pad.Model, Pad.Msg> app) {
    return app.state().harness().session().id();
  }

  private static void emit(Headless<Pad.Model, Pad.Msg> app, AgentEvent event) {
    app.send(new Harness.Event(id(app), event)).settle();
  }

  private static List<String> lines(Headless<Pad.Model, Pad.Msg> app, String start) {
    return app.dump().lines().filter(l -> l.startsWith(start)).toList();
  }

  @Example
  void theStatusLineSaysWhatTheAgentDoesAndForHowLong() {
    var app = working(false);
    assertThat(app.dump()).contains("text \"Waiting for the model…\"").contains("text \"0s\"");
    assertThat(Interaction.nextFrameAt(app.interaction(), app.laidOut(), Platform.MAC))
        .hasValue(app.clock());
    app.advance(Duration.ofMillis(225));
    assertThat(lines(app, "layer").stream().filter(l -> l.contains("key:working")))
        .anyMatch(l -> l.contains("shimmer="))
        .anyMatch(l -> l.endsWith("frame=7"));

    app.advance(Duration.ofMillis(775)).settle();
    assertThat(app.dump()).contains("text \"1s\"");
    emit(app, new AgentEvent.Thinking("t1", "The test fails on Windows paths."));
    assertThat(app.dump()).contains("text \"Thinking…\"");
    emit(app, new AgentEvent.ToolCall("c1", "execute", "{\"command\":\"mvn -q verify\"}", ""));
    assertThat(app.dump()).contains("text \"Running mvn -q verify…\"");
    app.advance(Duration.ofSeconds(1)).settle();
    assertThat(app.dump()).contains("text \"2s\"");
    emit(app, new AgentEvent.Text("b1", "The build passes now."));
    assertThat(app.dump()).contains("text \"Running mvn -q verify…\""); // the command still runs
    emit(app, new AgentEvent.ToolResult("c1", "BUILD SUCCESS", AgentEvent.Outcome.DONE));
    assertThat(app.dump()).contains("text \"Writing the answer…\"");
  }

  @Example
  void aRunningToolSpinsThenItsSpinnerFadesAsItEndsWell() {
    var app = working(false);
    emit(
        app, new AgentEvent.ToolCall("c1", "read_file", "{\"path\":\"Build.java\"}", "Build.java"));
    app.send(new Harness.Flip(Chat.steps(id(app), "c1"))).settle(); // the group's rows show
    assertThat(lines(app, "layer").stream().filter(l -> l.contains("key:RUNNING"))).isNotEmpty();
    app.idle(); // the card has come in; its spinner goes on
    assertThat(lines(app, "layer").stream().filter(l -> l.contains("key:RUNNING")))
        .singleElement()
        .satisfies(l -> assertThat(l).contains("turn="));
    emit(app, new AgentEvent.ToolResult("c1", "class Build {}", AgentEvent.Outcome.DONE));
    assertThat(lines(app, "ghost")).anyMatch(l -> l.contains("key:RUNNING"));
    assertThat(lines(app, "layer")).anyMatch(l -> l.contains("key:DONE") && l.contains("scale="));
    app.idle();
    assertThat(lines(app, "ghost")).isEmpty();
    assertThat(lines(app, "layer")).noneMatch(l -> l.contains("key:DONE"));
  }

  @Example
  void newItemsEnterOnceAndAReplyGrowingDoesNotEnterAgain() {
    var app = working(false).idle();
    emit(app, new AgentEvent.Text("b1", "Looking"));
    var entering =
        lines(app, "layer").stream().filter(l -> l.contains("opacity=0 offset=0,6")).toList();
    assertThat(entering).singleElement().satisfies(l -> assertThat(l).contains(":1 "));
    app.idle();
    emit(app, new AgentEvent.Text("b1", " at the build."));
    assertThat(app.dump()).contains("Looking at the build.");
    assertThat(lines(app, "layer")).noneMatch(l -> l.contains("offset="));
  }

  @Example
  void theClockStopsWithTheAgent() {
    var app = working(false);
    app.advance(Duration.ofSeconds(1)).settle().advance(Duration.ofSeconds(1)).settle();
    assertThat(app.state().harness().layout().elapsed(id(app))).contains(2);
    emit(app, new AgentEvent.Finished("", false));
    assertThat(app.dump()).doesNotContain("text \"2s\"").doesNotContain("Waiting for the model");
    app.advance(Duration.ofSeconds(1)).settle();
    assertThat(app.state().harness().layout().elapsed(id(app))).isEmpty();
    app.advance(Duration.ofSeconds(5)).settle();
    assertThat(app.pending()).isZero();
    app.idle();
    var next = Interaction.nextFrameAt(app.interaction(), app.laidOut(), Platform.MAC);
    assertThat(next.orElse(Double.POSITIVE_INFINITY))
        .isGreaterThan(app.clock()); // a caret's blink at most
  }

  @Example
  void theTabOfAWorkingSessionSpins() {
    var app = beside(working(false));
    assertThat(app.dump()).contains("icon loader-circle");
    emit(app, new AgentEvent.Finished("", false));
    assertThat(app.dump()).doesNotContain("icon loader-circle");
  }

  @Example
  void withReducedMotionNothingTurnsOrShimmers() {
    var app = beside(working(true));
    app.advance(Duration.ofMillis(300));
    assertThat(app.dump()).contains("icon loader-circle").contains("Waiting for the model…");
    assertThat(lines(app, "layer")).noneMatch(l -> l.contains("turn=") || l.contains("shimmer="));
    var next = Interaction.nextFrameAt(app.interaction(), app.laidOut(), Platform.MAC);
    assertThat(next.orElse(Double.POSITIVE_INFINITY)).isGreaterThan(app.clock());
  }

  @Example
  void theSendButtonTurnsIntoTheStopButton() {
    var app = working(false);
    assertThat(app.dump()).contains("key=stop");
    emit(app, new AgentEvent.Finished("", false));
    assertThat(app.dump()).contains("key=send");
    assertThat(lines(app, "ghost")).anyMatch(l -> l.contains("key:stop"));
    assertThat(lines(app, "layer")).anyMatch(l -> l.contains("key:send") && l.contains("scale="));
  }

  @Example
  void whatTheAgentDoesReadsFromTheTranscript() {
    var s = Session.start("s", Session.Mode.ASK).ask("go");
    assertThat(HarnessView.doing(s)).isEqualTo("Waiting for the model");
    var thinking = Session.apply(s, new AgentEvent.Thinking("t", "hm"));
    assertThat(HarnessView.doing(thinking)).isEqualTo("Thinking");
    var editing =
        Session.apply(thinking, new AgentEvent.ToolCall("c", "edit_file", "{}", "src/A.java"));
    assertThat(HarnessView.doing(editing)).isEqualTo("Editing src/A.java");
    var edited =
        Session.apply(editing, new AgentEvent.ToolResult("c", "ok", AgentEvent.Outcome.DONE));
    assertThat(HarnessView.doing(edited)).isEqualTo("Waiting for the model");
    var writing = Session.apply(edited, new AgentEvent.Text("b", "Done"));
    assertThat(HarnessView.doing(writing)).isEqualTo("Writing the answer");
    var fetching =
        Session.apply(
            writing,
            new AgentEvent.ToolCall("w", "web_fetch", "{\"url\":\"https://example.org/a\"}", ""));
    assertThat(HarnessView.doing(fetching)).isEqualTo("Fetching example.org");
  }

  @Property
  void theClockReadsBackItsSeconds(@ForAll @IntRange(max = 30_000) int seconds) {
    var shown = HarnessView.clock(seconds);
    var m = Pattern.compile("(?:(\\d+)h )?(?:(\\d+)m )?(\\d+)([sm])").matcher(shown);
    assertThat(m.matches()).as(shown).isTrue();
    if (seconds < 60) {
      assertThat(shown).isEqualTo(seconds + "s");
    } else if (seconds < 3600) {
      assertThat(Integer.parseInt(m.group(2)) * 60 + Integer.parseInt(m.group(3)))
          .isEqualTo(seconds);
    } else {
      assertThat(Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(3)))
          .isEqualTo(seconds / 60);
    }
  }

  /** A model that is set up but never asked anything here. */
  static class IdleAgent implements AgentPort {
    @Override
    public List<Catalog.Entry> models(AgentSettings s) {
      return List.of();
    }

    @Override
    public void run(
        Path folder,
        String session,
        String request,
        Session.Mode mode,
        Consumer<AgentEvent> emit) {}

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
    public String saveKey(String k) {
      return "scripted";
    }
  }
}
