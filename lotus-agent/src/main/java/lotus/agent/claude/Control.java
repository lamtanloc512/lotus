package lotus.agent.claude;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.Session;

/**
 * The lines Lotuspad and Claude Code's {@code claude -p --input-format stream-json --output-format stream-json}
 * exchange beside the conversation: the control protocol the Claude Agent SDK speaks. Claude Code asks the host
 * before a tool its permission mode does not allow, when started with {@code --permission-prompts host}:
 *
 * <pre>{@code
 * claude → {"type":"control_request","request_id":"r1","request":{"subtype":"can_use_tool","tool_name":"Bash",
 *           "input":{"command":"ls"},"tool_use_id":"toolu_1", ...}}
 * host   → {"type":"control_response","response":{"subtype":"success","request_id":"r1",
 *           "response":{"behavior":"allow","updatedInput":{"command":"ls"},"toolUseID":"toolu_1"}}}
 * host   → ... "response":{"behavior":"deny","message":"The user said no.","toolUseID":"toolu_1"}
 * claude → {"type":"control_cancel_request","request_id":"r1"}       (the question no longer stands)
 * }</pre>
 *
 * The host asks too, with the same envelope the other way ({@code initialize}, {@code set_permission_mode},
 * {@code interrupt}), and Claude Code answers with a {@code control_response}; a request the host does not serve
 * is answered with {@code "subtype":"error"}. Pure: values and the text of lines, no I/O.
 */
public final class Control {

