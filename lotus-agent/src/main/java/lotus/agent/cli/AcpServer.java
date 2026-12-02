package lotus.agent.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import lotus.agent.AgentEvent;
import lotus.agent.Session;

/**
 * The agent as an Agent Client Protocol server (ACP, version 1): an editor such as Zed starts it, speaks JSON-RPC on
 * its standard input and output, opens sessions in folders, sends prompts and answers the permission requests the
 * agent's mode calls for. Supported: {@code initialize}, {@code session/new}, {@code session/prompt},
 * {@code session/set_mode}, {@code session/cancel}; updates are message and thought chunks, tool calls with diffs, and
 * the plan. Engine (OOP): one thread reads, each prompt runs on its own.
 */
public final class AcpServer {

    /** The protocol version this speaks. */
    static final int VERSION = 1;

    private final Function<Path, Engine> engines;
    private final BufferedReader in;
    private final PrintStream out;
    private final Map<Path, Engine> byFolder = new ConcurrentHashMap<>();
    private final Map<String, Open> sessions = new ConcurrentHashMap<>();
    private final Map<Integer, CompletableFuture<JsonNode>> asked = new ConcurrentHashMap<>();
    private final AtomicInteger ids = new AtomicInteger();

    /** A session the client opened: where it works, how, and its running prompt's state. */
    private static final class Open {
        final Path root;
        final Engine engine;
        volatile Session.Mode mode = Session.Mode.ASK;
        volatile boolean cancelled;
        final Map<String, String> titles = new ConcurrentHashMap<>();
        volatile String lastCall = "";

        Open(Path root, Engine engine) {
            this.root = root;
            this.engine = engine;
        }
    }

    /** A server over {@code in} and {@code out}, making an engine per folder with {@code engines}. */
    public AcpServer(Function<Path, Engine> engines, InputStream in, OutputStream out) {
        this.engines = Objects.requireNonNull(engines, "engines");
        this.in = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        this.out = new PrintStream(out, true, StandardCharsets.UTF_8);
    }

