package lotus.agent.claude;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import lotus.agent.AgentEvent;
import lotus.agent.Json;
import lotus.agent.Permissions;
import lotus.agent.RateLimits;
import lotus.agent.Session;
import lotus.agent.Todo;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.AlphaChars;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.StringLength;

/**
 * Claude Code's stream-json lines, read as Lotuspad's events: fixtures written from its shapes, and
 * laws.
 */
class ClaudeEventsLawsTest {

  static final Path ROOT = Path.of("/work/project");
  static final ObjectMapper JSON = new ObjectMapper();

  static List<ClaudeEvents.Event> parse(String line) {
    return ClaudeEvents.parse(line, ROOT);
  }

  static final String INIT =
      """
      {"type":"system","subtype":"init","session_id":"abc-123","model":"claude-opus-5-5","tools":["Bash"],
       "cwd":"/work/project","permissionMode":"default"}\
      """
          .replace("\n", "");

  static final String HOOK =
      """
      {"type":"system","subtype":"hook_response","hook_name":"SessionStart:startup","output":"hi"}\
      """;

  static final String TEXT =
      """
      {"type":"assistant","uuid":"u1","message":{"id":"msg_1","model":"claude-opus-5-5","content":[
      {"type":"thinking","thinking":"Let me look."},{"type":"text","text":"Hello"}],
      "usage":{"input_tokens":3,"cache_creation_input_tokens":20,"cache_read_input_tokens":1000,"output_tokens":9}}}\
      """
          .replace("\n", "");

  static final String BASH =
      """
      {"type":"assistant","uuid":"u2","message":{"id":"msg_2","model":"claude-opus-5-5","content":[
      {"type":"tool_use","id":"toolu_1","name":"Bash","input":{"command":"ls -la","description":"list"}}]}}\
      """
          .replace("\n", "");

  static final String EDIT =
      """
      {"type":"assistant","uuid":"u3","message":{"id":"msg_3","model":"claude-opus-5-5","content":[
      {"type":"tool_use","id":"toolu_2","name":"Edit","input":{"file_path":"/work/project/src/A.java",
      "old_string":"a","new_string":"b"}}]}}\
      """
          .replace("\n", "");

  static final String RESULT_OK =
      """
      {"type":"user","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"toolu_1",
      "content":[{"type":"text","text":"total 0"},{"type":"text","text":"README"}],"is_error":false}]}}\
      """
          .replace("\n", "");

  static final String EDITED =
      """
      {"type":"user","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"toolu_2",
      "content":"The file has been updated."}]},"tool_use_result":{"filePath":"/work/project/src/A.java",
      "oldString":"a","newString":"b","originalFile":"a\\n"}}\
      """
          .replace("\n", "");

  static final String CREDIT =
      """
      {"type":"assistant","uuid":"u9","error":"billing_error","message":{"id":"m9","model":"<synthetic>",
      "content":[{"type":"text","text":"Credit balance is too low"}]}}\
      """
          .replace("\n", "");

  static final String FAILED =
      """
      {"type":"result","subtype":"success","is_error":true,"result":"Credit balance is too low",
      "session_id":"abc-123","usage":{"output_tokens":0}}\
      """
          .replace("\n", "");

  static final String DONE =
      """
      {"type":"result","subtype":"success","is_error":false,"result":"Hello","duration_ms":900,"num_turns":1,
      "total_cost_usd":0.02,"session_id":"abc-123","usage":{"input_tokens":3,"output_tokens":42}}\
      """
          .replace("\n", "");

  static final String ASK =
      """
      {"type":"control_request","request_id":"r7","request":{"subtype":"can_use_tool","tool_name":"Write",
      "input":{"file_path":"/work/project/new.txt","content":"x"},"tool_use_id":"toolu_5",
      "permission_suggestions":[]}}\
      """
          .replace("\n", "");

  @Example
  void theSessionStartsWithItsIdAndModel() {
    assertThat(parse(INIT))
        .containsExactly(
            new ClaudeEvents.Started("abc-123", "claude-opus-5-5"),
            new ClaudeEvents.Listed(
                List.of("Bash"), List.of(), List.of(), List.of(), List.of(), List.of()));
  }

