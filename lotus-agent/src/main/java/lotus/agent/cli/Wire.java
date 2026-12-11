package lotus.agent.cli;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Locale;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.Todo;

/**
 * The agent's events as the outside sees them: JSON lines for scripts ({@code --json}), and the
 * session updates of the Agent Client Protocol (ACP, version 1) for editors. Pure.
 */
public final class Wire {

  private Wire() {}

  static final ObjectMapper JSON = new ObjectMapper();

  /**
   * {@code e} as one JSON object, its {@code type} naming the kind: what {@code --json} prints, a
   * line each.
   */
  public static ObjectNode json(AgentEvent e) {
    var o = JSON.createObjectNode();
    switch (e) {
      case AgentEvent.Text(var block, var delta) ->
          o.put("type", "text").put("block", block).put("text", delta);
      case AgentEvent.Thinking(var block, var delta) ->
          o.put("type", "thinking").put("block", block).put("text", delta);
      case AgentEvent.ToolCall(var call, var name, var input, var path) ->
          o.put("type", "tool_call")
              .put("id", call)
              .put("name", name)
              .put("input", input)
              .put("path", path);
      case AgentEvent.ToolResult(var call, var output, var outcome) ->
          o.put("type", "tool_result")
              .put("id", call)
              .put("output", output)
              .put("outcome", outcome.name().toLowerCase(Locale.ROOT));
      case AgentEvent.Approval(var reply, var calls) -> {
        o.put("type", "approval").put("reply", reply);
        calls.forEach(o.putArray("calls")::add);
      }
      case AgentEvent.FileChanged(var path, var before, var after) ->
          o.put("type", "file_changed").put("path", path).put("before", before).put("after", after);
      case AgentEvent.Usage(var context, var cached, var output, var window) ->
          o.put("type", "usage")
              .put("context", context)
              .put("cached", cached)
              .put("output", output)
              .put("window", window);
      case AgentEvent.Note(var text) -> o.put("type", "note").put("text", text);
      case AgentEvent.Status(var text) -> o.put("type", "status").put("text", text);
      case AgentEvent.Steered(var id) -> o.put("type", "steered").put("id", id);
      case AgentEvent.Todos(var todos) -> {
        o.put("type", "plan");
        var a = o.putArray("todos");
        todos.forEach(t ->
            a.addObject()
                .put("text", t.text())
                .put("state", t.state().name().toLowerCase(Locale.ROOT)));
      }
      case AgentEvent.Finished(var error, var stopped) ->
          o.put("type", "finished").put("error", error).put("stopped", stopped);
      case AgentEvent.SubAgent(
              var id,
              var name,
              var role,
              var task,
              var model,
              var state,
              var error) ->
          o.put("type", "subagent")
              .put("id", id)
              .put("name", name)
              .put("role", role)
              .put("task", task)
              .put("model", model)
              .put("state", state.name().toLowerCase(Locale.ROOT))
              .put("error", error);
      case AgentEvent.Within(var agent, var inner) -> {
        o.put("type", "within").put("agent", agent);
        o.set("event", json(inner));
      }
      case AgentEvent.Backend(var name, var id) ->
          o.put("type", "backend").put("name", name).put("id", id);
      case AgentEvent.Spent(var dollars) -> o.put("type", "spent").put("dollars", dollars);
      case AgentEvent.Call c ->
          o.put("type", "call")
              .put("id", c.id())
              .put("context", c.context())
              .put("cached", c.cached())
              .put("output", c.output())
              .put("began", c.began())
              .put("first", c.first())
              .put("last", c.last());
      case AgentEvent.Model(var model) -> o.put("type", "model").put("model", model);
      case AgentEvent.Limits(var backend, var limits) -> {
        o.put("type", "limits").put("backend", backend);
        var a = o.putArray("windows");
        limits
            .windows()
            .forEach(w ->
                a.addObject()
                    .put("key", w.key())
                    .put("label", w.label())
                    .put("used", w.used())
                    .put("resets_at", w.resetsAt()));
      }
    }
    return o;
  }

