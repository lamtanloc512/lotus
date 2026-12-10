package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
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
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Renders an orchestrating agent at work to PNG: four sub-agents sent at once, some working, one
 * done, one failed, with the right panel's list, then one sub-agent's own conversation in its
 * dialog. A tool, not a test.
 */
final class SubAgentShots {

  private SubAgentShots() {}

  private static final Size WINDOW = Size.of(1920, 1080);

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/subagents");
    Files.createDirectories(out);
    for (boolean dark : new boolean[] {false, true}) {
      var look = Look.modern(dark);
      var theme =
          look.theme()
              .withFonts(
                  new Fonts("Inter, sans-serif", "JetBrains Mono, monospace", "Inter, sans-serif"));
      try (var skia = SkiaText.of(theme.fonts().sans())) {
        var root =
            Files.createDirectories(Files.createTempDirectory("subagents").resolve("acme-shop"));
        Files.writeString(root.resolve("README.md"), "# acme-shop\n");
        var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, new Orchestrator());
        var app =
            Headless.start(
                    Lotuspad.program(
                        root, theme, Optional.of(look.syntax()), env, PadView.Chrome.PLAIN),
                    WINDOW,
                    skia,
                    Platform.MAC)
                .settle();
        app.send(new Harness.ToggleRight()).settle();
        app.type(
                "Move checkout to the new payments API: plan it, split the work across helpers, and"
                    + " review it")
            .key("enter")
            .settle();
        for (int second = 0; second < 47; second++) { // each second's tick asks for the next
          app.advance(Duration.ofSeconds(1)).frame().settle();
        }
        var options = new RenderOptions(theme.background(), theme.foreground(), 2);
        String suffix = dark ? "-dark" : "-light";
        Files.write(
            out.resolve("orchestrator" + suffix + ".png"),
            Snapshot.png(app.overlay(), skia, options));
        var session = app.state().harness().session().id();
        app.send(new Harness.OpenAgent(session, "a2"))
            .settle()
            .advance(Duration.ofSeconds(1))
            .frame()
            .settle();
        Files.write(
            out.resolve("subagent" + suffix + ".png"), Snapshot.png(app.overlay(), skia, options));
      }
    }
    System.out.println("wrote " + out);
  }

  private static AgentEvent in(String agent, AgentEvent e) {
    return new AgentEvent.Within(agent, e);
  }

  /**
   * An agent that plans and sends four helpers at once; one asks before it runs the tests, so the
   * run is still at work when the picture is taken.
   */
  static final class Orchestrator implements AgentPort {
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
              "Four pieces that do not touch each other: the client, the checkout flow, the tests"
                  + " and a review. Each can go to a helper while I keep the plan."));
      emit.accept(
          new AgentEvent.Todos(
              List.of(
                  new Todo("Map every call to the old payments client", Todo.State.DONE),
                  new Todo("Port PaymentsClient to the v2 API", Todo.State.ACTIVE),
                  new Todo("Update Checkout to the new client", Todo.State.ACTIVE),
                  new Todo("Cover refunds and retries with tests", Todo.State.ACTIVE),
                  new Todo("Review the change as a whole", Todo.State.PENDING))));
      emit.accept(
          new AgentEvent.SubAgent(
              "a1",
              "Ada",
              "explorer",
              "Find every call to PaymentsClient v1",
              "claude-haiku",
              Session.AgentState.RUNNING,
              ""));
      emit.accept(
          new AgentEvent.SubAgent(
              "a2",
              "Bo",
              "worker",
              "Port PaymentsClient to the v2 API\n"
                  + "Keep the old method names; map the new error codes",
              "claude-sonnet",
              Session.AgentState.RUNNING,
              ""));
      emit.accept(
          new AgentEvent.SubAgent(
              "a3",
              "Cy",
              "tester",
              "Write tests for refunds and retries",
              "claude-sonnet",
              Session.AgentState.RUNNING,
              ""));
      emit.accept(
          new AgentEvent.SubAgent(
              "a4",
              "Dee",
              "worker",
              "Update Checkout to the new client",
              "claude-sonnet",
              Session.AgentState.RUNNING,
              ""));

      emit.accept(
          in("a1", new AgentEvent.ToolCall("x1", "grep", "{\"pattern\":\"PaymentsClient\"}", "")));
      emit.accept(
          in(
              "a1",
              new AgentEvent.ToolResult("x1", "7 matches in 4 files", AgentEvent.Outcome.DONE)));
      emit.accept(
          in(
              "a1",
              new AgentEvent.Text(
                  "r1", "Seven calls in four files; Checkout holds five of them.")));
      emit.accept(AgentEvent.SubAgent.state("a1", Session.AgentState.DONE));

      emit.accept(
          in(
              "a2",
              new AgentEvent.Thinking(
                  "b0",
                  "v2 returns a Result body instead of throwing; the "
                      + "old names can wrap it so callers stay as they are.")));
      emit.accept(
          in(
              "a2",
              new AgentEvent.ToolCall(
                  "b1",
                  "read_file",
                  "{\"path\":\"src/main/java/acme/pay/PaymentsClient.java\"}",
                  "src/main/java/acme/pay/PaymentsClient.java")));
      emit.accept(
          in(
              "a2",
              new AgentEvent.ToolResult(
                  "b1", "public final class PaymentsClient { ... }", AgentEvent.Outcome.DONE)));
      emit.accept(
          in(
              "a2",
              new AgentEvent.FileChanged(
                  "src/main/java/acme/pay/PaymentsClient.java",
                  "class PaymentsClient {\n  Charge charge(Order o) { return v1.post(o); }\n}\n",
                  "class PaymentsClient {\n"
                      + "  Charge charge(Order o) {\n"
                      + "    return v2.charges().create(o.toRequest()).orElseThrow(Errors::of);\n"
                      + "  }\n"
                      + "}\n")));
      emit.accept(
          in(
              "a2",
              new AgentEvent.Text(
                  "b2", "Ported `charge` and `refund`; mapping the v2 error codes now.")));
      emit.accept(
          in(
              "a2",
              new AgentEvent.ToolCall(
                  "b3", "execute", "{\"command\":\"mvn -q -pl payments test\"}", "")));

      emit.accept(
          in(
              "a3",
              new AgentEvent.Thinking(
                  "c0", "Refunds can be partial; a retry must never refund twice.")));
      emit.accept(
          in(
              "a3",
              new AgentEvent.ToolCall(
                  "c1",
                  "write_file",
                  "{\"path\":\"src/test/java/acme/pay/RefundProperties.java\"}",
                  "src/test/java/acme/pay/RefundProperties.java")));

      emit.accept(
          in(
              "a4",
              new AgentEvent.ToolCall(
                  "d1", "execute", "{\"command\":\"mvn -q -pl checkout compile\"}", "")));
      emit.accept(
          in(
              "a4",
              new AgentEvent.ToolResult(
                  "d1",
                  "Checkout.java:42: cannot find symbol: method charge(Cart)",
                  AgentEvent.Outcome.FAILED)));
      emit.accept(
          new AgentEvent.SubAgent(
              "a4",
              "",
              "",
              "",
              "",
              Session.AgentState.FAILED,
              "Checkout needs the ported client first"));
      emit.accept(new AgentEvent.Usage(84_200, 60_000, 5_100, 200_000));
      emit.accept(
          new AgentEvent.Approval(
              session, List.of("b3"))); // Bo asks before running the tests: the run waits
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
