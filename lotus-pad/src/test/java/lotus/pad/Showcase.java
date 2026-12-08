package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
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
import lotus.core.TextMeasurer;
import lotus.git.GitCli;
import lotus.git.GitPort;
import lotus.kit.Fonts;
import lotus.kit.Look;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Renders the README's pictures of Lotuspad headlessly: a small project, a scripted agent session
 * with a plan, tool cards, sub-agents and a diff, then the editor on the file it changed, and the
 * welcome screen of a first launch. Not a test: {@code mvn verify} never runs it.
 *
 * <p>Run from the repository's root:
 *
 * <pre>
 * mvn -q test-compile dependency:build-classpath -Dmdep.outputFile=target/cp.txt -Dmdep.includeScope=test -pl lotus-pad -am
 * java --enable-native-access=ALL-UNNAMED -cp "lotus-pad/target/test-classes:lotus-pad/target/classes:$(cat lotus-pad/target/cp.txt)" lotus.pad.Showcase docs/images
 * </pre>
 *
 * The fonts are Inter and JetBrains Mono when installed, else the platform's.
 */
final class Showcase {

  private static final Size WINDOW = Size.of(1440, 900);
  private static final float SCALE = 2;

  private Showcase() {}

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/showcase");
    Files.createDirectories(out);
    for (boolean dark : new boolean[] {true, false}) {
      var look = Look.modern(dark);
      var theme =
          look.theme()
              .withFonts(
                  new Fonts("Inter, sans-serif", "JetBrains Mono, monospace", "Inter, sans-serif"));
      try (var skia = SkiaText.of(theme.fonts().sans())) {
        var root = committed(project());
        var app = agent(root, theme, look, skia, GitCli.onPath());
        var options = new RenderOptions(theme.background(), theme.foreground(), SCALE);
        String suffix = dark ? "-dark" : "-light";
        Files.write(
            out.resolve("lotuspad-agent" + suffix + ".png"),
            Snapshot.png(app.overlay(), skia, options));
        editor(app, root);
        Files.write(
            out.resolve("lotuspad-editor" + suffix + ".png"),
            Snapshot.png(app.overlay(), skia, options));
        var first = welcome(theme, look, skia);
        Files.write(
            out.resolve("lotuspad-welcome" + suffix + ".png"),
            Snapshot.png(first.overlay(), skia, options));
      }
    }
  }

  /**
   * The agent screen on {@code root}: the right panel open and the scripted session asked and
   * answered.
   */
  static Headless<Pad.Model, Pad.Msg> agent(Path root, Theme theme, Look look, TextMeasurer text) {
    return agent(root, theme, look, text, GitPort.NONE);
  }

  /**
   * {@link #agent(Path, lotus.kit.Theme, Look, lotus.core.TextMeasurer)} with {@code git} read for
   * the changes.
   */
  static Headless<Pad.Model, Pad.Msg> agent(
      Path root, Theme theme, Look look, TextMeasurer text, GitPort git) {
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            new Scripted(),
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            SessionStore.NONE,
            git);
    var app =
        Headless.start(
                Lotuspad.program(
                    root, theme, Optional.of(look.syntax()), env, PadView.Chrome.PLAIN),
                WINDOW,
                text,
                Platform.MAC)
            .settle();
    app.send(new Harness.ToggleRight()).settle();
    app.type(
            "Add retries with exponential backoff to HttpClient, and cover them with property"
                + " tests")
        .key("enter")
        .settle()
        .advance(Duration.ofSeconds(2))
        .idle();
    return app;
  }

  /**
   * The first launch: no folder open, so the welcome screen, with three folders kept as recent ones
   * under a new temporary home folder.
   */
  static Headless<Pad.Model, Pad.Msg> welcome(Theme theme, Look look, TextMeasurer text)
      throws IOException {
    var home = Files.createTempDirectory("showcase-home");
    var recent =
        List.of(
            Files.createDirectories(home.resolve("code/acme-http")),
            Files.createDirectories(home.resolve("code/lotus-ui")),
            Files.createDirectories(home.resolve("Documents/notes")));
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, new Scripted());
    return Headless.start(
            Lotuspad.welcome(
                home,
                theme,
                Optional.of(look.syntax()),
                env,
                PadView.Chrome.PLAIN,
                Prefs.DEFAULT.projects(recent),
                UserKeys.NONE),
            WINDOW,
            text,
            Platform.MAC)
        .settle();
  }

  /** The editor screen: the folders down to {@code Retry.java} open and the file shown. */
  static void editor(Headless<Pad.Model, Pad.Msg> app, Path root) {
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    for (var folder :
        List.of(
            "src", "src/main", "src/main/java", "src/main/java/acme", "src/main/java/acme/http")) {
      app.send(new Pad.Toggle(root.resolve(folder))).settle();
    }
    app.send(new Pad.Open(root.resolve("src/main/java/acme/http/Retry.java"), true))
        .settle()
        .advance(Duration.ofSeconds(2))
        .idle();
  }

  // ---- the project ----------------------------------------------------------------------------

  /** A small Maven project in a new temporary folder. */
  static Path project() throws IOException {
    var root = Files.createDirectories(Files.createTempDirectory("showcase").resolve("acme-http"));
    write(root, "pom.xml", "<project>\n  <artifactId>acme-http</artifactId>\n</project>\n");
    write(root, "README.md", "# acme-http\n\nA small HTTP client.\n");
    write(root, ".gitignore", "target/\n");
    write(root, "src/main/java/acme/http/HttpClient.java", HTTP_CLIENT);
    write(root, "src/main/java/acme/http/Retry.java", RETRY);
    write(
        root,
        "src/main/java/acme/http/Response.java",
        "package acme.http;\n\npublic record Response(int status, String body) {}\n");
    write(root, "src/test/java/acme/http/RetryProperties.java", PROPERTIES);
    return root;
  }

  /**
   * {@code root} as a git repository whose one commit holds the project before the agent's change,
   * so the shots show the change in the gutter, the folder panel and the Changes section; the
   * change itself is left on disk.
   */
  static Path committed(Path root) throws IOException {
    var test = root.resolve("src/test/java/acme/http/RetryProperties.java");
    Files.move(test, root.resolve("RetryProperties.tmp"));
    write(root, "src/main/java/acme/http/Retry.java", RETRY_BEFORE);
    git(root, "init", "-q", "-b", "main");
    git(root, "add", "-A", ":!RetryProperties.tmp");
    git(
        root,
        "-c",
        "user.name=Showcase",
        "-c",
        "user.email=showcase@example.invalid",
        "commit",
        "-q",
        "-m",
        "Start");
    Files.move(root.resolve("RetryProperties.tmp"), test);
    write(root, "src/main/java/acme/http/Retry.java", RETRY);
    return root;
  }

  private static void git(Path root, String... args) throws IOException {
    var command = new ArrayList<String>(List.of("git"));
    command.addAll(List.of(args));
    try {
      var run = new ProcessBuilder(command).directory(root.toFile()).inheritIO().start();
      if (run.waitFor() != 0) {
        throw new IOException("git " + String.join(" ", args) + " failed");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException(e);
    }
  }

  private static void write(Path root, String path, String text) throws IOException {
    var file = root.resolve(path);
    Files.createDirectories(file.getParent());
    Files.writeString(file, text);
  }

  // ---- the scripted session -------------------------------------------------------------------

  /** A model that plans, reads, edits, sends two sub-agents and answers, all at once. */
  static final class Scripted implements AgentPort {
    @Override
    public List<Catalog.Entry> models(AgentSettings s) {
      return List.of();
    }

    @Override
    public void run(
        Path root, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
      emit.accept(
          new AgentEvent.Thinking(
              "t1",
              "Retries belong in a policy of their own, so HttpClient stays a thin shell. The"
                  + " delays must grow, stay under a cap and never be negative: good laws for"
                  + " jqwik."));
      emit.accept(
          new AgentEvent.Todos(
              List.of(
                  new Todo("Read HttpClient and its callers", Todo.State.DONE),
                  new Todo(
                      "Add a Retry policy with exponential backoff and jitter", Todo.State.DONE),
                  new Todo("Write property tests for the delays", Todo.State.DONE),
                  new Todo("Run the test suite", Todo.State.DONE))));
      emit.accept(
          new AgentEvent.ToolCall(
              "c1",
              "read_file",
              "{\"path\":\"src/main/java/acme/http/HttpClient.java\"}",
              "src/main/java/acme/http/HttpClient.java"));
      emit.accept(new AgentEvent.ToolResult("c1", HTTP_CLIENT, AgentEvent.Outcome.DONE));
      emit.accept(
          new AgentEvent.SubAgent(
              "a1",
              "Ada",
              "explorer",
              "Find every caller of HttpClient.send",
              "",
              Session.AgentState.RUNNING,
              ""));
      emit.accept(
          new AgentEvent.SubAgent(
              "a2",
              "Bo",
              "tester",
              "Write property tests for Retry.delay",
              "",
              Session.AgentState.RUNNING,
              ""));
      emit.accept(
          new AgentEvent.Within(
              "a1", new AgentEvent.ToolCall("s1", "grep", "{\"pattern\":\"send\\\\(\"}", "")));
      emit.accept(
          new AgentEvent.Within(
              "a1", new AgentEvent.ToolResult("s1", "3 matches", AgentEvent.Outcome.DONE)));
      emit.accept(
          new AgentEvent.Within(
              "a1", new AgentEvent.Text("r1", "Three callers, none retries today.")));
      emit.accept(AgentEvent.SubAgent.state("a1", Session.AgentState.DONE));
      emit.accept(
          new AgentEvent.Within(
              "a2",
              new AgentEvent.FileChanged(
                  "src/test/java/acme/http/RetryProperties.java", "", PROPERTIES)));
      emit.accept(AgentEvent.SubAgent.state("a2", Session.AgentState.DONE));
      emit.accept(
          new AgentEvent.ToolCall(
              "c2",
              "edit_file",
              "{\"path\":\"src/main/java/acme/http/Retry.java\","
                  + "\"old_string\":"
                  + json(RETRY_BEFORE)
                  + ",\"new_string\":"
                  + json(RETRY)
                  + "}",
              "src/main/java/acme/http/Retry.java"));
      emit.accept(
          new AgentEvent.FileChanged("src/main/java/acme/http/Retry.java", RETRY_BEFORE, RETRY));
      emit.accept(
          new AgentEvent.ToolResult(
              "c2", "Edited src/main/java/acme/http/Retry.java", AgentEvent.Outcome.DONE));
      emit.accept(new AgentEvent.ToolCall("c3", "execute", "{\"command\":\"mvn -q test\"}", ""));
      emit.accept(
          new AgentEvent.ToolResult(
              "c3",
              "[INFO] Tests run: 14, Failures: 0, Errors: 0\n"
                  + "[INFO] RetryProperties: 3 properties, 1000 tries each\n[INFO] BUILD SUCCESS",
              AgentEvent.Outcome.DONE));
      emit.accept(new AgentEvent.Text("m1", REPLY));
      emit.accept(new AgentEvent.Usage(61_400, 48_000, 3_200, 200_000));
      emit.accept(new AgentEvent.Finished("", false));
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
      return "qwen3-coder";
    }

    @Override
    public AgentSettings settings() {
      return new AgentSettings(
          AgentSettings.Provider.OPENAI, "k", "qwen3-coder", "https://openrouter.ai/api/v1");
    }

    @Override
    public String saveKey(String key) {
      return model();
    }
  }

  private static String json(String s) {
    return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
  }

  private static final String REPLY =
      """
      Done. `HttpClient.send` now retries through a **`Retry` policy**:

      | | Retry |
      |---|---|
      | Attempts | 5, then the last failure is returned |
      | Delay | `base × 2ⁿ`, capped at 10 s, with full jitter |
      | Retried | timeouts, `429`, `502`, `503`, `504` |

      ```java
      var client = new HttpClient(Retry.exponential(Duration.ofMillis(200)));
      ```

      Ada found three callers; none needed a change. Bo's properties check that a delay is never negative, \
      never above the cap, and never shorter than the one before it without jitter. All 14 tests pass.
      """;

  private static final String HTTP_CLIENT =
      """
      package acme.http;

      import java.io.IOException;
      import java.net.URI;

      public final class HttpClient {

          private final Retry retry;

          public HttpClient(Retry retry) {
              this.retry = retry;
          }

          public Response send(URI uri) throws IOException, InterruptedException {
              return retry.run(() -> Transport.get(uri));
          }
      }
      """;

  private static final String RETRY_BEFORE =
      """
      package acme.http;

      public final class Retry {
      }
      """;

  private static final String RETRY =
      """
      package acme.http;

      import java.io.IOException;
      import java.time.Duration;
      import java.util.Set;
      import java.util.random.RandomGenerator;

      /** When and how long to wait before trying a request again. */
      public record Retry(int attempts, Duration base, Duration cap, RandomGenerator random) {

          private static final Set<Integer> TRANSIENT = Set.of(429, 502, 503, 504);

          public static Retry exponential(Duration base) {
              return new Retry(5, base, Duration.ofSeconds(10), RandomGenerator.getDefault());
          }

          /** The wait before attempt {@code n}: base × 2ⁿ, capped, with full jitter. */
          public Duration delay(int n) {
              long ceiling = Math.min(cap.toMillis(), base.toMillis() << Math.min(n, 30));
              return Duration.ofMillis(random.nextLong(ceiling + 1));
          }

          public Response run(Call call) throws IOException, InterruptedException {
              for (int n = 0; ; n++) {
                  var response = call.send();
                  if (!TRANSIENT.contains(response.status()) || n + 1 == attempts) {
                      return response;
                  }
                  Thread.sleep(delay(n));
              }
          }

          @FunctionalInterface
          public interface Call {
              Response send() throws IOException, InterruptedException;
          }
      }
      """;

  private static final String PROPERTIES =
      """
      package acme.http;

      import java.time.Duration;
      import net.jqwik.api.*;

      class RetryProperties {

          @Property
          void aDelayIsNeverNegativeNorAboveTheCap(@ForAll("retries") Retry retry, @ForAll int n) {
              var delay = retry.delay(Math.abs(n % 64));
              assert !delay.isNegative() && delay.compareTo(retry.cap()) <= 0;
          }
      }
      """;
}