    private Control() {
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Claude Code asks whether a tool may run.
     *
     * @param request the question's id, which the answer names
     * @param call    the tool call's id ({@code tool_use_id}), as in the assistant's message
     * @param tool    Claude Code's name for the tool ({@code Bash}, {@code Edit}, {@code mcp__server__tool}...)
     * @param input   the call's input as JSON text
     */
    public record Ask(String request, String call, String tool, String input) {
        public Ask {
            Objects.requireNonNull(request, "request");
            Objects.requireNonNull(call, "call");
            Objects.requireNonNull(tool, "tool");
            Objects.requireNonNull(input, "input");
        }
    }

    /**
     * The host's answer to an {@link Ask}.
     *
     * @param request the question's id
     * @param call    the tool call's id
     * @param allow   whether the tool may run
     * @param input   the input it runs with (the one asked about), when allowed
     * @param message why not, when denied
     */
    public record Answer(String request, String call, boolean allow, String input, String message) {
        public Answer {
            Objects.requireNonNull(request, "request");
            Objects.requireNonNull(call, "call");
            Objects.requireNonNull(input, "input");
            Objects.requireNonNull(message, "message");
        }

        /** Yes to {@code ask}, with its input unchanged. */
        public static Answer allow(Ask ask) {
            return new Answer(ask.request(), ask.call(), true, ask.input(), "");
        }

        /** No to {@code ask}, for {@code message}. */
        public static Answer deny(Ask ask, String message) {
            return new Answer(ask.request(), ask.call(), false, "", message);
        }
    }

    /** What Lotuspad tells the model when the user says no. */
    public static final String DENIED = "The user did not allow this tool call.";

    /** Claude Code's permission mode for Lotuspad's {@code mode}; see {@link ClaudeCode} for what each does. */
    public static String permissionMode(Session.Mode mode) {
        return switch (mode) {
            case PLAN -> "plan";
            case ASK -> "default";
            case ACCEPT_EDITS -> "acceptEdits";
            case AUTO -> "auto";
        };
    }

    /** A request in the conversation: {@code {"type":"user","message":{"role":"user","content":text}}}. */
    public static String user(String text) {
        var o = JSON.createObjectNode().put("type", "user");
        o.putObject("message").put("role", "user").put("content", text);
        return o.toString();
    }

    /**
     * A user message Claude Code tracks by {@code uuid}: written while a turn runs, the model reads it at its next
     * step (after the tool that runs ends), and {@code command_lifecycle} lines say when ({@link ClaudeEvents.Queued}).
     */
    public static String user(String text, String uuid) {
        var o = JSON.createObjectNode().put("type", "user").put("uuid", uuid);
        o.putObject("message").put("role", "user").put("content", text);
        return o.toString();
    }

    /** Asks Claude Code to drop user message {@code uuid} if it has not taken it in yet. */
    public static String cancel(String request, String uuid) {
        return request(request, JSON.createObjectNode().put("subtype", "cancel_async_message").put("message_uuid", uuid));
    }

    /** The host's {@code initialize} request, which Claude Code answers with its models, commands and account. */
    public static String initialize(String request) {
        return request(request, JSON.createObjectNode().put("subtype", "initialize"));
    }

    /** Asks Claude Code to stop the turn it is working on. */
    public static String interrupt(String request) {
        return request(request, JSON.createObjectNode().put("subtype", "interrupt"));
    }

    /** Asks Claude Code to move the command it runs for tool call {@code call} to the background. */
    public static String background(String request, String call) {
        return request(request, JSON.createObjectNode().put("subtype", "background_tasks").put("tool_use_id", call));
    }

    /**
     * Whether Claude Code's answer {@code body} to {@link #background} says the command moved: a {@code backgrounded}
     * of {@code false} says no, and so does a body that is not an object (an error); one that does not say is yes.
     */
    public static boolean backgrounded(String body) {
        return tree(body).map(o -> o.path("backgrounded").asBoolean(true)).orElse(false);
    }

    /** Asks Claude Code to stop its background task {@code task}, a command it runs with {@code run_in_background}. */
    public static String stopTask(String request, String task) {
        return request(request, JSON.createObjectNode().put("subtype", "stop_task").put("task_id", task));
    }

    /** Asks Claude Code to work in {@code mode} from now on. */
    public static String setMode(String request, Session.Mode mode) {
        return request(request, JSON.createObjectNode().put("subtype", "set_permission_mode")
                .put("mode", permissionMode(mode)));
    }

    private static String request(String id, ObjectNode body) {
        var o = JSON.createObjectNode().put("type", "control_request").put("request_id", id);
        o.set("request", body);
        return o.toString();
    }

    /** {@code ask} as Claude Code writes it; {@link #readAsk} reads it back. */
    public static String ask(Ask ask) {
        var body = JSON.createObjectNode().put("subtype", "can_use_tool").put("tool_name", ask.tool())
                .put("tool_use_id", ask.call());
        body.set("input", object(ask.input()));
        return request(ask.request(), body);
    }

    /** The question {@code request} (a {@code control_request} body) asks, if it is a {@code can_use_tool}. */
    static Optional<Ask> ask(String id, JsonNode request) {
        if (!request.path("subtype").asText().equals("can_use_tool") || id.isEmpty()) {
            return Optional.empty();
        }
        var input = request.path("input");
        return Optional.of(new Ask(id, request.path("tool_use_id").asText(""), request.path("tool_name").asText(""),
                input.isObject() ? input.toString() : "{}"));
    }

    /** The question {@code line} asks, if it is a {@code can_use_tool} request; never throws. */
    public static Optional<Ask> readAsk(String line) {
        return tree(line).filter(o -> o.path("type").asText().equals("control_request"))
                .flatMap(o -> ask(o.path("request_id").asText(""), o.path("request")));
    }

    /** {@code answer} as the line the host writes back. */
    public static String answer(Answer answer) {
        var inner = JSON.createObjectNode().put("behavior", answer.allow() ? "allow" : "deny");
        if (answer.allow()) {
            inner.set("updatedInput", object(answer.input()));
        } else {
            inner.put("message", answer.message());
        }
        if (!answer.call().isEmpty()) {
            inner.put("toolUseID", answer.call());
        }
        return response(answer.request(), inner);
    }

    /** The answer {@code line} gives, if it answers a {@code can_use_tool} question; never throws. */
    public static Optional<Answer> readAnswer(String line) {
        return tree(line).filter(o -> o.path("type").asText().equals("control_response")
                && o.path("response").path("subtype").asText().equals("success")).flatMap(o -> {
                    var r = o.path("response");
                    var inner = r.path("response");
                    var behavior = inner.path("behavior").asText("");
                    if (!behavior.equals("allow") && !behavior.equals("deny")) {
                        return Optional.empty();
                    }
                    boolean allow = behavior.equals("allow");
                    var input = inner.path("updatedInput");
                    return Optional.of(new Answer(r.path("request_id").asText(""), inner.path("toolUseID").asText(""),
                            allow, allow && input.isObject() ? input.toString() : "",
                            allow ? "" : inner.path("message").asText("")));
                });
    }

    /** The host's success answer to Claude Code's request {@code id}, carrying {@code body}. */
    private static String response(String id, ObjectNode body) {
        var o = JSON.createObjectNode().put("type", "control_response");
        var r = o.putObject("response").put("subtype", "success").put("request_id", id);
        r.set("response", body);
        return o.toString();
    }

    /** The host's refusal of Claude Code's request {@code id}, which it does not serve. */
    public static String refuse(String id, String error) {
        var o = JSON.createObjectNode().put("type", "control_response");
        o.putObject("response").put("subtype", "error").put("request_id", id).put("error", error);
        return o.toString();
    }

    /** {@code text} as a JSON object; an empty object when it is not one. */
    private static ObjectNode object(String text) {
        try {
            var n = JSON.readTree(text);
            return n != null && n.isObject() ? (ObjectNode) n : JSON.createObjectNode();
        } catch (JsonProcessingException e) {
            return JSON.createObjectNode();
        }
    }

    /** {@code line} as a JSON object, if it is one. */
    static Optional<JsonNode> tree(String line) {
        try {
            var n = JSON.readTree(line);
            return n != null && n.isObject() ? Optional.of(n) : Optional.empty();
        } catch (JsonProcessingException e) {
            return Optional.empty();
        }
    }
}
