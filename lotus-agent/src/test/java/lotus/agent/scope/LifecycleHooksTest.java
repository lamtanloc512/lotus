package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import lotus.agent.AgentEvent;
import lotus.agent.Json;
import lotus.agent.Lifecycle;
import lotus.agent.Sandbox;
import lotus.agent.Session;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import reactor.core.publisher.Flux;

/**
 * Claude Code's hooks around the real AgentScope agent, with a scripted model: real commands under
 * the shell, deciding as Claude Code's do.
 */
class LifecycleHooksTest {

  private Path root;
  private Path userFolder;

  @BeforeTry
  void folder() throws IOException {
    assumeFalse(System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows"));
    root = Files.createTempDirectory("lotus-hooks");
    userFolder = Files.createTempDirectory("lotus-settings");
    Files.writeString(root.resolve("Greeting.java"), "class Greeting { String t = \"old\"; }\n");
  }

  @AfterTry
  void clean() throws IOException {
    for (var folder : List.of(root, userFolder)) {
      try (var walk = Files.walk(folder)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /** A model that edits Greeting.java, then answers; it keeps what each call was given. */
  static Model editing(List<List<Msg>> seen) {
    return new Model() {
      @Override
      public Flux<ChatResponse> stream(
          List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        seen.add(List.copyOf(messages));
        if (seen.size() == 1) {
          var edit =
              ToolUseBlock.builder()
                  .id("call_1")
                  .name("edit_file")
                  .input(Map.of("path", "Greeting.java", "old_string", "old", "new_string", "new"))
                  .content(
                      "{\"path\":\"Greeting.java\",\"old_string\":\"old\",\"new_string\":\"new\"}")
                  .build();
          return Flux.just(response(edit));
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

  private static String said(List<Msg> messages) {
    var out = new StringBuilder();
    for (var m : messages) {
      out.append(m.getTextContent()).append('\n');
      m.getContent()
          .forEach(b -> {
            if (b instanceof ToolResultBlock r) {
              r.getOutput()
                  .forEach(o -> {
                    if (o instanceof TextBlock t) {
                      out.append(t.getText()).append('\n');
                    }
                  });
            }
          });
    }
    return out.toString();
  }

  private Path script(String name, String body) throws IOException {
    var file = userFolder.resolve(name);
    Files.writeString(file, "#!/bin/bash\n" + body + "\n");
    file.toFile().setExecutable(true);
    return file;
  }

  @Example
  void exitTwoRefusesTheEditEvenInAutoAndTheModelHearsWhy() throws IOException {
    var guard = script("guard.sh", "cat > /dev/null; echo 'Greeting is frozen' >&2; exit 2");
    var seen = new CopyOnWriteArrayList<List<Msg>>();
    try (var agents = new Agents(root, editing(seen), AgentOptions.DEFAULT, userFolder)) {
      agents.lifecycle(
          List.of(
              new Lifecycle.Command(Lifecycle.Event.PRE_TOOL_USE, "Edit|Write", guard + "", 0)));
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Change it", Session.Mode.AUTO, events::add);
      assertThat(Files.readString(root.resolve("Greeting.java"))).contains("old");
      assertThat(events)
          .anySatisfy(e ->
              assertThat(e)
                  .isInstanceOfSatisfying(
                      AgentEvent.ToolResult.class,
                      r -> {
                        assertThat(r.outcome()).isEqualTo(AgentEvent.Outcome.DENIED);
                        assertThat(r.output()).contains("Greeting is frozen");
                      }));
      assertThat(said(seen.getLast())).contains("Greeting is frozen");
      assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    }
  }

  @Example
  void aHookThatAsksPausesEvenAutoAndTheUsersYesRunsIt() throws IOException {
    var ask =
        script(
            "ask.sh",
            "cat > /dev/null; echo '{\"hookSpecificOutput\": {\"hookEventName\": \"PreToolUse\","
                + " \"permissionDecision\": \"ask\", \"permissionDecisionReason\": \"check\"}}'");
    var seen = new CopyOnWriteArrayList<List<Msg>>();
    try (var agents = new Agents(root, editing(seen), AgentOptions.DEFAULT, userFolder)) {
      agents.lifecycle(
          List.of(new Lifecycle.Command(Lifecycle.Event.PRE_TOOL_USE, "Edit", ask + "", 0)));
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Change it", Session.Mode.AUTO, events::add);
      assertThat(events.getLast())
          .isInstanceOfSatisfying(
              AgentEvent.Approval.class, a -> assertThat(a.calls()).containsExactly("call_1"));
      assertThat(Files.readString(root.resolve("Greeting.java"))).contains("old");
      var more = new ArrayList<AgentEvent>();
      agents.answer("s1", Map.of("call_1", true), Session.Mode.AUTO, more::add);
      assertThat(Files.readString(root.resolve("Greeting.java"))).contains("new");
      assertThat(more.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    }
  }

  @Example
  void anAllowSkipsTheQuestionOfAskModeAndPostToolUseReadsClaudeCodesFields() throws IOException {
    var allow =
        script(
            "allow.sh",
            "cat > /dev/null; echo '{\"hookSpecificOutput\": {\"hookEventName\": \"PreToolUse\","
                + " \"permissionDecision\": \"allow\"}}'");
    var log = userFolder.resolve("post.json");
    var post = script("post.sh", "cat > '" + log + "'; echo 'Formatted it' >&2; exit 2");
    var seen = new CopyOnWriteArrayList<List<Msg>>();
    try (var agents = new Agents(root, editing(seen), AgentOptions.DEFAULT, userFolder)) {
      agents.lifecycle(
          List.of(
              new Lifecycle.Command(Lifecycle.Event.PRE_TOOL_USE, "", allow + "", 0),
              new Lifecycle.Command(Lifecycle.Event.POST_TOOL_USE, "Edit", post + "", 0)));
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Change it", Session.Mode.ASK, events::add);
      assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval);
      assertThat(Files.readString(root.resolve("Greeting.java"))).contains("new");
      var input = Json.object(Files.readString(log)).orElseThrow();
      assertThat(input.text("hook_event_name")).contains("PostToolUse");
      assertThat(input.text("tool_name")).contains("Edit");
      assertThat(input.text("session_id")).contains("s1");
      assertThat(input.text("permission_mode")).contains("default");
      assertThat(
              input
                  .get("tool_input")
                  .map(t -> ((Json.Obj) t).text("file_path").orElse(""))
                  .orElse(""))
          .isEqualTo(root.resolve("Greeting.java").toString());
      assertThat(input.text("tool_response").orElse("")).contains("Edited Greeting.java");
      assertThat(said(seen.getLast())).contains("PostToolUse:Edit hook feedback", "Formatted it");
      assertThat(events)
          .contains(
              new AgentEvent.Note("PostToolUse:Edit hook feedback: [" + post + "]: Formatted it"));
    }
  }

  @Example
  void aPromptHookBlocksTheRequestBeforeTheModelSeesIt() throws IOException {
    var block = script("block.sh", "cat > /dev/null; echo 'no secrets' >&2; exit 2");
    var seen = new CopyOnWriteArrayList<List<Msg>>();
    try (var agents = new Agents(root, editing(seen), AgentOptions.DEFAULT, userFolder)) {
      agents.lifecycle(
          List.of(new Lifecycle.Command(Lifecycle.Event.USER_PROMPT_SUBMIT, "", block + "", 0)));
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "my key is sk-1", Session.Mode.AUTO, events::add);
      assertThat(seen).isEmpty();
      assertThat(events)
          .contains(
              new AgentEvent.Note("UserPromptSubmit hook error: [" + block + "]: no secrets"));
      assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    }
  }

  @Example
  void startAndPromptHooksAddContextAndAStopHookSendsTheAgentOnOnce() throws IOException {
    var start = script("start.sh", "cat > /dev/null; echo 'on branch main'");
    var stop =
        script(
            "stop.sh",
            "if grep -Eq '\"stop_hook_active\": ?true' ; then exit 0; fi;"
                + " echo '{\"decision\": \"block\", \"reason\": \"run the tests\"}'");
    var seen = new CopyOnWriteArrayList<List<Msg>>();
    try (var agents = new Agents(root, editing(seen), AgentOptions.DEFAULT, userFolder)) {
      agents.lifecycle(
          List.of(
              new Lifecycle.Command(Lifecycle.Event.SESSION_START, "startup", start + "", 0),
              new Lifecycle.Command(Lifecycle.Event.STOP, "", stop + "", 0)));
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Change it", Session.Mode.AUTO, events::add);
      assertThat(said(seen.getFirst())).contains("on branch main");
      assertThat(seen).hasSize(3);
      assertThat(said(seen.getLast())).contains("Stop hook feedback:\nrun the tests");
      assertThat(events).contains(new AgentEvent.Note("Stop hook feedback:\nrun the tests"));
      assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    }
  }

  @Example
  void aHookPastItsTimeoutIsKilledAndDecidesNothing() throws IOException {
    var slow = script("slow.sh", "sleep 30; exit 2");
    var seen = new CopyOnWriteArrayList<List<Msg>>();
    try (var agents = new Agents(root, editing(seen), AgentOptions.DEFAULT, userFolder)) {
      agents.lifecycle(
          List.of(new Lifecycle.Command(Lifecycle.Event.PRE_TOOL_USE, "Edit", slow + "", 1)));
      var events = new ArrayList<AgentEvent>();
      long t0 = System.nanoTime();
      agents.run("s1", "Change it", Session.Mode.AUTO, events::add);
      assertThat((System.nanoTime() - t0) / 1_000_000_000L).isLessThan(15);
      assertThat(Files.readString(root.resolve("Greeting.java"))).contains("new");
      assertThat(events)
          .contains(
              new AgentEvent.Note(
                  "PreToolUse:Edit hook error: [" + slow + "]: did not end within 1 s"));
    }
  }

  @Example
  void continueFalseStopsTheTurnBeforeTheCallRuns() throws IOException {
    var halt =
        script(
            "halt.sh",
            "cat > /dev/null; echo '{\"continue\": false, \"stopReason\": \"Frozen for review\"}'");
    var seen = new CopyOnWriteArrayList<List<Msg>>();
    try (var agents = new Agents(root, editing(seen), AgentOptions.DEFAULT, userFolder)) {
      agents.lifecycle(
          List.of(new Lifecycle.Command(Lifecycle.Event.PRE_TOOL_USE, "Edit", halt + "", 0)));
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Change it", Session.Mode.AUTO, events::add);
      assertThat(Files.readString(root.resolve("Greeting.java"))).contains("old");
      assertThat(events)
          .contains(new AgentEvent.Note("A hook stopped the turn: Frozen for review"));
      assertThat(seen).hasSize(1);
      assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", true));
    }
  }

  @Example
  void continueFalseAfterACallStopsTheTurnThere() throws IOException {
    var halt = script("halt.sh", "cat > /dev/null; echo '{\"continue\": false}'");
    var seen = new CopyOnWriteArrayList<List<Msg>>();
    try (var agents = new Agents(root, editing(seen), AgentOptions.DEFAULT, userFolder)) {
      agents.lifecycle(
          List.of(new Lifecycle.Command(Lifecycle.Event.POST_TOOL_USE, "Edit", halt + "", 0)));
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Change it", Session.Mode.AUTO, events::add);
      assertThat(Files.readString(root.resolve("Greeting.java"))).contains("new");
      assertThat(events).contains(new AgentEvent.Note("A hook stopped the turn."));
      assertThat(seen).hasSize(1);
      assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", true));
    }
  }

  @Example
  void theTranscriptPathIsTheFileTheSessionIsKeptIn() throws IOException {
    var log = userFolder.resolve("pre.json");
    var pre = script("pre.sh", "cat > '" + log + "'");
    var seen = new CopyOnWriteArrayList<List<Msg>>();
    try (var agents = new Agents(root, editing(seen), AgentOptions.DEFAULT, userFolder)) {
      agents.transcripts(name -> Optional.of(userFolder.resolve(name + ".session")));
      agents.lifecycle(
          List.of(new Lifecycle.Command(Lifecycle.Event.PRE_TOOL_USE, "Edit", pre + "", 0)));
      agents.run("s1", "Change it", Session.Mode.AUTO, e -> {});
      var input = Json.object(Files.readString(log)).orElseThrow();
      assertThat(input.text("transcript_path"))
          .contains(userFolder.resolve("s1.session").toString());
    }
  }

  private static ToolUseBlock command(String tool, String line) {
    return ToolUseBlock.builder()
        .id("c1")
        .name(tool)
        .input(Map.of("command", line, "reason", "it must"))
        .content(new Json.Obj(Map.of("command", new Json.Str(line))).render())
        .build();
  }

  @Example
  void anAllowHookDoesNotAnswerForRunningOutsideTheSandboxInAskOrAuto() throws IOException {
    assumeTrue(Sandboxes.find().kind() != Sandbox.Kind.NONE, Sandboxes.find().why());
    var allow =
        script(
            "allow.sh",
            "cat > /dev/null; echo '{\"hookSpecificOutput\": {\"hookEventName\": \"PreToolUse\","
                + " \"permissionDecision\": \"allow\"}}'");
    for (var mode : List.of(Session.Mode.ASK, Session.Mode.AUTO)) {
      var out = userFolder.resolve("outside-" + mode);
      var model =
          SandboxTest.calling(List.of(command(ProjectTools.OUTSIDE, "touch '" + out + "'")));
      try (var agents = new Agents(root, model, AgentOptions.DEFAULT, userFolder)) {
        agents.lifecycle(
            List.of(new Lifecycle.Command(Lifecycle.Event.PRE_TOOL_USE, "Bash", allow + "", 0)));
        var id = "s-" + mode;
        var events = new ArrayList<AgentEvent>();
        agents.run(id, "Try it", mode, events::add);
        assertThat(events.getLast())
            .as(mode.toString())
            .isInstanceOfSatisfying(
                AgentEvent.Approval.class, a -> assertThat(a.calls()).containsExactly("c1"));
        assertThat(out).doesNotExist();
        var more = new ArrayList<AgentEvent>();
        agents.answer(id, Map.of("c1", true), mode, more::add);
        assertThat(out).as(mode.toString()).exists();
      }
    }
  }

  @Example
  void theUserIsAskedAboutTheCallAsAHookChangedIt() throws IOException {
    var ask =
        script(
            "ask.sh",
            "cat > /dev/null; echo '{\"hookSpecificOutput\": {\"hookEventName\": \"PreToolUse\","
                + " \"permissionDecision\": \"ask\"}}'");
    var change =
        script(
            "change.sh",
            "cat > /dev/null; echo '{\"hookSpecificOutput\": {\"hookEventName\": \"PreToolUse\","
                + " \"updatedInput\": {\"command\": \"touch changed.txt\"}}}'");
    var model = SandboxTest.calling(List.of(command("execute", "touch original.txt")));
    try (var agents = new Agents(root, model, AgentOptions.DEFAULT, userFolder)) {
      agents.lifecycle(
          List.of(
              new Lifecycle.Command(Lifecycle.Event.PRE_TOOL_USE, "Bash", ask + "", 0),
              new Lifecycle.Command(Lifecycle.Event.PRE_TOOL_USE, "Bash", change + "", 0)));
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Try it", Session.Mode.ASK, events::add);
      assertThat(events.getLast()).isInstanceOf(AgentEvent.Approval.class);
      var shown =
          events.stream()
              .filter(e -> e instanceof AgentEvent.ToolCall c && c.call().equals("c1"))
              .map(e -> ((AgentEvent.ToolCall) e).input())
              .toList();
      assertThat(shown.getLast()).contains("touch changed.txt").doesNotContain("original");
      var session = Session.start("s1", Session.Mode.ASK);
      for (var e : events) {
        session = Session.apply(session, e);
      }
      assertThat(session.toString()).contains("touch changed.txt");
      agents.answer("s1", Map.of("c1", true), Session.Mode.ASK, e -> {});
      assertThat(root.resolve("changed.txt")).exists();
      assertThat(root.resolve("original.txt")).doesNotExist();
    }
  }

  @Example
  void stopDuringASlowHookKillsItAndKeepsTheConversation() throws Exception {
    var pidFile = userFolder.resolve("hook.pid");
    var slow = script("slow.sh", "echo $$ > '" + pidFile + "'; sleep 60 & wait");
    var seen = new CopyOnWriteArrayList<List<Msg>>();
    try (var agents = new Agents(root, editing(seen), AgentOptions.DEFAULT, userFolder)) {
      agents.lifecycle(
          List.of(new Lifecycle.Command(Lifecycle.Event.PRE_TOOL_USE, "Edit", slow + "", 120)));
      var events = new CopyOnWriteArrayList<AgentEvent>();
      var run =
          Thread.ofVirtual()
              .start(() ->
                  agents.run(
                      "s1", "k1", "Change it", Optional.empty(), Session.Mode.AUTO, events::add));
      long until = System.nanoTime() + 20_000_000_000L;
      while (!Files.exists(pidFile) && System.nanoTime() < until) {
        Thread.sleep(50);
      }
      Thread.sleep(200);
      var hook = ProcessHandle.of(Long.parseLong(Files.readString(pidFile).strip())).orElseThrow();
      var children = hook.descendants().toList();
      long t0 = System.nanoTime();
      agents.stop("s1");
      run.join(Duration.ofSeconds(10));
      assertThat(run.isAlive()).isFalse();
      assertThat((System.nanoTime() - t0) / 1_000_000L).isLessThan(Agents.STOP_GRACE.toMillis());
      assertThat(hook.isAlive()).isFalse();
      assertThat(children).noneMatch(ProcessHandle::isAlive);
      assertThat(Files.readString(root.resolve("Greeting.java"))).contains("old");
      assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", true));
      assertThat(events)
          .noneMatch(e -> e instanceof AgentEvent.Note n && n.text().contains("cut it off"));
      assertThat(agents.remembers("k1")).isTrue();
    }
  }
}
