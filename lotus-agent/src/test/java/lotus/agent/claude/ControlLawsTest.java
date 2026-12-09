package lotus.agent.claude;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lotus.agent.Context;
import lotus.agent.McpStatus;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The control protocol's lines: what Claude Code asks reads back, as does what Lotuspad answers.
 */
class ControlLawsTest {

  static final ObjectMapper JSON = new ObjectMapper();

  @Provide
  Arbitrary<Control.Ask> asks() {
    var ids = Arbitraries.strings().ofMinLength(1).ofMaxLength(12);
    var input =
        Arbitraries.maps(
                Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(8),
                Arbitraries.strings().ofMaxLength(20))
            .ofMaxSize(3)
            .map(m -> {
              var o = JSON.createObjectNode();
              m.forEach(o::put);
              return o.toString();
            });
    return Combinators.combine(
            ids,
            Arbitraries.strings().ofMaxLength(12),
            Arbitraries.of("Bash", "Edit", "Write", "WebFetch", "mcp__a__b"),
            input)
        .as(Control.Ask::new);
  }

  @Property
  void aQuestionReadsBack(@ForAll("asks") Control.Ask ask) {
    assertThat(Control.readAsk(Control.ask(ask))).contains(ask);
  }

  @Property
  void anAnswerReadsBack(@ForAll("asks") Control.Ask ask, @ForAll boolean yes, @ForAll String why) {
    var answer = yes ? Control.Answer.allow(ask) : Control.Answer.deny(ask, why);
    assertThat(Control.readAnswer(Control.answer(answer))).contains(answer);
  }

  @Property
  void aYesRunsTheInputAskedAbout(@ForAll("asks") Control.Ask ask) throws Exception {
    var line = JSON.readTree(Control.answer(Control.Answer.allow(ask)));
    assertThat(line.path("type").asText()).isEqualTo("control_response");
    var r = line.path("response");
    assertThat(r.path("subtype").asText()).isEqualTo("success");
    assertThat(r.path("request_id").asText()).isEqualTo(ask.request());
    assertThat(r.path("response").path("behavior").asText()).isEqualTo("allow");
    assertThat(r.path("response").path("updatedInput")).isEqualTo(JSON.readTree(ask.input()));
  }

  /**
   * A steer is a user line carrying its uuid; the lifecycle Claude Code writes for that uuid reads
   * back.
   */
  @Property
  void aSteerAndItsLifecycleReadBack(
      @ForAll String text, @ForAll("uuids") String uuid, @ForAll("states") String state)
      throws Exception {
    var line = JSON.readTree(Control.user(text, uuid));
    assertThat(line.path("type").asText()).isEqualTo("user");
    assertThat(line.path("uuid").asText()).isEqualTo(uuid);
    assertThat(line.path("message").path("content").asText()).isEqualTo(text);
    var lifecycle =
        JSON.createObjectNode()
            .put("type", "command_lifecycle")
            .put("command_uuid", uuid)
            .put("state", state)
            .put("uuid", "x")
            .toString();
    assertThat(ClaudeEvents.parse(lifecycle, Path.of("/w")))
        .containsExactly(new ClaudeEvents.Queued(uuid, state));
    var cancel = JSON.readTree(Control.cancel("r1", uuid));
    assertThat(cancel.path("request").path("subtype").asText()).isEqualTo("cancel_async_message");
    assertThat(cancel.path("request").path("message_uuid").asText()).isEqualTo(uuid);
  }

  @Provide
  Arbitrary<String> uuids() {
    return Arbitraries.create(() -> UUID.randomUUID().toString());
  }

  @Provide
  Arbitrary<String> states() {
    return Arbitraries.of("queued", "started", "cancelled", "completed");
  }

  @Property
  void textIsNeverAQuestionUnlessItIsOne(@ForAll String line) {
    assertThat(Control.readAsk(line).isEmpty() || line.contains("can_use_tool")).isTrue();
    assertThat(Control.readAnswer(line).isEmpty() || line.contains("behavior")).isTrue();
  }

