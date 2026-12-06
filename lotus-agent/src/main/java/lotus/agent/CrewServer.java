package lotus.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Objects;
import java.util.concurrent.Executors;

/**
 * {@link Crew} as an MCP server over Streamable HTTP on the loopback, for the backends that run their own tools
 * (Claude Code, Codex): one address per session, {@code http://127.0.0.1:<port>/mcp/<token>/<session>}, the token a
 * random secret of this process so no other program on the machine reaches it. It answers JSON-RPC requests posted to
 * it with JSON (no event stream): {@code initialize}, {@code ping}, {@code tools/list} and {@code tools/call}, and
 * takes notifications. Engine (OOP): started once, thread-safe; each request runs on a virtual thread.
 */
public final class CrewServer implements AutoCloseable {

    /** The server's name, as the backends prefix its tools ({@code mcp__lotuspad__spawn_session}). */
    public static final String NAME = "lotuspad";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PROTOCOL = "2025-06-18";

    private final Crew crew;
    private final HttpServer server;
    private final String token;

    private CrewServer(Crew crew, HttpServer server, String token) {
        this.crew = crew;
        this.server = server;
        this.token = token;
    }

    /** A server for {@code crew} listening on a free loopback port. */
    public static CrewServer start(Crew crew) throws IOException {
        Objects.requireNonNull(crew, "crew");
        var bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        var token = HexFormat.of().formatHex(bytes);
        var http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        var made = new CrewServer(crew, http, token);
        http.createContext("/mcp/", made::handle);
        http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        http.start();
        return made;
    }

