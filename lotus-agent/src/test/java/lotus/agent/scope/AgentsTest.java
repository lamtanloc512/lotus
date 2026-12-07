package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import lotus.agent.AgentEvent;
import lotus.agent.FileChange;
import lotus.agent.Session;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import reactor.core.publisher.Flux;

/**
 * The real AgentScope agent on a temporary folder, with a scripted model in place of a remote one.
 */
class AgentsTest {

  private Path root;

  /** Stands in for ~/.lotuspad, so no test reads the real settings folder. */
  private Path userFolder;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("lotus-agent");
    userFolder = Files.createTempDirectory("lotus-settings");
    Files.writeString(
        root.resolve("Greeting.java"), "class Greeting {\n    String text = \"old\";\n}\n");
  }

  /** A server on the loopback address that counts the requests it gets, for the web_fetch tests. */
  private com.sun.net.httpserver.HttpServer pages;

  private final java.util.concurrent.atomic.AtomicInteger hits =
      new java.util.concurrent.atomic.AtomicInteger();

  private String pageUrl() throws IOException {
    pages =
        com.sun.net.httpserver.HttpServer.create(
            new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0);
    pages.createContext(
        "/doc",
        ex -> {
          hits.incrementAndGet();
          var body = "fetched page".getBytes(java.nio.charset.StandardCharsets.UTF_8);
          ex.getResponseHeaders().add("Content-Type", "text/plain");
          ex.sendResponseHeaders(200, body.length);
          ex.getResponseBody().write(body);
          ex.close();
        });
    pages.start();
    return "http://127.0.0.1:" + pages.getAddress().getPort() + "/doc";
  }

  @AfterTry
  void clean() throws IOException {
    if (pages != null) {
      pages.stop(0);
    }
    for (var folder : List.of(root, userFolder)) {
      try (var walk = Files.walk(folder)) {
        walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /** A model that first asks to edit the file, then says it is done. */
  static Model scripted(String path, String from, String to) {
    var calls = new AtomicInteger();
    return new Model() {
      @Override
      public Flux<ChatResponse> stream(
          List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        if (calls.incrementAndGet() == 1) {
          var json =
              "{\"path\":\""
                  + path
                  + "\",\"old_string\":\""
                  + from
                  + "\",\"new_string\":\""
                  + to
                  + "\"}";
          var edit =
              ToolUseBlock.builder()
                  .id("call_1")
                  .name("edit_file")
                  .input(Map.of("path", path, "old_string", from, "new_string", to))
                  .content(json)
                  .build();
          return Flux.just(
              response(TextBlock.builder().text("Changing the text.").build()), response(edit));
        }
        return Flux.just(response(TextBlock.builder().text("Done.").build()));
      }

      @Override
      public String getModelName() {
        return "scripted";
      }
    };
  }

  private static ChatResponse response(ContentBlock block) {
    return new ChatResponse("r", List.of(block), null, null, null);
  }

  private static Session fold(List<AgentEvent> events, Session s) {
    for (var e : events) {
      s = Session.apply(s, e);
    }
    return s;
  }

  @Example
  void askModePausesForTheEditThenAppliesItWhenAllowed() throws IOException {
    try (var agents =
        new Agents(
            root, scripted("Greeting.java", "old", "new"), AgentOptions.DEFAULT, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Say new", Session.Mode.ASK, events::add);
      var s = fold(events, Session.start("s1", Session.Mode.ASK).ask("Say new"));
      assertThat(s.phase()).isEqualTo(Session.Phase.ASKING);
      assertThat(s.asking())
          .extracting(Session.Tool::name, Session.Tool::path)
          .containsExactly(org.assertj.core.groups.Tuple.tuple("edit_file", "Greeting.java"));
      assertThat(Files.readString(root.resolve("Greeting.java"))).contains("old");

      var more = new ArrayList<AgentEvent>();
      agents.answer("s1", Map.of("call_1", true), Session.Mode.ASK, more::add);
      s = fold(more, s.answered());
      assertThat(s.phase()).isEqualTo(Session.Phase.IDLE);
      assertThat(Files.readString(root.resolve("Greeting.java"))).contains("\"new\"");
      assertThat(s.changes())
          .containsEntry(
              "Greeting.java",
              new FileChange(
                  "Greeting.java",
                  "class Greeting {\n    String text = \"old\";\n}\n",
                  "class Greeting {\n    String text = \"new\";\n}\n"));
      assertThat(s.items().getLast())
          .isInstanceOfSatisfying(
              Session.Reply.class, r -> assertThat(r.text()).isEqualTo("Done."));
    }
  }

  /**
   * A model that reads Greeting.java twice, then answers; {@code during} runs inside call {@code
   * at}.
   */
  static Model reading(List<List<String>> seen, int at, Runnable during) {
    var calls = new AtomicInteger();
    return new Model() {
      @Override
      public Flux<ChatResponse> stream(
          List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        int n = calls.incrementAndGet();
        seen.add(
            messages.stream()
                .filter(m -> m.getRole() == io.agentscope.core.message.MsgRole.USER)
                .map(Msg::getTextContent)
                .toList());
        if (n == at) {
          during.run();
        }
        if (n <= 2) {
          var read =
              ToolUseBlock.builder()
                  .id("call_" + n)
                  .name("read_file")
                  .input(Map.of("path", "Greeting.java"))
                  .content("{\"path\":\"Greeting.java\"}")
                  .build();
          return Flux.just(response(read));
        }
        boolean heard = messages.stream().anyMatch(m -> m.getTextContent().contains("PERIWINKLE"));
        return Flux.just(
            response(TextBlock.builder().text(heard ? "Done, PERIWINKLE." : "Done.").build()));
      }

      @Override
      public String getModelName() {
        return "scripted";
      }
    };
  }

  /**
   * A steer given while a tool runs joins the conversation before the model's next step, stays in
   * it for the steps after, and the run says when it was read.
   */
  @Example
  void aSteerJoinsTheConversationBeforeTheNextStep() {
    var seen = new ArrayList<List<String>>();
    var steered = new java.util.concurrent.atomic.AtomicBoolean();
    var holder = new java.util.concurrent.atomic.AtomicReference<Agents>();
    try (var agents =
        new Agents(
            root,
            reading(
                seen,
                1,
                () ->
                    steered.set(holder.get().steer("s1", "steer-1", "Say PERIWINKLE at the end"))),
            AgentOptions.DEFAULT,
            userFolder)) {
      holder.set(agents);
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Read the greeting", Session.Mode.ASK, events::add);
      assertThat(steered).isTrue();
      assertThat(seen.get(0)).doesNotContain("Say PERIWINKLE at the end");
      assertThat(seen.get(1)).endsWith("Say PERIWINKLE at the end");
      assertThat(seen.get(2)).containsOnlyOnce("Say PERIWINKLE at the end");
      assertThat(events)
          .containsSubsequence(
              new AgentEvent.ToolCall(
                  "call_1", "read_file", "{\"path\":\"Greeting.java\"}", "Greeting.java"),
              new AgentEvent.Steered("steer-1"));
      assertThat(events.indexOf(new AgentEvent.Steered("steer-1")))
          .isLessThan(
              events.indexOf(
                  new AgentEvent.ToolCall(
                      "call_2", "read_file", "{\"path\":\"Greeting.java\"}", "Greeting.java")));
      assertThat(events)
          .anyMatch(e -> e instanceof AgentEvent.Text t && t.delta().contains("PERIWINKLE"));
      assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
      assertThat(agents.steer("s1", "steer-2", "Too late")).isFalse();
    }
  }

  /**
   * A steer given during the model's last step, when no step follows, is not read in that run and
   * not kept for the next: the run ends without it, so Lotuspad sends it as the next request.
   */
  @Example
  void aSteerDuringTheLastStepIsLeftForTheNextRequest() {
    var seen = new ArrayList<List<String>>();
    var steered = new java.util.concurrent.atomic.AtomicBoolean();
    var holder = new java.util.concurrent.atomic.AtomicReference<Agents>();
    try (var agents =
        new Agents(
            root,
            reading(
                seen,
                3,
                () ->
                    steered.set(holder.get().steer("s1", "steer-1", "Say PERIWINKLE at the end"))),
            AgentOptions.DEFAULT,
            userFolder)) {
      holder.set(agents);
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Read the greeting", Session.Mode.ASK, events::add);
      assertThat(steered).isTrue();
      assertThat(events).noneMatch(e -> e instanceof AgentEvent.Steered);
      assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
      var session =
          Session.start("s1", Session.Mode.ASK)
              .ask("Read the greeting")
              .steer("Say PERIWINKLE at the end");
      var end =
          Session.end(
              fold(events.subList(0, events.size() - 1), session),
              (AgentEvent.Finished) events.getLast());
      assertThat(end.requests()).containsExactly("Say PERIWINKLE at the end");

      var next = new ArrayList<AgentEvent>();
      seen.clear();
      agents.run("s1", "Go on", Session.Mode.ASK, next::add);
      assertThat(seen)
          .allSatisfy(user -> assertThat(user).doesNotContain("Say PERIWINKLE at the end"));
    }
  }

  /** An MCP server's tools reach the agent: asked about in Ask mode, run in Auto mode. */
  @Example
  void anMcpServersToolsReachTheAgent() throws Exception {
    var script = Path.of(getClass().getResource("/fake_mcp.py").toURI());
    var calls = new AtomicInteger();
    Model model =
        new Model() {
          @Override
          public Flux<ChatResponse> stream(
              List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            if (calls.incrementAndGet() == 1) {
              assertThat(tools).extracting(ToolSchema::getName).contains("shout");
              var call =
                  ToolUseBlock.builder()
                      .id("call_1")
                      .name("shout")
                      .input(Map.of("text", "hello"))
                      .content("{\"text\":\"hello\"}")
                      .build();
              return Flux.just(response(call));
            }
            return Flux.just(response(TextBlock.builder().text("Shouted.").build()));
          }

          @Override
          public String getModelName() {
            return "scripted";
          }
        };
    try (var agents = new Agents(root, model, AgentOptions.DEFAULT, userFolder)) {
      var problems =
          agents.connect(
              List.of(
                  new lotus.agent.McpServers.Server(
                      "fake",
                      lotus.agent.McpServers.Kind.STDIO,
                      "python3",
                      List.of(script.toString()),
                      Map.of(),
                      "",
                      Map.of()),
                  new lotus.agent.McpServers.Server(
                      "missing",
                      lotus.agent.McpServers.Kind.STDIO,
                      "/no/such/server",
                      List.of(),
                      Map.of(),
                      "",
                      Map.of())),
              Map.of());
      assertThat(problems).hasSize(1).first().asString().startsWith("missing:");
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Shout hello", Session.Mode.AUTO, events::add);
      assertThat(events)
          .anyMatch(e -> e instanceof AgentEvent.ToolResult r && r.output().contains("HELLO"));
    }
  }

  /**
   * A subagent does a piece of work in its own conversation and answers; the session hears it as a
   * sub-agent on the session's model, its tool calls inside it, and in Ask mode it reads unasked
   * and asks the user before an edit.
   */
  @Example
  void aSubagentWorksAndAnswers() throws Exception {
    Files.createDirectories(userFolder.resolve("agents"));
    Files.writeString(
        userFolder.resolve("agents/reviewer.md"),
        "---\ndescription: Reviews code\ntools: read_file, edit_file\n---\nReview carefully.\n");
    var mainCalls = new AtomicInteger();
    var subCalls = new AtomicInteger();
    Model model =
        new Model() {
          @Override
          public Flux<ChatResponse> stream(
              List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            boolean sub =
                messages.stream()
                    .anyMatch(m ->
                        m.getTextContent() != null
                            && m.getTextContent().contains("You are reviewer"));
            if (sub) {
              return switch (subCalls.incrementAndGet()) {
                case 1 ->
                    Flux.just(
                        response(
                            ToolUseBlock.builder()
                                .id("r1")
                                .name("read_file")
                                .input(Map.of("path", "Greeting.java"))
                                .content("{\"path\":\"Greeting.java\"}")
                                .build()));
                case 2 ->
                    Flux.just(
                        response(
                            ToolUseBlock.builder()
                                .id("e1")
                                .name("edit_file")
                                .input(
                                    Map.of(
                                        "path",
                                        "Greeting.java",
                                        "old_string",
                                        "old",
                                        "new_string",
                                        "new"))
                                .content("{}")
                                .build()));
                default ->
                    Flux.just(
                        response(TextBlock.builder().text("Found \"old\" on line 2.").build()));
              };
            }
            if (mainCalls.incrementAndGet() == 1) {
              assertThat(
                      messages.stream()
                          .anyMatch(m ->
                              m.getTextContent() != null
                                  && m.getTextContent().contains("reviewer: Reviews code")))
                  .isTrue();
              return Flux.just(
                  response(
                      ToolUseBlock.builder()
                          .id("t1")
                          .name("task")
                          .input(Map.of("agent", "reviewer", "prompt", "Review Greeting.java"))
                          .content("{\"agent\":\"reviewer\",\"prompt\":\"Review Greeting.java\"}")
                          .build()));
            }
            return Flux.just(response(TextBlock.builder().text("The reviewer is done.").build()));
          }

          @Override
          public String getModelName() {
            return "scripted";
          }
        };
    try (var agents = new Agents(root, model, AgentOptions.DEFAULT, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Have it reviewed", Session.Mode.ASK, events::add);
      // its edit is asked about as the main agent's would be: the run pauses with the task call
      // open
      assertThat(events.getLast())
          .isInstanceOfSatisfying(
              AgentEvent.Within.class,
              w -> {
                assertThat(w.agent()).isEqualTo("task-1");
                assertThat(w.event())
                    .isInstanceOfSatisfying(
                        AgentEvent.Approval.class,
                        ap -> assertThat(ap.calls()).containsExactly("e1"));
              });
      agents.answer("s1", Map.of("e1", false), Session.Mode.ASK, events::add);
      assertThat(events)
          .contains(
              new AgentEvent.SubAgent(
                  "task-1",
                  "reviewer",
                  "reviewer",
                  "Review Greeting.java",
                  "scripted",
                  Session.AgentState.RUNNING,
                  ""));
      assertThat(events)
          .anyMatch(e ->
              e instanceof AgentEvent.Within(var id, AgentEvent.ToolCall c)
                  && id.equals("task-1")
                  && c.name().equals("read_file"));
      assertThat(events)
          .anyMatch(e ->
              e instanceof AgentEvent.Within(var id, AgentEvent.Text t)
                  && t.delta().contains("Found \"old\""));
      assertThat(events).contains(AgentEvent.SubAgent.state("task-1", Session.AgentState.DONE));
      assertThat(events)
          .noneMatch(e -> e instanceof AgentEvent.ToolCall c && c.name().equals("task"));
      var session = Session.start("s1", Session.Mode.ASK);
      for (var e : events) {
        session = Session.apply(session, e);
      }
      assertThat(session.agents())
          .singleElement()
          .satisfies(a -> {
            assertThat(a.model()).isEqualTo("scripted");
            assertThat(a.state()).isEqualTo(Session.AgentState.DONE);
          });
      assertThat(events)
          .noneMatch(e -> e instanceof AgentEvent.Approval); // the main agent asked nothing
      assertThat(Files.readString(root.resolve("Greeting.java")))
          .contains("old"); // the user said no
      assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    }
  }

  /**
   * A subagent whose definition names a model runs on the model of that name the factory makes, and
   * the session hears that name; one the factory cannot make fails as the tool's answer, the
   * session going on.
   */
  @Example
  void aSubagentRunsOnItsOwnModel() throws Exception {
    Files.createDirectories(userFolder.resolve("agents"));
    Files.writeString(
        userFolder.resolve("agents/scout.md"),
        "---\ndescription: Looks around\nmodel: small-1\n---\nLook.\n");
    Files.writeString(
        userFolder.resolve("agents/ghost.md"),
        "---\ndescription: Haunts\nmodel: no-such\n---\nBoo.\n");
    var asked = new java.util.concurrent.CopyOnWriteArrayList<String>();
    var mainCalls = new AtomicInteger();
    Model main =
        new Model() {
          @Override
          public Flux<ChatResponse> stream(
              List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            return switch (mainCalls.incrementAndGet()) {
              case 1 ->
                  Flux.just(
                      response(
                          ToolUseBlock.builder()
                              .id("t1")
                              .name("task")
                              .input(Map.of("agent", "scout", "prompt", "Look"))
                              .content("{\"agent\":\"scout\",\"prompt\":\"Look\"}")
                              .build()));
              case 2 ->
                  Flux.just(
                      response(
                          ToolUseBlock.builder()
                              .id("t2")
                              .name("task")
                              .input(Map.of("agent", "ghost", "prompt", "Boo"))
                              .content("{\"agent\":\"ghost\",\"prompt\":\"Boo\"}")
                              .build()));
              default -> Flux.just(response(TextBlock.builder().text("All done.").build()));
            };
          }

          @Override
          public String getModelName() {
            return "big-1";
          }
        };
    java.util.function.Function<String, Model> models =
        name -> {
          asked.add(name);
          if (!name.equals("small-1")) {
            throw new IllegalArgumentException("unknown model " + name);
          }
          return new Model() {
            @Override
            public Flux<ChatResponse> stream(
                List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
              return Flux.just(response(TextBlock.builder().text("Seen by " + name).build()));
            }

            @Override
            public String getModelName() {
              return name;
            }
          };
        };
    try (var agents = new Agents(root, main, models, AgentOptions.DEFAULT, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Send them", Session.Mode.ASK, events::add);
      assertThat(asked).containsExactly("small-1", "no-such");
      assertThat(events)
          .anyMatch(e ->
              e instanceof AgentEvent.SubAgent a
                  && a.name().equals("scout")
                  && a.model().equals("small-1")
                  && a.state() == Session.AgentState.RUNNING);
      assertThat(events)
          .anyMatch(e ->
              e instanceof AgentEvent.Within(var id, AgentEvent.Text t)
                  && t.delta().equals("Seen by small-1"));
      assertThat(events)
          .anyMatch(e ->
              e instanceof AgentEvent.SubAgent a
                  && a.name().equals("ghost")
                  && a.state() == Session.AgentState.FAILED
                  && a.error().contains("no-such"));
      assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
      assertThat(lotus.agent.EventOrder.violations(events)).isEmpty();
    }
  }

  /** A picture the request mentions reaches the model as an image, beside the text. */
  @Example
  void aMentionedPictureGoesAsAnImage() throws Exception {
    Files.write(root.resolve("mock.png"), new byte[] {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3});
    var seen = new ArrayList<io.agentscope.core.message.ContentBlock>();
    Model model =
        new Model() {
          @Override
          public Flux<ChatResponse> stream(
              List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            messages.forEach(m -> seen.addAll(m.getContent()));
            return Flux.just(response(TextBlock.builder().text("Seen.").build()));
          }

          @Override
          public String getModelName() {
            return "scripted";
          }
        };
    try (var agents = new Agents(root, model, AgentOptions.DEFAULT, userFolder)) {
      agents.run("s1", "Make it look like @mock.png and @missing.png", Session.Mode.ASK, e -> {});
    }
    assertThat(seen)
        .filteredOn(b -> b instanceof io.agentscope.core.message.ImageBlock)
        .hasSize(1)
        .first()
        .satisfies(b ->
            assertThat(((io.agentscope.core.message.ImageBlock) b).getSource())
                .isInstanceOfSatisfying(
                    io.agentscope.core.message.Base64Source.class,
                    s -> assertThat(s.getMediaType()).isEqualTo("image/png")));
  }

  /** An edit rule lets the agent edit that file without asking, set on the running agent. */
  @Example
  void anEditRuleLetsTheEditRunWithoutAsking() throws IOException {
    try (var agents =
        new Agents(
            root, scripted("Greeting.java", "old", "new"), AgentOptions.DEFAULT, userFolder)) {
      assertThat(agents.retune(AgentOptions.DEFAULT.allow(List.of("edit:Greeting.java")))).isTrue();
      assertThat(agents.retune(new AgentOptions(5, List.of(), true))).isFalse(); // steps are fixed
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Say new", Session.Mode.ASK, events::add);
      assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval);
      assertThat(Files.readString(root.resolve("Greeting.java"))).contains("\"new\"");
    }
  }

  /** After the model forgets a session (a rewind), its edits are still reported. */
  @Example
  void aForgottenSessionStillReportsItsEdits() throws IOException {
    try (var agents =
        new Agents(
            root, scripted("Greeting.java", "old", "new"), AgentOptions.DEFAULT, userFolder)) {
      agents.forget("s1");
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Say new", Session.Mode.ACCEPT_EDITS, events::add);
      assertThat(events)
          .anyMatch(e -> e instanceof AgentEvent.FileChanged f && f.path().equals("Greeting.java"));
    }
  }

  /** The agent's plan reaches the session as it sets it, in every mode, without asking. */
  @Example
  void thePlanReachesTheSession() {
    var calls = new AtomicInteger();
    Model model =
        new Model() {
          @Override
          public Flux<ChatResponse> stream(
              List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            if (calls.incrementAndGet() == 1) {
              var todos = "[~] Read the code\n[ ] Fix it";
              var call =
                  ToolUseBlock.builder()
                      .id("call_1")
                      .name("todo_write")
                      .input(Map.of("todos", todos))
                      .content("{\"todos\":\"[~] Read the code\\n[ ] Fix it\"}")
                      .build();
              return Flux.just(response(call));
            }
            return Flux.just(response(TextBlock.builder().text("Planned.").build()));
          }

          @Override
          public String getModelName() {
            return "scripted";
          }
        };
    try (var agents = new Agents(root, model, AgentOptions.DEFAULT, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Fix it", Session.Mode.PLAN, events::add);
      assertThat(events)
          .contains(
              new AgentEvent.Todos(
                  List.of(
                      new lotus.agent.Todo("Read the code", lotus.agent.Todo.State.ACTIVE),
                      new lotus.agent.Todo("Fix it", lotus.agent.Todo.State.PENDING))));
      assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval);
    }
  }

  @Example
  void aDeniedEditLeavesTheFileAlone() throws IOException {
    try (var agents =
        new Agents(
            root, scripted("Greeting.java", "old", "new"), AgentOptions.DEFAULT, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Say new", Session.Mode.ASK, events::add);
      agents.answer("s1", Map.of("call_1", false), Session.Mode.ASK, events::add);
      var s = fold(events, Session.start("s1", Session.Mode.ASK).ask("Say new"));
      assertThat(s.items())
          .anySatisfy(i ->
              assertThat(i)
                  .isInstanceOfSatisfying(
                      Session.Tool.class,
                      t -> assertThat(t.state()).isEqualTo(Session.ToolState.DENIED)));
      assertThat(s.changes()).isEmpty();
      assertThat(Files.readString(root.resolve("Greeting.java"))).contains("old");
    }
  }

  @Example
  void acceptEditsModeEditsWithoutAsking() throws IOException {
    try (var agents =
        new Agents(
            root, scripted("Greeting.java", "old", "new"), AgentOptions.DEFAULT, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Say new", Session.Mode.ACCEPT_EDITS, events::add);
      assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval);
      assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
      assertThat(Files.readString(root.resolve("Greeting.java"))).contains("\"new\"");
    }
  }

  @Example
  void planModeChangesNothing() throws IOException {
    try (var agents =
        new Agents(
            root, scripted("Greeting.java", "old", "new"), AgentOptions.DEFAULT, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Say new", Session.Mode.PLAN, events::add);
      if (events.stream().anyMatch(e -> e instanceof AgentEvent.Approval)) {
        agents.answer("s1", Map.of(), Session.Mode.PLAN, events::add);
      }
      assertThat(Files.readString(root.resolve("Greeting.java"))).contains("old");
    }
  }

  @Example
  void toolsStayInsideTheFolder() {
    var tools = new ProjectTools(root);
    assertThat(tools.resolve("a/b.txt").startsWith(root)).isTrue();
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> tools.resolve("../outside.txt"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(Agents.pathOf("{\"path\":\"src/A.java\",\"content\":\"x\"}"))
        .isEqualTo("src/A.java");
    assertThat(Agents.unquote("\"Edited a\\nb\"")).isEqualTo("Edited a\nb");
  }

  @Example
  void thePathInACardHeaderIsReadLikeTheToolReadsIt() {
    assertThat(Agents.pathOf("{\"path\":\"a.txt\",\"path\":\"b.txt\"}")).isEqualTo("b.txt");
    assertThat(Agents.pathOf("{\"x\":{\"path\":\"nested\"},\"path\":\"top\"}")).isEqualTo("top");
    assertThat(Agents.pathOf("{\"x\":{\"path\":\"nested\"}}")).isEmpty();
    assertThat(Agents.pathOf("{\"p\\u0061th\":\"dir\\/f\\u00e9.txt\"}")).isEqualTo("dir/fé.txt");
    assertThat(Agents.pathOf("{\"path\":\"C:\\\\x\\\\y\"}")).isEqualTo("C:\\x\\y");
    assertThat(Agents.pathOf("{\"path\":\"a\"")).isEmpty();
    assertThat(Agents.pathOf("")).isEmpty();
  }

  /** A model that runs one command, then says it is done. */
  static Model runs(String command) {
    var calls = new AtomicInteger();
    return new Model() {
      @Override
      public Flux<ChatResponse> stream(
          List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        if (calls.incrementAndGet() == 1) {
          var run =
              ToolUseBlock.builder()
                  .id("call_1")
                  .name("execute")
                  .input(Map.of("command", command))
                  .content("{\"command\":\"" + command + "\"}")
                  .build();
          return Flux.just(response(run));
        }
        return Flux.just(response(TextBlock.builder().text("Ran it.").build()));
      }

      @Override
      public String getModelName() {
        return "scripted";
      }
    };
  }

  @Example
  void anAllowedCommandRunsWithoutAskingAndOthersAsk() {
    var options = new AgentOptions(20, List.of("echo *"), true);
    try (var agents = new Agents(root, runs("echo hello"), options, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Say hello", Session.Mode.ASK, events::add);
      assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval);
      assertThat(events)
          .anySatisfy(e ->
              assertThat(e)
                  .isInstanceOfSatisfying(
                      AgentEvent.ToolResult.class, r -> assertThat(r.output()).contains("hello")));
    }
    try (var agents = new Agents(root, runs("echo hello && touch x"), options, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run(
          "s2", "Say hello", Session.Mode.ASK, events::add); // s1's conversation is remembered
      assertThat(events).anyMatch(e -> e instanceof AgentEvent.Approval);
    }
  }

  /** A model that fetches one page, then says it is done. */
  static Model fetches(String url) {
    var calls = new AtomicInteger();
    return new Model() {
      @Override
      public Flux<ChatResponse> stream(
          List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        if (calls.incrementAndGet() == 1) {
          var fetch =
              ToolUseBlock.builder()
                  .id("call_1")
                  .name("web_fetch")
                  .input(Map.of("url", url))
                  .content("{\"url\":\"" + url + "\"}")
                  .build();
          return Flux.just(response(fetch));
        }
        return Flux.just(response(TextBlock.builder().text("Read it.").build()));
      }

      @Override
      public String getModelName() {
        return "scripted";
      }
    };
  }

  /** How many sessions {@link #fetchIn} started: each is a conversation of its own. */
  private final AtomicInteger fetched = new AtomicInteger();

  /**
   * Runs the scripted fetch in {@code mode} and returns what the agent reported; {@link #hits}
   * counts the requests made.
   */
  private List<AgentEvent> fetchIn(Session.Mode mode, AgentOptions options) throws IOException {
    var events = new ArrayList<AgentEvent>();
    try (var agents = new Agents(root, fetches(pageUrl()), options, userFolder)) {
      agents.run(
          "fetch-" + fetched.incrementAndGet(),
          "Read the page",
          mode,
          events::add); // a new conversation
    }
    return events;
  }

  @Example
  void askModePausesForAFetchAndRunsItOnlyWhenAllowed() throws IOException {
    var events = new ArrayList<AgentEvent>();
    try (var agents = new Agents(root, fetches(pageUrl()), AgentOptions.DEFAULT, userFolder)) {
      agents.run("s1", "Read the page", Session.Mode.ASK, events::add);
      var s = fold(events, Session.start("s1", Session.Mode.ASK).ask("Read the page"));
      assertThat(s.phase()).isEqualTo(Session.Phase.ASKING);
      assertThat(s.asking()).extracting(Session.Tool::name).containsExactly("web_fetch");
      assertThat(hits).hasValue(0);

      var more = new ArrayList<AgentEvent>();
      agents.answer("s1", Map.of("call_1", true), Session.Mode.ASK, more::add);
      assertThat(hits).hasValue(1);
      assertThat(more)
          .anySatisfy(e ->
              assertThat(e)
                  .isInstanceOfSatisfying(
                      AgentEvent.ToolResult.class,
                      r ->
                          assertThat(r.output()).contains("Status: 200").contains("fetched page")));
    }
  }

  @Example
  void aDeniedFetchSendsNothing() throws IOException {
    var events = new ArrayList<AgentEvent>();
    try (var agents = new Agents(root, fetches(pageUrl()), AgentOptions.DEFAULT, userFolder)) {
      agents.run("s1", "Read the page", Session.Mode.ASK, events::add);
      agents.answer("s1", Map.of("call_1", false), Session.Mode.ASK, events::add);
    }
    assertThat(hits).hasValue(0);
    assertThat(events)
        .anySatisfy(e ->
            assertThat(e)
                .isInstanceOfSatisfying(
                    AgentEvent.ToolResult.class,
                    r -> assertThat(r.outcome()).isEqualTo(AgentEvent.Outcome.DENIED)));
  }

  @Example
  void acceptEditsModeStillAsksBeforeAFetch() throws IOException {
    var events = fetchIn(Session.Mode.ACCEPT_EDITS, AgentOptions.DEFAULT);
    assertThat(events).anyMatch(e -> e instanceof AgentEvent.Approval);
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.Finished);
    assertThat(hits).hasValue(0);
  }

  @Example
  void planModeRefusesAFetchWithoutAsking() throws IOException {
    var events = fetchIn(Session.Mode.PLAN, AgentOptions.DEFAULT);
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval);
    assertThat(events)
        .anySatisfy(e ->
            assertThat(e)
                .isInstanceOfSatisfying(
                    AgentEvent.ToolResult.class,
                    r -> assertThat(r.outcome()).isEqualTo(AgentEvent.Outcome.DENIED)));
    assertThat(hits).hasValue(0);
  }

  @Example
  void autoModeFetchesWithoutAsking() throws IOException {
    var events = fetchIn(Session.Mode.AUTO, AgentOptions.DEFAULT);
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval);
    assertThat(hits).hasValue(1);
    assertThat(events)
        .anySatisfy(e ->
            assertThat(e)
                .isInstanceOfSatisfying(
                    AgentEvent.ToolResult.class,
                    r -> assertThat(r.output()).contains("fetched page")));
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
  }

  /**
   * "Commands that run without asking" is for shell commands: whatever it lists, a URL still waits
   * for the user.
   */
  @Example
  void theCommandListNeverLetsAFetchRunUnasked() throws IOException {
    var everything = new AgentOptions(20, List.of("*", "web_fetch *", "http*", "curl *"), true);
    for (var mode : List.of(Session.Mode.ASK, Session.Mode.ACCEPT_EDITS)) {
      var events = fetchIn(mode, everything);
      assertThat(events).as(mode.name()).anyMatch(e -> e instanceof AgentEvent.Approval);
    }
    assertThat(hits).hasValue(0);
  }

  private static String outcomeOf(List<AgentEvent> events) {
    if (events.stream().anyMatch(e -> e instanceof AgentEvent.Approval)) {
      return "asks";
    }
    return events.stream()
            .anyMatch(e ->
                e instanceof AgentEvent.ToolResult r && r.outcome() == AgentEvent.Outcome.DENIED)
        ? "refused"
        : "runs";
  }

  /** With no command list, a fetch is treated as {@code execute} is in every mode. */
  @Example
  void aFetchIsTreatedLikeExecuteInEveryMode() throws IOException {
    var seen = new java.util.LinkedHashMap<Session.Mode, String>();
    for (var mode : Session.Mode.values()) {
      var command = new ArrayList<AgentEvent>();
      try (var agents = new Agents(root, runs("echo hello"), AgentOptions.DEFAULT, userFolder)) {
        agents.run("command-" + mode, "Say hello", mode, command::add);
      }
      var fetch = fetchIn(mode, AgentOptions.DEFAULT);
      assertThat(outcomeOf(fetch)).as(mode.name()).isEqualTo(outcomeOf(command));
      seen.put(mode, outcomeOf(fetch));
      pages.stop(0);
    }
    assertThat(seen)
        .containsExactly(
            Map.entry(Session.Mode.ASK, "asks"),
            Map.entry(Session.Mode.ACCEPT_EDITS, "asks"),
            Map.entry(Session.Mode.PLAN, "refused"),
            Map.entry(Session.Mode.AUTO, "runs"));
  }

  @Example
  void theBasePromptNamesWebFetchForPagesTheUserPointsTo() {
    assertThat(Agents.basePrompt(root)).contains("web_fetch").contains("the user points to");
  }

  @Example
  void theFoldersAgentsMdJoinsTheInstructionsWhenAsked() throws IOException {
    Files.writeString(root.resolve("AGENTS.md"), "Always run mvn verify.");
    assertThat(Agents.prompt(root, userFolder, AgentOptions.DEFAULT))
        .contains("Always run mvn verify.");
    assertThat(Agents.prompt(root, userFolder, new AgentOptions(60, List.of(), false)))
        .doesNotContain("Always run mvn verify.");
  }

  @Example
  void onlyClaudeMdIsReadWhenThereIsNoAgentsMd() throws IOException {
    Files.writeString(root.resolve("CLAUDE.md"), "Write tests first.");
    var prompt = Agents.prompt(root, userFolder, AgentOptions.DEFAULT);
    assertThat(prompt).contains("from CLAUDE.md:").contains("Write tests first.");
  }

  @Example
  void agentsMdWinsOverClaudeMd() throws IOException {
    Files.writeString(root.resolve("AGENTS.md"), "Use AGENTS rules.");
    Files.writeString(root.resolve("CLAUDE.md"), "Use CLAUDE rules.");
    var prompt = Agents.prompt(root, userFolder, AgentOptions.DEFAULT);
    assertThat(prompt)
        .contains("from AGENTS.md:")
        .contains("Use AGENTS rules.")
        .doesNotContain("Use CLAUDE rules.")
        .doesNotContain("CLAUDE.md");
  }

  @Example
  void theUsersRulesComeBeforeTheProjectsRules() throws IOException {
    Files.writeString(userFolder.resolve("AGENTS.md"), "USER RULE");
    Files.writeString(root.resolve("CLAUDE.md"), "PROJECT RULE");
    var prompt = Agents.prompt(root, userFolder, AgentOptions.DEFAULT);
    assertThat(prompt).contains("USER RULE").contains("PROJECT RULE");
    assertThat(prompt.indexOf("USER RULE")).isLessThan(prompt.indexOf("PROJECT RULE"));
  }

  @Example
  void aLongFileIsCutAfterAWholeLineAndSaysWhereTheRestIs() throws IOException {
    Files.writeString(root.resolve("AGENTS.md"), "rule\n".repeat(10_000));
    var prompt = Agents.prompt(root, userFolder, AgentOptions.DEFAULT);
    var rules = prompt.substring(Agents.basePrompt(root, AgentOptions.DEFAULT).length());
    assertThat(rules.length()).isLessThan(Agents.MAX_RULES + 200);
    assertThat(rules)
        .contains(
            "rule\n\n[Cut: lines 1-6400 of 10000 shown. Read the rest with read_file, path"
                + " AGENTS.md, offset 6401.]");
  }

  @Example
  void aFileWithinTheBudgetIsWholeAndSaysNothingMore() throws IOException {
    Files.writeString(root.resolve("AGENTS.md"), "rule\n".repeat(100));
    assertThat(Agents.prompt(root, userFolder, AgentOptions.DEFAULT))
        .endsWith("rule\n".repeat(100))
        .doesNotContain("[Cut");
  }

  /**
   * Every tool of ours sends plain text, so what the card shows is the text, even one in quotes.
   */
  @Example
  void aQuotedOutputOfOurToolsIsShownAsItIs() throws IOException {
    assertThat(Agents.PLAIN)
        .contains(
            "read_file", "grep_files", "execute", "web_fetch", "skill", "task", "start_background");
    Files.writeString(root.resolve("q.txt"), "\"quoted\"");
    var calls = new AtomicInteger();
    Model model =
        new Model() {
          @Override
          public Flux<ChatResponse> stream(
              List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            if (calls.incrementAndGet() == 1) {
              return Flux.just(
                  response(
                      ToolUseBlock.builder()
                          .id("call_1")
                          .name("list_files")
                          .input(Map.of("path", "."))
                          .content("{\"path\":\".\"}")
                          .build()));
            }
            return Flux.just(response(TextBlock.builder().text("Listed.").build()));
          }

          @Override
          public String getModelName() {
            return "scripted";
          }
        };
    Files.delete(root.resolve("Greeting.java"));
    Files.move(root.resolve("q.txt"), root.resolve("\"q\""));
    try (var agents = new Agents(root, model, AgentOptions.DEFAULT, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "List", Session.Mode.ASK, events::add);
      assertThat(events)
          .contains(new AgentEvent.ToolResult("call_1", "\"q\"", AgentEvent.Outcome.DONE));
    }
  }

  /** A tool's text reaches the model as it is: no quotes around it, no escaped line breaks. */
  @Example
  void aToolsTextIsNotAJsonString() {
    var block = new PlainText().convert("line \"one\"\nline two", String.class);
    assertThat(((io.agentscope.core.message.TextBlock) block.getOutput().get(0)).getText())
        .isEqualTo("line \"one\"\nline two");
  }

  @Example
  void generativeUiIsToldUnlessTurnedOff() {
    assertThat(Agents.prompt(root, userFolder, AgentOptions.DEFAULT)).contains("a2ui");
    assertThat(Agents.prompt(root, userFolder, AgentOptions.DEFAULT.generativeUi(false)))
        .doesNotContain("a2ui");
  }

  @Example
  void withTheOptionOffNothingIsRead() throws IOException {
    Files.writeString(userFolder.resolve("AGENTS.md"), "USER RULE");
    Files.writeString(root.resolve("AGENTS.md"), "PROJECT RULE");
    var off = new AgentOptions(60, List.of(), false);
    assertThat(Agents.prompt(root, userFolder, off)).isEqualTo(Agents.basePrompt(root, off));
  }

  @Example
  void noFilesGivesExactlyTheBasePrompt() {
    assertThat(Agents.prompt(root, userFolder, AgentOptions.DEFAULT))
        .isEqualTo(Agents.basePrompt(root, AgentOptions.DEFAULT));
  }

  @Example
  void anEmptyFileAddsNothing() throws IOException {
    Files.writeString(root.resolve("AGENTS.md"), "  \n");
    assertThat(Agents.prompt(root, userFolder, AgentOptions.DEFAULT))
        .isEqualTo(Agents.basePrompt(root, AgentOptions.DEFAULT));
  }

  @Property
  void theBasePromptIsAlwaysAPrefixOfTheAssembledPrompt(
      @ForAll String base, @ForAll List<String> texts) {
    var sections = texts.stream().map(t -> new Agents.Section("Heading:", t)).toList();
    assertThat(Agents.assemble(base, sections)).startsWith(base);
  }

  @Property
  void withNoSectionsTheAssembledPromptIsTheBase(@ForAll String base) {
    assertThat(Agents.assemble(base, List.of())).isEqualTo(base);
  }

  /**
   * The context view: what the agent puts in front of every request, measured from what it really
   * sends.
   */
  @net.jqwik.api.Example
  void itListsWhatEveryRequestCarries() throws Exception {
    Files.writeString(root.resolve("AGENTS.md"), "Use tabs.\n");
    Files.writeString(userFolder.resolve("AGENTS.md"), "Answer briefly.\n");
    Files.createDirectories(userFolder.resolve("skills/pdf"));
    Files.writeString(
        userFolder.resolve("skills/pdf/SKILL.md"),
        "---\nname: pdf\ndescription: Fill PDF forms\n---\nUse pdftk.\n");
    try (var agents =
        new Agents(
            root, scripted("Greeting.java", "old", "new"), AgentOptions.DEFAULT, userFolder)) {
      var c = agents.carried("cached");
      assertThat(c.caching()).isEqualTo("cached");
      var kinds = c.groups().stream().map(lotus.agent.Context.Group::kind).toList();
      assertThat(kinds)
          .contains(
              lotus.agent.Context.Kind.SYSTEM,
              lotus.agent.Context.Kind.INSTRUCTIONS,
              lotus.agent.Context.Kind.SKILL,
              lotus.agent.Context.Kind.TOOL);
      assertThat(c.parts())
          .filteredOn(p ->
              p.kind() == lotus.agent.Context.Kind.INSTRUCTIONS
                  && p.sent() == lotus.agent.Context.Sent.EVERY)
          .extracting(lotus.agent.Context.Part::name)
          .containsExactly("AGENTS.md", "AGENTS.md");
      assertThat(c.parts())
          .filteredOn(p -> p.kind() == lotus.agent.Context.Kind.TOOL)
          .extracting(lotus.agent.Context.Part::name)
          .contains("read_file", "edit_file", "skill", "task");
      assertThat(c.parts())
          .filteredOn(p -> p.name().equals("pdf"))
          .singleElement()
          .satisfies(p -> assertThat(p.sent()).isEqualTo(lotus.agent.Context.Sent.ON_USE));
      assertThat(c.parts())
          .filteredOn(p -> p.sent() == lotus.agent.Context.Sent.EVERY)
          .allMatch(p -> p.chars() > 0);
      assertThat(c.partial()).isFalse();
    }
  }
}
