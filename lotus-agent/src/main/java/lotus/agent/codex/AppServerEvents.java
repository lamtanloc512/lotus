package lotus.agent.codex;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.RateLimits;
import lotus.agent.Session;
import lotus.agent.Todo;

/**
 * What a message of {@code codex app-server} (its JSON-RPC protocol, version 2) means for a
 * session: the thread's notifications ({@code item/started}, {@code item/completed}, deltas, the
 * plan, token use, {@code turn/completed}) and its requests for approval read as Lotuspad's events,
 * and its sub-agents: which thread started which ({@link #spawned}: a spawn's receivers, a
 * multi-agent v2 activity, a new thread's parent) and what the calls of its agent tools say of them
 * ({@link AgentEvent.SubAgent}), never a tool card. Pure: no I/O; a message it does not know means
 * nothing, so a newer Codex that says more still works.
 */
public final class AppServerEvents {

  private AppServerEvents() {}

  /** What a message says. */
  public sealed interface Event
      permits Agent, Patching, Changed, Ask, CommandStarted, Input, Done, Failed {}

  /** An event for the transcript as it is. */
  public record Agent(AgentEvent event) implements Event {
    public Agent {
      Objects.requireNonNull(event, "event");
    }
  }

  /**
   * Codex is about to apply a patch to these files (the runner reads their texts before it does).
   */
  public record Patching(String call, List<CodexEvents.Change> changes) implements Event {
    public Patching {
      Objects.requireNonNull(call, "call");
      changes = List.copyOf(changes);
    }
  }

  /**
   * A patch ended: applied ({@code DONE}), refused by the user ({@code DENIED}) or failed; its
   * files' texts are read from the disk by the runner.
   */
  public record Changed(String call, List<CodexEvents.Change> changes, AgentEvent.Outcome outcome)
      implements Event {
    public Changed {
      Objects.requireNonNull(call, "call");
      changes = List.copyOf(changes);
      Objects.requireNonNull(outcome, "outcome");
    }
  }

  /**
   * Codex asks whether it may run a command or apply a patch.
   *
   * @param request the JSON-RPC request's id, which the answer names
   * @param call the item it asks about
   * @param tool {@code execute} for a command, {@code edit_file} for a patch
   * @param input what it would do, as JSON
   */
  public record Ask(JsonNode request, String call, String tool, String input) implements Event {
    public Ask {
      Objects.requireNonNull(request, "request");
      Objects.requireNonNull(call, "call");
      Objects.requireNonNull(tool, "tool");
      Objects.requireNonNull(input, "input");
    }
  }

  /** A command started: what it changes in the folder is looked for when it ends. */
  public record CommandStarted(String call) implements Event {}

  /**
   * The user's words went into the thread (a {@code userMessage} item), under the client id they
   * were sent with: {@code turn/steer}'s {@code clientUserMessageId}, or {@code ""} for none (a
   * turn's own request).
   */
  public record Input(String client) implements Event {
    public Input {
      Objects.requireNonNull(client, "client");
    }
  }

  /** The turn finished. */
  public record Done() implements Event {}

  /** The turn failed, for {@code message}; {@code stopped} when it was interrupted. */
  public record Failed(String message, boolean stopped) implements Event {
    public Failed {
      Objects.requireNonNull(message, "message");
    }
  }

  /** Thread {@code parent} started thread {@code child}, which a sub-agent runs in. */
  public record Spawn(String parent, String child) {
    public Spawn {
      Objects.requireNonNull(parent, "parent");
      Objects.requireNonNull(child, "child");
    }
  }

  /**
   * The thread {@code msg} is about: its {@code threadId}, or for {@code thread/started} the thread
   * that started the new one ({@code ""} when it says none).
   */
  public static String thread(JsonNode msg) {
    var params = msg.path("params");
    if (msg.path("method").asText("").equals("thread/started")) {
      return parent(params.path("thread"));
    }
    return params.path("threadId").asText("");
  }

  /**
   * The usage limits a {@code RateLimitSnapshot} reports: its primary and secondary windows, each
   * the share used and when it starts again; a window it leaves out, as a rolling update may, is
   * not reported.
   */
  static List<Event> limits(JsonNode snapshot) {
    var windows = new ArrayList<RateLimits.Window>();
    for (var key : List.of("primary", "secondary")) {
      var w = snapshot.path(key);
      if (w.path("usedPercent").isNumber()) {
        windows.add(
            new RateLimits.Window(
                key,
                RateLimits.label(w.path("windowDurationMins").asLong(0)),
                w.path("usedPercent").asDouble() / 100,
                w.path("resetsAt").asLong(0)));
      }
    }
    return windows.isEmpty()
        ? List.of()
        : List.of(new Agent(new AgentEvent.Limits(Codex.NAME, new RateLimits(windows))));
  }

