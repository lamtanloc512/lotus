package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.pad.agent.SessionFiles;
import lotus.pad.lsp.LanguagePort;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Pictures of steering to look at: the composer while the agent works, a steer waiting in the
 * transcript with a request queued above the composer, and the steer once read. {@code main(dir)}
 * writes them as PNG.
 */
final class SteeringShots {

  private SteeringShots() {}

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/steering-shots");
    Files.createDirectories(out);
    var root = Files.createTempDirectory("steering-shots");
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      var suffix = theme.darkMode() ? "-dark" : "";
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var app = working(root, theme, text);
        write(out, "steer-composer" + suffix, app, text, theme);
        app.type("Also add a test for Windows paths").key("enter").settle();
        app.type("Then update the changelog").key("mod-enter").settle();
        write(out, "steer-waiting" + suffix, app, text, theme);
        var id = app.state().harness().session().waiting().getFirst().id();
        emit(app, new AgentEvent.ToolResult("c1", "BUILD SUCCESS", AgentEvent.Outcome.DONE));
        emit(app, new AgentEvent.Steered(id));
        emit(
            app, new AgentEvent.Text("b2", "I'll add a test that builds a path with backslashes."));
        write(out, "steer-read" + suffix, app, text, theme);
        emit(
            app,
            new AgentEvent.Thinking("t2", "A test with a backslash path covers the Windows case."));
        emit(
            app,
            new AgentEvent.ToolCall(
                "c2",
                "read_file",
                "{\"path\":\"src/test/java/PathsTest.java\"}",
                "src/test/java/PathsTest.java"));
        emit(app, new AgentEvent.ToolResult("c2", "class PathsTest {}", AgentEvent.Outcome.DONE));
        emit(
            app,
            new AgentEvent.ToolCall("c3", "execute", "{\"command\":\"mvn -q -pl core test\"}", ""));
        emit(app, new AgentEvent.ToolResult("c3", "Tests run: 12", AgentEvent.Outcome.DONE));
        emit(app, new AgentEvent.Text("b3", "Done: the build passes and the new test covers it."));
        emit(app, new AgentEvent.Usage(15_800, 7_900, 1_200, 200_000));
        emit(app, new AgentEvent.Finished("", false));
        app.advance(Duration.ofSeconds(1)).frame().settle();
        emit(app, new AgentEvent.Text("b4", "The changelog now lists the fix under 2.1.1."));
        emit(app, new AgentEvent.Finished("", false));
        app.advance(Duration.ofSeconds(1)).frame().settle();
        app.send(new Harness.Clock(NOW + 61_000)).settle();
        write(out, "turn-done" + suffix, app, text, theme);
        var session = app.state().harness().session().id();
        app.send(new Harness.Flip(Chat.steps(session, "c2")))
            .settle()
            .advance(Duration.ofSeconds(1))
            .frame()
            .settle();
        write(out, "turn-done-open" + suffix, app, text, theme);
      }
    }
  }

  /** When the shots' clock reads: the turn is kept then, and the sidebar's ages count from it. */
  private static final long NOW = 1_764_759_071_000L;

  private static Headless<Pad.Model, Pad.Msg> working(Path root, Theme theme, SkiaText text)
      throws IOException {
    var kept = new SessionFiles(Files.createTempDirectory("steering-sessions"), NOW, () -> NOW);
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            new SteeringTest.Steerable(),
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            kept);
    var base = Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN);
    var start = base.init();
    var h = start.harness();
    var s = h.session().ask("Fix the build on Windows");
    s =
        Session.apply(
            s,
            new AgentEvent.Text(
                "b1", "The build fails on a path with backslashes. Running it again."));
    s =
        Session.apply(
            s, new AgentEvent.ToolCall("c1", "execute", "{\"command\":\"mvn -q verify\"}", ""));
    var running = start.harness(h.put(s).layout(h.layout().elapsed(s.id(), Optional.of(12))));
    var program = new Program<>(running, base.initCmd(), base.view(), base.update());
    return Headless.start(program, Size.of(1920, 1080), text, Platform.MAC, true).settle();
  }

  private static void emit(Headless<Pad.Model, Pad.Msg> app, AgentEvent event) {
    app.send(new Harness.Event(app.state().harness().session().id(), event)).settle();
  }

  private static void write(
      Path dir, String name, Headless<Pad.Model, Pad.Msg> app, SkiaText text, Theme theme)
      throws IOException {
    var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
    Files.write(dir.resolve(name + ".png"), Snapshot.png(app.overlay(), text, options));
    System.out.println("wrote " + dir.resolve(name + ".png"));
  }
}