  @Example
  void backgroundNamesTheCallAndItsAnswerSaysWhetherItMoved() throws Exception {
    assertThat(JSON.readTree(Control.background("b1", "toolu_9")))
        .isEqualTo(
            JSON.readTree(
                """
                {"type":"control_request","request_id":"b1","request":{"subtype":"background_tasks","tool_use_id":"toolu_9"}}\
                """));
    assertThat(JSON.readTree(Control.stopTask("s1", "bash_3")))
        .isEqualTo(
            JSON.readTree(
                """
                {"type":"control_request","request_id":"s1","request":{"subtype":"stop_task","task_id":"bash_3"}}\
                """));
    assertThat(Control.backgrounded("{\"backgrounded\":true}")).isTrue();
    assertThat(Control.backgrounded("{}")).isTrue();
    assertThat(Control.backgrounded("{\"backgrounded\":false}")).isFalse();
    assertThat(Control.backgrounded("")).isFalse();
    assertThat(Control.backgrounded("no such task")).isFalse();
  }

  @Property
  void backgroundedNeverThrows(@ForAll String any) {
    Control.backgrounded(any);
  }

  @Example
  void modesAreClaudeCodesPermissionModes() {
    var expected =
        Map.of(
            Session.Mode.PLAN,
            "plan",
            Session.Mode.ASK,
            "default",
            Session.Mode.ACCEPT_EDITS,
            "acceptEdits",
            Session.Mode.AUTO,
            "auto");
    for (var mode : Session.Mode.values()) {
      assertThat(Control.permissionMode(mode)).isEqualTo(expected.get(mode));
    }
  }

  @Example
  void theLinesLotuspadWrites() throws Exception {
    assertThat(JSON.readTree(Control.user("hi")))
        .isEqualTo(
            JSON.readTree(
                "{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":\"hi\"}}"));
    assertThat(JSON.readTree(Control.setMode("m1", Session.Mode.ACCEPT_EDITS)))
        .isEqualTo(
            JSON.readTree(
                "{\"type\":\"control_request\",\"request_id\":\"m1\",\"request\":{\"subtype\":\"set_permission_mode\","
                    + "\"mode\":\"acceptEdits\"}}"));
    assertThat(JSON.readTree(Control.interrupt("i1")))
        .isEqualTo(
            JSON.readTree(
                "{\"type\":\"control_request\",\"request_id\":\"i1\",\"request\":{\"subtype\":\"interrupt\"}}"));
    assertThat(JSON.readTree(Control.refuse("r1", "no")))
        .isEqualTo(
            JSON.readTree(
                "{\"type\":\"control_response\",\"response\":{\"subtype\":\"error\",\"request_id\":\"r1\",\"error\":\"no\"}}"));
  }

  @Provide
  Arbitrary<Control.Request> requests() {
    var ids = Arbitraries.strings().ofMinLength(1).ofMaxLength(12);
    var words = Arbitraries.strings().ofMaxLength(16);
    return Arbitraries.oneOf(
        Combinators.combine(ids, Arbitraries.of(Session.Mode.class)).as(Control.Mode::new),
        Combinators.combine(ids, words).as(Control.Model::new),
        Combinators.combine(ids, words).as(Control.Effort::new),
        ids.map(Control.Status::new),
        Combinators.combine(ids, words).as(Control.Authenticate::new),
        Combinators.combine(ids, words).as(Control.Reconnect::new),
        ids.map(Control.Usage::new));
  }

  @Provide
  Arbitrary<List<Object[]>> categories() {
    return Combinators.combine(
            Arbitraries.of(
                "system_prompt",
                "system_tools",
                "system_tools_deferred",
                "mcp_tools",
                "mcp_tools_deferred",
                "mcp_instructions",
                "custom_agents",
                "memory_files",
                "skills",
                "messages",
                "something_new"),
            Arbitraries.longs().between(0, 200_000),
            Arbitraries.of("used", "deferred"))
        .as((id, tokens, kind) -> new Object[] {id, tokens, kind})
        .list()
        .ofMaxSize(12);
  }

  /**
   * Law: what Claude Code says the window holds reads as parts that sum to its total, each counted
   * by Claude Code, none estimated.
   */
  @Property
  void theWindowReadsAsCountedPartsThatSumToItsTotal(
      @ForAll("categories") List<Object[]> categories) {
    var body = JSON.createObjectNode();
    var array = body.putArray("categories");
    long total = 0;
    for (var c : categories) {
      array
          .addObject()
          .put("id", (String) c[0])
          .put("name", "N")
          .put("tokens", (long) c[1])
          .put("kind", (String) c[2]);
      if (c[2].equals("used")) {
        total += (long) c[1];
      }
    }
    array.addObject().put("id", "free_space").put("tokens", 900_000).put("kind", "free");
    body.put("totalTokens", total);
    var read = Control.context(body.toString()).orElseThrow();
    assertThat(read.size()).isEqualTo(total);
    assertThat(read.counted()).isEqualTo(total);
    assertThat(read.parts()).allMatch(Context.Part::exact);
  }