  /**
   * The threads {@code msg} says one thread started for a sub-agent: a spawn's receivers, an
   * activity, a new thread.
   */
  public static List<Spawn> spawned(JsonNode msg) {
    var params = msg.path("params");
    var out = new ArrayList<Spawn>();
    switch (msg.path("method").asText("")) {
      case "item/started", "item/completed" -> {
        var item = params.path("item");
        var from = params.path("threadId").asText("");
        switch (item.path("type").asText("")) {
          case "collabAgentToolCall" -> {
            var sender = item.path("senderThreadId").asText(from);
            for (var r : item.path("receiverThreadIds")) {
              if (!sender.isEmpty() && !r.asText("").isEmpty() && !r.asText().equals(sender)) {
                out.add(new Spawn(sender, r.asText()));
              }
            }
          }
          case "subAgentActivity" -> {
            var child = item.path("agentThreadId").asText("");
            if (!from.isEmpty() && !child.isEmpty() && !child.equals(from)) {
              out.add(new Spawn(from, child));
            }
          }
          default -> {}
        }
      }
      case "thread/started" -> {
        var t = params.path("thread");
        var parent = parent(t);
        var id = t.path("id").asText("");
        if (!parent.isEmpty() && !id.isEmpty() && !id.equals(parent)) {
          out.add(new Spawn(parent, id));
        }
      }
      default -> {}
    }
    return out;
  }

  /**
   * The thread that started {@code thread}, from its {@code parentThreadId} or its source ({@code
   * ""}: none).
   */
  private static String parent(JsonNode thread) {
    var direct = thread.path("parentThreadId").asText("");
    return !direct.isEmpty()
        ? direct
        : thread
            .path("source")
            .path("subAgent")
            .path("thread_spawn")
            .path("parent_thread_id")
            .asText("");
  }

  /**
   * What a thread's description ({@code thread/read}'s answer, {@code thread/started}'s thread)
   * says of the sub-agent that runs in it: its nickname, role and model, and with {@code task} its
   * first message as its task.
   */
  public static AgentEvent.SubAgent described(JsonNode thread, boolean task) {
    var spawn = thread.path("source").path("subAgent").path("thread_spawn");
    return new AgentEvent.SubAgent(
        thread.path("id").asText(""),
        text(thread.path("agentNickname"), spawn.path("agent_nickname")),
        text(thread.path("agentRole"), spawn.path("agent_role")),
        task ? thread.path("preview").asText("").strip() : "",
        thread.path("model").asText(""),
        Session.AgentState.RUNNING,
        "");
  }

  private static String text(JsonNode first, JsonNode second) {
    return first.isTextual() && !first.asText().isBlank()
        ? first.asText()
        : second.isTextual() ? second.asText() : "";
  }

  /** What {@code msg} says for thread {@code thread}; nothing for another thread's messages. */
  public static List<Event> read(JsonNode msg, String thread) {
    var method = msg.path("method").asText("");
    var params = msg.path("params");
    if (method.equals("thread/started")) {
      var t = params.path("thread");
      return parent(t).equals(thread) && !t.path("id").asText("").isEmpty()
          ? List.of(new Agent(described(t, false)))
          : List.of();
    }
    if (method.equals("account/rateLimits/updated")) {
      return limits(params.path("rateLimits"));
    }
    if (!params.path("threadId").asText(thread).equals(thread)) {
      return List.of();
    }
    return switch (method) {
      case "item/agentMessage/delta" ->
          List.of(
              new Agent(
                  new AgentEvent.Text(
                      params.path("itemId").asText(), params.path("delta").asText(""))));
      case "item/reasoning/textDelta", "item/reasoning/summaryTextDelta" ->
          List.of(
              new Agent(
                  new AgentEvent.Thinking(
                      params.path("itemId").asText(), params.path("delta").asText(""))));
      case "item/started" -> started(params.path("item"));
      case "item/completed" -> completed(params.path("item"));
      case "turn/plan/updated" -> {
        var todos = new ArrayList<Todo>();
        for (var step : params.path("plan")) {
          var t =
              new Todo(
                  step.path("step").asText(""),
                  switch (step.path("status").asText("")) {
                    case "completed" -> Todo.State.DONE;
                    case "inProgress" -> Todo.State.ACTIVE;
                    default -> Todo.State.PENDING;
                  });
          if (!t.text().isEmpty()) {
            todos.add(t);
          }
        }
        yield List.of(new Agent(new AgentEvent.Todos(todos)));
      }
      case "thread/tokenUsage/updated" -> {
        var tokens = params.path("tokenUsage");
        var call = call(tokens);
        yield call.isEmpty()
            ? List.of(new Agent(usage(tokens)))
            : List.of(new Agent(usage(tokens)), new Agent(call.get()));
      }
      case "turn/completed" -> {
        var turn = params.path("turn");
        yield switch (turn.path("status").asText("completed")) {
          case "failed" ->
              List.of(new Failed(turn.path("error").path("message").asText("Codex failed"), false));
          case "interrupted" -> List.of(new Failed("", true));
          default -> List.of(new Done());
        };
      }
      case "item/commandExecution/requestApproval", "execCommandApproval" -> {
        var command =
            params.path("command").isArray()
                ? String.join(" ", strings(params.path("command")))
                : params.path("command").asText("");
        yield List.of(
            new Ask(
                msg.path("id"),
                params.path("itemId").asText(params.path("callId").asText("")),
                "execute",
                CodexEvents.object("command", command)));
      }
      case "item/fileChange/requestApproval", "applyPatchApproval" ->
          List.of(
              new Ask(
                  msg.path("id"),
                  params.path("itemId").asText(params.path("callId").asText("")),
                  "edit_file",
                  CodexEvents.object("reason", params.path("reason").asText(""))));
      default -> List.of();
    };
  }