  /** The context view lists what Claude Code loaded, by the names its start line gives. */
  @Example
  void theStartListsWhatClaudeCodeLoaded() {
    var line =
        """
        {"type":"system","subtype":"init","session_id":"s","model":"m","tools":["Bash","Read","mcp__git__log"],
         "mcp_servers":[{"name":"git","status":"connected"},{"name":"web","status":"failed"}],
         "slash_commands":["compact","review"],"agents":["general-purpose","Explore"],
         "skills":["pdf"],"plugins":[{"name":"design","path":"/p"}]}\
        """
            .replace("\n", "");
    assertThat(parse(line))
        .contains(
            new ClaudeEvents.Listed(
                List.of("Bash", "Read", "mcp__git__log"),
                List.of("git: connected", "web: failed"),
                List.of("compact", "review"),
                List.of("general-purpose", "Explore"),
                List.of("pdf"),
                List.of("design")));
  }

  /**
   * A plugin loaded twice names its server twice; the list names it once, so no two rows share a
   * key.
   */
  @Example
  void aNameTheStartGivesTwiceIsListedOnce() {
    var line =
        """
        {"type":"system","subtype":"init","session_id":"s","model":"m","tools":["Bash","Bash"],
         "mcp_servers":[{"name":"plugin:a:dev","status":"needs-auth"},{"name":"plugin:a:dev","status":"failed"}],
         "skills":["a:x","a:x"],"plugins":[{"name":"a","path":"/p"},{"name":"a","path":"/q"}]}\
        """
            .replace("\n", "");
    assertThat(parse(line))
        .contains(
            new ClaudeEvents.Listed(
                List.of("Bash"),
                List.of("plugin:a:dev: needs-auth"),
                List.of(),
                List.of(),
                List.of("a:x"),
                List.of("a")));
  }

  @Example
  void hooksAndOtherSystemLinesMeanNothing() {
    assertThat(parse(HOOK)).isEmpty();
    assertThat(parse("{\"type\":\"stream_event\",\"event\":{}}")).isEmpty();
    assertThat(parse("{\"type\":\"rate_limit_event\"}")).isEmpty();
  }

  @Example
  void aMessageIsItsThinkingTextAndTheContextItRead() {
    assertThat(parse(TEXT))
        .containsExactly(
            new ClaudeEvents.Agent(new AgentEvent.Thinking("u1:0", "Let me look.")),
            new ClaudeEvents.Agent(new AgentEvent.Text("u1:1", "Hello")),
            new ClaudeEvents.Agent(new AgentEvent.Usage(1023, 1000, 0, 0)),
            new ClaudeEvents.Agent(
                AgentEvent.Call.of("msg_1").tokens(1023, 1000, AgentEvent.Call.UNKNOWN)));
  }

  @Example
  void bashIsACommand() {
    var events = parse(BASH);
    assertThat(events).hasSize(1);
    var call = (AgentEvent.ToolCall) ((ClaudeEvents.Agent) events.getFirst()).event();
    assertThat(call.call()).isEqualTo("toolu_1");
    assertThat(call.name()).isEqualTo("execute");
    assertThat(call.path()).isEmpty();
    assertThat(Permissions.Call.of(call.name(), call.input()).command()).isEqualTo("ls -la");
  }

  @Example
  void anEditNamesItsFileRelativeToTheFolder() {
    var call = (AgentEvent.ToolCall) ((ClaudeEvents.Agent) parse(EDIT).getFirst()).event();
    assertThat(call.name()).isEqualTo("edit_file");
    assertThat(call.path()).isEqualTo("src/A.java");
    var rule = Permissions.Call.of(call.name(), call.input());
    assertThat(rule.path()).isEqualTo("src/A.java");
    assertThat(Json.object(call.input()).flatMap(o -> o.text("old_string"))).contains("a");
  }

  @Example
  void aFileOutsideTheFolderKeepsItsPathAndNoRuleCoversIt() {
    var line = EDIT.replace("/work/project/src/A.java", "/etc/hosts");
    var call = (AgentEvent.ToolCall) ((ClaudeEvents.Agent) parse(line).getFirst()).event();
    assertThat(call.path()).isEqualTo("/etc/hosts");
    assertThat(
            Permissions.allowed(List.of("edit:**"), Permissions.Call.of(call.name(), call.input())))
        .isFalse();
  }

