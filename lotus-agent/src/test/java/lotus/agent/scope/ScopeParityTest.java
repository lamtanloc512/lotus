package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import lotus.agent.AgentEvent;
import lotus.agent.CellEdit;
import lotus.agent.FileChange;
import lotus.agent.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

/**
 * Lotuspad's own agent where it meets Claude Code: notebook cells edited through the same approval
 * and change path as any edit, and an OpenAI-compatible model's streamed reasoning shown as
 * thinking.
 */
class ScopeParityTest {

  private Path root;
  private Path userFolder;
  private HttpServer server;

  @BeforeEach
  void folders() throws IOException {
    root = Files.createTempDirectory("lotus-agent");
    userFolder = Files.createTempDirectory("lotus-settings");
  }

  @AfterEach
  void clean() throws IOException {
    if (server != null) {
      server.stop(0);
    }
    for (var folder : List.of(root, userFolder)) {
      try (var walk = Files.walk(folder)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private static String fixture() throws IOException {
    try (var in =
        Objects.requireNonNull(ScopeParityTest.class.getResourceAsStream("analysis.ipynb"))) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private static final ObjectMapper JSON = new ObjectMapper();

  /** A model that first replaces a notebook cell, then says it is done. */
  private static Model editsCell() {
    var calls = new AtomicInteger();
    return new Model() {
      @Override
      public Flux<ChatResponse> stream(
          List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        if (calls.incrementAndGet() == 1) {
          var input =
              Map.<String, Object>of(
                  "path", "analysis.ipynb", "cell_id", "c9d0e1f2", "new_source", "df.describe()");
          var call =
              ToolUseBlock.builder()
                  .id("call_1")
                  .name("notebook_edit")
                  .input(input)
                  .content(
                      "{\"path\":\"analysis.ipynb\",\"cell_id\":\"c9d0e1f2\","
                          + "\"new_source\":\"df.describe()\"}")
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

  @Test
  void aNotebookEditIsAskedAboutThenReportedAsAChange() throws IOException {
    var before = fixture();
    Files.writeString(root.resolve("analysis.ipynb"), before);
    try (var agents = new Agents(root, editsCell(), AgentOptions.DEFAULT, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Describe the data", Session.Mode.ASK, events::add);
      var s = Session.start("s1", Session.Mode.ASK).ask("Describe the data");
      for (var e : events) {
        s = Session.apply(s, e);
      }
      assertThat(s.phase()).isEqualTo(Session.Phase.ASKING);
      assertThat(s.asking())
          .extracting(Session.Tool::name, Session.Tool::path)
          .containsExactly(tuple("notebook_edit", "analysis.ipynb"));
      var shown = JSON.readTree(s.asking().getFirst().input());
      assertThat(shown.path(CellEdit.CELL).asText())
          .isEqualTo("Replace cell 2 · id c9d0e1f2 · code");
      assertThat(shown.path(CellEdit.OLD_SOURCE).asText()).isEqualTo("df.plot()\ndf[\"price\"]");
      assertThat(shown.path("new_source").asText()).isEqualTo("df.describe()");
      assertThat(Files.readString(root.resolve("analysis.ipynb"))).isEqualTo(before);

      var more = new ArrayList<AgentEvent>();
      agents.answer("s1", Map.of("call_1", true), Session.Mode.ASK, more::add);
      s = s.answered();
      for (var e : more) {
        s = Session.apply(s, e);
      }
      var after = Files.readString(root.resolve("analysis.ipynb"));
      assertThat(Notebook.cells(after).orElseThrow().get(2).source()).isEqualTo("df.describe()");
      assertThat(after.substring(0, after.indexOf("\"c9d0e1f2\"")))
          .isEqualTo(before.substring(0, before.indexOf("\"c9d0e1f2\"")));
      assertThat(s.changes())
          .containsEntry("analysis.ipynb", new FileChange("analysis.ipynb", before, after));
      assertThat(s.phase()).isEqualTo(Session.Phase.IDLE);
    }
  }

  @Test
  void editsModeRunsANotebookEditWithoutAsking() throws IOException {
    Files.writeString(root.resolve("analysis.ipynb"), fixture());
    try (var agents = new Agents(root, editsCell(), AgentOptions.DEFAULT, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Describe the data", Session.Mode.ACCEPT_EDITS, events::add);
      assertThat(events)
          .anyMatch(
              e -> e instanceof AgentEvent.FileChanged c && c.path().equals("analysis.ipynb"));
    }
  }

  @Test
  void readFileShowsANotebooksCells() throws IOException {
    Files.writeString(root.resolve("analysis.ipynb"), fixture());
    var tools = new ProjectTools(root);
    assertThat(tools.readFile(null, "analysis.ipynb", null, null))
        .startsWith("Notebook with 3 cells, language python.")
        .contains("## Cell 2 · id c9d0e1f2 · code · [4]");
    assertThat(tools.notebookEdit(null, "analysis.ipynb", " Delete ", null, 2, null, null))
        .startsWith("Deleted cell 2 (id c9d0e1f2) in analysis.ipynb");
    assertThat(tools.notebookEdit(null, "analysis.ipynb", "delete", null, 0, null, null))
        .startsWith("Deleted cell 0 (id a1b2c3d4) in analysis.ipynb");
    assertThat(tools.notebookEdit(null, "analysis.ipynb", "insert", null, null, "markdown", "# T"))
        .matches("(?s)Inserted cell 0 \\(id [0-9a-f]{8}\\) in analysis\\.ipynb.*");
    assertThat(tools.notebookEdit(null, "analysis.ipynb", "insert", null, null, null, "x"))
        .isEqualTo("Error: cell_type is needed to insert a cell in analysis.ipynb");
    assertThat(tools.notebookEdit(null, "notes.txt", null, null, 0, null, "x"))
        .isEqualTo("Error: notes.txt is not a notebook (.ipynb); use edit_file");
    assertThat(tools.notebookEdit(null, "analysis.ipynb", "drop", null, 0, null, null))
        .isEqualTo(
            "Error: edit_mode must be replace, insert or delete, not drop in analysis.ipynb");
  }

  /**
   * DeepSeek sends {@code reasoning_content} in each delta, OpenRouter and vLLM {@code reasoning}:
   * both reach the app as thinking, before the answer's text.
   */
  @Test
  void anOpenAiCompatibleModelsReasoningIsShownAsThinking() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/v1/chat/completions",
        ex -> {
          ex.getRequestBody().readAllBytes();
          var reply =
              chunk("{\"role\":\"assistant\",\"reasoning_content\":\"Let me think. \"}", null)
                  + chunk("{\"reasoning\":\"Still thinking.\"}", null)
                  + chunk("{\"content\":\"The answer.\"}", "\"stop\"")
                  + "data: [DONE]\n\n";
          ex.getResponseHeaders().add("Content-Type", "text/event-stream");
          ex.sendResponseHeaders(200, 0);
          ex.getResponseBody().write(reply.getBytes(StandardCharsets.UTF_8));
          ex.close();
        });
    server.start();
    var settings =
        new AgentSettings(
            AgentSettings.Provider.OPENAI,
            "k",
            "deepseek-reasoner",
            "http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
    var model = Models.of(settings);
    try (var agents = new Agents(root, model, AgentOptions.DEFAULT, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Why?", Session.Mode.ASK, events::add);
      var thinking =
          events.stream()
              .filter(e -> e instanceof AgentEvent.Thinking)
              .map(e -> ((AgentEvent.Thinking) e).delta())
              .reduce("", String::concat);
      assertThat(thinking).isEqualTo("Let me think. Still thinking.");
      var s = Session.start("s1", Session.Mode.ASK).ask("Why?");
      for (var e : events) {
        s = Session.apply(s, e);
      }
      assertThat(s.items()).anyMatch(i -> i instanceof Session.Thought);
      assertThat(s.items().stream().filter(i -> !(i instanceof Session.Call)).toList().getLast())
          .isInstanceOfSatisfying(
              Session.Reply.class, r -> assertThat(r.text()).isEqualTo("The answer."));
    }
  }

  private static String chunk(String delta, String finish) {
    return "data: {\"id\":\"c\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,"
        + "\"delta\":"
        + delta
        + ",\"finish_reason\":"
        + finish
        + "}]}\n\n";
  }
}