  @Example
  void theWindowNamesEachMemoryFileSkillSubagentAndServer() {
    var body =
        """
        {"categories":[{"id":"system_prompt","tokens":3487,"kind":"used"},
         {"id":"mcp_instructions","tokens":1319,"kind":"used"},
         {"id":"mcp_tools_deferred","tokens":393,"kind":"deferred"},
         {"id":"system_tools_deferred","tokens":3112,"kind":"deferred"},
         {"id":"custom_agents","tokens":42,"kind":"used"},
         {"id":"memory_files","tokens":10286,"kind":"used"},
         {"id":"skills","tokens":93,"kind":"used"},
         {"id":"messages","tokens":1455,"kind":"used"},
         {"id":"autocompact_buffer","tokens":33000,"kind":"buffer"},
         {"id":"free_space","tokens":938308,"kind":"free"}],
         "totalTokens":16682,"maxTokens":1000000,
         "memoryFiles":[{"path":"/home/u/.claude/CLAUDE.md","type":"User","tokens":371},
          {"path":"/work/CLAUDE.md","type":"Project","tokens":9915}],
         "mcpTools":[{"name":"mcp__icm__recall","serverName":"icm","tokens":158,"isLoaded":false},
          {"name":"mcp__icm__store","serverName":"icm","tokens":235,"isLoaded":false}],
         "mcpInstructions":[{"serverName":"icm","tokens":1319}],
         "agents":[{"agentType":"reviewer","source":"plugin","path":"/p/reviewer.md","tokens":42}],
         "slashCommands":{"totalCommands":3,"tokens":91},
         "skills":{"skillFrontmatter":[{"name":"tdd","path":"/s/tdd/SKILL.md","tokens":93}]}}
        """;
    var read = Control.context(body).orElseThrow();
    assertThat(read.size()).isEqualTo(16_682);
    assertThat(read.parts())
        .extracting(Context.Part::name)
        .containsExactly(
            "Claude Code's prompt",
            "Claude Code's deferred tools",
            "Messages",
            "CLAUDE.md",
            "CLAUDE.md",
            "tdd",
            "reviewer",
            "icm",
            "3 slash commands");
    var icm = read.parts().stream().filter(p -> p.name().equals("icm")).findFirst().orElseThrow();
    assertThat(icm.tokens()).isEqualTo(1319);
    assertThat(icm.note()).contains("393 tokens more");
    assertThat(read.parts().get(3).source()).isEqualTo("/home/u/.claude/CLAUDE.md");
    assertThat(read.parts().get(4).note()).isEqualTo("The project's");
    assertThat(Control.context("{\"mcpServers\":[]}")).isEmpty();
  }

  /** Law: a request the host renders reads back as itself. */
  @Property
  void aRequestReadsBack(@ForAll("requests") Control.Request r) {
    assertThat(Control.readRequest(Control.render(r))).contains(r);
  }

  /** Law: Claude Code's permission mode for a mode names that mode again. */
  @Property
  void aPermissionModeNamesItsMode(@ForAll Session.Mode mode) {
    assertThat(Control.mode(Control.permissionMode(mode))).contains(mode);
  }

  @Provide
  Arbitrary<List<McpStatus>> statuses() {
    var one =
        Combinators.combine(
                Arbitraries.strings().ofMinLength(1).ofMaxLength(12),
                Arbitraries.of(McpStatus.State.class),
                Arbitraries.strings().ofMaxLength(10))
            .as(McpStatus::new);
    return one.list().ofMaxSize(5).uniqueElements(McpStatus::server);
  }

  /** {@code servers} as Claude Code answers {@code mcp_status}. */
  static String answer(List<McpStatus> servers) {
    var o = JSON.createObjectNode();
    var a = o.putArray("mcpServers");
    for (var s : servers) {
      var e = a.addObject().put("name", s.server()).put("status", s.state().wire());
      if (!s.error().isEmpty()) {
        e.put("error", s.error());
      }
    }
    return o.toString();
  }

  /** Law: how the servers stand reads back from Claude Code's answer. */
  @Property
  void theServersReadBack(@ForAll("statuses") List<McpStatus> servers) {
    assertThat(Control.servers(answer(servers))).isEqualTo(servers);
  }

