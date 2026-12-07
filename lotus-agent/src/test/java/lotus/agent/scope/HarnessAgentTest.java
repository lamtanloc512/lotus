package lotus.agent.scope;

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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import reactor.core.publisher.Flux;

/** The main agent on AgentScope's harness: what it sends the model, and what it leaves on disk. */
class HarnessAgentTest {

  private Path root;
  private Path userFolder;

  @BeforeTry
  void folders() throws IOException {
    root = Files.createTempDirectory("lotus-harness").toRealPath();
    userFolder = Files.createTempDirectory("lotus-harness-settings").toRealPath();
    Files.writeString(
        root.resolve("Greeting.java"), "class Greeting {\n    String text = \"old\";\n}\n");
  }

  @AfterTry
  void clean() throws IOException {
    for (var folder : List.of(root, userFolder)) {
      try (var walk = Files.walk(folder)) {
        walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /** One model call as the agent made it: its messages and the names of the tools offered. */
  record Call(List<Msg> messages, List<String> tools) {}

  /** A model that reads a file at its first call of each run, then answers; it keeps every call. */
  static Model reading(List<Call> calls) {
    var n = new AtomicInteger();
    return new Model() {
      @Override
      public Flux<ChatResponse> stream(
          List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        calls.add(
            new Call(
                List.copyOf(messages), tools.stream().map(ToolSchema::getName).sorted().toList()));
        boolean answered = messages.getLast().getRole() == MsgRole.TOOL;
        if (!answered) {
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

  private static List<Path> files(Path folder) throws IOException {
    try (var walk = Files.walk(folder)) {
      return walk.filter(Files::isRegularFile).map(folder::relativize).sorted().toList();
    }
  }

  @Example
  void theModelIsOfferedOurToolsAndOurPromptAlone() {
    var calls = new CopyOnWriteArrayList<Call>();
    try (var agents = new Agents(root, reading(calls), AgentOptions.DEFAULT, userFolder)) {
      agents.run("s1", "Read it", Session.Mode.AUTO, e -> {});
    }
    assertThat(calls).hasSize(2);
    assertThat(calls.getFirst().tools())
        .containsExactlyInAnyOrder(
            "read_file",
            "list_files",
            "glob_files",
            "grep_files",
            "write_file",
            "edit_file",
            "multi_edit",
            "execute",
            "todo_write",
            "diagnostics",
            "start_background",
            "read_background",
            "stop_background",
            "web_fetch",
            "skill",
            "task");
    var system = calls.getFirst().messages().getFirst();
    assertThat(system.getRole()).isEqualTo(MsgRole.SYSTEM);
    assertThat(system.getTextContent())
        .startsWith(Agents.basePrompt(root))
        .contains("with the full updated plan before sending your final answer")
        .contains("unfinished steps open")
        .doesNotContain("## Workspace")
        .doesNotContain("AgentStateStore")
        .doesNotContain("memory_");
  }

  @Example
  void aRunLeavesNothingInTheProjectAndOnlyTheConversationInTheSettingsFolder() throws IOException {
    var calls = new CopyOnWriteArrayList<Call>();
    var before = files(root);
    try (var agents = new Agents(root, reading(calls), AgentOptions.DEFAULT, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Read it", Session.Mode.AUTO, events::add);
      agents.run("s1", "Again", Session.Mode.AUTO, events::add);
      assertThat(events)
          .filteredOn(e -> e instanceof AgentEvent.Finished)
          .containsExactly(new AgentEvent.Finished("", false), new AgentEvent.Finished("", false));
    }
    assertThat(files(root)).isEqualTo(before);
    assertThat(files(userFolder))
        .allSatisfy(
            f -> assertThat(f.startsWith(Path.of("agent", "state"))).as(f.toString()).isTrue())
        .isNotEmpty();
  }

  /** The model's call {@code i} by the roles of its messages. */
  private static List<MsgRole> roles(List<Call> calls, int i) {
    return calls.get(i).messages().stream().map(Msg::getRole).toList();
  }

  private static final List<MsgRole> SECOND_RUN =
      List.of(
          MsgRole.SYSTEM,
          MsgRole.USER,
          MsgRole.ASSISTANT,
          MsgRole.TOOL,
          MsgRole.ASSISTANT,
          MsgRole.USER);

  /**
   * A new object on the same settings folder, as after a restart or a new model, has the whole
   * conversation.
   */
  @Example
  void anotherObjectOnTheSameSettingsFolderRemembersTheConversation() {
    var first = new CopyOnWriteArrayList<Call>();
    try (var agents = new Agents(root, reading(first), AgentOptions.DEFAULT, userFolder)) {
      agents.run("s1", "file-a", "Read it", java.util.Optional.empty(), Session.Mode.AUTO, e -> {});
    }
    var second = new CopyOnWriteArrayList<Call>();
    try (var agents = new Agents(root, reading(second), AgentOptions.DEFAULT, userFolder)) {
      agents.run(
          "s7",
          "file-a",
          "Again",
          java.util.Optional.of("REPLAYED Again"),
          Session.Mode.AUTO,
          e -> {});
    }
    assertThat(roles(second, 0)).isEqualTo(SECOND_RUN);
    var tool = second.getFirst().messages().get(3);
    assertThat(tool.getContent())
        .anySatisfy(
            b -> assertThat(b).isInstanceOf(io.agentscope.core.message.ToolResultBlock.class));
    assertThat(second.getFirst().messages().getLast().getTextContent()).isEqualTo("Again");
    assertThat(second.getFirst().messages())
        .noneMatch(m -> m.getTextContent().contains("REPLAYED"));
  }

  /** With nothing kept for the key, the replay goes in place of the request, and only once. */
  @Example
  void anUnknownKeyIsSentTheReplay() {
    var calls = new CopyOnWriteArrayList<Call>();
    try (var agents = new Agents(root, reading(calls), AgentOptions.DEFAULT, userFolder)) {
      agents.run(
          "s1",
          "old-file",
          "Again",
          java.util.Optional.of("REPLAYED Again"),
          Session.Mode.AUTO,
          e -> {});
    }
    assertThat(roles(calls, 0)).containsExactly(MsgRole.SYSTEM, MsgRole.USER);
    assertThat(calls.getFirst().messages().getLast().getTextContent()).isEqualTo("REPLAYED Again");
  }

  /** A forgotten conversation is not sent again, by this object or by one made after it. */
  @Example
  void aForgottenConversationStaysForgottenAfterARestart() {
    try (var agents =
        new Agents(root, reading(new CopyOnWriteArrayList<>()), AgentOptions.DEFAULT, userFolder)) {
      agents.run("s1", "file-a", "Read it", java.util.Optional.empty(), Session.Mode.AUTO, e -> {});
      agents.forget("s1", "file-a");
      assertThat(agents.remembers("file-a")).isFalse();
    }
    var calls = new CopyOnWriteArrayList<Call>();
    try (var agents = new Agents(root, reading(calls), AgentOptions.DEFAULT, userFolder)) {
      assertThat(agents.remembers("file-a")).isFalse();
      agents.run(
          "s1",
          "file-a",
          "Again",
          java.util.Optional.of("REPLAYED Again"),
          Session.Mode.AUTO,
          e -> {});
      assertThat(agents.remembers("file-a")).isTrue();
    }
    assertThat(roles(calls, 0)).containsExactly(MsgRole.SYSTEM, MsgRole.USER);
    assertThat(calls.getFirst().messages().getLast().getTextContent()).isEqualTo("REPLAYED Again");
  }

  /**
   * A session that was asking when Lotuspad quit takes a new request after the restart: the
   * unanswered call is refused, and the model reads that before the request.
   */
  @Example
  void aCallLeftUnansweredAtAQuitIsRefusedByTheNextRequest() {
    try (var agents =
        new Agents(root, AgentsTest.runs("echo hello"), AgentOptions.DEFAULT, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run(
          "s1", "file-a", "Say hello", java.util.Optional.empty(), Session.Mode.ASK, events::add);
      assertThat(events.getLast()).isInstanceOf(AgentEvent.Approval.class);
    }
    var calls = new CopyOnWriteArrayList<Call>();
    var events = new ArrayList<AgentEvent>();
    try (var agents = new Agents(root, reading(calls), AgentOptions.DEFAULT, userFolder)) {
      agents.run(
          "s1",
          "file-a",
          "Something else",
          java.util.Optional.empty(),
          Session.Mode.ASK,
          events::add);
    }
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    var first = calls.getFirst().messages();
    assertThat(first.stream().map(Msg::getRole).toList())
        .containsExactly(
            MsgRole.SYSTEM, MsgRole.USER, MsgRole.ASSISTANT, MsgRole.TOOL, MsgRole.USER);
    assertThat(toolText(first.get(3))).isEqualTo(Agents.UNANSWERED);
    assertThat(first.getLast().getTextContent()).isEqualTo("Something else");
  }

  /** A deleted session leaves nothing behind. */
  @Example
  void aDiscardedSessionLeavesNothing() throws IOException {
    try (var agents =
        new Agents(root, reading(new CopyOnWriteArrayList<>()), AgentOptions.DEFAULT, userFolder)) {
      agents.run("s1", "file-a", "Read it", java.util.Optional.empty(), Session.Mode.AUTO, e -> {});
      agents.forget("s1", "file-a");
      agents.run("s1", "file-a", "Again", java.util.Optional.empty(), Session.Mode.AUTO, e -> {});
      agents.run("s2", "file-b", "Other", java.util.Optional.empty(), Session.Mode.AUTO, e -> {});
    }
    Agents.discard(userFolder, "file-a");
    assertThat(Memories.of(userFolder).remembers("file-a")).isFalse();
    assertThat(Memories.of(userFolder).remembers("file-b")).isTrue();
    assertThat(files(userFolder)).noneMatch(f -> f.toString().contains("file-a"));
  }

  /**
   * A page of {@code lines} numbered lines, served on the loopback address while {@code body} runs.
   */
  private static void serving(int lines, java.util.function.Consumer<String> body)
      throws IOException {
    var text = new StringBuilder();
    for (int i = 1; i <= lines; i++) {
      text.append("page line ").append(i).append('\n');
    }
    var bytes = text.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    var server =
        com.sun.net.httpserver.HttpServer.create(
            new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/big",
        ex -> {
          ex.getResponseHeaders().add("Content-Type", "text/plain");
          ex.sendResponseHeaders(200, bytes.length);
          ex.getResponseBody().write(bytes);
          ex.close();
        });
    server.start();
    try {
      body.accept("http://127.0.0.1:" + server.getAddress().getPort() + "/big");
    } finally {
      server.stop(0);
    }
  }

  /** Fetches {@code url} whole, then reads the file the notice names, then answers. */
  static Model fetching(String url, List<Call> calls) {
    return new Model() {
      @Override
      public Flux<ChatResponse> stream(
          List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        calls.add(
            new Call(
                List.copyOf(messages), tools.stream().map(ToolSchema::getName).sorted().toList()));
        var last = messages.getLast();
        if (calls.size() == 1) {
          var fetch =
              ToolUseBlock.builder()
                  .id("call_fetch")
                  .name("web_fetch")
                  .input(Map.of("url", url, "max_chars", 100_000))
                  .content("{\"url\":\"" + url + "\",\"max_chars\":100000}")
                  .build();
          return Flux.just(new ChatResponse("r", List.of(fetch), null, null, null));
        }
        if (calls.size() == 2) {
          var m =
              java.util.regex.Pattern.compile("large_tool_results/[^`\\s]+")
                  .matcher(toolText(last));
          var path = m.find() ? m.group() : "missing";
          var read =
              ToolUseBlock.builder()
                  .id("call_read")
                  .name("read_file")
                  .input(Map.of("path", path))
                  .content("{\"path\":\"" + path + "\"}")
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

  private static String toolText(Msg msg) {
    var out = new StringBuilder();
    for (var b : msg.getContent()) {
      if (b instanceof io.agentscope.core.message.ToolResultBlock r) {
        for (var o : r.getOutput()) {
          if (o instanceof TextBlock t) {
            out.append(t.getText());
          }
        }
      }
    }
    return out.toString();
  }

  /**
   * A result over the limit reaches the model as its two ends and a path; read_file reads it by
   * that path from the workspace; the chat's card still has the whole output.
   */
  @Example
  void aLargeResultLeavesTheContextAndIsReadBack() throws IOException {
    var calls = new CopyOnWriteArrayList<Call>();
    var events = new ArrayList<AgentEvent>();
    serving(
        4_000,
        url -> {
          try (var agents =
              new Agents(root, fetching(url, calls), AgentOptions.DEFAULT, userFolder)) {
            agents.run("s1", "Fetch it", Session.Mode.AUTO, events::add);
          }
        });
    assertThat(calls).hasSize(3);
    var evicted = toolText(calls.get(1).messages().getLast());
    assertThat(evicted.length()).isLessThan(Harness.EVICT_AT / 4);
    assertThat(evicted)
        .contains(Harness.EVICTED + "/")
        .contains("page line 1\n")
        .contains("page line 4000");
    var read = toolText(calls.get(2).messages().getLast());
    assertThat(read).contains("page line 2000").doesNotStartWith("Error");
    assertThat(toolText(calls.get(2).messages().get(3))).isEqualTo(evicted);
    var card =
        events.stream()
            .filter(e -> e instanceof AgentEvent.ToolResult r && r.call().equals("call_fetch"))
            .map(e -> ((AgentEvent.ToolResult) e).output())
            .findFirst()
            .orElseThrow();
    assertThat(card).contains("page line 2000").hasSizeGreaterThan(Harness.EVICT_AT);
    var workspace = Agents.workspace(userFolder, root);
    assertThat(files(workspace))
        .anySatisfy(f -> assertThat(f.startsWith(Path.of(Harness.EVICTED))).isTrue());
    assertThat(files(root)).containsExactly(Path.of("Greeting.java"));
  }

  /**
   * A subagent is built as the main agent is: a large result it fetches reaches its model as the
   * two ends and a path, so many of them cannot fill its window, while the session's card keeps the
   * whole output.
   */
  @Example
  void aSubagentsLargeResultLeavesItsContext() throws IOException {
    Files.createDirectories(userFolder.resolve("agents"));
    Files.writeString(
        userFolder.resolve("agents/fetcher.md"),
        "---\ndescription: Fetches pages\n---\nFetch what you are told.\n");
    var sub = new CopyOnWriteArrayList<Call>();
    var main = new java.util.concurrent.atomic.AtomicInteger();
    var events = new ArrayList<AgentEvent>();
    serving(
        4_000,
        url -> {
          var inner = fetching(url, sub);
          Model model =
              new Model() {
                @Override
                public Flux<ChatResponse> stream(
                    List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                  if (messages.stream()
                      .anyMatch(m ->
                          m.getTextContent() != null
                              && m.getTextContent().contains("You are fetcher"))) {
                    return inner.stream(messages, tools, options);
                  }
                  var block =
                      main.incrementAndGet() == 1
                          ? ToolUseBlock.builder()
                              .id("t1")
                              .name("task")
                              .input(Map.of("agent", "fetcher", "prompt", "Fetch " + url))
                              .content("{\"agent\":\"fetcher\",\"prompt\":\"Fetch " + url + "\"}")
                              .build()
                          : TextBlock.builder().text("Done.").build();
                  return Flux.just(new ChatResponse("r", List.of(block), null, null, null));
                }

                @Override
                public String getModelName() {
                  return "scripted";
                }
              };
          try (var agents = new Agents(root, model, AgentOptions.DEFAULT, userFolder)) {
            agents.run("s1", "Have it fetched", Session.Mode.AUTO, events::add);
          }
        });
    assertThat(sub).hasSize(3);
    var evicted = toolText(sub.get(1).messages().getLast());
    assertThat(evicted.length()).isLessThan(Harness.EVICT_AT / 4);
    assertThat(evicted)
        .contains(Harness.EVICTED + "/")
        .contains("page line 1\n")
        .contains("page line 4000");
    assertThat(toolText(sub.get(2).messages().getLast()))
        .contains("page line 2000")
        .doesNotStartWith("Error");
    assertThat(events)
        .anyMatch(e ->
            e instanceof AgentEvent.Within(var _, AgentEvent.ToolResult r)
                && r.output().contains("page line 2000")
                && r.output().length() > Harness.EVICT_AT);
    assertThat(files(root)).containsExactly(Path.of("Greeting.java"));
  }

  /** read_file reaches the evicted results and nothing else outside the project. */
  @Example
  void readFileReachesTheEvictedResultsAlone() throws IOException {
    var tools = new ProjectTools(root);
    var workspace = userFolder.resolve("ws");
    tools.evictedTo(workspace);
    Files.createDirectories(workspace.resolve(Harness.EVICTED).resolve("lotus"));
    Files.writeString(workspace.resolve(Harness.EVICTED).resolve("lotus/x"), "kept\n");
    Files.writeString(workspace.resolve("secret"), "no\n");
    assertThat(tools.readFile(null, Harness.EVICTED + "/lotus/x", null, null)).contains("kept");
    assertThat(tools.readFile(null, "./" + Harness.EVICTED + "/lotus/x", null, null))
        .contains("kept");
    assertThat(tools.evicted(Harness.EVICTED + "/../secret")).isEmpty();
    assertThat(tools.evicted("Greeting.java")).isEmpty();
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> tools.readFile(null, Harness.EVICTED + "/../../../../secret", null, null))
        .isInstanceOf(IllegalArgumentException.class);
    Files.createDirectories(root.resolve(Harness.EVICTED));
    Files.writeString(root.resolve(Harness.EVICTED).resolve("mine"), "the project's own\n");
    assertThat(tools.readFile(null, Harness.EVICTED + "/mine", null, null))
        .contains("the project's own");
  }

  /**
   * A model of a 30,000-token window that reads a large file at each step until it has read {@code
   * reads}, then answers, counting four characters a token of each request; a call without tools
   * (the guard's summary) is answered with a summary. Keeps every call.
   */
  static Model filling(List<Call> calls, int reads) {
    var n = new AtomicInteger();
    return new Model() {
      @Override
      public Flux<ChatResponse> stream(
          List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        calls.add(
            new Call(
                List.copyOf(messages),
                tools == null
                    ? List.of()
                    : tools.stream().map(ToolSchema::getName).sorted().toList()));
        if (tools == null || tools.isEmpty()) {
          return Flux.just(
              new ChatResponse(
                  "s",
                  List.of(
                      TextBlock.builder()
                          .text(
                              "## SUMMARY\nRead Big.txt" + " several times (" + calls.size() + ").")
                          .build()),
                  null,
                  null,
                  null));
        }
        var usage =
            new io.agentscope.core.model.ChatUsage((int) (WindowGuard.chars(messages) / 4), 10, 0);
        if (n.get() < reads) {
          var read =
              ToolUseBlock.builder()
                  .id("call_" + n.incrementAndGet())
                  .name("read_file")
                  .input(Map.of("path", "Big.txt"))
                  .content("{\"path\":\"Big.txt\"}")
                  .build();
          return Flux.just(new ChatResponse("r", List.of(read), usage, null, null));
        }
        return Flux.just(
            new ChatResponse(
                "r", List.of(TextBlock.builder().text("Done.").build()), usage, null, null));
      }

      @Override
      public String getModelName() {
        return "scripted";
      }

      @Override
      public int getContextWindowSize() {
        return 30_000;
      }
    };
  }

  /**
   * A turn that outgrows the window is summed up before its next step, says so in the chat, and
   * goes on; nothing of memory is written.
   */
  @Example
  void aTurnThatOutgrowsTheWindowIsSummedUpAndSaysSo() throws IOException {
    Files.writeString(
        root.resolve("Big.txt"), "a line of the big file\n".repeat(1_100)); // about 6,000 tokens
    var calls = new CopyOnWriteArrayList<Call>();
    var events = new ArrayList<AgentEvent>();
    try (var agents = new Agents(root, filling(calls, 4), AgentOptions.DEFAULT, userFolder)) {
      agents.run("s1", "Read it all", Session.Mode.AUTO, events::add);
    }
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    assertThat(events)
        .filteredOn(e -> e instanceof AgentEvent.Note)
        .containsExactly(new AgentEvent.Note(Agents.GUARDED));
    var summary = calls.stream().filter(c -> c.tools().isEmpty()).toList();
    assertThat(summary).hasSize(1);
    assertThat(summary.getFirst().messages().getFirst().getTextContent())
        .contains("Context Extraction Assistant");
    var after = calls.get(calls.indexOf(summary.getFirst()) + 1).messages();
    assertThat(after)
        .anySatisfy(m -> assertThat(m.getTextContent()).contains("Read Big.txt several times"));
    assertThat(after.size())
        .isLessThan(calls.get(calls.indexOf(summary.getFirst()) - 1).messages().size());
    assertThat(files(userFolder))
        .allSatisfy(
            f -> assertThat(f.startsWith(Path.of("agent", "state"))).as(f.toString()).isTrue());
  }

  /**
   * Below the guard, a long turn is left whole: the summary is Lotuspad's to offer when the turn
   * ends.
   */
  @Example
  void aTurnBelowTheGuardIsLeftWhole() throws IOException {
    Files.writeString(root.resolve("Big.txt"), "a line of the big file\n".repeat(1_800));
    var calls = new CopyOnWriteArrayList<Call>();
    var events = new ArrayList<AgentEvent>();
    try (var agents = new Agents(root, filling(calls, 1), AgentOptions.DEFAULT, userFolder)) {
      agents.run("s1", "Read it once", Session.Mode.AUTO, events::add);
    }
    assertThat(calls).noneMatch(c -> c.tools().isEmpty());
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.Note);
  }

  @Example
  void aSecondRunOfTheSameObjectCarriesTheConversation() {
    var calls = new CopyOnWriteArrayList<Call>();
    try (var agents = new Agents(root, reading(calls), AgentOptions.DEFAULT, userFolder)) {
      agents.run("s1", "Read it", Session.Mode.AUTO, e -> {});
      agents.run("s1", "Again", Session.Mode.AUTO, e -> {});
    }
    assertThat(roles(calls, 2)).isEqualTo(SECOND_RUN);
  }

  /**
   * A model that plans two steps, marks one done and answers; told of the open step, it marks the
   * plan done when {@code heeds}, else answers again without touching it.
   */
  static Model planning(List<Call> calls, boolean heeds) {
    var n = new AtomicInteger();
    return new Model() {
      @Override
      public Flux<ChatResponse> stream(
          List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        calls.add(
            new Call(
                List.copyOf(messages), tools.stream().map(ToolSchema::getName).sorted().toList()));
        var last = messages.getLast();
        boolean reminded =
            last.getRole() == MsgRole.USER && last.getTextContent().contains("not marked done");
        boolean first = last.getRole() == MsgRole.USER && !reminded;
        if (first || (reminded && heeds)) {
          var todos =
              first
                  ? "[x] Read Greeting.java\\n[ ] Change the greeting"
                  : "[x] Read Greeting.java\\n[x] Change the greeting";
          var call =
              ToolUseBlock.builder()
                  .id("call_" + n.incrementAndGet())
                  .name("todo_write")
                  .input(Map.of("todos", todos.replace("\\n", "\n")))
                  .content("{\"todos\":\"" + todos + "\"}")
                  .build();
          return Flux.just(new ChatResponse("r", List.of(call), null, null, null));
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

  private static long reminders(List<Call> calls) {
    return calls.stream()
        .filter(c ->
            c.messages().getLast().getRole() == MsgRole.USER
                && c.messages().getLast().getTextContent().contains("not marked done"))
        .count();
  }

  /**
   * An answer given while the request's plan has open steps brings one reminder, and the updated
   * plan follows.
   */
  @Example
  void anAnswerWithStepsOpenBringsOneReminder() {
    var calls = new CopyOnWriteArrayList<Call>();
    var events = new ArrayList<AgentEvent>();
    try (var agents = new Agents(root, planning(calls, true), AgentOptions.DEFAULT, userFolder)) {
      agents.run("s1", "Change the greeting", Session.Mode.AUTO, events::add);
    }
    assertThat(reminders(calls)).isEqualTo(1);
    assertThat(
            calls.stream()
                .filter(c -> c.messages().getLast().getRole() == MsgRole.USER)
                .filter(c -> c.messages().getLast().getTextContent().contains("not marked done"))
                .findFirst()
                .orElseThrow()
                .messages()
                .getLast()
                .getTextContent())
        .contains("- Change the greeting")
        .doesNotContain("- Read Greeting.java");
    assertThat(events)
        .filteredOn(e -> e instanceof AgentEvent.Todos)
        .last()
        .isEqualTo(
            new AgentEvent.Todos(
                lotus.agent.Todo.parse("[x] Read Greeting.java\n[x] Change the greeting")));
    assertThat(events)
        .filteredOn(e -> e instanceof AgentEvent.Finished)
        .containsExactly(new AgentEvent.Finished("", false));
  }

  /**
   * A model that leaves the step open after the reminder is not reminded again; the next request
   * starts afresh.
   */
  @Example
  void theReminderComesOnceARequest() {
    var calls = new CopyOnWriteArrayList<Call>();
    try (var agents = new Agents(root, planning(calls, false), AgentOptions.DEFAULT, userFolder)) {
      agents.run("s1", "Change the greeting", Session.Mode.AUTO, e -> {});
      assertThat(reminders(calls)).isEqualTo(1);
      agents.run("s1", "Again", Session.Mode.AUTO, e -> {});
    }
    assertThat(reminders(calls)).isEqualTo(2);
  }

  /**
   * Options that turn the reminder off leave the open steps alone; turned on again on the same
   * agent, it comes back.
   */
  @Example
  void optionsTurnTheReminderOff() {
    var calls = new CopyOnWriteArrayList<Call>();
    try (var agents =
        new Agents(
            root, planning(calls, false), AgentOptions.DEFAULT.planReminder(false), userFolder)) {
      agents.run("s1", "Change the greeting", Session.Mode.AUTO, e -> {});
      assertThat(reminders(calls)).isZero();
      assertThat(agents.retune(AgentOptions.DEFAULT)).isTrue();
      agents.run("s1", "Again", Session.Mode.AUTO, e -> {});
    }
    assertThat(reminders(calls)).isEqualTo(1);
  }

  /** In plan mode the open steps are the answer: no reminder. */
  @Example
  void planModeIsNotReminded() {
    var calls = new CopyOnWriteArrayList<Call>();
    try (var agents = new Agents(root, planning(calls, true), AgentOptions.DEFAULT, userFolder)) {
      agents.run("s1", "Plan the change", Session.Mode.PLAN, e -> {});
    }
    assertThat(reminders(calls)).isZero();
  }
}
