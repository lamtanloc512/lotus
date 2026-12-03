package lotus.agent.codex;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lotus.agent.AgentEvent;
import lotus.agent.Todo;

/**
 * What a message of {@code codex app-server} (its JSON-RPC protocol, version 2) means for a session: the thread's
 * notifications ({@code item/started}, {@code item/completed}, deltas, the plan, token use, {@code turn/completed})
 * and its requests for approval read as Lotuspad's events. Pure: no I/O; a message it does not know means nothing,
 * so a newer Codex that says more still works.
 */
public final class AppServerEvents {

    private AppServerEvents() {
    }

    /** What a message says. */
    public sealed interface Event permits Agent, Patching, Changed, Ask, CommandStarted, Done, Failed {
    }

    /** An event for the transcript as it is. */
    public record Agent(AgentEvent event) implements Event {
        public Agent {
            Objects.requireNonNull(event, "event");
        }
    }

    /** Codex is about to apply a patch to these files (the runner reads their texts before it does). */
    public record Patching(String call, List<CodexEvents.Change> changes) implements Event {
        public Patching {
            Objects.requireNonNull(call, "call");
            changes = List.copyOf(changes);
        }
    }

    /**
     * A patch ended: applied ({@code DONE}), refused by the user ({@code DENIED}) or failed; its files' texts are
     * read from the disk by the runner.
     */
    public record Changed(String call, List<CodexEvents.Change> changes, AgentEvent.Outcome outcome) implements Event {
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
     * @param call    the item it asks about
     * @param tool    {@code execute} for a command, {@code edit_file} for a patch
     * @param input   what it would do, as JSON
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
    public record CommandStarted(String call) implements Event {
    }

    /** The turn finished. */
    public record Done() implements Event {
    }

    /** The turn failed, for {@code message}; {@code stopped} when it was interrupted. */
    public record Failed(String message, boolean stopped) implements Event {
        public Failed {
            Objects.requireNonNull(message, "message");
        }
    }

