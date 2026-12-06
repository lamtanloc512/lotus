package lotus.agent.opencode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.AgentEvent;

/**
 * What an event of {@code opencode serve}'s stream ({@code GET /api/event}, one JSON object per {@code data:} line)
 * means for one of its sessions, as Lotuspad's events (ADR 0083). A state machine: {@link #step} takes the reader and
 * one line and gives the reader after it, the events, and the end of the run when the line ends it. The reader keeps
 * each call's tool name, which OpenCode says once, when the call's input starts. Pure: no I/O; a line of another
 * session, or of a kind it does not know, means nothing, so a newer OpenCode that says more still works.
 */
public final class OpenCodeEvents {

    private OpenCodeEvents() {
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Where a session's stream is read up to: its id and the tool name of each call seen. A value.
     *
     * @param session OpenCode's session id
     * @param root    the folder it runs in, which a call's path is told relative to
     * @param names   each call's tool, by call id
     */
    public record Reader(String session, String root, Map<String, String> names) {
        public Reader {
            Objects.requireNonNull(session, "session");
            Objects.requireNonNull(root, "root");
            names = Map.copyOf(names);
        }

        /** A reader of {@code session}'s stream, run in {@code root}, that has seen nothing. */
        public static Reader of(String session, String root) {
            return new Reader(session, root, Map.of());
        }

        Reader named(String call, String name) {
            var next = new HashMap<>(names);
            next.put(call, name);
            return new Reader(session, root, next);
        }
    }

    /**
     * How a run ended: {@code error} is {@code ""} when it succeeded, and {@code stopped} says it was interrupted.
     */
    public record End(String error, boolean stopped) {
        public End {
            Objects.requireNonNull(error, "error");
        }
    }

    /**
     * OpenCode asks whether a call may run.
     *
     * @param request the permission request's id, which the answer names
     * @param call    the tool call it is about ({@code ""} when it names none)
     */
    public record Ask(String request, String call) {
        public Ask {
            Objects.requireNonNull(request, "request");
            Objects.requireNonNull(call, "call");
        }
    }

    /** One line read: the reader after it, the events for the transcript, a question, and the end of the run. */
    public record Step(Reader next, List<AgentEvent> events, Optional<Ask> ask, Optional<End> end) {
        public Step {
            Objects.requireNonNull(next, "next");
            events = List.copyOf(events);
            Objects.requireNonNull(ask, "ask");
            Objects.requireNonNull(end, "end");
        }
    }

    /** What {@code line}, a {@code data:} line of the stream or its JSON alone, means for {@code r}'s session. */
    public static Step step(Reader r, String line) {
        var nothing = new Step(r, List.of(), Optional.empty(), Optional.empty());
        var text = line.startsWith("data:") ? line.substring(5).strip() : line.strip();
        if (!text.startsWith("{")) {
            return nothing;
        }
        JsonNode e;
        try {
            e = JSON.readTree(text);
        } catch (java.io.IOException | RuntimeException x) {
            return nothing;
        }
        var data = e.path("data");
        if (!r.session().equals(data.path("sessionID").asText(""))) {
            return nothing;
        }
        var call = data.path("id").asText("");
        var block = data.path("assistantMessageID").asText("") + ":" + data.path("ordinal").asInt(0);
        return switch (e.path("type").asText("")) {
            case "session.text.delta" -> events(r, new AgentEvent.Text(block, data.path("delta").asText("")));
            case "session.reasoning.delta" -> events(r, new AgentEvent.Thinking(block, data.path("delta").asText("")));
            case "session.tool.input.started" -> new Step(r.named(call, data.path("name").asText("tool")), List.of(),
                    Optional.empty(), Optional.empty());
            case "session.tool.called" -> {
                var input = data.path("input");
                var path = relative(r.root(), input.path("path").asText(input.path("filePath").asText("")));
                yield events(r, new AgentEvent.ToolCall(call, r.names().getOrDefault(call, "tool"), input.toString(),
                        path));
            }
            case "session.tool.success" -> events(r, new AgentEvent.ToolResult(call, content(data.path("content")),
                    AgentEvent.Outcome.DONE));
            case "session.tool.failed" -> {
                var error = data.path("error");
                var denied = error.path("type").asText("").startsWith("permission.");
                yield events(r, new AgentEvent.ToolResult(call, error.path("message").asText(""),
                        denied ? AgentEvent.Outcome.DENIED : AgentEvent.Outcome.FAILED));
            }
            case "session.step.ended" -> {
                var tokens = data.path("tokens");
                int cached = tokens.path("cache").path("read").asInt(0);
                var out = new ArrayList<AgentEvent>();
                out.add(new AgentEvent.Usage(tokens.path("input").asInt(0) + cached, cached,
                        tokens.path("output").asInt(0), 0));
                double cost = data.path("cost").asDouble(0);
                if (cost > 0) {
                    out.add(new AgentEvent.Spent(cost));
                }
                yield new Step(r, out, Optional.empty(), Optional.empty());
            }
            case "permission.asked" -> new Step(r, List.of(), Optional.of(new Ask(data.path("id").asText(""),
                    data.path("source").path("id").asText(""))), Optional.empty());
            case "session.execution.succeeded" -> end(r, new End("", false));
            case "session.execution.interrupted" -> end(r, new End("", true));
            case "session.execution.failed" -> end(r, new End(failure(data), false));
            default -> nothing;
        };
    }

    /** {@code path} relative to {@code root} when it is inside it, else as it is. */
    static String relative(String root, String path) {
        var prefix = root.endsWith("/") ? root : root + "/";
        return !root.isEmpty() && path.startsWith(prefix) ? path.substring(prefix.length()) : path;
    }

    /**
     * The models in {@code GET /api/model}'s answer that are on and not deprecated, as {@code provider/model} with
     * their names and context windows, in the server's order.
     */
    public static List<lotus.agent.scope.Catalog.Entry> models(JsonNode answer) {
        var out = new ArrayList<lotus.agent.scope.Catalog.Entry>();
        for (var m : answer.path("data")) {
            var provider = m.path("providerID").asText("");
            var model = m.path("modelID").asText(m.path("id").asText(""));
            if (provider.isEmpty() || model.isEmpty() || !m.path("enabled").asBoolean(true)
                    || "deprecated".equals(m.path("status").asText())) {
                continue;
            }
            var id = provider + "/" + model;
            out.add(new lotus.agent.scope.Catalog.Entry(id, m.path("name").asText(id),
                    m.path("limit").path("context").asInt(0), lotus.agent.scope.Catalog.Api.CHAT, ""));
        }
        return List.copyOf(out);
    }

    /** The permission requests in {@code GET /api/session/{id}/permission}'s answer, each with the call it names. */
    public static List<Ask> pending(JsonNode answer) {
        var out = new ArrayList<Ask>();
        for (var p : answer.path("data")) {
            var id = p.path("id").asText("");
            if (!id.isEmpty()) {
                out.add(new Ask(id, p.path("source").path("id").asText("")));
            }
        }
        return List.copyOf(out);
    }

    private static Step events(Reader r, AgentEvent event) {
        return new Step(r, List.of(event), Optional.empty(), Optional.empty());
    }

    private static Step end(Reader r, End end) {
        return new Step(r, List.of(), Optional.empty(), Optional.of(end));
    }

    private static String failure(JsonNode data) {
        var error = data.path("error");
        var message = error.isTextual() ? error.asText() : error.path("message").asText("");
        return message.isBlank() ? "OpenCode's run failed" : message;
    }

    /** A tool result's content parts as text: the text parts, one after another. */
    static String content(JsonNode content) {
        if (content.isTextual()) {
            return content.asText();
        }
        var out = new StringBuilder();
        for (var part : content) {
            if ("text".equals(part.path("type").asText())) {
                if (!out.isEmpty()) {
                    out.append('\n');
                }
                out.append(part.path("text").asText(""));
            }
        }
        return out.toString();
    }
}