  @Example
  void toolResultsJoinTheirText() {
    assertThat(parse(RESULT_OK))
        .containsExactly(
            new ClaudeEvents.Agent(
                new AgentEvent.ToolResult("toolu_1", "total 0\nREADME", AgentEvent.Outcome.DONE)));
    assertThat(parse(RESULT_OK.replace("\"is_error\":false", "\"is_error\":true")))
        .containsExactly(
            new ClaudeEvents.Agent(
                new AgentEvent.ToolResult(
                    "toolu_1", "total 0\nREADME", AgentEvent.Outcome.FAILED)));
  }

  @Example
  void aFileToolsResultGivesTheTextBefore() {
    assertThat(parse(EDITED))
        .containsExactly(
            new ClaudeEvents.Edited("toolu_2", "src/A.java", "a\n"),
            new ClaudeEvents.Agent(
                new AgentEvent.ToolResult(
                    "toolu_2", "The file has been updated.", AgentEvent.Outcome.DONE)));
  }

  @Example
  void todoWriteIsThePlan() {
    var line =
        """
        {"type":"assistant","uuid":"u4","message":{"model":"m","content":[{"type":"tool_use","id":"t",
        "name":"TodoWrite","input":{"todos":[{"content":"Read","status":"completed"},
        {"content":"Write","status":"in_progress"},{"content":"Test","status":"pending"}]}}]}}\
        """
            .replace("\n", "");
    assertThat(parse(line))
        .containsExactly(
            new ClaudeEvents.Agent(
                new AgentEvent.Todos(
                    List.of(
                        new Todo("Read", Todo.State.DONE),
                        new Todo("Write", Todo.State.ACTIVE),
                        new Todo("Test", Todo.State.PENDING)))));
  }

  @Example
  void toolsAreNamedAsLotuspadsCards() {
    assertThat(ClaudeEvents.TOOLS)
        .containsEntry("Read", "read_file")
        .containsEntry("Write", "write_file")
        .containsEntry("MultiEdit", "multi_edit")
        .containsEntry("Grep", "grep_files")
        .containsEntry("Glob", "glob_files")
        .containsEntry("WebFetch", "web_fetch")
        .containsEntry("Task", "task");
    assertThat(ClaudeEvents.mcp("mcp__github__create_issue")).isEqualTo("github.create_issue");
    assertThat(ClaudeEvents.mcp("Skill")).isEqualTo("Skill");
  }

  @Example
  void anErrorIsAnErrorNotAReply() {
    assertThat(parse(CREDIT)).isEmpty();
    assertThat(parse(FAILED))
        .containsExactly(new ClaudeEvents.Failed("Claude Code: Credit balance is too low", 0, 0));
    var s = Session.start("s", Session.Mode.ASK).ask("hi");
    for (var line : List.of(INIT, CREDIT, FAILED)) {
      for (var e : parse(line)) {
        if (e instanceof ClaudeEvents.Agent(var a)) {
          s = Session.apply(s, a);
        } else if (e instanceof ClaudeEvents.Failed(var message, var output, var cost)) {
          s = Session.apply(s, new AgentEvent.Finished(message, false));
        }
      }
    }
    assertThat(s.items()).noneMatch(i -> i instanceof Session.Reply);
    assertThat(s.items().getLast())
        .isEqualTo(new Session.Notice("Claude Code: Credit balance is too low", true));
  }

  /**
   * A sub-agent's message is its own, and reads a window of its own: it says nothing of the
   * session's.
   */
  @Example
  void aSubAgentsMessageDoesNotCountTowardTheContext() {
    var sub =
        TEXT.replace(
            "\"type\":\"assistant\",",
            "\"type\":\"assistant\",\"parent_tool_use_id\":\"toolu_9\",");
    assertThat(parse(sub)).noneMatch(e -> e instanceof ClaudeEvents.Agent(AgentEvent.Usage _));
    assertThat(parse(sub))
        .isNotEmpty()
        .allMatch(e ->
            e instanceof ClaudeEvents.Agent(AgentEvent.Within w) && w.agent().equals("toolu_9"));
    var main =
        TEXT.replace(
            "\"type\":\"assistant\",", "\"type\":\"assistant\",\"parent_tool_use_id\":null,");
    assertThat(parse(main)).anyMatch(e -> e instanceof ClaudeEvents.Agent(AgentEvent.Usage _));
  }

