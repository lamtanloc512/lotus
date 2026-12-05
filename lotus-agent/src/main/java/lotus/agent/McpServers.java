package lotus.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The MCP servers the agent may use, read from a settings file in the shape other agents share
 * ({@code {"mcpServers": {"name": {...}}}}): a server is a command to run ({@code command}, {@code args},
 * {@code env}) or an address ({@code url}, with {@code "type": "sse"} for the older transport, and
 * {@code headers}). Pure: no I/O; a server that cannot be read is named in {@link Read#problems}.
 *
 * <p>Law ({@code McpServersLawsTest}): {@code parse(render(servers))} gives the servers back, with no problems.
 */
public final class McpServers {

    private McpServers() {
    }

    /** How a server is reached. */
    public enum Kind {
        /** A command Lotuspad runs, spoken to on its standard input and output. */
        STDIO,
        /** Streamable HTTP at an address. */
        HTTP,
        /** Server-sent events at an address (the older transport). */
        SSE
    }

    /**
     * A server.
     *
     * @param name    its name in the file, which prefixes nothing: its tools keep their own names
     * @param kind    how it is reached
     * @param command the program, for {@link Kind#STDIO}; else {@code ""}
     * @param args    the program's arguments
     * @param env     variables added to its environment
     * @param url     its address, for HTTP and SSE; else {@code ""}
     * @param headers headers sent with each request
     */
    public record Server(String name, Kind kind, String command, List<String> args, Map<String, String> env, String url,
                         Map<String, String> headers) {
        public Server {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(command, "command");
            args = List.copyOf(args);
            env = Map.copyOf(env);
            Objects.requireNonNull(url, "url");
            headers = Map.copyOf(headers);
        }
    }

    /** What a file says: the servers it describes, in order, and what could not be read. */
    public record Read(List<Server> servers, List<String> problems) {
        public Read {
            servers = List.copyOf(servers);
            problems = List.copyOf(problems);
        }
    }

    /** The servers {@code json} describes. */
    public static Read parse(String json) {
        var root = Json.object(json);
        if (root.isEmpty()) {
            return new Read(List.of(), json.isBlank() ? List.of() : List.of("not a JSON object"));
        }
        var list = root.get().get("mcpServers").orElse(null);
        if (!(list instanceof Json.Obj servers)) {
            return new Read(List.of(), List.of("no \"mcpServers\" object"));
        }
        return servers(servers);
    }

    /**
     * The servers of a file as plugins write it: {@code {"mcpServers": {...}}}, or the map of servers alone.
     */
    public static Read parseEither(String json) {
        var root = Json.object(json);
        if (root.isEmpty()) {
            return new Read(List.of(), json.isBlank() ? List.of() : List.of("not a JSON object"));
        }
        return root.get().get("mcpServers").orElse(null) instanceof Json.Obj servers ? servers(servers)
                : servers(root.get());
    }

    /** The servers of the map {@code servers}, name to server, in order. */
    public static Read servers(Json.Obj servers) {
        var out = new ArrayList<Server>();
        var problems = new ArrayList<String>();
        for (var e : servers.fields().entrySet()) {
            var name = e.getKey();
            if (!(e.getValue() instanceof Json.Obj s)) {
                problems.add(name + ": not an object");
                continue;
            }
            if (s.get("disabled").orElse(null) instanceof Json.Bool(var off) && off) {
                continue;
            }
            var command = s.text("command").orElse("");
            var url = s.text("url").orElse("");
            var type = s.text("type").orElse("").toLowerCase(java.util.Locale.ROOT);
            var args = new ArrayList<String>();
            for (var a : s.array("args")) {
                if (a instanceof Json.Str(var v)) {
                    args.add(v);
                }
            }
            if (!command.isBlank()) {
                out.add(new Server(name, Kind.STDIO, command, args, strings(s.get("env")), "", Map.of()));
            } else if (!url.isBlank()) {
                out.add(new Server(name, type.equals("sse") ? Kind.SSE : Kind.HTTP, "", List.of(), Map.of(), url,
                        strings(s.get("headers"))));
            } else {
                problems.add(name + ": needs a \"command\" or a \"url\"");
            }
        }
        return new Read(out, problems);
    }

    private static Map<String, String> strings(java.util.Optional<Json> value) {
        var out = new LinkedHashMap<String, String>();
        if (value.orElse(null) instanceof Json.Obj o) {
            o.fields().forEach((k, v) -> {
                if (v instanceof Json.Str(var s)) {
                    out.put(k, s);
                }
            });
        }
        return out;
    }

    /** {@code servers} as a file {@link #parse} reads. */
    public static String render(List<Server> servers) {
        var out = new StringBuilder("{\"mcpServers\": {");
        for (int i = 0; i < servers.size(); i++) {
            var s = servers.get(i);
            out.append(i == 0 ? "" : ", ").append(quote(s.name())).append(": {");
            if (s.kind() == Kind.STDIO) {
                out.append("\"command\": ").append(quote(s.command())).append(", \"args\": [");
                for (int j = 0; j < s.args().size(); j++) {
                    out.append(j == 0 ? "" : ", ").append(quote(s.args().get(j)));
                }
                out.append("], \"env\": ").append(object(s.env()));
            } else {
                out.append("\"type\": ").append(quote(s.kind() == Kind.SSE ? "sse" : "http")).append(", \"url\": ")
                        .append(quote(s.url())).append(", \"headers\": ").append(object(s.headers()));
            }
            out.append('}');
        }
        return out.append("}}").toString();
    }

    /**
     * The settings file {@code json} with {@code server} added, or put in place of the one of its name; every other
     * member, the other servers' and the file's own, stays as it was. A blank text is an empty file. Empty when
     * {@code json} is not a JSON object, or its {@code mcpServers} is not one, so a file it cannot read is never
     * overwritten. Laws ({@code McpServersLawsTest}): the file then reads the server; putting twice is putting once;
     * {@link #remove} of its name gives the other members back.
     */
    public static java.util.Optional<String> put(String json, Server server) {
        return edit(json, servers -> servers.put(server.name(), json(server)));
    }

    /** The settings file {@code json} without the server {@code name}; empty as for {@link #put}. */
    public static java.util.Optional<String> remove(String json, String name) {
        return edit(json, servers -> servers.remove(name));
    }

    private static java.util.Optional<String> edit(String json, java.util.function.Consumer<Map<String, Json>> change) {
        var file = json.isBlank() ? java.util.Optional.of(new Json.Obj(Map.of())) : Json.object(json);
        return file.flatMap(f -> {
            var fields = new LinkedHashMap<>(f.fields());
            var old = fields.getOrDefault("mcpServers", new Json.Obj(Map.of()));
            if (!(old instanceof Json.Obj o)) {
                return java.util.Optional.empty();
            }
            var servers = new LinkedHashMap<>(o.fields());
            change.accept(servers);
            fields.put("mcpServers", new Json.Obj(servers));
            return java.util.Optional.of(new Json.Obj(fields).render() + "\n");
        });
    }

    private static Json json(Server s) {
        var fields = new LinkedHashMap<String, Json>();
        if (s.kind() == Kind.STDIO) {
            fields.put("command", new Json.Str(s.command()));
            fields.put("args", new Json.Arr(s.args().stream().<Json>map(Json.Str::new).toList()));
            if (!s.env().isEmpty()) {
                fields.put("env", strings(s.env()));
            }
        } else {
            fields.put("type", new Json.Str(s.kind() == Kind.SSE ? "sse" : "http"));
            fields.put("url", new Json.Str(s.url()));
            if (!s.headers().isEmpty()) {
                fields.put("headers", strings(s.headers()));
            }
        }
        return new Json.Obj(fields);
    }

    private static Json strings(Map<String, String> map) {
        var fields = new LinkedHashMap<String, Json>();
        new java.util.TreeMap<>(map).forEach((k, v) -> fields.put(k, new Json.Str(v)));
        return new Json.Obj(fields);
    }

    private static String object(Map<String, String> map) {
        var out = new StringBuilder("{");
        int i = 0;
        for (var e : new java.util.TreeMap<>(map).entrySet()) {
            out.append(i++ == 0 ? "" : ", ").append(quote(e.getKey())).append(": ").append(quote(e.getValue()));
        }
        return out.append('}').toString();
    }

    static String quote(String s) {
        var out = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20 || Character.isSurrogate(c)) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