  /**
   * Law: the servers an {@code init} line lists read back, without their errors, which it does not
   * carry.
   */
  @Property
  void theServersAnInitLineListsReadBack(@ForAll("statuses") List<McpStatus> servers) {
    var line = JSON.createObjectNode().put("type", "system").put("subtype", "init");
    line.put("session_id", "s");
    var a = line.putArray("mcp_servers");
    for (var s : servers) {
      a.addObject().put("name", s.server()).put("status", s.state().wire());
    }
    var listed =
        ClaudeEvents.parse(line.toString(), Path.of("/r")).stream()
            .filter(ClaudeEvents.Listed.class::isInstance)
            .map(ClaudeEvents.Listed.class::cast)
            .findFirst()
            .orElseThrow();
    assertThat(listed.servers())
        .isEqualTo(servers.stream().map(s -> new McpStatus(s.server(), s.state(), "")).toList());
  }

  @Example
  void aSignInGivesThePageToOpen() {
    var body =
        "{\"authUrl\":\"https://x/a?state=1\",\"requiresUserAction\":true,"
            + "\"callbackExpected\":true,\"callbackPort\":5}";
    assertThat(Control.signIn(body)).contains(new Control.SignIn("https://x/a?state=1", true));
    assertThat(Control.signIn("{\"requiresUserAction\":false,\"callbackExpected\":false}"))
        .contains(new Control.SignIn("", false));
    assertThat(Control.signIn("not json")).isEmpty();
  }

  @Example
  void aBlankModelIsClaudeCodesDefaultAndABlankEffortTheModelsOwn() throws Exception {
    var model = JSON.readTree(Control.render(new Control.Model("m", " ")));
    assertThat(model.path("request").path("model").asText()).isEqualTo("default");
    var effort = JSON.readTree(Control.render(new Control.Effort("e", "")));
    assertThat(effort.path("request").path("settings").path("effortLevel").isNull()).isTrue();
  }

  @Provide
  Arbitrary<List<String>> flagLists() {
    var flag =
        Arbitraries.of(
            "--setting-sources", "--strict-mcp-config", "--mcp-config", "/tmp/m.json", "--add-dir");
    var settings =
        Arbitraries.maps(
                Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(8),
                Arbitraries.strings().ofMaxLength(10))
            .ofMaxSize(3)
            .map(m -> {
              var o = JSON.createObjectNode();
              m.forEach(o::put);
              return List.of("--settings", o.toString());
            });
    return Arbitraries.oneOf(flag.map(List::of), settings)
        .list()
        .ofMaxSize(6)
        .map(parts -> parts.stream().flatMap(List::stream).toList());
  }

  /**
   * Hooks off: one {@code --settings}, last; its JSON is the last settings given with {@code
   * disableAllHooks} true; every other flag kept in order.
   */
  @Property
  void hooksOffKeepsTheSettingsAndTheOtherFlags(@ForAll("flagLists") List<String> flags)
      throws Exception {
    var out = Control.hooksOff(flags, v -> v);
    assertThat(out.stream().filter("--settings"::equals).count()).isEqualTo(1);
    assertThat(out.get(out.size() - 2)).isEqualTo("--settings");
    var expected = JSON.createObjectNode();
    var others = new ArrayList<String>();
    for (int i = 0; i < flags.size(); i++) {
      if (flags.get(i).equals("--settings")) {
        expected = (ObjectNode) JSON.readTree(flags.get(++i));
      } else {
        others.add(flags.get(i));
      }
    }
    expected.put("disableAllHooks", true);
    assertThat(JSON.readTree(out.getLast())).isEqualTo(expected);
    assertThat(out.subList(0, out.size() - 2)).isEqualTo(others);
  }

  /** A settings file it is pointed at is read, and what is not JSON counts as no settings. */
  @Example
  void hooksOffReadsTheSettingsFile() {
    var read = Map.of("/a.json", "{\"model\":\"opus\"}", "/b.json", "not json");
    assertThat(Control.hooksOff(List.of("--settings", "/a.json"), read::get))
        .containsExactly("--settings", "{\"model\":\"opus\",\"disableAllHooks\":true}");
    assertThat(Control.hooksOff(List.of("--settings", "/b.json"), read::get))
        .containsExactly("--settings", "{\"disableAllHooks\":true}");
  }
}
