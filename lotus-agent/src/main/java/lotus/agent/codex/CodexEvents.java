package lotus.agent.codex;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.AgentEvent;

/**
 * What one line of {@code codex exec --json} means for the session: Codex's thread and item events
 * ({@code thread.started}, {@code item.started}, {@code item.completed}, {@code turn.completed}...) read as
 * Lotuspad's {@link AgentEvent}s. Pure: no I/O; a line that is not an event means nothing.
 */
public final class CodexEvents {

    private CodexEvents() {
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The longest command output kept for a card. */
    static final int MAX_OUTPUT = 20_000;

    /** What a line says. */
    public sealed interface Event permits Started, Agent, Changed, Done, Failed {
    }

    /** Codex started thread {@code thread}: a later request resumes it. */
    public record Started(String thread) implements Event {
        public Started {
            Objects.requireNonNull(thread, "thread");
        }
    }

    /** An event for the transcript as it is. */
    public record Agent(AgentEvent event) implements Event {
        public Agent {
            Objects.requireNonNull(event, "event");
        }
    }

    /**
     * Codex applied a patch: the files it touched. Their contents before and after are read from the disk by
     * the runner, so a card can show the diff.
     *
     * @param call the item's id
     * @param ok   the patch applied
     */
    public record Changed(String call, List<Change> changes, boolean ok) implements Event {
        public Changed {
            Objects.requireNonNull(call, "call");
            changes = List.copyOf(changes);
        }
    }

    /** One file of a patch. */
    public record Change(String path, Kind kind, Optional<String> diff) {
        public Change {
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(diff, "diff");
        }

        public Change(String path, Kind kind) {
            this(path, kind, Optional.empty());
        }
    }

    /** What a patch did to a file. */
    public enum Kind {
        ADD, DELETE, UPDATE
    }

    /**
     * The turn finished, having written {@code output} tokens. {@code codex exec} reports only the sum over every
     * model call of the turn, which says nothing about what is in the window, so no context comes with it.
     */
    public record Done(int output) implements Event {
    }

    /** The turn failed, for {@code message}. */
    public record Failed(String message) implements Event {
        public Failed {
            Objects.requireNonNull(message, "message");
        }
    }

    /** The events {@code line} carries; none for a line that is not one of Codex's events. */
    public static List<Event> parse(String line) {
        JsonNode e;
        try {
            e = JSON.readTree(line);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            return List.of();
        }
        if (e == null || !e.isObject()) {
            return List.of();
        }
        var type = e.path("type").asText();
        if (type.startsWith("item.") && e.path("item").path("type").asText().equals("todo_list")) {
            return List.of(new Agent(new AgentEvent.Todos(todos(e.path("item")))));
        }
        return switch (type) {
            case "thread.started" -> List.of(new Started(e.path("thread_id").asText()));
            case "turn.completed" -> {
                var u = e.path("usage");
                yield List.of(new Done(u.path("output_tokens").asInt()));
            }
            case "turn.failed" -> List.of(new Failed(e.path("error").path("message").asText("Codex failed")));
            case "item.started" -> started(e.path("item"));
            case "item.completed" -> completed(e.path("item"));
            default -> List.of(); // turn.started, item.updated, and "error" (Codex's retries; a real failure ends the turn)
        };
    }

    private static List<Event> started(JsonNode item) {
        var id = item.path("id").asText();
        return switch (item.path("type").asText()) {
            case "command_execution" -> List.of(new Agent(new AgentEvent.ToolCall(id, "execute",
                    object("command", item.path("command").asText()), "")));
            case "mcp_tool_call" -> List.of(new Agent(new AgentEvent.ToolCall(id,
                    item.path("server").asText() + "." + item.path("tool").asText(),
                    item.path("arguments").isMissingNode() ? "{}" : item.path("arguments").toString(), "")));
            case "web_search" -> List.of(new Agent(new AgentEvent.ToolCall(id, "web_search",
                    object("query", item.path("query").asText()), "")));
            default -> List.of();
        };
    }

    private static List<Event> completed(JsonNode item) {
        var id = item.path("id").asText();
        return switch (item.path("type").asText()) {
            case "agent_message" -> List.of(new Agent(new AgentEvent.Text(id, item.path("text").asText())));
            case "reasoning" -> List.of(new Agent(new AgentEvent.Thinking(id, item.path("text").asText())));
            case "command_execution" -> {
                var output = item.path("aggregated_output").asText();
                if (output.length() > MAX_OUTPUT) {
                    output = output.substring(0, MAX_OUTPUT) + "\n…";
                }
                boolean ok = item.path("status").asText().equals("completed") && item.path("exit_code").asInt(0) == 0;
                yield List.of(new Agent(new AgentEvent.ToolResult(id, output,
                        ok ? AgentEvent.Outcome.DONE : AgentEvent.Outcome.FAILED)));
            }
            case "mcp_tool_call" -> {
                boolean ok = item.path("status").asText().equals("completed");
                var result = ok ? item.path("result").toString() : item.path("error").path("message").asText();
                yield List.of(new Agent(new AgentEvent.ToolResult(id, result,
                        ok ? AgentEvent.Outcome.DONE : AgentEvent.Outcome.FAILED)));
            }
            case "web_search" -> List.of(new Agent(new AgentEvent.ToolResult(id, "", AgentEvent.Outcome.DONE)));
            case "file_change" -> {
                var changes = new ArrayList<Change>();
                for (var c : item.path("changes")) {
                    var kind = switch (c.path("kind").asText()) {
                        case "add" -> Kind.ADD;
                        case "delete" -> Kind.DELETE;
                        default -> Kind.UPDATE;
                    };
                    changes.add(new Change(c.path("path").asText(), kind));
                }
                yield List.of(new Changed(id, changes, item.path("status").asText().equals("completed")));
            }
            default -> List.of(); // todo lists and Codex's own notices
        };
    }

    /** Codex's plan: each item's text, done or not; the first not done is the one in progress. */
    private static List<lotus.agent.Todo> todos(JsonNode item) {
        var out = new ArrayList<lotus.agent.Todo>();
        boolean active = false;
        for (var t : item.path("items")) {
            boolean done = t.path("completed").asBoolean(false);
            var state = done ? lotus.agent.Todo.State.DONE : active ? lotus.agent.Todo.State.PENDING
                    : lotus.agent.Todo.State.ACTIVE;
            active |= !done;
            var todo = new lotus.agent.Todo(t.path("text").asText(""), state);
            if (!todo.text().isEmpty()) {
                out.add(todo);
            }
        }
        return out;
    }

    /** {@code {"name": value}} as JSON. */
    static String object(String name, String value) {
        return JSON.createObjectNode().put(name, value).toString();
    }
}
