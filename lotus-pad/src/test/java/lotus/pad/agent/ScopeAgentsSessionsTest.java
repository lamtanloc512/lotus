package lotus.pad.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.scope.AgentOptions;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Agents;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import reactor.core.publisher.Flux;

/**
 * Each session runs on its own model settings: choosing a model for one (or for new sessions)
 * leaves another's alone, its run going on included, and that run still stops.
 */
class ScopeAgentsSessionsTest {

  private Path root;
  private Path settings;
  private String home;
  private final List<String> made = new CopyOnWriteArrayList<>();

  @BeforeTry
  void folders() throws IOException {
    root = Files.createTempDirectory("sessions-root").toRealPath();
    settings = Files.createTempDirectory("sessions-settings").toRealPath();
    home = System.getProperty("user.home");
    System.setProperty(
        "user.home", Files.createTempDirectory("sessions-home").toString()); // configure saves
  }

  @AfterTry
  void back() {
    System.setProperty("user.home", home);
  }

  /** A model named {@code name}: it answers at once, or (with {@code hangs}) never. */
  private static Model model(String name, boolean hangs) {
    return new Model() {
      @Override
      public Flux<ChatResponse> stream(
          List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        return hangs
            ? Flux.never()
            : Flux.just(
                new ChatResponse(
                    "r",
                    List.of(TextBlock.builder().text("I am " + name).build()),
                    null,
                    null,
                    null));
      }

      @Override
      public String getModelName() {
        return name;
      }
    };
  }

  private ScopeAgents port(AgentSettings first) {
    return new ScopeAgents(
        first,
        AgentOptions.DEFAULT,
        Optional.empty(),
        Optional::empty,
        Optional::empty,
        settings,
        (dir, s, o, tokens, folder) -> {
          made.add(s.model());
          return new Agents(dir, model(s.model(), s.model().startsWith("slow")), o, folder);
        });
  }

  private static AgentSettings on(String model) {
    return new AgentSettings(AgentSettings.Provider.ANTHROPIC, "key", model, "");
  }

  private static String said(List<AgentEvent> events) {
    var text = new StringBuilder();
    events.forEach(e -> {
      if (e instanceof AgentEvent.Text(var b, var delta)) {
        text.append(delta);
      }
    });
    return text.toString();
  }

  @Example
  void eachSessionRunsOnItsOwnModel() throws IOException {
    var port = port(on("alpha"));
    port.use("s1", on("alpha"));
    var first = new CopyOnWriteArrayList<AgentEvent>();
    port.run(root, "s1", "hi", Session.Mode.ASK, first::add);
    port.configure(on("beta"), AgentOptions.DEFAULT); // chosen in another session
    port.use("s2", on("beta"));
    var second = new CopyOnWriteArrayList<AgentEvent>();
    port.run(root, "s2", "hi", Session.Mode.ASK, second::add);
    var again = new CopyOnWriteArrayList<AgentEvent>();
    port.run(root, "s1", "hi again", Session.Mode.ASK, again::add);

    assertThat(said(first)).isEqualTo("I am alpha");
    assertThat(said(second)).isEqualTo("I am beta");
    assertThat(said(again)).as("the first session kept its model").isEqualTo("I am alpha");
    assertThat(made).containsExactly("alpha", "beta");
    assertThat(port.settingsOf("s1").model()).isEqualTo("alpha");
    assertThat(port.settingsOf("s3").model())
        .as("a session that chose none runs on the settings now")
        .isEqualTo("beta");
  }

  /**
   * A model chosen while a run goes on neither drops nor closes that run: a stop still reaches it.
   */
  @Example
  void aRunStillStopsAfterTheModelWasChanged() throws Exception {
    var port = port(on("slow"));
    port.use("s1", on("slow"));
    var ended = new CountDownLatch(1);
    var events = new CopyOnWriteArrayList<AgentEvent>();
    var run =
        Thread.ofVirtual()
            .start(() ->
                port.run(
                    root,
                    "s1",
                    "hi",
                    Session.Mode.ASK,
                    e -> {
                      events.add(e);
                      if (e instanceof AgentEvent.Finished) {
                        ended.countDown();
                      }
                    }));
    var deadline = System.nanoTime() + 10_000_000_000L;
    while (made.isEmpty() && System.nanoTime() < deadline) {
      Thread.sleep(20);
    }
    Thread.sleep(200); // the model is being asked
    port.configure(on("fast"), new AgentOptions(30, List.of(), true)); // options too: a reset
    port.stop("s1");
    assertThat(ended.await(15, TimeUnit.SECONDS)).as("the run ended once stopped").isTrue();
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", true));
    run.join(5_000);
  }
}