  private static List<String> strings(JsonNode array) {
    var out = new ArrayList<String>();
    array.forEach(n -> out.add(n.asText()));
    return out;
  }

  /**
   * The usage a {@code thread/tokenUsage/updated} carries. {@code last} is the newest model call
   * and {@code total} the thread's sum over every call, so only {@code last} says what is in the
   * window. Its {@code inputTokens} already include the {@code cachedInputTokens} (Codex's own
   * non-cached input is input minus cached), so adding them again counts the cache twice; Codex
   * measures the window as that call's {@code totalTokens}: what it read plus what it wrote, which
   * the next call reads back.
   */
  static AgentEvent.Usage usage(JsonNode tokenUsage) {
    var last = tokenUsage.path("last");
    long input = last.path("inputTokens").asLong(0);
    long output = last.path("outputTokens").asLong(0);
    long total = last.path("totalTokens").asLong(0);
    return new AgentEvent.Usage(
        clamp(total > 0 ? total : input + output),
        clamp(last.path("cachedInputTokens").asLong(0)),
        clamp(output),
        clamp(tokenUsage.path("modelContextWindow").asLong(0)));
  }

  /**
   * The model call a {@code thread/tokenUsage/updated} reports (ADR 0125): {@code last}'s input
   * (cached part included) as its context, its cached input and its output. Codex says nothing of
   * when the call ran, so it has no times. Its id is the thread's running total after it, so the
   * same report heard twice is one call; nothing when {@code last} counted no tokens.
   */
  static Optional<AgentEvent.Call> call(JsonNode tokenUsage) {
    var last = tokenUsage.path("last");
    long input = last.path("inputTokens").asLong(0);
    long output = last.path("outputTokens").asLong(0);
    if (input <= 0 && output <= 0) {
      return Optional.empty();
    }
    var total = tokenUsage.path("total").path("totalTokens").asLong(0);
    return Optional.of(
        AgentEvent.Call.of(total > 0 ? "codex-" + total : "")
            .tokens(
                clamp(input), clamp(last.path("cachedInputTokens").asLong(0)), clamp(output)));
  }

  private static int clamp(long n) {
    return Math.clamp(n, 0, Integer.MAX_VALUE);
  }

  private static List<Event> started(JsonNode item) {
    var id = item.path("id").asText();
    return switch (item.path("type").asText()) {
      case "userMessage" -> List.of(new Input(item.path("clientId").asText("")));
      case "commandExecution" ->
          List.of(
              new Agent(
                  new AgentEvent.ToolCall(
                      id,
                      "execute",
                      CodexEvents.object("command", item.path("command").asText()),
                      "")),
              new CommandStarted(id));
      case "mcpToolCall" ->
          List.of(
              new Agent(
                  new AgentEvent.ToolCall(
                      id,
                      item.path("server").asText() + "." + item.path("tool").asText(),
                      item.path("arguments").isMissingNode()
                          ? "{}"
                          : item.path("arguments").toString(),
                      "")));
      case "webSearch" ->
          List.of(
              new Agent(
                  new AgentEvent.ToolCall(
                      id,
                      "web_search",
                      CodexEvents.object("query", item.path("query").asText()),
                      "")));
      case "fileChange" -> List.of(new Patching(id, changes(item)));
      case "collabAgentToolCall" -> collab(item, true);
      default -> List.of();
    };
  }