  /**
   * What the plain output shows of {@code e}: text as it streams, a line per tool, the end; empty
   * for the rest.
   */
  public static Optional<String> plain(AgentEvent e) {
    return switch (e) {
      case AgentEvent.Text(var b, var delta) -> Optional.of(delta);
      case AgentEvent.ToolCall(var call, var name, var input, var path) ->
          Optional.of("\n▸ " + name + (path.isEmpty() ? "" : " " + path) + "\n");
      case AgentEvent.ToolResult(var call, var output, var outcome) ->
          outcome == AgentEvent.Outcome.DONE
              ? Optional.empty()
              : Optional.of(
                  "  "
                      + outcome.name().toLowerCase(Locale.ROOT)
                      + ": "
                      + output.strip().lines().findFirst().orElse("")
                      + "\n");
      case AgentEvent.Note(var text) -> Optional.of("\n[" + text + "]\n");
      case AgentEvent.Todos(var todos) -> Optional.of("\n" + Todo.render(todos));
      case AgentEvent.SubAgent(
              var id,
              var name,
              var role,
              var task,
              var model,
              var state,
              var error) ->
          state == Session.AgentState.RUNNING && !task.isEmpty()
              ? Optional.of(
                  "\n▸ subagent "
                      + (name.isEmpty() ? role : name)
                      + ": "
                      + task.strip().lines().findFirst().orElse("")
                      + "\n")
              : Optional.empty();
      case AgentEvent.Finished(var error, var stopped) ->
          Optional.of(
              stopped ? "\n[stopped]\n" : error.isEmpty() ? "\n" : "\nError: " + error + "\n");
      default -> Optional.empty();
    };
  }

  /** The ACP tool kind of a tool. */
  static String kind(String tool) {
    var t = tool.contains("›") ? tool.substring(tool.lastIndexOf('›') + 1).strip() : tool;
    return switch (t) {
      case "read_file", "list_files", "diagnostics", "skill", "read_background" -> "read";
      case "glob_files", "grep_files" -> "search";
      case "write_file", "edit_file", "multi_edit", "notebook_edit" -> "edit";
      case "web_search" -> "search";
      case "execute", "start_background", "stop_background" -> "execute";
      case "web_fetch" -> "fetch";
      case "todo_write", "task" -> "think";
      default -> "other";
    };
  }

  /**
   * {@code e} as an ACP {@code session/update}'s {@code update}, if it is one: message and thought
   * chunks, tool calls and their updates, the plan. A file change becomes a diff on {@code
   * lastCall}, the call that made it.
   */
  public static Optional<ObjectNode> acp(AgentEvent e, String lastCall) {
    var o = JSON.createObjectNode();
    switch (e) {
      case AgentEvent.Text(var b, var delta) -> {
        o.put("sessionUpdate", "agent_message_chunk");
        o.putObject("content").put("type", "text").put("text", delta);
      }
      case AgentEvent.Thinking(var b, var delta) -> {
        o.put("sessionUpdate", "agent_thought_chunk");
        o.putObject("content").put("type", "text").put("text", delta);
      }
      case AgentEvent.ToolCall(var call, var name, var input, var path) -> {
        o.put("sessionUpdate", "tool_call")
            .put("toolCallId", call)
            .put("title", name + (path.isEmpty() ? "" : " " + path))
            .put("kind", kind(name))
            .put("status", "pending");
        if (!path.isEmpty()) {
          o.putArray("locations").addObject().put("path", path);
        }
        try {
          o.set("rawInput", JSON.readTree(input.isBlank() ? "{}" : input));
        } catch (JsonProcessingException ex) {
          o.putObject("rawInput").put("text", input);
        }
      }
      case AgentEvent.ToolResult(var call, var output, var outcome) -> {
        o.put("sessionUpdate", "tool_call_update")
            .put("toolCallId", call)
            .put("status", outcome == AgentEvent.Outcome.DONE ? "completed" : "failed");
        var item = o.putArray("content").addObject().put("type", "content");
        item.putObject("content").put("type", "text").put("text", output);
      }
      case AgentEvent.FileChanged(var path, var before, var after) -> {
        if (lastCall.isEmpty()) {
          return Optional.empty();
        }
        o.put("sessionUpdate", "tool_call_update").put("toolCallId", lastCall);
        o.putArray("content")
            .addObject()
            .put("type", "diff")
            .put("path", path)
            .put("oldText", before)
            .put("newText", after);
      }
      case AgentEvent.Todos(var todos) -> {
        o.put("sessionUpdate", "plan");
        var entries = o.putArray("entries");
        for (var t : todos) {
          entries
              .addObject()
              .put("content", t.text())
              .put("priority", "medium")
              .put(
                  "status",
                  switch (t.state()) {
                    case PENDING -> "pending";
                    case ACTIVE -> "in_progress";
                    case DONE -> "completed";
                  });
        }
      }
      case AgentEvent.Note(var text) -> {
        o.put("sessionUpdate", "agent_message_chunk");
        o.putObject("content").put("type", "text").put("text", "\n[" + text + "]\n");
      }
      default -> {
        return Optional.empty(); // approvals, usage and the end are the server's to handle
      }
    }
    return Optional.of(o);
  }
}
