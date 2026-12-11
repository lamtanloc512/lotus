package lotus.agent.opencode;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.scope.Catalog;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.AlphaChars;
import net.jqwik.api.constraints.NotBlank;
import net.jqwik.api.constraints.Size;
import net.jqwik.api.constraints.StringLength;

/**
 * The laws of reading {@code opencode serve}'s event stream ({@link OpenCodeEvents}) and of what
 * Lotuspad tells it ({@link OpenCode#rules}, {@link OpenCode#model}, {@link SignIn}), on lines
 * shaped as OpenCode 2.3.2 sends them.
 */
class OpenCodeEventsLawsTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private static String line(String type, String session, String fields) {
    return "data: {\"id\":\"evt_1\",\"type\":\""
        + type
        + "\",\"data\":{\"sessionID\":\""
        + session
        + "\""
        + (fields.isEmpty() ? "" : "," + fields)
        + "}}";
  }

  private static String q(String s) {
    try {
      return JSON.writeValueAsString(s);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  @Provide
  Arbitrary<String> anyLine() {
    var types =
        Arbitraries.of(
            "session.text.delta",
            "session.tool.called",
            "session.tool.success",
            "session.tool.failed",
            "session.execution.succeeded",
            "session.execution.failed",
            "session.execution.interrupted",
            "permission.asked",
            "session.step.ended");
    return types.map(t -> line(t, "ses_other", "\"id\":\"call_1\",\"delta\":\"x\""));
  }

  /** A line of another session means nothing, and leaves the reader as it was. */
  @Property
  void anotherSessionsLineMeansNothing(@ForAll("anyLine") String line) {
    var r = OpenCodeEvents.Reader.of("ses_mine", "/w");
    var step = OpenCodeEvents.step(r, line);
    assertThat(step.next()).isEqualTo(r);
    assertThat(step.events()).isEmpty();
    assertThat(step.ask()).isEmpty();
    assertThat(step.end()).isEmpty();
  }

  /** A line that is not an event, whatever it holds, means nothing. */
  @Property
  void garbageMeansNothing(@ForAll String line) {
    var r = OpenCodeEvents.Reader.of("ses_mine", "/w");
    var step =
        OpenCodeEvents.step(
            r, line.startsWith("{") || line.startsWith("data:") ? "x" + line : line);
    assertThat(step.events()).isEmpty();
    assertThat(step.end()).isEmpty();
    assertThat(step.next()).isEqualTo(r);
  }

  /** The deltas of a block, read in order, put together are its text. */
  @Property
  void deltasPutTogetherAreTheText(
      @ForAll @Size(max = 12) List<@StringLength(max = 8) String> deltas) {
    var r = OpenCodeEvents.Reader.of("ses_a", "/w");
    var text = new StringBuilder();
    for (var d : deltas) {
      var step =
          OpenCodeEvents.step(
              r,
              line(
                  "session.text.delta",
                  "ses_a",
                  "\"assistantMessageID\":\"msg_1\",\"ordinal\":0,\"delta\":" + q(d)));
      r = step.next();
      for (var e : step.events()) {
        assertThat(e).isInstanceOf(AgentEvent.Text.class);
        assertThat(((AgentEvent.Text) e).block()).isEqualTo("msg_1:0");
        text.append(((AgentEvent.Text) e).delta());
      }
    }
    assertThat(text.toString()).isEqualTo(String.join("", deltas));
  }

  /**
   * A call carries the tool name said when its input started, and its result names the same call.
   */
  @Property
  void aCallCarriesItsToolsName(
      @ForAll @AlphaChars @NotBlank @StringLength(max = 10) String tool,
      @ForAll @AlphaChars @NotBlank @StringLength(max = 10) String call,
      @ForAll boolean fails) {
    var r = OpenCodeEvents.Reader.of("ses_a", "/w");
    var events = new ArrayList<AgentEvent>();
    for (var l :
        List.of(
            line(
                "session.tool.input.started",
                "ses_a",
                "\"id\":" + q(call) + ",\"name\":" + q(tool)),
            line(
                "session.tool.called",
                "ses_a",
                "\"id\":" + q(call) + ",\"input\":{\"path\":\"/w/a.txt\"}"),
            fails
                ? line(
                    "session.tool.failed",
                    "ses_a",
                    "\"id\":"
                        + q(call)
                        + ",\"error\":{\"type\":\"permission.rejected\",\"message\":\"no\"}")
                : line(
                    "session.tool.success",
                    "ses_a",
                    "\"id\":" + q(call) + ",\"content\":[{\"type\":\"text\",\"text\":\"ok\"}]"))) {
      var step = OpenCodeEvents.step(r, l);
      r = step.next();
      events.addAll(step.events());
    }
    assertThat(events)
        .containsExactly(
            new AgentEvent.ToolCall(call, tool, "{\"path\":\"/w/a.txt\"}", "a.txt"),
            new AgentEvent.ToolResult(
                call,
                fails ? "no" : "ok",
                fails ? AgentEvent.Outcome.DENIED : AgentEvent.Outcome.DONE));
  }

  /** Each way a run ends is read as one end, and nothing else is. */
  @Example
  void aRunEndsOnceAsItSays() {
    var r = OpenCodeEvents.Reader.of("ses_a", "/w");
    assertThat(OpenCodeEvents.step(r, line("session.execution.succeeded", "ses_a", "")).end())
        .contains(new OpenCodeEvents.End("", false));
    assertThat(OpenCodeEvents.step(r, line("session.execution.interrupted", "ses_a", "")).end())
        .contains(new OpenCodeEvents.End("", true));
    assertThat(
            OpenCodeEvents.step(
                    r,
                    line(
                        "session.execution.failed",
                        "ses_a",
                        "\"error\":{\"message\":\"no credit\"}"))
                .end())
        .contains(new OpenCodeEvents.End("no credit", false));
    assertThat(OpenCodeEvents.step(r, line("session.step.ended", "ses_a", "")).end()).isEmpty();
  }

  /** A permission request is a question about the call it names. */
  @Example
  void aPermissionIsAsked() {
    var step =
        OpenCodeEvents.step(
            OpenCodeEvents.Reader.of("ses_a", "/w"),
            "data: {\"type\":\"permission.asked\","
                + "\"data\":{\"id\":\"per_1\",\"sessionID\":\"ses_a\",\"action\":\"shell\",\"resources\":[\"ls\"],"
                + "\"source\":{\"type\":\"tool\",\"messageID\":\"msg_1\",\"id\":\"call_9\"}}}");
    assertThat(step.ask()).contains(new OpenCodeEvents.Ask("per_1", "call_9"));
  }

  /** A step's tokens are the context it read, cached part included, and what it wrote. */
  @Example
  void aStepReportsItsTokens() {
    var step =
        OpenCodeEvents.step(
            OpenCodeEvents.Reader.of("ses_a", "/w"),
            line(
                "session.step.ended",
                "ses_a",
                "\"tokens\":{\"input\":163,\"output\":3,\"reasoning\":0,\"cache\":{\"read\":9600,\"write\":0}},"
                    + "\"cost\":0.5"));
    assertThat(step.events())
        .containsExactly(
            new AgentEvent.Usage(9763, 9600, 3, 0),
            new AgentEvent.Call("", 9763, 9600, 3, 0, 0, 0),
            new AgentEvent.Spent(0.5));
  }

  /**
   * A step is one model call (ADR 0125): it begins at OpenCode's own {@code started}, its first
   * token and its end are when their lines came, and its tokens are the step's.
   */
  @Example
  void aStepIsOneTimedCall() {
    var r = OpenCodeEvents.Reader.of("ses_a", "/w");
    var started =
        OpenCodeEvents.step(
            r,
            line(
                "session.step.started",
                "ses_a",
                "\"assistantMessageID\":\"msg_1\",\"agent\":\"build\",\"started\":1700000000000"),
            1_700_000_000_050L);
    var first =
        OpenCodeEvents.step(
            started.next(),
            line("session.step.first-token", "ses_a", "\"assistantMessageID\":\"msg_1\""),
            1_700_000_000_800L);
    var ended =
        OpenCodeEvents.step(
            first.next(),
            line(
                "session.step.ended",
                "ses_a",
                "\"assistantMessageID\":\"msg_1\",\"tokens\":{\"input\":163,\"output\":300,"
                    + "\"reasoning\":0,\"cache\":{\"read\":9600,\"write\":0}},\"cost\":0"),
            1_700_000_004_800L);
    assertThat(started.events()).isEmpty();
    assertThat(first.events()).isEmpty();
    assertThat(ended.events())
        .containsExactly(
            new AgentEvent.Usage(9763, 9600, 300, 0),
            new AgentEvent.Call(
                "", 9763, 9600, 300, 1_700_000_000_000L, 1_700_000_000_800L, 1_700_000_004_800L));
    assertThat(ended.next()).isEqualTo(r);
  }

  /** {@code provider/model} reads back as its two halves; anything else is OpenCode's default. */
  @Property
  void aModelReadsBackAsItsHalves(
      @ForAll @AlphaChars @NotBlank String provider, @ForAll @NotBlank String id) {
    var ref = OpenCode.model(provider + "/" + id);
    assertThat(ref).isPresent();
    assertThat(ref.get().path("providerID").asText()).isEqualTo(provider);
    assertThat(ref.get().path("id").asText()).isEqualTo(id);
    assertThat(OpenCode.model(provider)).isEmpty();
  }

  /**
   * The last rule that matches wins in OpenCode, so Auto never asks and Plan never lets a write or
   * a command run.
   */
  @Property
  void eachModeAllowsWhatItSays(@ForAll Session.Mode mode, @ForAll("actions") String action) {
    var effect = "ask";
    for (var rule : OpenCode.rules(mode)) {
      var a = rule.path("action").asText();
      if (a.equals("*") || a.equals(action)) {
        effect = rule.path("effect").asText();
      }
    }
    boolean reads = List.of("read", "list", "glob", "grep").contains(action);
    boolean edits = List.of("edit", "write", "patch").contains(action);
    switch (mode) {
      case AUTO -> assertThat(effect).isEqualTo("allow");
      case PLAN -> assertThat(effect).isEqualTo(reads ? "allow" : "deny");
      case ASK -> assertThat(effect).isEqualTo(reads ? "allow" : "ask");
      case ACCEPT_EDITS -> assertThat(effect).isEqualTo(reads || edits ? "allow" : "ask");
    }
  }

  @Provide
  Arbitrary<String> actions() {
    return Arbitraries.of(
        "read", "list", "glob", "grep", "edit", "write", "patch", "shell", "webfetch", "task");
  }

  /**
   * Every model OpenCode lists that is on and not deprecated is offered once, as provider/model.
   */
  @Property
  void theModelsListedAreOffered(
      @ForAll @Size(max = 8) List<@AlphaChars @NotBlank @StringLength(max = 6) String> ids,
      @ForAll boolean deprecated)
      throws Exception {
    var items = new ArrayList<String>();
    for (int i = 0; i < ids.size(); i++) {
      items.add(
          "{\"id\":\"x\",\"modelID\":"
              + q(ids.get(i) + i)
              + ",\"providerID\":\"p\",\"name\":\"N\","
              + "\"status\":\""
              + (deprecated && i % 2 == 0 ? "deprecated" : "active")
              + "\","
              + "\"limit\":{\"context\":1000,\"output\":10}}");
    }
    var models =
        OpenCodeEvents.models(JSON.readTree("{\"data\":[" + String.join(",", items) + "]}"));
    var expected = new ArrayList<String>();
    for (int i = 0; i < ids.size(); i++) {
      if (!(deprecated && i % 2 == 0)) {
        expected.add("p/" + ids.get(i) + i);
      }
    }
    assertThat(models).extracting(Catalog.Entry::id).containsExactlyElementsOf(expected);
    assertThat(models)
        .allSatisfy(m -> {
          assertThat(OpenCode.model(m.id())).isPresent();
          assertThat(m.context()).isEqualTo(1000);
        });
  }

  /** The requests waiting in a session are read with the calls they name. */
  @Example
  void theRequestsWaitingAreRead() throws Exception {
    assertThat(
            OpenCodeEvents.pending(
                JSON.readTree(
                    "{\"data\":[{\"id\":\"per_1\",\"sessionID\":\"s\","
                        + "\"action\":\"edit\",\"resources\":[],\"source\":{\"type\":\"tool\",\"messageID\":\"m\","
                        + "\"id\":\"call_1\"}},{\"id\":\"per_2\"}]}")))
        .containsExactly(
            new OpenCodeEvents.Ask("per_1", "call_1"), new OpenCodeEvents.Ask("per_2", ""));
  }

  /** The server's start lines give its loopback address and its password, and nothing else does. */
  @Example
  void theServersStartIsRead() {
    assertThat(OpenCode.started("Server listening on http://127.0.0.1:59192").url())
        .contains("http://127.0.0.1:59192");
    assertThat(OpenCode.started("server password s3cret").password()).contains("s3cret");
    assertThat(OpenCode.started("Server listening on http://0.0.0.0:1").url()).isEmpty();
    assertThat(OpenCode.started("hello"))
        .isEqualTo(new OpenCode.Started(Optional.empty(), Optional.empty()));
  }

  /**
   * A sign-in's answers read as OpenCode gives them; an address that is not the web's is refused.
   */
  @Example
  void aSignInIsRead() throws Exception {
    var attempt =
        SignIn.attempt(
            JSON.readTree(
                "{\"data\":{\"attemptID\":\"att_1\",\"url\":\"https://opencode.ai/console/device?user_code=AB\",\"instructions\":\"Enter"
                    + " code: AB\",\"mode\":\"auto\"}}"));
    assertThat(attempt)
        .contains(
            new SignIn.Attempt(
                "att_1", "https://opencode.ai/console/device?user_code=AB", "Enter code: AB"));
    assertThat(
            SignIn.attempt(
                JSON.readTree("{\"data\":{\"attemptID\":\"a\",\"url\":\"file:///etc\"}}")))
        .isEmpty();
    for (var s : SignIn.Status.values()) {
      var word = s.name().toLowerCase(Locale.ROOT);
      assertThat(SignIn.status(JSON.readTree("{\"data\":{\"status\":\"" + word + "\"}}")))
          .isEqualTo(s);
    }
    assertThat(SignIn.status(JSON.readTree("{}"))).isEqualTo(SignIn.Status.FAILED);
    assertThat(
            SignIn.account(
                SignIn.accounts(
                    JSON.readTree(
                        "{\"data\":[{\"id\":\"opencode-go\",\"connections\":"
                            + "[{\"id\":\"g\"}]},{\"id\":\"opencode\",\"connections\":[{\"id\":\"c\",\"label\":\"Personal\"}]}]}"),
                    SignIn.INTEGRATION)))
        .isEqualTo("Signed in (Personal)");
    assertThat(SignIn.account(List.of())).isEqualTo("Not signed in");
  }
}
