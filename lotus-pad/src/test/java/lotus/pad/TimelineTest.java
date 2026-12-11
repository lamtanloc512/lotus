package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import lotus.agent.AgentEvent;
import lotus.agent.Todo;
import lotus.api.Handler;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.pad.agent.FilePreview;
import lotus.pad.agent.Timeline;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The right panel's Timeline tab and the plan's pill over the composer (ADR 0124): the tab shows
 * the plan as a task tree under its Progress card, a task with steps folds them, the pill opens and
 * closes the Timeline and goes once every task is done, and one changed task redraws its row alone.
 */
class TimelineTest {

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("timeline").toRealPath();
    Files.writeString(root.resolve("README.md"), "# shop\n");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  static final List<Todo> PLAN =
      List.of(
          new Todo("Map the old client", Todo.State.DONE),
          new Todo("Port the client", Todo.State.ACTIVE),
          new Todo("Review the change", Todo.State.PENDING));

  private Headless<Pad.Model, Pad.Msg> start() {
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, new FrameBench.ReadyAgent());
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1500, 900),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle();
    return app.type("Port checkout").key("enter").settle();
  }

  private static Headless<Pad.Model, Pad.Msg> plan(
      Headless<Pad.Model, Pad.Msg> app, List<Todo> todos) {
    var id = app.state().harness().session().id();
    return app.send(new Harness.Event(id, new AgentEvent.Todos(todos))).settle();
  }

  private static FilePreview panel(Headless<Pad.Model, Pad.Msg> app) {
    var h = app.state().harness();
    return h.layout().chat().preview(h.session().id());
  }

  private static boolean right(Headless<Pad.Model, Pad.Msg> app) {
    return app.state().harness().layout().right();
  }

  /** Clicks the first pressable box whose message passes {@code test}. */
  private static <S> Headless<S, Pad.Msg> pressing(
      Headless<S, Pad.Msg> app, Predicate<Pad.Msg> test) {
    var box =
        find(app.measured().root(), test)
            .orElseThrow(() -> new AssertionError("nothing to press\n" + app.dump()));
    var at = box.bounds().center();
    return app.click(at.x(), at.y()).settle();
  }

  private static Optional<LayoutBox<Pad.Msg>> find(
      LayoutBox<Pad.Msg> box, Predicate<Pad.Msg> test) {
    if (box.content() instanceof Node.Box<Pad.Msg> b
        && b.handlers().stream()
            .anyMatch(h -> h instanceof Handler.OnPress<Pad.Msg> p && test.test(p.message()))) {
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

  private static boolean pill(Headless<Pad.Model, Pad.Msg> app) {
    return find(app.measured().root(), m -> m instanceof Harness.TimelineToggle).isPresent();
  }

  @Example
  void theTimelineTabShowsThePlanAsATaskTree() {
    var app = plan(start().send(new Harness.ToggleRight()).settle(), PLAN);
    assertThat(app.dump()).doesNotContain("text \"Progress\"");
    app.press("Timeline").settle();
    assertThat(panel(app).showsTimeline()).isTrue();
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
    assertThat(panel(app).showsTimeline()).isFalse();
    assertThat(app.dump()).doesNotContain("text \"Progress\"");
  }

  @Example
  void withNoPlanTheTimelineSaysSo() {
    var app = start().send(new Harness.ToggleRight()).settle().press("Timeline").settle();
    assertThat(app.dump()).contains("text \"This session has no plan yet.\"");
    assertThat(pill(app)).isFalse();
  }

  @Example
  void aFinishedPlanSaysDone() {
    var done = PLAN.stream().map(t -> new Todo(t.text(), Todo.State.DONE)).toList();
    var app = plan(start().send(new Harness.ToggleRight()).settle(), done);
    app.press("Timeline").settle();
    assertThat(app.dump())
        .contains("text \"100.00\"")
        .contains("text \"3/3 tasks done\"")
        .doesNotContain("text \"Active\"");
  }

  @Example
  void thePillOpensAndClosesTheTimeline() {
    var app = plan(start(), PLAN);
    assertThat(right(app)).isFalse();
    assertThat(pill(app)).isTrue();
    assertThat(app.dump()).contains("text \"33.33%\"").contains("text \"1/3\"");
    pressing(app, m -> m instanceof Harness.PreviewTimeline);
    assertThat(right(app)).isTrue();
    assertThat(panel(app).showsTimeline()).isTrue();
    assertThat(app.dump()).contains("text \"1/3 tasks done\"");
    pressing(app, m -> m instanceof Harness.TimelineToggle);
    assertThat(right(app)).as("the toggle closes the Timeline").isFalse();
    pressing(app, m -> m instanceof Harness.TimelineToggle);
    assertThat(right(app)).isTrue();
    assertThat(panel(app).showsTimeline()).isTrue();
    app.press("Overview").settle();
    pressing(app, m -> m instanceof Harness.TimelineToggle);
    assertThat(right(app)).as("on the Overview the toggle shows the Timeline").isTrue();
    assertThat(panel(app).showsTimeline()).isTrue();
  }

  @Example
  void thePillGoesWhenThePlanIsDone() {
    var app = plan(start(), PLAN);
    assertThat(pill(app)).isTrue();
    plan(app, PLAN.stream().map(t -> new Todo(t.text(), Todo.State.DONE)).toList());
    assertThat(pill(app)).isFalse();
  }

  @Example
  void thePillGoesWithTheRequestItsPlanWasFor() {
    var app = plan(start(), PLAN);
    assertThat(pill(app)).isTrue();
    app.type("Something else").key("enter").settle();
    assertThat(pill(app)).isFalse();
  }

  @Example
  void oneChangedTaskRedrawsOneRow() {
    var app = plan(start().send(new Harness.ToggleRight()).settle(), PLAN);
    app.press("Timeline").settle();
    int before = TimelineView.rowsDrawn;
    app.frame().settle();
    var id = app.state().harness().session().id();
    app.send(new Harness.Event(id, new AgentEvent.Text("b1", " Reading the client."))).settle();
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

  @Example
  void everyPressHasAHover() {
    var app = plan(start(), PLAN);
    pressing(app, m -> m instanceof Harness.PreviewTimeline);
    assertThat(HoverLawTest.bare(app)).isEmpty();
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
  static Program<FilePreview, Pad.Msg> alone(Timeline plan, Theme theme) {
    return Program.of(
        FilePreview.EMPTY.showTimeline(),
        (p, ui) ->
            ui.stack(
                ui.column(TimelineView.body(Optional.of(plan), p.folded(), new Kit<>(ui, theme)))
                    .size(560, 560)),
        (p, msg) -> Next.of(msg instanceof Harness.TimelineFold(var key) ? p.fold(key) : p));
  }

  @Example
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
    pressing(app, m -> m.equals(new Harness.TimelineFold("Document text engine")));
    assertThat(app.state().folded()).containsExactly("Document text engine");
    assertThat(app.dump())
        .doesNotContain("Read paragraphs")
        .contains("text \"Document text engine\"")
        .contains("text \"Ship\"");
    pressing(app, m -> m.equals(new Harness.TimelineFold("Document text engine")));
    assertThat(app.state().folded()).isEmpty();
    assertThat(app.dump()).contains("text \"Read paragraphs\"");
  }
}
