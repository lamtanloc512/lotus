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
 * References in an MCP server's environment and header values (and secrets in its arguments and
 * address), resolved when a run starts so a settings file never holds a secret: {@code
 * ${secret:<name>}} (a value in Lotuspad's secret store, service {@link #SERVICE}), {@code
 * ${env:VAR}} and {@code ${VAR}} (a variable of Lotuspad's environment), and {@code
 * ${VAR:-default}} (the variable, or {@code default} when it is unset or empty). Text that is not
 * one of these stays as it is. Pure: the lookups are handed in.
 *
 * <p>Laws ({@code ReferencesLawsTest}): a server without references resolves to itself; resolving
 * is idempotent once nothing is left to resolve; a missing secret names itself ({@code
 * secret:<name>}) and its server is not ready; resolving touches no field but the environment, the
 * headers and the secrets in the arguments and address, where other references stay as written.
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
   * @param secret a secret's value by its name, empty when there is none or it cannot be read
   * @param env a variable's value by its name, empty when it is unset
   * @param unreadable why a secret {@code secret} found empty could not be read (a locked keychain,
   *     access denied), or empty when it is simply not there; asked after {@code secret}
   */
  public record Lookup(
      Function<String, Optional<String>> secret,
      Function<String, Optional<String>> env,
      Function<String, Optional<String>> unreadable) {
    public Lookup {
      Objects.requireNonNull(secret, "secret");
      Objects.requireNonNull(env, "env");
      Objects.requireNonNull(unreadable, "unreadable");
    }

    /** Secrets that are found or not there, and never fail to be read. */
    public Lookup(
        Function<String, Optional<String>> secret, Function<String, Optional<String>> env) {
      this(secret, env, name -> Optional.empty());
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

  private static final Pattern PART = Pattern.compile("[A-Za-z0-9._@-]+");

  /**
   * Whether {@code key} may name a secret: letters, digits, {@code .}, {@code _}, {@code @} and
   * {@code -}, so {@code ${secret:…}} reads it back whole.
   */
  public static boolean validKey(String key) {
    return PART.matcher(key).matches();
  }

  /**
   * Where a server's secrets are named, so a server reaches only its own: {@code
   * <namespace>/<server>/<KEY>}. The namespaces are {@link #USER} ({@code user}), a project's
   * {@code project@<key>} and {@code local@<key>} (the key as {@code McpScope} computes it), and a
   * plugin's {@code plugin@<id>}.
   *
   * <p>Laws ({@code ReferencesLawsTest}): a namespace owns every name it makes and no name another
   * namespace or another server makes; the names written before namespaces, {@code <server>/<KEY>},
   * are a server's own only in a namespace that says {@code legacy}.
   *
   * @param name the namespace's word, before the server's name
   * @param legacy whether {@code <server>/<KEY>} counts as the server's own here: true for the
   *     files only the user writes (the user's and a local file), false for a project's, which
   *     anyone who clones it may write
   */
  public record Namespace(String name, boolean legacy) {
    public Namespace {
      if (!PART.matcher(name).matches()) {
        throw new IllegalArgumentException("not a namespace: " + name);
      }
    }

    /** The user's servers, in {@code ~/.lotuspad/mcp.json}. */
    public static final Namespace USER = new Namespace("user", true);

    /** A project's shared servers, its {@code .mcp.json}, for the project key {@code key}. */
    public static Namespace project(String key) {
      return new Namespace("project@" + key, false);
    }

    /** A project's servers for this user alone, for the project key {@code key}. */
    public static Namespace local(String key) {
      return new Namespace("local@" + key, true);
    }

    /** A plugin's servers; no secret is ever kept for them. */
    public static Namespace plugin(String id) {
      var safe = id.replaceAll("[^A-Za-z0-9._-]", "-");
      return new Namespace("plugin@" + (safe.isEmpty() ? "-" : safe), false);
    }

    /**
     * The name the secret {@code key} of {@code server} is kept under: {@code
     * <namespace>/<server>/<key>}.
     *
     * @throws IllegalArgumentException if {@code server} or {@code key} cannot be part of a name
     *     ({@link #validKey})
     */
    public String secretName(String server, String key) {
      if (!validKey(server) || !validKey(key)) {
        throw new IllegalArgumentException("cannot name a secret " + server + "/" + key);
      }
      return name + "/" + server + "/" + key;
    }

    /** Whether the secret {@code secret} is {@code server}'s own here. */
    public boolean owns(String server, String secret) {
      return under(name + "/" + server + "/", secret) || (legacy && under(server + "/", secret));
    }

    private static boolean under(String prefix, String secret) {
      return secret.startsWith(prefix)
          && secret.length() > prefix.length()
          && secret.indexOf('/', prefix.length()) < 0;
    }
  }

  /** Whether {@code value} holds a reference. */
  public static boolean has(String value) {
    return REF.matcher(value).find();
  }

  /** Whether {@code value} holds a {@code ${secret:…}}. */
  public static boolean hasSecret(String value) {
    var m = REF.matcher(value);
    while (m.find()) {
      if (m.group(1) != null) {
        return true;
      }
    }
    return false;
  }

  /** Whether {@code s}'s arguments or address hold a {@code ${secret:…}}. */
  public static boolean hasInline(McpServers.Server s) {
    return hasSecret(s.url()) || s.args().stream().anyMatch(References::hasSecret);
  }

  /**
   * Whether any of {@code s}'s environment or header values holds a reference, or its arguments or
   * address a secret.
   */
  public static boolean has(McpServers.Server s) {
    return s.env().values().stream().anyMatch(References::has)
        || s.headers().values().stream().anyMatch(References::has)
        || hasInline(s);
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
    out.addAll(s.args());
    out.add(s.url());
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
        missing.add(
            "secret:"
                + m.group(1)
                + lookup
                    .unreadable()
                    .apply(m.group(1))
                    .map(w -> " (unreadable: " + w + ")")
                    .orElse(""));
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

  /**
   * {@code value} with its {@code ${secret:…}} replaced, other references left as written for the
   * program that reads them.
   */
  static String resolveSecrets(String value, Lookup lookup, Set<String> missing) {
    var m = REF.matcher(value);
    var out = new StringBuilder();
    while (m.find()) {
      m.appendReplacement(
          out, Matcher.quoteReplacement(m.group(1) != null ? one(m, lookup, missing) : m.group()));
    }
    m.appendTail(out);
    return out.toString();
  }

  /**
   * {@code s} resolved by {@code lookup}: every reference in its environment and headers, and the
   * secrets in its arguments and address.
   */
  public static Outcome resolve(McpServers.Server s, Lookup lookup) {
    if (!has(s)) {
      return new Outcome.Ready(s);
    }
    var missing = new LinkedHashSet<String>();
    var env = new LinkedHashMap<String, String>();
    s.env().forEach((k, v) -> env.put(k, resolve(v, lookup, missing)));
    var headers = new LinkedHashMap<String, String>();
    s.headers().forEach((k, v) -> headers.put(k, resolve(v, lookup, missing)));
    var args = s.args().stream().map(a -> resolveSecrets(a, lookup, missing)).toList();
    var url = resolveSecrets(s.url(), lookup, missing);
    if (!missing.isEmpty()) {
      return new Outcome.Missing(s, List.copyOf(missing));
    }
    return new Outcome.Ready(
        new McpServers.Server(s.name(), s.kind(), s.command(), args, env, url, headers));
  }

  /**
   * {@code s}, a server of {@code namespace}, resolved by {@code lookup}: a secret it refers to
   * that is not its own ({@link Namespace#owns}) is not looked up, and counts as missing with the
   * words {@code (not <server>'s)}, so a file cannot hand one server another's secret.
   */
  public static Outcome resolve(McpServers.Server s, Namespace namespace, Lookup lookup) {
    var foreign =
        secrets(s).stream()
            .filter(name -> !namespace.owns(s.name(), name))
            .map(name -> "secret:" + name + " (not " + s.name() + "'s)")
            .toList();
    return foreign.isEmpty() ? resolve(s, lookup) : new Outcome.Missing(s, foreign);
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

  /**
   * As {@link #lookup(Function, Map)}, with {@code unreadable} saying why a secret could not be
   * read.
   */
  public static Lookup lookup(
      Function<String, Optional<String>> secret,
      Map<String, String> env,
      Function<String, Optional<String>> unreadable) {
    var copy = Map.copyOf(env);
    return new Lookup(secret, name -> Optional.ofNullable(copy.get(name)), unreadable);
  }
}
