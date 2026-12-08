package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import lotus.agent.Replay;
import lotus.agent.Session;
import lotus.agent.scope.AgentOptions;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Agents;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitPort;
import lotus.kit.Theme;
import lotus.pad.agent.ScopeAgents;
import lotus.pad.agent.SessionFiles;
import lotus.pad.lsp.LanguagePort;
import lotus.process.ProcessPort;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import reactor.core.publisher.Flux;

/**
 * Lotuspad's own agent remembers a session across a quit and a launch, exactly and once, and
 * forgets what a rewind took away: headless Lotuspad over the real port and agent, with a scripted
 * model that keeps what it was sent.
 */
class RememberedSessionTest {

  private Path root;
  private Path sessions;
  private Path settings;
  private WorkspaceTest.Memory windows;
  private final List<List<Msg>> calls = new CopyOnWriteArrayList<>();
  private long now = 1_700_000_000_000L;

  @BeforeTry
  void folders() throws IOException {
    root = Files.createTempDirectory("remembered").toRealPath();
    sessions = Files.createTempDirectory("remembered-sessions").resolve("sessions");
    settings = Files.createTempDirectory("remembered-settings").toRealPath();
    windows = new WorkspaceTest.Memory();
    Files.writeString(root.resolve("Greeting.java"), "class Greeting {\n}\n");
  }

  @AfterTry
  void clean() throws IOException {
    for (var dir : List.of(root, sessions.getParent(), settings)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /** Reads a file at the start of each turn, then answers; keeps every call's messages. */
  private Model model() {
    var n = new AtomicInteger();
    return new Model() {
      @Override
      public Flux<ChatResponse> stream(
          List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        calls.add(List.copyOf(messages));
        if (messages.getLast().getRole() != MsgRole.TOOL) {
          var read =
              ToolUseBlock.builder()
                  .id("call_" + n.incrementAndGet())
                  .name("read_file")
                  .input(Map.of("path", "Greeting.java"))
                  .content("{\"path\":\"Greeting.java\"}")
                  .build();
          return Flux.just(new ChatResponse("r", List.of(read), null, null, null));
        }
        return Flux.just(
            new ChatResponse(
                "r", List.of(TextBlock.builder().text("Done.").build()), null, null, null));
      }

      @Override
      public String getModelName() {
        return "scripted";
      }
    };
  }

  private Headless<Pad.Model, Pad.Msg> launch() {
    now += 100_000;
    long at = now;
    var model = model();
    var port =
        new ScopeAgents(
            new AgentSettings(AgentSettings.Provider.ANTHROPIC, "key", "scripted", ""),
            AgentOptions.DEFAULT,
            Optional.empty(),
            Optional::empty,
            Optional::empty,
            settings,
            (dir, s, o, tokens, folder) -> new Agents(dir, model, o, folder));
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            port,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            new SessionFiles(sessions, at, () -> at),
            GitPort.NONE,
            ProcessPort.NONE,
            HotExit.Backups.NONE,
            windows);
    return Headless.start(
            Lotuspad.program(
                root,
                Theme.light(),
                Optional.empty(),
                env,
                PadView.Chrome.PLAIN,
                Prefs.DEFAULT,
                UserKeys.NONE,
                false),
            Size.of(1400, 900),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle();
  }

  private static void ask(Headless<Pad.Model, Pad.Msg> app, String request) {
    app.key("mod-a").type(request).key("enter").settle(); // in place of a draft a rewind left
    var deadline = System.nanoTime() + 20_000_000_000L;
    while (app.state().harness().session().busy() && System.nanoTime() < deadline) {
      app.advance(Duration.ofMillis(50)).settle();
    }
    assertThat(app.state().harness().session().busy()).as("the turn ended").isFalse();
  }

  private List<Msg> firstCallFor(String request) {
    return calls.stream()
        .filter(c ->
            c.getLast().getRole() == MsgRole.USER && c.getLast().getTextContent().endsWith(request))
        .findFirst()
        .orElseThrow();
  }

  private static List<MsgRole> roles(List<Msg> call) {
    return call.stream().map(Msg::getRole).toList();
  }

  private static long mentions(List<Msg> call, String text) {
    return call.stream()
        .filter(m -> m.getTextContent() != null && m.getTextContent().contains(text))
        .count();
  }

  @Example
  void aRelaunchedSessionIsRememberedExactlyAndOnce() {
    var app = launch();
    ask(app, "first request");
    app.send(new Pad.Quit()).settle();

    var again = launch();
    assertThat(again.state().harness().session().items()).isNotEmpty();
    ask(again, "second request");
    var call = firstCallFor("second request");
    assertThat(roles(call))
        .containsExactly(
            MsgRole.SYSTEM,
            MsgRole.USER,
            MsgRole.ASSISTANT,
            MsgRole.TOOL,
            MsgRole.ASSISTANT,
            MsgRole.USER);
    assertThat(call.getLast().getTextContent()).isEqualTo("second request");
    assertThat(mentions(call, "first request")).isEqualTo(1);
    assertThat(mentions(call, Replay.HEAD.strip().substring(0, 40))).isZero();
  }

  @Example
  void aRewoundSessionIsSentTheReplayOnceAndThenRemembersIt() {
    var app = launch();
    ask(app, "first request");
    ask(app, "second request");
    var s = app.state().harness().session();
    int second = -1;
    for (int i = 0; i < s.items().size(); i++) {
      if (s.items().get(i) instanceof Session.User(var text) && text.equals("second request")) {
        second = i;
      }
    }
    app.send(new Harness.Rewind(s.id(), second)).settle();
    ask(app, "third request");
    var replayed = firstCallFor("third request");
    assertThat(roles(replayed)).containsExactly(MsgRole.SYSTEM, MsgRole.USER);
    assertThat(replayed.getLast().getTextContent())
        .startsWith(Replay.HEAD)
        .contains("first request")
        .doesNotContain("second request");
    app.send(new Pad.Quit()).settle();

    var again = launch();
    ask(again, "fourth request");
    var call = firstCallFor("fourth request");
    assertThat(call.getLast().getTextContent()).isEqualTo("fourth request");
    assertThat(mentions(call, "second request")).isZero();
    assertThat(mentions(call, Replay.HEAD.strip().substring(0, 40))).isEqualTo(1);
    assertThat(mentions(call, "third request")).isEqualTo(1);
  }
}