  /** The result's usage sums the turn's calls: it is the tokens written, never the context. */
  @Example
  void aResultEndsTheTurnWithTheTokensWrittenAndTheWindowOfTheModelThatReadMost() {
    var result =
        """
        {"type":"result","subtype":"success","is_error":false,"result":"Hello","num_turns":3,
        "session_id":"abc-123","usage":{"input_tokens":9,"cache_read_input_tokens":3000,"output_tokens":42},
        "modelUsage":{"claude-haiku-4-5":{"inputTokens":500,"outputTokens":20,"cacheReadInputTokens":0,
        "cacheCreationInputTokens":0,"contextWindow":200000},
        "claude-opus-5-5[1m]":{"inputTokens":9,"outputTokens":22,"cacheReadInputTokens":3000,
        "cacheCreationInputTokens":40,"contextWindow":1000000}}}\
        """
            .replace("\n", "");
    assertThat(parse(result)).containsExactly(new ClaudeEvents.Done(42, 1_000_000, 0));
  }

  @Property
  void aPictureInAResultIsKeptBeforeTheResult(
      @ForAll @StringLength(min = 1, max = 300) String bytes,
      @ForAll @AlphaChars @StringLength(max = 40) String text) {
    var picture = bytes.getBytes(StandardCharsets.UTF_8);
    var line = new ObjectMapper().createObjectNode().put("type", "user");
    var block =
        line.putObject("message")
            .putArray("content")
            .addObject()
            .put("type", "tool_result")
            .put("tool_use_id", "toolu_9");
    var content = block.putArray("content");
    content
        .addObject()
        .put("type", "image")
        .putObject("source")
        .put("type", "base64")
        .put("media_type", "image/png")
        .put("data", Base64.getEncoder().encodeToString(picture));
    content.addObject().put("type", "text").put("text", text);
    var events = parse(line.toString());
    assertThat(events).hasSize(2);
    assertThat(events.getFirst())
        .isInstanceOfSatisfying(
            ClaudeEvents.Shown.class,
            shown -> {
              assertThat(shown.call()).isEqualTo("toolu_9");
              assertThat(shown.picture()).isEqualTo(picture);
            });
    assertThat(events.get(1))
        .isEqualTo(
            new ClaudeEvents.Agent(
                new AgentEvent.ToolResult("toolu_9", text, AgentEvent.Outcome.DONE)));
  }

  @Example
  void aResultWithoutAPictureKeepsNone() {
    assertThat(
            parse(
                """
                {"type":"user","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"toolu_8",
                "content":[{"type":"image","source":{"type":"url","url":"https://x"}},{"type":"text","text":"ok"}]}]}}\
                """
                    .replace("\n", "")))
        .containsExactly(
            new ClaudeEvents.Agent(
                new AgentEvent.ToolResult("toolu_8", "ok", AgentEvent.Outcome.DONE)));
  }

  @Example
  void aResultEndsTheTurnWithTheTokensWritten() {
    assertThat(parse(DONE)).containsExactly(new ClaudeEvents.Done(42, 0, 0.02));
    assertThat(parse("{\"type\":\"result\",\"subtype\":\"error_max_turns\",\"is_error\":true}"))
        .containsExactly(
            new ClaudeEvents.Failed("Claude Code: Claude Code stopped after its most turns", 0, 0));
  }

  @Example
  void controlRequestsAreQuestionsCancellationsOrRefused() {
    var asked = (ClaudeEvents.Asked) parse(ASK).getFirst();
    assertThat(asked.ask())
        .isEqualTo(
            new Control.Ask(
                "r7",
                "toolu_5",
                "Write",
                "{\"file_path\":\"/work/project/new.txt\",\"content\":\"x\"}"));
    assertThat(asked.call().name()).isEqualTo("write_file");
    assertThat(asked.call().path()).isEqualTo("new.txt");
    assertThat(parse("{\"type\":\"control_cancel_request\",\"request_id\":\"r7\"}"))
        .containsExactly(new ClaudeEvents.Cancelled("r7"));
    assertThat(
            parse(
                "{\"type\":\"control_request\",\"request_id\":\"r8\",\"request\":{\"subtype\":\"hook_callback\"}}"))
        .containsExactly(new ClaudeEvents.Request("r8", "hook_callback"));
    assertThat(
            parse(
                "{\"type\":\"control_response\",\"response\":{\"subtype\":\"success\",\"request_id\":\"i1\","
                    + "\"response\":{\"models\":[]}}}"))
        .containsExactly(new ClaudeEvents.Answered("i1", true, "{\"models\":[]}"));
  }