    /** What {@code msg} says for thread {@code thread}; nothing for another thread's messages. */
    public static List<Event> read(JsonNode msg, String thread) {
        var method = msg.path("method").asText("");
        var params = msg.path("params");
        if (!params.path("threadId").asText(thread).equals(thread)) {
            return List.of();
        }
        return switch (method) {
            case "item/agentMessage/delta" -> List.of(new Agent(new AgentEvent.Text(params.path("itemId").asText(),
                    params.path("delta").asText(""))));
            case "item/reasoning/textDelta", "item/reasoning/summaryTextDelta" -> List.of(new Agent(
                    new AgentEvent.Thinking(params.path("itemId").asText(), params.path("delta").asText(""))));
            case "item/started" -> started(params.path("item"));
            case "item/completed" -> completed(params.path("item"));
            case "turn/plan/updated" -> {
                var todos = new ArrayList<Todo>();
                for (var step : params.path("plan")) {
                    var t = new Todo(step.path("step").asText(""), switch (step.path("status").asText("")) {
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
            case "thread/tokenUsage/updated" -> List.of(new Agent(usage(params.path("tokenUsage"))));
            case "turn/completed" -> {
                var turn = params.path("turn");
                yield switch (turn.path("status").asText("completed")) {
                    case "failed" -> List.of(new Failed(turn.path("error").path("message").asText("Codex failed"), false));
                    case "interrupted" -> List.of(new Failed("", true));
                    default -> List.of(new Done());
                };
            }
            case "item/commandExecution/requestApproval", "execCommandApproval" -> {
                var command = params.path("command").isArray() ? String.join(" ", strings(params.path("command")))
                        : params.path("command").asText("");
                yield List.of(new Ask(msg.path("id"), params.path("itemId").asText(params.path("callId").asText("")),
                        "execute", CodexEvents.object("command", command)));
            }
            case "item/fileChange/requestApproval", "applyPatchApproval" -> List.of(new Ask(msg.path("id"),
                    params.path("itemId").asText(params.path("callId").asText("")), "edit_file",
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
     * The usage a {@code thread/tokenUsage/updated} carries. {@code last} is the newest model call and
     * {@code total} the thread's sum over every call, so only {@code last} says what is in the window. Its
     * {@code inputTokens} already include the {@code cachedInputTokens} (Codex's own non-cached input is
     * input minus cached), so adding them again counts the cache twice; Codex measures the window as that call's
     * {@code totalTokens}: what it read plus what it wrote, which the next call reads back.
     */
    static AgentEvent.Usage usage(JsonNode tokenUsage) {
        var last = tokenUsage.path("last");
        long input = last.path("inputTokens").asLong(0);
        long output = last.path("outputTokens").asLong(0);
        long total = last.path("totalTokens").asLong(0);
        return new AgentEvent.Usage(clamp(total > 0 ? total : input + output), clamp(last.path("cachedInputTokens").asLong(0)),
                clamp(output), clamp(tokenUsage.path("modelContextWindow").asLong(0)));
    }

    private static int clamp(long n) {
        return Math.clamp(n, 0, Integer.MAX_VALUE);
    }

    private static List<Event> started(JsonNode item) {
        var id = item.path("id").asText();
        return switch (item.path("type").asText()) {
            case "commandExecution" -> List.of(new Agent(new AgentEvent.ToolCall(id, "execute",
                    CodexEvents.object("command", item.path("command").asText()), "")), new CommandStarted(id));
            case "mcpToolCall" -> List.of(new Agent(new AgentEvent.ToolCall(id,
                    item.path("server").asText() + "." + item.path("tool").asText(),
                    item.path("arguments").isMissingNode() ? "{}" : item.path("arguments").toString(), "")));
            case "webSearch" -> List.of(new Agent(new AgentEvent.ToolCall(id, "web_search",
                    CodexEvents.object("query", item.path("query").asText()), "")));
            case "fileChange" -> List.of(new Patching(id, changes(item)));
            default -> List.of();
        };
    }

    private static List<CodexEvents.Change> changes(JsonNode item) {
        var changes = new ArrayList<CodexEvents.Change>();
        for (var c : item.path("changes")) {
            var kind = switch (c.path("kind").path("type").asText(c.path("kind").asText(""))) {
                case "add" -> CodexEvents.Kind.ADD;
                case "delete" -> CodexEvents.Kind.DELETE;
                default -> CodexEvents.Kind.UPDATE;
            };
            changes.add(new CodexEvents.Change(c.path("path").asText(), kind));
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
                var outcome = status.equals("declined") ? AgentEvent.Outcome.DENIED
                        : status.equals("completed") && item.path("exitCode").asInt(0) == 0 ? AgentEvent.Outcome.DONE
                        : AgentEvent.Outcome.FAILED;
                yield List.of(new Agent(new AgentEvent.ToolResult(id, outcome == AgentEvent.Outcome.DENIED
                        ? "The user said no." : output, outcome)));
            }
            case "mcpToolCall" -> {
                boolean ok = item.path("status").asText().equals("completed");
                yield List.of(new Agent(new AgentEvent.ToolResult(id, ok ? item.path("result").toString()
                        : item.path("error").path("message").asText(), ok ? AgentEvent.Outcome.DONE : AgentEvent.Outcome.FAILED)));
            }
            case "webSearch" -> List.of(new Agent(new AgentEvent.ToolResult(id, "", AgentEvent.Outcome.DONE)));
            case "fileChange" -> List.of(new Changed(id, changes(item), switch (item.path("status").asText("")) {
                case "completed" -> AgentEvent.Outcome.DONE;
                case "declined" -> AgentEvent.Outcome.DENIED;
                default -> AgentEvent.Outcome.FAILED;
            }));
            default -> List.of(); // messages come as deltas; the rest is Codex's own
        };
    }
}