    /** Serves until the input ends; then closes the engines. */
    public void serve() throws IOException {
        try {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                JsonNode msg;
                try {
                    msg = Wire.JSON.readTree(line);
                } catch (IOException e) {
                    error(null, -32700, "Parse error");
                    continue;
                }
                handle(msg);
            }
        } finally {
            byFolder.values().forEach(Engine::close);
        }
    }

    private void handle(JsonNode msg) {
        var method = msg.path("method").asText("");
        var id = msg.get("id");
        if (method.isEmpty() && id != null) { // an answer to one of our requests
            var waiting = asked.remove(id.asInt());
            if (waiting != null) {
                waiting.complete(msg.has("error") ? null : msg.path("result"));
            }
            return;
        }
        var params = msg.path("params");
        switch (method) {
            case "initialize" -> {
                var r = Wire.JSON.createObjectNode().put("protocolVersion", VERSION);
                var caps = r.putObject("agentCapabilities").put("loadSession", false);
                caps.putObject("promptCapabilities").put("image", false).put("audio", false).put("embeddedContext", true);
                r.putArray("authMethods");
                r.putObject("agentInfo").put("name", "lotuspad").put("title", "Lotuspad").put("version", "0.1");
                result(id, r);
            }
            case "session/new" -> {
                var cwd = params.path("cwd").asText("");
                if (cwd.isEmpty() || !Path.of(cwd).isAbsolute()) {
                    error(id, -32602, "cwd must be an absolute path");
                    return;
                }
                var root = Path.of(cwd).normalize();
                Engine engine;
                try {
                    engine = byFolder.computeIfAbsent(root, engines);
                } catch (RuntimeException e) {
                    error(id, -32603, String.valueOf(e.getMessage()));
                    return;
                }
                var sid = "lotus-" + java.util.UUID.randomUUID();
                sessions.put(sid, new Open(root, engine));
                var r = Wire.JSON.createObjectNode().put("sessionId", sid);
                modes(r.putObject("modes"), Session.Mode.ASK);
                result(id, r);
            }
            case "session/set_mode" -> {
                var s = sessions.get(params.path("sessionId").asText(""));
                var mode = mode(params.path("modeId").asText(""));
                if (s == null || mode == null) {
                    error(id, -32602, "unknown session or mode");
                    return;
                }
                s.mode = mode;
                result(id, Wire.JSON.createObjectNode());
            }
            case "session/cancel" -> {
                var s = sessions.get(params.path("sessionId").asText(""));
                if (s != null) {
                    s.cancelled = true;
                    s.engine.stop(params.path("sessionId").asText(""));
                    asked.values().forEach(f -> f.complete(Wire.JSON.createObjectNode().set("outcome",
                            Wire.JSON.createObjectNode().put("outcome", "cancelled"))));
                }
            }
            case "session/prompt" -> {
                var sid = params.path("sessionId").asText("");
                var s = sessions.get(sid);
                if (s == null) {
                    error(id, -32602, "unknown session " + sid);
                    return;
                }
                var text = new StringBuilder();
                for (var block : params.path("prompt")) {
                    switch (block.path("type").asText("")) {
                        case "text" -> text.append(block.path("text").asText(""));
                        case "resource_link" -> text.append(" @").append(path(s.root, block.path("uri").asText(""))).append(' ');
                        case "resource" -> text.append("\n\n").append(block.path("resource").path("text").asText(""));
                        default -> {
                        }
                    }
                }
                Thread.ofVirtual().name("acp-" + sid).start(() -> prompt(id, sid, s, text.toString()));
            }
            default -> {
                if (id != null) {
                    error(id, -32601, "Method not found: " + method);
                }
            }
        }
    }

    /** Runs a prompt to its end, asking the client about each call the mode does not allow; answers its request. */
    private void prompt(JsonNode id, String sid, Open s, String request) {
        s.cancelled = false;
        var paused = new java.util.ArrayList<AgentEvent.Approval>();
        java.util.function.Consumer<AgentEvent> emit = e -> {
            if (e instanceof AgentEvent.ToolCall c) {
                s.titles.put(c.call(), c.name() + (c.path().isEmpty() ? "" : " " + c.path()));
                s.lastCall = c.call();
            }
            if (e instanceof AgentEvent.Approval a) {
                paused.add(a);
            }
            if (e instanceof AgentEvent.Finished(var error, var stopped) && !error.isEmpty()) {
                update(sid, Wire.acp(new AgentEvent.Note("Error: " + error), s.lastCall).orElseThrow());
            }
            Wire.acp(e, s.lastCall).ifPresent(u -> update(sid, u));
        };
        try {
            s.engine.run(sid, request, s.mode, emit);
            while (!paused.isEmpty() && !s.cancelled) {
                var approval = paused.removeLast();
                var answers = new HashMap<String, Boolean>();
                for (var call : approval.calls()) {
                    answers.put(call, !s.cancelled && permit(sid, s, call));
                }
                if (s.cancelled) {
                    break;
                }
                s.engine.answer(sid, answers, s.mode, emit);
            }
            result(id, Wire.JSON.createObjectNode().put("stopReason", s.cancelled ? "cancelled" : "end_turn"));
        } catch (RuntimeException e) {
            error(id, -32603, String.valueOf(e.getMessage()));
        }
    }

    /** Asks the client whether {@code call} may run; blocks for the answer. */
    private boolean permit(String sid, Open s, String call) {
        int n = ids.incrementAndGet();
        var future = new CompletableFuture<JsonNode>();
        asked.put(n, future);
        var params = Wire.JSON.createObjectNode().put("sessionId", sid);
        params.putObject("toolCall").put("toolCallId", call).put("title", s.titles.getOrDefault(call, call))
                .put("status", "pending");
        var options = params.putArray("options");
        options.addObject().put("optionId", "allow").put("name", "Allow").put("kind", "allow_once");
        options.addObject().put("optionId", "reject").put("name", "Reject").put("kind", "reject_once");
        send(Wire.JSON.createObjectNode().put("jsonrpc", "2.0").put("id", n).put("method", "session/request_permission")
                .set("params", params));
        var answer = future.join();
        if (answer == null) {
            return false;
        }
        var outcome = answer.path("outcome");
        if (outcome.path("outcome").asText("").equals("cancelled")) {
            s.cancelled = true;
            return false;
        }
        return outcome.path("outcome").asText("").equals("selected") && outcome.path("optionId").asText("").equals("allow");
    }

    private static void modes(ObjectNode o, Session.Mode current) {
        o.put("currentModeId", id(current));
        var list = o.putArray("availableModes");
        list.addObject().put("id", "ask").put("name", "Ask").put("description", "Asks before edits and commands");
        list.addObject().put("id", "edits").put("name", "Edits").put("description", "Edits files; asks before commands");
        list.addObject().put("id", "plan").put("name", "Plan").put("description", "Reads and plans; changes nothing");
        list.addObject().put("id", "auto").put("name", "Auto").put("description", "Edits and runs commands without asking");
    }

    static String id(Session.Mode m) {
        return switch (m) {
            case ASK -> "ask";
            case ACCEPT_EDITS -> "edits";
            case PLAN -> "plan";
            case AUTO -> "auto";
        };
    }

    static Session.Mode mode(String id) {
        return switch (id) {
            case "ask" -> Session.Mode.ASK;
            case "edits" -> Session.Mode.ACCEPT_EDITS;
            case "plan" -> Session.Mode.PLAN;
            case "auto" -> Session.Mode.AUTO;
            default -> null;
        };
    }

    /** A file URI as a path relative to {@code root} when inside it, else as it is. */
    private static String path(Path root, String uri) {
        try {
            var p = uri.startsWith("file:") ? Path.of(java.net.URI.create(uri)) : Path.of(uri);
            return p.startsWith(root) ? root.relativize(p).toString() : p.toString();
        } catch (RuntimeException e) {
            return uri;
        }
    }

    private void update(String sid, ObjectNode update) {
        var params = Wire.JSON.createObjectNode().put("sessionId", sid);
        params.set("update", update);
        send(Wire.JSON.createObjectNode().put("jsonrpc", "2.0").put("method", "session/update").set("params", params));
    }

    private void result(JsonNode id, JsonNode result) {
        var o = Wire.JSON.createObjectNode().put("jsonrpc", "2.0");
        o.set("id", id);
        o.set("result", result);
        send(o);
    }

    private void error(JsonNode id, int code, String message) {
        var o = Wire.JSON.createObjectNode().put("jsonrpc", "2.0");
        o.set("id", id);
        o.putObject("error").put("code", code).put("message", message);
        send(o);
    }

    private synchronized void send(JsonNode message) {
        out.println(message.toString());
        out.flush();
    }
}