  @Property
  void anyTextNeverThrows(@ForAll String line) {
    assertThat(parse(line)).isNotNull();
  }

  @Property
  void aGarbledLineNeverThrows(
      @ForAll("lines") String line,
      @ForAll @IntRange(min = 0, max = 400) int cut,
      @ForAll @IntRange(min = 0, max = 400) int at,
      @ForAll char c) {
    var shorter = line.substring(0, Math.min(cut, line.length()));
    var changed = at < line.length() ? line.substring(0, at) + c + line.substring(at + 1) : line;
    assertThat(parse(shorter)).isNotNull();
    assertThat(parse(changed)).isNotNull();
  }

  @Property
  void aFieldOfAnotherShapeNeverThrows(@ForAll("lines") String line, @ForAll("values") String value)
      throws Exception {
    var tree = (ObjectNode) JSON.readTree(line);
    for (var name :
        List.of(
            "message", "content", "usage", "request", "response", "tool_use_result", "subtype")) {
      var copy = tree.deepCopy();
      copy.set(name, JSON.readTree(value));
      assertThat(parse(copy.toString())).isNotNull();
    }
  }

  @Property
  void anUnknownTypeMeansNothing(
      @ForAll @AlphaChars @StringLength(min = 1, max = 12) String type,
      @ForAll("values") String body) {
    var known =
        List.of(
            "system",
            "assistant",
            "user",
            "result",
            "control_request",
            "control_cancel_request",
            "control_response");
    if (known.contains(type)) {
      return;
    }
    assertThat(
            parse("{\"type\":\"" + type + "\",\"message\":" + body + ",\"request\":" + body + "}"))
        .isEmpty();
  }

  @Property
  void aToolUseAndItsResultAreOneFinishedCall(
      @ForAll @AlphaChars @StringLength(min = 1, max = 10) String id,
      @ForAll @StringLength(max = 40) String command,
      @ForAll @StringLength(max = 40) String output) {
    var use = JSON.createObjectNode().put("type", "assistant");
    var block =
        use.putObject("message")
            .put("model", "m")
            .putArray("content")
            .addObject()
            .put("type", "tool_use")
            .put("id", id)
            .put("name", "Bash");
    block.putObject("input").put("command", command);
    var result = JSON.createObjectNode().put("type", "user");
    result
        .putObject("message")
        .putArray("content")
        .addObject()
        .put("type", "tool_result")
        .put("tool_use_id", id)
        .put("content", output);
    var s = Session.start("s", Session.Mode.ASK).ask("go");
    for (var line : List.of(use.toString(), result.toString())) {
      for (var e : parse(line)) {
        if (e instanceof ClaudeEvents.Agent(var a)) {
          s = Session.apply(s, a);
        }
      }
    }
    var tools =
        s.items().stream()
            .filter(i -> i instanceof Session.Tool)
            .map(i -> (Session.Tool) i)
            .toList();
    assertThat(tools).hasSize(1);
    assertThat(tools.getFirst().state()).isEqualTo(Session.ToolState.DONE);
    assertThat(tools.getFirst().output()).isEqualTo(output);
    assertThat(tools.getFirst().name()).isEqualTo("execute");
  }

  @Provide
  Arbitrary<String> lines() {
    return Arbitraries.of(
        INIT, HOOK, TEXT, BASH, EDIT, RESULT_OK, EDITED, CREDIT, FAILED, DONE, ASK);
  }

  @Provide
  Arbitrary<String> values() {
    return Arbitraries.of(
        "null",
        "1",
        "\"x\"",
        "[]",
        "[1,\"a\",null]",
        "{}",
        "{\"type\":\"text\"}",
        "[{\"type\":\"tool_use\"}]",
        "[{\"type\":\"text\",\"text\":5}]",
        "true",
        "{\"content\":7}");
  }