  /**
   * A call of Codex's tools for sub-agents: a spawn names the new agent, its task and model; the
   * others say where the agents they reach are ({@code agentsStates}), and sending one work sets it
   * working.
   */
  private static List<Event> collab(JsonNode item, boolean started) {
    var tool = item.path("tool").asText("");
    var states = item.path("agentsStates");
    var out = new ArrayList<Event>();
    for (var r : item.path("receiverThreadIds")) {
      var id = r.asText("");
      if (id.isEmpty()) {
        continue;
      }
      var known = states.path(id);
      var state = known.isObject() ? state(known.path("status").asText("")) : null;
      var error = state == Session.AgentState.FAILED ? known.path("message").asText("") : "";
      if (tool.equals("spawnAgent")) {
        out.add(
            new Agent(
                new AgentEvent.SubAgent(
                    id,
                    "",
                    "",
                    item.path("prompt").asText("").strip(),
                    item.path("model").asText(""),
                    state == null ? Session.AgentState.RUNNING : state,
                    error)));
      } else if (state != null) {
        out.add(new Agent(new AgentEvent.SubAgent(id, "", "", "", "", state, error)));
      } else if (started
          && List.of("sendInput", "sendMessage", "followupTask", "resumeAgent").contains(tool)) {
        out.add(new Agent(AgentEvent.SubAgent.state(id, Session.AgentState.RUNNING)));
      }
    }
    return out;
  }

  /** A sub-agent's status as Codex names it. */
  private static Session.AgentState state(String status) {
    return switch (status) {
      case "completed" -> Session.AgentState.DONE;
      case "errored", "notFound" -> Session.AgentState.FAILED;
      case "interrupted", "shutdown" -> Session.AgentState.STOPPED;
      default -> Session.AgentState.RUNNING; // pendingInit, running
    };
  }

  /**
   * A sub-agent's activity (multi-agent v2): started or spoken to, it works; interrupted, it
   * stopped.
   */
  private static List<Event> activity(JsonNode item) {
    var id = item.path("agentThreadId").asText("");
    if (id.isEmpty()) {
      return List.of();
    }
    var path = item.path("agentPath").asText("");
    var name = path.substring(path.lastIndexOf('/') + 1);
    var state =
        switch (item.path("kind").asText("")) {
          case "interrupted" -> Session.AgentState.STOPPED;
          case "completed" -> Session.AgentState.DONE;
          default -> Session.AgentState.RUNNING;
        };
    return List.of(
        new Agent(
            new AgentEvent.SubAgent(id, name, "", "", item.path("model").asText(""), state, "")));
  }

  private static List<CodexEvents.Change> changes(JsonNode item) {
    var changes = new ArrayList<CodexEvents.Change>();
    for (var c : item.path("changes")) {
      var kind =
          switch (c.path("kind").path("type").asText(c.path("kind").asText(""))) {
            case "add" -> CodexEvents.Kind.ADD;
            case "delete" -> CodexEvents.Kind.DELETE;
            default -> CodexEvents.Kind.UPDATE;
          };
      changes.add(
          new CodexEvents.Change(
              c.path("path").asText(), kind, Optional.ofNullable(c.path("diff").textValue())));
    }
    return changes;
  }

  private static List<Event> completed(JsonNode item) {
    var id = item.path("id").asText();
    return switch (item.path("type").asText()) {
      case "commandExecution" -> {
        var output = item.path("aggregatedOutput").asText("");
        if (output.length() > CodexEvents.MAX_OUTPUT) {
          output = output.substring(0, CodexEvents.MAX_OUTPUT) + "\n…";
        }
        var status = item.path("status").asText("");
        var outcome =
            status.equals("declined")
                ? AgentEvent.Outcome.DENIED
                : status.equals("completed") && item.path("exitCode").asInt(0) == 0
                    ? AgentEvent.Outcome.DONE
                    : AgentEvent.Outcome.FAILED;
        yield List.of(
            new Agent(
                new AgentEvent.ToolResult(
                    id,
                    outcome == AgentEvent.Outcome.DENIED ? "The user said no." : output,
                    outcome)));
      }
      case "mcpToolCall" -> {
        boolean ok = item.path("status").asText().equals("completed");
        yield List.of(
            new Agent(
                new AgentEvent.ToolResult(
                    id,
                    ok
                        ? item.path("result").toString()
                        : item.path("error").path("message").asText(),
                    ok ? AgentEvent.Outcome.DONE : AgentEvent.Outcome.FAILED)));
      }
      case "webSearch" ->
          List.of(new Agent(new AgentEvent.ToolResult(id, "", AgentEvent.Outcome.DONE)));
      case "fileChange" ->
          List.of(
              new Changed(
                  id,
                  changes(item),
                  switch (item.path("status").asText("")) {
                    case "completed" -> AgentEvent.Outcome.DONE;
                    case "declined" -> AgentEvent.Outcome.DENIED;
                    default -> AgentEvent.Outcome.FAILED;
                  }));
      case "collabAgentToolCall" -> collab(item, false);
      case "subAgentActivity" -> activity(item);
      default -> List.of(); // messages come as deltas; the rest is Codex's own
    };
  }
}
