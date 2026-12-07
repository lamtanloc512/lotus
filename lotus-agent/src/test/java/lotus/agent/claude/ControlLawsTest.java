package lotus.agent.claude;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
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
}