  @Example
  void aBackgroundTasksEndIsAReadOfItsStatus() {
    var ended =
        parse(
            """
            {"type":"system","subtype":"task_notification","task_id":"b6p8yrhph","tool_use_id":"toolu_9",\
            "status":"completed","output_file":"/tmp/b.output","summary":"Background command \\"tests\\" completed"}\
            """);
    assertThat(ended)
        .containsExactly(
            new ClaudeEvents.TaskEnded(
                "toolu_9",
                Session.AgentState.DONE,
                "Background command \"tests\" completed",
                List.of(
                    new ClaudeEvents.Agent(
                        new AgentEvent.ToolCall(
                            "task-end-b6p8yrhph", "TaskOutput", "{\"task_id\":\"b6p8yrhph\"}", "")),
                    new ClaudeEvents.Agent(
                        new AgentEvent.ToolResult(
                            "task-end-b6p8yrhph",
                            "<status>completed</status>\nBackground command \"tests\" completed",
                            AgentEvent.Outcome.DONE)))));
    assertThat(
            parse(
                    """
                    {"type":"system","subtype":"task_notification","task_id":"b1","status":"stopped"}\
                    """)
                .getLast())
        .isEqualTo(
            new ClaudeEvents.Agent(
                new AgentEvent.ToolResult(
                    "task-end-b1", "<status>killed</status>", AgentEvent.Outcome.DONE)));
    assertThat(
            parse(
                """
                {"type":"system","subtype":"task_notification","task_id":"b1","status":"running"}\
                """))
        .isEmpty();
  }

  @Example
  void aSubAgentLaunchedInTheBackgroundGoesOnWorking() {
    var launched =
        parse(
            """
            {"type":"user","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"toolu_7",\
            "content":[{"type":"text","text":"Async agent launched successfully."}]}]},\
            "tool_use_result":{"isAsync":true,"status":"async_launched","agentId":"a05","description":"Mentions"}}\
            """);
    assertThat(launched)
        .containsExactly(
            new ClaudeEvents.Agent(
                AgentEvent.SubAgent.state("toolu_7", Session.AgentState.BACKGROUND)));
  }

  @Example
  void aBackgroundSubAgentsEndNamesItsCall() {
    var failed =
        parse(
            """
            {"type":"system","subtype":"task_notification","task_id":"a05","tool_use_id":"toolu_7",\
            "status":"failed","summary":"It broke"}\
            """);
    assertThat(failed)
        .singleElement()
        .isInstanceOfSatisfying(
            ClaudeEvents.TaskEnded.class,
            e -> {
              assertThat(e.call()).isEqualTo("toolu_7");
              assertThat(e.state()).isEqualTo(Session.AgentState.FAILED);
              assertThat(e.summary()).isEqualTo("It broke");
            });
  }

  @Example
  void aRateLimitEventReportsEachWindowItGivesAShareOf() {
    var line =
        """
        {"type":"rate_limit_event","rate_limit_info":{"status":"allowed","resetsAt":1796914800,
        "rateLimitType":"seven_day","unifiedWindows":{"five_hour":{"utilization":0.42,"resetsAt":1796900000},
        "seven_day":{"utilization":0.36,"resetsAt":1796914800},"seven_day_opus":{"utilization":0.1}}},
        "session_id":"abc-123"}\
        """
            .replace("\n", "");
    assertThat(parse(line))
        .containsExactly(
            new ClaudeEvents.Agent(
                new AgentEvent.Limits(
                    ClaudeCode.NAME,
                    new RateLimits(
                        List.of(
                            new RateLimits.Window("five_hour", "5h", 0.42, 1796900000),
                            new RateLimits.Window("seven_day", "Week", 0.36, 1796914800),
                            new RateLimits.Window("seven_day_opus", "Week · Opus", 0.1, 0))))));
  }

  @Example
  void aBareStatusReportsNoLimits() {
    assertThat(
            parse("{\"type\":\"rate_limit_event\",\"rate_limit_info\":{\"status\":\"allowed\"}}"))
        .isEmpty();
  }
}