    /** The address session {@code session}'s backend reaches the crew at. */
    public String url(String session) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/mcp/" + token + "/"
                + URLEncoder.encode(session, StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void handle(HttpExchange x) throws IOException {
        try (x) {
            var parts = x.getRequestURI().getRawPath().split("/");
            // "", "mcp", token, session
            if (parts.length != 4 || !constantEquals(parts[2], token)) {
                send(x, 404, "");
                return;
            }
            var session = URLDecoder.decode(parts[3], StandardCharsets.UTF_8);
            switch (x.getRequestMethod()) {
                case "POST" -> {
                    var body = JSON.readTree(x.getRequestBody());
                    var answer = answer(session, body);
                    if (answer == null) {
                        send(x, 202, "");
                    } else {
                        x.getResponseHeaders().set("Content-Type", "application/json");
                        send(x, 200, JSON.writeValueAsString(answer));
                    }
                }
                case "DELETE" -> send(x, 200, "");
                default -> {
                    x.getResponseHeaders().set("Allow", "POST, DELETE");
                    send(x, 405, "");
                }
            }
        } catch (IOException | RuntimeException e) {
            try {
                send(x, 400, "");
            } catch (IOException | RuntimeException ignored) {
                // the client went away
            }
        }
    }

    /** What {@code body}, a JSON-RPC message or a batch of them, is answered with; null for notifications alone. */
    JsonNode answer(String session, JsonNode body) {
        if (body.isArray()) {
            var out = JSON.createArrayNode();
            for (var m : body) {
                var a = one(session, m);
                if (a != null) {
                    out.add(a);
                }
            }
            return out.isEmpty() ? null : out;
        }
        return one(session, body);
    }

    private JsonNode one(String session, JsonNode m) {
        if (!m.has("id") || m.get("id").isNull()) {
            return null; // a notification, or a response to nothing we asked
        }
        var id = m.get("id");
        var method = m.path("method").asText("");
        var params = m.path("params");
        var out = JSON.createObjectNode().put("jsonrpc", "2.0");
        out.set("id", id);
        switch (method) {
            case "initialize" -> {
                var r = out.putObject("result");
                r.put("protocolVersion", params.path("protocolVersion").asText(PROTOCOL));
                r.putObject("capabilities").putObject("tools").put("listChanged", false);
                r.putObject("serverInfo").put("name", NAME).put("version", "1");
                r.put("instructions", "Lotuspad's sessions: start one run by one of the user's bots, read where it is,"
                        + " tell it more.");
            }
            case "ping" -> out.putObject("result");
            case "tools/list" -> out.putObject("result").set("tools", tools());
            case "tools/call" -> {
                var name = params.path("name").asText("");
                var a = params.path("arguments");
                String text = switch (name) {
                    case Crew.LIST -> crew.bots(session);
                    case Crew.SPAWN -> crew.spawn(session, a.path("bot").asText(""), a.path("title").asText(""),
                            a.path("prompt").asText(""));
                    case Crew.STATUS -> crew.status(session, a.path("session").asText(""));
                    case Crew.MESSAGE -> crew.message(session, a.path("session").asText(""), a.path("text").asText(""));
                    case Crew.SAVE_BOT -> {
                        var fields = new java.util.LinkedHashMap<String, String>();
                        for (var f : Crew.BOT_FIELDS) {
                            var v = a.path(f);
                            if (!v.isMissingNode() && !v.isNull() && !v.asText("").isBlank()) {
                                fields.put(f, v.asText());
                            }
                        }
                        yield crew.saveBot(session, fields);
                    }
                    case Crew.DELETE_BOT -> crew.deleteBot(session, a.path("id").asText(""));
                    default -> null;
                };
                if (text == null) {
                    out.putObject("error").put("code", -32602).put("message", "No tool " + name);
                } else {
                    var r = out.putObject("result");
                    r.putArray("content").addObject().put("type", "text").put("text", text);
                    r.put("isError", false);
                }
            }
            default -> out.putObject("error").put("code", -32601).put("message", "No method " + method);
        }
        return out;
    }

    /** The four tools, with their schemas. */
    static ArrayNode tools() {
        var list = JSON.createArrayNode();
        list.add(tool(Crew.LIST, Crew.Docs.LIST, true));
        var spawn = tool(Crew.SPAWN, Crew.Docs.SPAWN, false);
        property(spawn, "bot", Crew.Docs.BOT, true);
        property(spawn, "title", Crew.Docs.TITLE, true);
        property(spawn, "prompt", Crew.Docs.PROMPT, true);
        list.add(spawn);
        var status = tool(Crew.STATUS, Crew.Docs.STATUS, true);
        property(status, "session", Crew.Docs.SESSION, false);
        list.add(status);
        var message = tool(Crew.MESSAGE, Crew.Docs.MESSAGE, false);
        property(message, "session", Crew.Docs.SESSION, true);
        property(message, "text", Crew.Docs.TEXT, true);
        list.add(message);
        var save = tool(Crew.SAVE_BOT, Crew.Docs.SAVE_BOT, true); // the user decides, in Lotuspad's dialog
        property(save, "id", Crew.Docs.BOT_ID, false);
        property(save, "name", Crew.Docs.BOT_NAME, true);
        property(save, "role", Crew.Docs.BOT_ROLE, true);
        property(save, "instructions", Crew.Docs.BOT_INSTRUCTIONS, false);
        property(save, "provider", Crew.Docs.BOT_PROVIDER, true);
        property(save, "model", Crew.Docs.BOT_MODEL, false);
        property(save, "effort", Crew.Docs.BOT_EFFORT, false);
        property(save, "mode", Crew.Docs.BOT_MODE, false);
        property(save, "worktree", Crew.Docs.BOT_WORKTREE, false);
        list.add(save);
        var delete = tool(Crew.DELETE_BOT, Crew.Docs.DELETE_BOT, true);
        property(delete, "id", Crew.Docs.BOT, true);
        list.add(delete);
        return list;
    }

    private static ObjectNode tool(String name, String description, boolean readOnly) {
        var t = JSON.createObjectNode().put("name", name).put("description", description);
        var schema = t.putObject("inputSchema").put("type", "object");
        schema.putObject("properties");
        schema.putArray("required");
        t.putObject("annotations").put("readOnlyHint", readOnly);
        return t;
    }

    private static void property(ObjectNode tool, String name, String description, boolean required) {
        var schema = (ObjectNode) tool.get("inputSchema");
        ((ObjectNode) schema.get("properties")).putObject(name).put("type", "string").put("description", description);
        if (required) {
            ((ArrayNode) schema.get("required")).add(name);
        }
    }

    private static void send(HttpExchange x, int code, String body) throws IOException {
        var bytes = body.getBytes(StandardCharsets.UTF_8);
        x.sendResponseHeaders(code, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (var out = x.getResponseBody()) {
                out.write(bytes);
            }
        }
    }

    private static boolean constantEquals(String a, String b) {
        return java.security.MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
