package lotus.agent.setup;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import lotus.agent.McpServers;

/**
 * Codex's {@code config.toml} as far as Lotuspad reads and writes it: its MCP servers ({@code
 * [mcp_servers.NAME]} with {@code command}, {@code args}, {@code env}, {@code url}, {@code
 * http_headers}, {@code bearer_token_env_var} and {@code enabled}), its plugins' switches ({@code
 * [plugins."name@market"] enabled}), and the rest of the file, kept as written. A bearer token
 * variable reads as the header {@code Authorization: Bearer ${VAR}} and is written back as the
 * variable; likewise {@code env_vars = ["VAR"]} reads as {@code VAR = "${VAR}"} in the environment,
 * and {@code env_http_headers = {H = "VAR"}} as the header {@code H: ${VAR}}: Codex hands such a
 * server the variable of its own environment, so no value is written. Codex speaks to a server over
 * standard input and output or streamable HTTP only, so an SSE server is not written. Pure.
 *
 * <p>Laws ({@code CodexTomlLawsTest}): {@code servers(render(s))} is {@code s} for servers with
 * names Codex accepts ({@link #name}) and no SSE; {@link #base} has no {@code mcp_servers} or
 * {@code plugins} key and keeps every other line of the file; {@code servers(base(t) + render(s))}
 * is {@code s}.
 */
public final class CodexToml {

  private CodexToml() {}

  /** The tables Lotuspad writes itself, left out of the user's file. */
  private static final Set<String> OWN = Set.of("mcp_servers", "plugins");

  /**
   * The servers a file names.
   *
   * @param servers the servers, in order
   * @param off the names of those it turns off ({@code enabled = false})
   */
  public record Read(List<McpServers.Server> servers, Set<String> off) {
    public Read {
      servers = List.copyOf(servers);
      off = Set.copyOf(off);
    }
  }

  /** The MCP servers {@code toml} names; one with neither a command nor an address is left out. */
  public static Read servers(String toml) {
    var fields = new LinkedHashMap<String, Map<String, Toml.Value>>();
    for (var p : Toml.pairs(toml)) {
      var path = p.path();
      if (path.size() < 3 || !path.getFirst().equals("mcp_servers")) {
        continue;
      }
      var name = path.get(1);
      var rest = String.join(".", path.subList(2, path.size()));
      fields.computeIfAbsent(name, n -> new LinkedHashMap<>()).put(rest, p.value());
    }
    var out = new ArrayList<McpServers.Server>();
    var off = new LinkedHashSet<String>();
    fields.forEach((name, f) -> {
      var command = string(f.get("command"));
      var url = string(f.get("url"));
      if (f.get("enabled") instanceof Toml.Value.Bool(var on) && !on) {
        off.add(name);
      }
      if (!command.isBlank()) {
        var env = new LinkedHashMap<>(table(f, "env"));
        strings(f.get("env_vars")).forEach(v -> env.put(v, "${" + v + "}"));
        out.add(
            new McpServers.Server(
                name, McpServers.Kind.STDIO, command, strings(f.get("args")), env, "", Map.of()));
      } else if (!url.isBlank()) {
        var headers = new LinkedHashMap<>(table(f, "http_headers"));
        table(f, "env_http_headers").forEach((h, v) -> headers.put(h, "${" + v + "}"));
        var bearer = string(f.get("bearer_token_env_var"));
        if (!bearer.isBlank()) {
          headers.put("Authorization", "Bearer ${" + bearer + "}");
        }
        out.add(
            new McpServers.Server(
                name, McpServers.Kind.HTTP, "", List.of(), Map.of(), url, headers));
      }
    });
    return new Read(out, off);
  }

  /**
   * The plugins' switches {@code toml} has: each {@code [plugins."id"]} with its {@code enabled},
   * on when unset.
   */
  public static Map<String, Boolean> plugins(String toml) {
    var out = new LinkedHashMap<String, Boolean>();
    for (var p : Toml.pairs(toml)) {
      var path = p.path();
      if (path.size() >= 2 && path.getFirst().equals("plugins")) {
        out.putIfAbsent(path.get(1), true);
        if (path.size() == 3
            && path.get(2).equals("enabled")
            && p.value() instanceof Toml.Value.Bool(var on)) {
          out.put(path.get(1), on);
        }
      }
    }
    return out;
  }

  /**
   * {@code toml} without its {@code mcp_servers} and {@code plugins}: every table under them and
   * every root key that names them taken out, the rest as written.
   */
  public static String base(String toml) {
    var out = new StringBuilder();
    boolean own = false;
    boolean root = true;
    int open = 0;
    for (var line : toml.replace("\r\n", "\n").split("\n", -1)) {
      if (open > 0) {
        open += brackets(line);
        continue;
      }
      var header = Toml.header(line);
      if (header != null && !header.isEmpty()) {
        root = false;
        own = OWN.contains(header.getFirst());
      } else if (root) {
        var key = Toml.firstKey(line);
        if (key != null && OWN.contains(key)) {
          open = Math.max(0, brackets(line.substring(line.indexOf('=') + 1)));
          continue;
        }
      }
      if (!own) {
        out.append(line).append('\n');
      }
    }
    var text = out.toString();
    while (text.endsWith("\n\n")) {
      text = text.substring(0, text.length() - 1);
    }
    return text.equals("\n") ? "" : text;
  }

