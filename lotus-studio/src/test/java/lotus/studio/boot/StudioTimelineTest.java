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
import java.util.function.Predicate;
import lotus.agent.AgentEvent;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.agent.Todo;
import lotus.api.Handler;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Agent;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.Timeline;
import lotus.studio.domain.agent.TimelineMessage;
import lotus.studio.domain.agent.TimelinePanel;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.ui.agent.TimelineView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The right panel's Timeline tab and the plan's pill over the composer (ADR 0124): the tab shows
 * the plan as a task tree under its Progress card, a task with steps folds them, the pill opens and
 * closes the Timeline and goes once every task is done, and one changed task redraws its row alone.
 */
@QuarkusTest
class StudioTimelineTest {

  @Inject StudioHome home;
  @Inject Instance<Program<Studio, Message>> programs;

  private Path root;

  @BeforeEach
  void folder() throws IOException {
    wipe(home.root());
    root = Files.createTempDirectory("timeline").toRealPath();
    Files.writeString(root.resolve("README.md"), "# shop\n");
  }

  @AfterEach
  void clean() throws IOException {
    wipe(root);
    wipe(home.root());
  }

  private static void wipe(Path dir) throws IOException {
    if (!Files.exists(dir)) {
      return;
    }
    try (var walk = Files.walk(dir)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  static final List<Todo> PLAN =
      List.of(
          new Todo("Map the old client", Todo.State.DONE),
          new Todo("Port the client", Todo.State.ACTIVE),
          new Todo("Review the change", Todo.State.PENDING));

  /** Studio on the folder in the Agent view, its session asked "Port checkout". */
  private Headless<Studio, Message> start() {
    var app =
        Headless.start(
                programs.get(), Size.of(1500, 900), TextMeasurer.monospace(), Platform.MAC)
            .settle()
            .send(new FilesMessage.Open(root))
            .settle()
            .send(new WindowMessage.ShowAgent())
            .settle();
    return load(app, app.state().agent().session().ask("Port checkout"));
  }

  private Headless<Studio, Message> load(Headless<Studio, Message> app, Session session) {
    var saved = new SavedSession(session, root.toString(), 0);
    return app.send(new AgentMessage.Loaded(Optional.of(root), session.id(), Result.ok(saved)))
        .settle();
  }

  private static Headless<Studio, Message> plan(Headless<Studio, Message> app, List<Todo> todos) {
    var id = app.state().agent().session().id();
    return app.send(new AgentMessage.Event(id, new AgentEvent.Todos(todos))).settle();
  }

  private static boolean timeline(Headless<Studio, Message> app) {
    var a = app.state().agent();
    return TimelinePanel.showsTimeline(a, a.session().id());
  }

  private static boolean right(Headless<Studio, Message> app) {
    return app.state().agent().right();
  }

  /** Clicks the first pressable box whose message passes {@code test}. */
  private static <S> Headless<S, Message> pressing(
      Headless<S, Message> app, Predicate<Message> test) {
    var box =
        find(app.measured().root(), test)
            .orElseThrow(() -> new AssertionError("nothing to press\n" + app.dump()));
    var at = box.bounds().center();
    return app.click(at.x(), at.y()).settle();
  }

  private static Optional<LayoutBox<Message>> find(
      LayoutBox<Message> box, Predicate<Message> test) {
    if (box.content() instanceof Node.Box<Message> b
        && b.handlers().stream()
            .anyMatch(h -> h instanceof Handler.OnPress<Message> p && test.test(p.message()))) {
      return Optional.of(box);
    }
    for (var c : box.children()) {
      var found = find(c, test);
      if (found.isPresent()) {
        return found;
      }
    }
    return Optional.empty();
  }

  private static boolean pill(Headless<Studio, Message> app) {
    return find(app.measured().root(), m -> m instanceof TimelineMessage.Toggle).isPresent();
  }

  @Test
  void theTimelineTabShowsThePlanAsATaskTree() {
    var app = plan(start().send(new WindowMessage.ToggleRight()).settle(), PLAN);
    assertThat(app.dump()).doesNotContain("text \"Progress\"");
    app.press("Timeline").settle();
    assertThat(timeline(app)).isTrue();
    assertThat(app.dump())
        .contains("text \"Progress\"")
        .contains("text \"33.33\"")
        .contains("text \"1/3 tasks done\"")
        .contains("text \"Map the old client\"")
        .contains("text \"Port the client\"")
        .contains("text \"Review the change\"")
        .contains("text \"Done\"")
        .contains("text \"Active\"")
        .contains("text \"Pending\"")
        .contains("text \"100.00%\"");
    app.press("Overview").settle();
    assertThat(timeline(app)).isFalse();
    assertThat(app.dump()).doesNotContain("text \"Progress\"");
  }

  @Test
  void withNoPlanTheTimelineSaysSo() {
    var app = start().send(new WindowMessage.ToggleRight()).settle().press("Timeline").settle();
    assertThat(app.dump()).contains("text \"This session has no plan yet.\"");
    assertThat(pill(app)).isFalse();
  }

  @Test
  void aFinishedPlanSaysDone() {
    var done = PLAN.stream().map(t -> new Todo(t.text(), Todo.State.DONE)).toList();
    var app = plan(start().send(new WindowMessage.ToggleRight()).settle(), done);
    app.press("Timeline").settle();
    assertThat(app.dump())
        .contains("text \"100.00\"")
        .contains("text \"3/3 tasks done\"")
        .doesNotContain("text \"Active\"");
  }

  @Test
  void thePillOpensAndClosesTheTimeline() {
    var app = plan(start(), PLAN);
    assertThat(right(app)).isFalse();
    assertThat(pill(app)).isTrue();
    assertThat(app.dump()).contains("text \"33.33%\"").contains("text \"1/3\"");
    pressing(app, m -> m instanceof TimelineMessage.Show);
    assertThat(right(app)).isTrue();
    assertThat(timeline(app)).isTrue();
    assertThat(app.dump()).contains("text \"1/3 tasks done\"");
    pressing(app, m -> m instanceof TimelineMessage.Toggle);
    assertThat(right(app)).as("the toggle closes the Timeline").isFalse();
    pressing(app, m -> m instanceof TimelineMessage.Toggle);
    assertThat(right(app)).isTrue();
    assertThat(timeline(app)).isTrue();
    app.press("Overview").settle();
    pressing(app, m -> m instanceof TimelineMessage.Toggle);
    assertThat(right(app)).as("on the Overview the toggle shows the Timeline").isTrue();
    assertThat(timeline(app)).isTrue();
  }

  @Test
  void thePillGoesWhenThePlanIsDone() {
    var app = plan(start(), PLAN);
    assertThat(pill(app)).isTrue();
    plan(app, PLAN.stream().map(t -> new Todo(t.text(), Todo.State.DONE)).toList());
    assertThat(pill(app)).isFalse();
  }

  @Test
  void thePillGoesWithTheRequestItsPlanWasFor() {
    var app = plan(start(), PLAN);
    assertThat(pill(app)).isTrue();
    load(app, app.state().agent().session().ask("Something else"));
    assertThat(pill(app)).isFalse();
  }

  @Test
  void oneChangedTaskRedrawsOneRow() {
    var app = plan(start().send(new WindowMessage.ToggleRight()).settle(), PLAN);
    app.press("Timeline").settle();
    int before = TimelineView.rowsDrawn;
    app.frame().settle();
    var id = app.state().agent().session().id();
    app.send(new AgentMessage.Event(id, new AgentEvent.Text("b1", " Reading the client.")))
        .settle();
    assertThat(TimelineView.rowsDrawn - before)
        .as("a frame and a streamed word draw no task again")
        .isZero();
    plan(
        app,
        List.of(
            new Todo("Map the old client", Todo.State.DONE),
            new Todo("Port the client", Todo.State.DONE),
            new Todo("Review the change", Todo.State.PENDING)));
    assertThat(TimelineView.rowsDrawn - before).as("only the changed task").isEqualTo(1);
    assertThat(app.dump()).contains("text \"2/3 tasks done\"");
  }

  @Test
  void everyPressHasAHover() {
    var app = plan(start(), PLAN);
    pressing(app, m -> m instanceof TimelineMessage.Show);
    var bare = new ArrayList<String>();
    bareTimeline(app.measured().root(), bare);
    assertThat(bare).isEmpty();
  }

  /** The Timeline's and the pill's pressable boxes that have no hover look. */
  private static void bareTimeline(LayoutBox<Message> box, List<String> out) {
    if (box.content() instanceof Node.Box<Message> b
        && b.handlers().stream()
            .anyMatch(h -> h instanceof Handler.OnPress<Message> p
                && p.message() instanceof TimelineMessage)
        && b.style().hover().isEmpty()) {
      out.add("no hover: " + box.bounds());
    }
    for (var c : box.children()) {
      bareTimeline(c, out);
    }
  }

  /** A plan with steps, as the tab would show one: the session records none yet. */
  static final Timeline STEPPED =
      new Timeline(
          List.of(
              new Timeline.Task(
                  "Document text engine",
                  "Document text engine",
                  Todo.State.ACTIVE,
                  "",
                  List.of(
                      new Timeline.Task(
                          "Read paragraphs",
                          "Read paragraphs",
                          Todo.State.DONE,
                          "readDocument with five specs",
                          List.of()),
                      new Timeline.Task(
                          "Find and replace",
                          "Find and replace",
                          Todo.State.PENDING,
                          "",
                          List.of()))),
              new Timeline.Task("Ship", "Ship", Todo.State.PENDING, "", List.of())),
          true);

  /** The tab alone, over a plan with steps, folding as the panel does. */
  static Program<Agent, Message> alone(Timeline plan, Theme theme) {
    return Program.of(
        Agent.starting("", Session.Mode.ASK),
        (a, ui) ->
            ui.stack(
                ui.column(
                        TimelineView.body(
                            Optional.of(plan),
                            TimelinePanel.folded(a, a.session().id()),
                            new Kit<>(ui, theme)))
                    .size(560, 560)),
        (a, msg) ->
            Next.of(
                msg instanceof TimelineMessage.Fold(var key)
                    ? TimelinePanel.fold(a, a.session().id(), key)
                    : a));
  }

  @Test
  void aTaskWithStepsFoldsThem() {
    var app =
        Headless.start(
                alone(STEPPED, Theme.light()),
                Size.of(600, 600),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle();
    assertThat(app.dump())
        .contains("text \"Read paragraphs\"")
        .contains("text \"readDocument with five specs\"")
        .contains("text \"50.00%\"");
    pressing(app, m -> m.equals(new TimelineMessage.Fold("Document text engine")));
    var a = app.state();
    assertThat(TimelinePanel.folded(a, a.session().id())).containsExactly("Document text engine");
    assertThat(app.dump())
        .doesNotContain("Read paragraphs")
        .contains("text \"Document text engine\"")
        .contains("text \"Ship\"");
    pressing(app, m -> m.equals(new TimelineMessage.Fold("Document text engine")));
    a = app.state();
    assertThat(TimelinePanel.folded(a, a.session().id())).isEmpty();
    assertThat(app.dump()).contains("text \"Read paragraphs\"");
  }
}
