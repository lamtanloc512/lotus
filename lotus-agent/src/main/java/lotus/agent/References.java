package lotus.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * References in an MCP server's environment and header values, resolved when a run starts so a
 * settings file never holds a secret: {@code ${secret:<name>}} (a value in Lotuspad's secret store,
 * service {@link #SERVICE}), {@code ${env:VAR}} and {@code ${VAR}} (a variable of Lotuspad's
 * environment), and {@code ${VAR:-default}} (the variable, or {@code default} when it is unset or
 * empty). Text that is not one of these stays as it is. Pure: the lookups are handed in.
 *
 * <p>Laws ({@code ReferencesLawsTest}): a server without references resolves to itself; resolving
 * is idempotent once nothing is left to resolve; a missing secret names itself ({@code
 * secret:<name>}) and its server is not ready; resolving touches no field but the environment and
 * the headers.
 */
public final class References {

  private References() {}

  /** The secret store's service for MCP servers' secrets. */
  public static final String SERVICE = "mcp";

  private static final Pattern REF =
      Pattern.compile(
          "\\$\\{(?:secret:([A-Za-z0-9._/@-]+)|env:([A-Za-z_][A-Za-z0-9_]*)"
              + "|([A-Za-z_][A-Za-z0-9_]*)(?::-([^}]*))?)}");

  /**
   * Where references are looked up.
   *
   * @param secret a secret's value by its name, empty when there is none
   * @param env a variable's value by its name, empty when it is unset
   */
  public record Lookup(
      Function<String, Optional<String>> secret, Function<String, Optional<String>> env) {
    public Lookup {
      Objects.requireNonNull(secret, "secret");
      Objects.requireNonNull(env, "env");
    }
  }

  /** What resolving a server gives. */
  public sealed interface Outcome {
    /** The server with every reference replaced. */
    record Ready(McpServers.Server server) implements Outcome {
      public Ready {
        Objects.requireNonNull(server, "server");
      }
    }

    /**
     * What the server needs and does not have: {@code secret:<name>} or a variable's name, in the
     * order they appear.
     */
    record Missing(McpServers.Server server, List<String> names) implements Outcome {
      public Missing {
        Objects.requireNonNull(server, "server");
        names = List.copyOf(names);
      }

      /** As a line: {@code github: missing secret:github/GITHUB_TOKEN}. */
      public String line() {
        return server.name() + ": missing " + String.join(", ", names);
      }
    }
  }

  /**
   * Servers resolved together: those ready, in order, and those left out with what each lacks.
   *
   * @param ready the servers to start
   * @param missing the servers not to start
   */
  public record Plan(List<McpServers.Server> ready, List<Outcome.Missing> missing) {
    public Plan {
      ready = List.copyOf(ready);
      missing = List.copyOf(missing);
    }
  }

  /** {@code ${secret:name}}. */
  public static String secret(String name) {
    return "${secret:" + name + "}";
  }

  /** The name a server's secret for {@code key} is kept under: {@code <server>/<key>}. */
  public static String secretName(String server, String key) {
    return server + "/" + key;
  }

  /** Whether {@code value} holds a reference. */
  public static boolean has(String value) {
    return REF.matcher(value).find();
  }

  /** Whether any of {@code s}'s environment or header values holds a reference. */
  public static boolean has(McpServers.Server s) {
    return s.env().values().stream().anyMatch(References::has)
        || s.headers().values().stream().anyMatch(References::has);
  }

  /** The names of the secrets {@code s} refers to, in order, once each. */
  public static Set<String> secrets(McpServers.Server s) {
    var out = new LinkedHashSet<String>();
    for (var v : values(s)) {
      var m = REF.matcher(v);
      while (m.find()) {
        if (m.group(1) != null) {
          out.add(m.group(1));
        }
      }
    }
    return out;
  }

  private static List<String> values(McpServers.Server s) {
    var out = new ArrayList<>(s.env().values());
    out.addAll(s.headers().values());
    return out;
  }

  /**
   * {@code value} with its references replaced; what cannot be found is added to {@code missing}
   * and left as written.
   */
  public static String resolve(String value, Lookup lookup, Set<String> missing) {
    var m = REF.matcher(value);
    var out = new StringBuilder();
    while (m.find()) {
      m.appendReplacement(out, Matcher.quoteReplacement(one(m, lookup, missing)));
    }
    m.appendTail(out);
    return out.toString();
  }

  private static String one(Matcher m, Lookup lookup, Set<String> missing) {
    if (m.group(1) != null) {
      var v = lookup.secret().apply(m.group(1));
      if (v.isEmpty()) {
        missing.add("secret:" + m.group(1));
      }
      return v.orElse(m.group());
    }
    var name = m.group(2) != null ? m.group(2) : m.group(3);
    var v = lookup.env().apply(name);
    var fallback = m.group(4);
    if (fallback != null) {
      return v.filter(x -> !x.isEmpty()).orElse(fallback);
    }
    if (v.isEmpty()) {
      missing.add(name);
    }
    return v.orElse(m.group());
  }

  /** {@code s} resolved by {@code lookup}. */
  public static Outcome resolve(McpServers.Server s, Lookup lookup) {
    if (!has(s)) {
      return new Outcome.Ready(s);
    }
    var missing = new LinkedHashSet<String>();
    var env = new LinkedHashMap<String, String>();
    s.env().forEach((k, v) -> env.put(k, resolve(v, lookup, missing)));
    var headers = new LinkedHashMap<String, String>();
    s.headers().forEach((k, v) -> headers.put(k, resolve(v, lookup, missing)));
    if (!missing.isEmpty()) {
      return new Outcome.Missing(s, List.copyOf(missing));
    }
    return new Outcome.Ready(
        new McpServers.Server(s.name(), s.kind(), s.command(), s.args(), env, s.url(), headers));
  }

  /** {@code servers} resolved by {@code lookup}, in order. */
  public static Plan resolve(List<McpServers.Server> servers, Lookup lookup) {
    var ready = new ArrayList<McpServers.Server>();
    var missing = new ArrayList<Outcome.Missing>();
    for (var s : servers) {
      switch (resolve(s, lookup)) {
        case Outcome.Ready(var r) -> ready.add(r);
        case Outcome.Missing x -> missing.add(x);
      }
    }
    return new Plan(ready, missing);
  }

  /**
   * The lookup of the process's environment {@code env} and the secrets {@code secret} finds, where
   * a lookup that fails counts as not found.
   */
  public static Lookup lookup(Function<String, Optional<String>> secret, Map<String, String> env) {
    var copy = Map.copyOf(env);
    return new Lookup(secret, name -> Optional.ofNullable(copy.get(name)));
  }
}