  private static int brackets(String line) {
    int d = 0;
    boolean quoted = false;
    for (char c : line.toCharArray()) {
      if (c == '"') {
        quoted = !quoted;
      } else if (!quoted && c == '#') {
        break;
      } else if (!quoted && (c == '[' || c == '{')) {
        d++;
      } else if (!quoted && (c == ']' || c == '}')) {
        d--;
      }
    }
    return d;
  }

  /**
   * {@code name} as Codex accepts a server's name: letters, digits, {@code _} and {@code -}, others
   * made {@code _}.
   */
  public static String name(String name) {
    var out = name.replaceAll("[^A-Za-z0-9_-]", "_");
    return out.isEmpty() ? "_" : out;
  }

  /** {@code servers} as {@code [mcp_servers.NAME]} tables; an SSE server is left out. */
  public static String render(List<McpServers.Server> servers) {
    var out = new StringBuilder();
    for (var s : servers) {
      if (s.kind() == McpServers.Kind.SSE) {
        continue;
      }
      var table = "mcp_servers." + Toml.key(s.name());
      out.append('\n').append('[').append(table).append("]\n");
      if (s.kind() == McpServers.Kind.STDIO) {
        out.append("command = ").append(Toml.quote(s.command())).append('\n');
        out.append("args = [");
        for (int i = 0; i < s.args().size(); i++) {
          out.append(i == 0 ? "" : ", ").append(Toml.quote(s.args().get(i)));
        }
        out.append("]\n");
        var env = new LinkedHashMap<>(s.env());
        var forwarded = new ArrayList<String>();
        for (var e : new TreeMap<>(s.env()).entrySet()) {
          if (e.getValue().equals("${" + e.getKey() + "}")
              && e.getKey().matches("[A-Za-z_][A-Za-z0-9_]*")) {
            forwarded.add(e.getKey());
            env.remove(e.getKey());
          }
        }
        inline(out, "env", env);
        if (!forwarded.isEmpty()) {
          out.append("env_vars = [");
          for (int i = 0; i < forwarded.size(); i++) {
            out.append(i == 0 ? "" : ", ").append(Toml.quote(forwarded.get(i)));
          }
          out.append("]\n");
        }
      } else {
        out.append("url = ").append(Toml.quote(s.url())).append('\n');
        var headers = new LinkedHashMap<>(s.headers());
        var auth = headers.getOrDefault("Authorization", "");
        if (auth.matches("Bearer \\$\\{[A-Za-z_][A-Za-z0-9_]*}")) {
          out.append("bearer_token_env_var = ")
              .append(Toml.quote(auth.substring(9, auth.length() - 1)))
              .append('\n');
          headers.remove("Authorization");
        }
        var fromEnv = new LinkedHashMap<String, String>();
        for (var e : new TreeMap<>(headers).entrySet()) {
          var v = e.getValue();
          if (v.matches("\\$\\{[A-Za-z_][A-Za-z0-9_]*}")) {
            fromEnv.put(e.getKey(), v.substring(2, v.length() - 1));
            headers.remove(e.getKey());
          }
        }
        inline(out, "http_headers", headers);
        inline(out, "env_http_headers", fromEnv);
      }
    }
    return out.toString();
  }

  private static void inline(StringBuilder out, String key, Map<String, String> map) {
    if (map.isEmpty()) {
      return;
    }
    out.append(key).append(" = {");
    int i = 0;
    for (var e : new TreeMap<>(map).entrySet()) {
      out.append(i++ == 0 ? " " : ", ")
          .append(Toml.key(e.getKey()))
          .append(" = ")
          .append(Toml.quote(e.getValue()));
    }
    out.append(" }\n");
  }

  private static String string(Toml.Value v) {
    return v instanceof Toml.Value.Str(var s) ? s : "";
  }

  private static List<String> strings(Toml.Value v) {
    var out = new ArrayList<String>();
    if (v instanceof Toml.Value.Arr(var items)) {
      for (var i : items) {
        if (i instanceof Toml.Value.Str(var s)) {
          out.add(s);
        }
      }
    }
    return out;
  }

  /**
   * The string members of {@code key}: an inline table, or a sub-table written {@code key.NAME =
   * "…"}.
   */
  private static Map<String, String> table(Map<String, Toml.Value> fields, String key) {
    var out = new LinkedHashMap<String, String>();
    if (fields.get(key) instanceof Toml.Value.Table(var t)) {
      t.forEach((k, v) -> {
        if (v instanceof Toml.Value.Str(var s)) {
          out.put(k, s);
        }
      });
    }
    fields.forEach((k, v) -> {
      if (k.startsWith(key + ".")
          && k.indexOf('.', key.length() + 1) < 0
          && v instanceof Toml.Value.Str(var s)) {
        out.put(k.substring(key.length() + 1), s);
      }
    });
    return Objects.requireNonNull(out);
  }
}
