package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.Todo;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Fonts;
import lotus.kit.Look;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.Timeline;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Renders the Agent view's Timeline to PNG: the window with a plan of done, active and pending
 * tasks, the Timeline in the right panel and the pill over the composer; and the tab alone over a
 * plan whose first task has steps and notes, which no session records yet. A tool, not a test.
 * {@code main(dir)}.
 */
final class TimelineShots {

  private TimelineShots() {}

  private static final Size WINDOW = Size.of(1920, 1080);

  static final List<Todo> PLAN =
      List.of(
          new Todo("Map every call to the old payments client", Todo.State.DONE),
          new Todo("Port PaymentsClient to the v2 API", Todo.State.DONE),
          new Todo("Update Checkout to the new client", Todo.State.DONE),
          new Todo("Map the new error codes", Todo.State.DONE),
          new Todo("Cover refunds and retries with tests", Todo.State.ACTIVE),
          new Todo("Remove the old client", Todo.State.PENDING),
          new Todo("Review the change as a whole", Todo.State.PENDING));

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
                          "Read paragraphs from a .docx",
                          "Read paragraphs from a .docx",
                          Todo.State.DONE,
                          "readDocument with five specs; the engine's suite is green.",
                          List.of()),
                      new Timeline.Task(
                          "Run-aware find and replace",
                          "Run-aware find and replace",
                          Todo.State.ACTIVE,
                          "Bold runs and spans across runs covered.",
                          List.of()),
                      new Timeline.Task(
                          "Paragraph-scoped edit",
                          "Paragraph-scoped edit",
                          Todo.State.PENDING,
                          "",
                          List.of()))),
              new Timeline.Task(
                  "Host tools read and edit",
                  "Host tools read and edit",
                  Todo.State.DONE,
                  "Four tools registered.",
                  List.of()),
              new Timeline.Task(
                  "Panel that lists and previews documents",
                  "Panel that lists and previews documents",
                  Todo.State.PENDING,
                  "",
                  List.of())),
          true);

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/timeline");
    Files.createDirectories(out);
    for (boolean dark : new boolean[] {false, true}) {
      var look = Look.modern(dark);
      var theme =
          look.theme()
              .withFonts(
                  new Fonts("Inter, sans-serif", "JetBrains Mono, monospace", "Inter, sans-serif"));
      String suffix = dark ? "-dark" : "-light";
      var options = new RenderOptions(theme.background(), theme.foreground(), 2);
      try (var skia = SkiaText.of(theme.fonts().sans())) {
        var root =
            Files.createDirectories(Files.createTempDirectory("timeline").resolve("acme-shop"));
        Files.writeString(root.resolve("README.md"), "# acme-shop\n");
        var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, new Planner());
        var app =
            Headless.start(
                    Lotuspad.program(
                        root, theme, Optional.of(look.syntax()), env, PadView.Chrome.PLAIN),
                    WINDOW,
                    skia,
                    Platform.MAC)
                .settle();
        app.type("Move checkout to the new payments API, with tests, and remove the old client")
            .key("enter")
            .settle();
        Files.write(
            out.resolve("pill" + suffix + ".png"), Snapshot.png(app.overlay(), skia, options));
        app.send(new Harness.PreviewTimeline()).settle();
        Files.write(
            out.resolve("timeline" + suffix + ".png"), Snapshot.png(app.overlay(), skia, options));
        var alone =
            Headless.start(
                    TimelineTest.alone(STEPPED, theme), Size.of(600, 560), skia, Platform.MAC)
                .settle();
        Files.write(
            out.resolve("steps" + suffix + ".png"), Snapshot.png(alone.overlay(), skia, options));
        alone.send(new Harness.TimelineFold("Document text engine")).settle();
        Files.write(
            out.resolve("steps-folded" + suffix + ".png"),
            Snapshot.png(alone.overlay(), skia, options));
      }
    }
    System.out.println("wrote " + out);
  }

  /** An agent that has worked through most of its plan and is writing tests. */
  static final class Planner implements AgentPort {
    @Override
    public List<Catalog.Entry> models(AgentSettings s) {
      return List.of();
    }

    @Override
    public void run(
        Path root, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
      emit.accept(new AgentEvent.Todos(PLAN));
      emit.accept(
          new AgentEvent.Text(
              "r1",
              "The client and Checkout now use the v2 API, and the new error codes map onto the"
                  + " old ones. Next: tests for refunds and retries."));
      emit.accept(
          new AgentEvent.ToolCall(
              "c1",
              "write_file",
              "{\"path\":\"src/test/java/shop/RefundsTest.java\"}",
              "src/test/java/shop/RefundsTest.java"));
      emit.accept(new AgentEvent.Approval("r2", List.of("c1")));
    }

    @Override
    public void answer(
        Path root,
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
      return "claude-opus";
    }

    @Override
    public AgentSettings settings() {
      return new AgentSettings(AgentSettings.Provider.ANTHROPIC, "k", "claude-opus", "");
    }

    @Override
    public String saveKey(String key) {
      return model();
    }
  }
}
