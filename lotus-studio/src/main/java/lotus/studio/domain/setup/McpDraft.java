package lotus.studio.domain.setup;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import lotus.agent.Json;
import lotus.agent.McpServers;
import lotus.agent.Plugins;
import lotus.agent.References;
import lotus.agent.setup.McpScope;
import lotus.api.Result;
import lotus.studio.domain.terminal.Shells;

/**
 * The MCP server the dialog is making or editing, as typed: its name, how it is reached, the
 * command and its arguments or the address, the variables (a command's environment, an address's
 * headers), and where it is written. Value type: immutable; every method is pure.
 *
 * <p>What the user pastes ({@link #paste}) is a command line (with leading {@code NAME=value}
 * words, or as {@code claude mcp add} and {@code codex mcp add} take it), an address, or JSON as
 * READMEs show it ({@code {"mcpServers": {...}}}, {@code {"name": {...}}}, or one server); it fills
 * the fields, which stay editable. A variable that looks like a secret ({@link #looksSecret}) is
 * kept in the secret store by default and the file gets a reference ({@link #saving}).
 *
 * <p>Laws ({@code McpDraftLawsTest}): a server pasted as the JSON the page writes reads back as
 * itself; saving then resolving with the secrets it keeps gives the server tested; what saving
 * writes holds no value of a variable kept in the store; a project's file is refused while a
 * secret's value would be written in it; a variable named like a token is kept in the store unless
 * the user says otherwise; a draft of a server tests as that server.
 *
 * @param name the server's name
 * @param transport a command the page starts, or an address
 * @param command the program
 * @param args its arguments as one line (quotes keep a word whole)
 * @param url the address
 * @param rows the variables, in order
 * @param scope where it is written
 * @param inlineInFile whether the secrets found in the arguments or the address ({@link #inline})
 *     stay in the file, rather than going to the secret store
 * @param inlineShown whether the arguments or the address show in clear while they hold one
 */
public record McpDraft(
    String name,
    McpDraft.Transport transport,
    String command,
    String args,
    String url,
    List<McpDraft.Row> rows,
    McpScope scope,
    boolean inlineInFile,
    boolean inlineShown) {

  public McpDraft {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(transport, "transport");
    Objects.requireNonNull(command, "command");
    Objects.requireNonNull(args, "args");
    Objects.requireNonNull(url, "url");
    rows = List.copyOf(rows);
    Objects.requireNonNull(scope, "scope");
  }

  /** How a server is reached. */
  public enum Transport {
    /** A command the page starts, spoken to on its standard input and output. */
    LOCAL,
    /** An address: streamable HTTP, or SSE when its path ends in {@code /sse}. */
    REMOTE
  }

  /**
   * A variable.
   *
   * @param key its name
   * @param value its value as typed: a secret, a plain value, or a reference
   * @param store whether its value goes to the secret store, the file getting a reference
   * @param pinned whether the user chose {@code store}, so typing no longer changes it
   * @param shown whether its value shows in clear while it is a secret
   */
  public record Row(String key, String value, boolean store, boolean pinned, boolean shown) {
    public Row {
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(value, "value");
    }

    /** A variable as pasted: kept in the store when it looks like a secret. */
    public static Row of(String key, String value) {
      return new Row(key, value, looksSecret(key, value), false, false);
    }

    /** Whether its value is a secret to hide and keep: in the store, and not a reference. */
    public boolean secret() {
      return store && !References.has(value);
    }

    public Row key(String k) {
      return new Row(k, value, pinned ? store : looksSecret(k, value), pinned, shown);
    }

    public Row value(String v) {
      return new Row(key, v, pinned ? store : looksSecret(key, v), pinned, shown);
    }

    public Row store(boolean s) {
      return new Row(key, value, s, true, shown);
    }

    public Row shown(boolean s) {
      return new Row(key, value, store, pinned, s);
    }
  }

  /** Nothing typed yet, for the user. */
  public static final McpDraft EMPTY =
      new McpDraft("", Transport.LOCAL, "", "", "", List.of(), McpScope.USER, false, false);

  public McpDraft name(String n) {
    return new McpDraft(n, transport, command, args, url, rows, scope, inlineInFile, inlineShown);
  }

  public McpDraft transport(Transport t) {
    return new McpDraft(name, t, command, args, url, rows, scope, inlineInFile, inlineShown);
  }

  public McpDraft command(String c) {
    return new McpDraft(name, transport, c, args, url, rows, scope, inlineInFile, inlineShown);
  }

  public McpDraft args(String a) {
    return new McpDraft(name, transport, command, a, url, rows, scope, inlineInFile, inlineShown);
  }

  public McpDraft url(String u) {
    return new McpDraft(name, transport, command, args, u, rows, scope, inlineInFile, inlineShown);
  }

  public McpDraft scope(McpScope s) {
    return new McpDraft(name, transport, command, args, url, rows, s, inlineInFile, inlineShown);
  }

  public McpDraft inlineInFile(boolean f) {
    return new McpDraft(name, transport, command, args, url, rows, scope, f, inlineShown);
  }

  public McpDraft inlineShown(boolean shown) {
    return new McpDraft(name, transport, command, args, url, rows, scope, inlineInFile, shown);
  }

  public McpDraft rows(List<Row> r) {
    return new McpDraft(name, transport, command, args, url, r, scope, inlineInFile, inlineShown);
  }

  /** This with row {@code i} changed by {@code change}; a row it does not have, unchanged. */
  public McpDraft row(int i, UnaryOperator<Row> change) {
    if (i < 0 || i >= rows.size()) {
      return this;
    }
    var out = new ArrayList<>(rows);
    out.set(i, change.apply(rows.get(i)));
    return rows(out);
  }

  /** This with an empty row at the end. */
  public McpDraft addRow() {
    var out = new ArrayList<>(rows);
    out.add(Row.of("", ""));
    return rows(out);
  }

  /** This without row {@code i}. */
  public McpDraft removeRow(int i) {
    if (i < 0 || i >= rows.size()) {
      return this;
    }
    var out = new ArrayList<>(rows);
    out.remove(i);
    return rows(out);
  }

  private static final Pattern VAR = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*=.*", Pattern.DOTALL);

  /**
   * This filled from {@code text}: a command line, an address or JSON; the name is taken from what
   * was pasted, else guessed, unless one was typed. Empty when {@code text} reads as none of them.
   */
  public Optional<McpDraft> paste(String text) {
    var t = text.strip();
    if (t.isEmpty()) {
      return Optional.empty();
    }
    Optional<Pasted> read =
        t.startsWith("{")
            ? json(t)
            : t.startsWith("http://") || t.startsWith("https://")
                ? Optional.of(
                    new Pasted("", McpServers.Kind.HTTP, "", List.of(), Map.of(), t, Map.of()))
                : line(t);
    return read.map(p -> {
      var kind = p.kind();
      var named = !name.isBlank() ? name : !p.name().isBlank() ? p.name() : guessName(p);
      var vars = new ArrayList<Row>();
      new TreeMap<>(kind == McpServers.Kind.STDIO ? p.env() : p.headers())
          .forEach((k, v) -> vars.add(Row.of(k, v)));
      return new McpDraft(
          named,
          kind == McpServers.Kind.STDIO ? Transport.LOCAL : Transport.REMOTE,
          p.command(),
          quote(p.args()),
          p.url(),
          vars,
          p.scope().orElse(scope),
          false,
          false);
    });
  }

  /** What a paste said, before it is a draft. */
  private record Pasted(
      String name,
      McpServers.Kind kind,
      String command,
      List<String> args,
      Map<String, String> env,
      String url,
      Map<String, String> headers,
      Optional<McpScope> scope) {
    Pasted(
        String name,
        McpServers.Kind kind,
        String command,
        List<String> args,
        Map<String, String> env,
        String url,
        Map<String, String> headers) {
      this(name, kind, command, args, env, url, headers, Optional.empty());
    }

    static Pasted of(String name, McpServers.Server s) {
      return new Pasted(name, s.kind(), s.command(), s.args(), s.env(), s.url(), s.headers());
    }
  }

  private static Optional<Pasted> json(String text) {
    var root = Json.object(text);
    if (root.isEmpty()) {
      return Optional.empty();
    }
    var obj = root.get();
    for (var key : List.of("mcpServers", "servers", "mcp")) {
      if (obj.get(key).orElse(null) instanceof Json.Obj map) {
        return first(map);
      }
    }
    if (obj.get("command").isPresent() || obj.get("url").isPresent()) {
      return first(new Json.Obj(Map.of("", obj)));
    }
    return first(obj);
  }

  private static Optional<Pasted> first(Json.Obj map) {
    var read = McpServers.servers(map);
    return read.servers().stream().findFirst().map(s -> Pasted.of(s.name(), s));
  }

  private static Optional<Pasted> line(String text) {
    var words = new ArrayList<>(Shells.words(text.replace("\\\n", " ")));
    if (words.size() >= 3
        && (words.get(0).equals("claude") || words.get(0).equals("codex"))
        && words.get(1).equals("mcp")
        && words.get(2).equals("add")) {
      return added(words.subList(3, words.size()));
    }
    var env = new LinkedHashMap<String, String>();
    while (!words.isEmpty() && VAR.matcher(words.getFirst()).matches()) {
      var w = words.removeFirst();
      env.put(w.substring(0, w.indexOf('=')), w.substring(w.indexOf('=') + 1));
    }
    if (words.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(
        new Pasted(
            "",
            McpServers.Kind.STDIO,
            words.getFirst(),
            List.copyOf(words.subList(1, words.size())),
            env,
            "",
            Map.of()));
  }

  /** {@code claude mcp add} or {@code codex mcp add}'s words after {@code add}. */
  private static Optional<Pasted> added(List<String> words) {
    var env = new LinkedHashMap<String, String>();
    var headers = new LinkedHashMap<String, String>();
    Optional<McpScope> scope = Optional.empty();
    String name = "";
    int i = 0;
    for (; i < words.size(); i++) {
      var w = words.get(i);
      if (w.equals("--")) {
        i++;
        break;
      }
      var value = i + 1 < words.size() ? words.get(i + 1) : "";
      var inline = w.contains("=") && w.startsWith("--") ? w.substring(w.indexOf('=') + 1) : null;
      var flag = inline != null ? w.substring(0, w.indexOf('=')) : w;
      switch (flag) {
        case "-e", "--env" -> {
          var kv = inline != null ? inline : value;
          if (kv.contains("=")) {
            env.put(kv.substring(0, kv.indexOf('=')), kv.substring(kv.indexOf('=') + 1));
          }
          i += inline != null ? 0 : 1;
        }
        case "-H", "--header" -> {
          var h = inline != null ? inline : value;
          if (h.contains(":")) {
            headers.put(
                h.substring(0, h.indexOf(':')).strip(), h.substring(h.indexOf(':') + 1).strip());
          }
          i += inline != null ? 0 : 1;
        }
        case "-s", "--scope" -> {
          var s = (inline != null ? inline : value).toUpperCase(Locale.ROOT);
          scope =
              switch (s) {
                case "USER" -> Optional.of(McpScope.USER);
                case "PROJECT" -> Optional.of(McpScope.PROJECT);
                case "LOCAL" -> Optional.of(McpScope.LOCAL);
                default -> Optional.empty();
              };
          i += inline != null ? 0 : 1;
        }
        case "-t", "--transport", "--url" -> {
          if (flag.equals("--url")) {
            var u = inline != null ? inline : value;
            return Optional.of(
                new Pasted(name, McpServers.Kind.HTTP, "", List.of(), Map.of(), u, headers, scope));
          }
          i += inline != null ? 0 : 1;
        }
        default -> {
          if (w.startsWith("-")) {
            continue;
          }
          if (name.isEmpty()) {
            name = w;
          } else {
            return rest(name, words.subList(i, words.size()), env, headers, scope);
          }
        }
      }
    }
    return rest(name, words.subList(Math.min(i, words.size()), words.size()), env, headers, scope);
  }

  private static Optional<Pasted> rest(
      String name,
      List<String> rest,
      Map<String, String> env,
      Map<String, String> headers,
      Optional<McpScope> scope) {
    if (rest.isEmpty()) {
      return Optional.empty();
    }
    var first = rest.getFirst();
    if (first.startsWith("http://") || first.startsWith("https://")) {
      return Optional.of(
          new Pasted(name, McpServers.Kind.HTTP, "", List.of(), Map.of(), first, headers, scope));
    }
    return Optional.of(
        new Pasted(
            name,
            McpServers.Kind.STDIO,
            first,
            List.copyOf(rest.subList(1, rest.size())),
            env,
            "",
            Map.of(),
            scope));
  }

  private static final List<String> PREFIXES = List.of("mcp-server-", "server-", "mcp-");
  private static final List<String> SUFFIXES = List.of("-mcp-server", "-mcp", "-server");
  private static final List<String> GENERIC = List.of("server", "mcp", "mcp-server", "");

  /** A name for what was pasted: its package's or image's last part, or its address's host. */
  private static String guessName(Pasted p) {
    String base;
    if (p.kind() != McpServers.Kind.STDIO) {
      var host = host(p.url());
      var parts = new ArrayList<>(List.of(host.split("\\.")));
      if (parts.size() > 1) {
        parts.removeLast();
      }
      parts.removeIf(x -> x.equals("mcp") || x.equals("www") || x.equals("api"));
      base = parts.isEmpty() ? host : parts.getFirst();
    } else {
      base = p.command();
      for (var a : p.args()) {
        if (!a.startsWith("-") && (a.contains("/") || a.contains("mcp") || a.startsWith("@"))) {
          base = a;
          break;
        }
      }
      base = base.replaceAll("@[0-9][^/]*$", "").replaceAll("@latest$", "");
      base = base.substring(base.lastIndexOf('/') + 1).replaceAll(":.*$", "");
      if (base.endsWith(".py") || base.endsWith(".js")) {
        base = base.substring(0, base.length() - 3);
      }
    }
    var out = base.toLowerCase(Locale.ROOT);
    for (var x : PREFIXES) {
      if (out.startsWith(x) && out.length() > x.length()) {
        out = out.substring(x.length());
        break;
      }
    }
    for (var x : SUFFIXES) {
      if (out.endsWith(x) && out.length() > x.length()) {
        out = out.substring(0, out.length() - x.length());
        break;
      }
    }
    if (GENERIC.contains(out) && p.kind() == McpServers.Kind.STDIO) {
      for (var a : p.args()) {
        if (a.startsWith("@") && a.contains("/")) {
          out = a.substring(1, a.indexOf('/')).toLowerCase(Locale.ROOT);
          break;
        }
      }
    }
    out = out.replaceAll("[^a-z0-9._-]", "-").replaceAll("^[^a-z0-9]+", "");
    return out;
  }

  /** The host of {@code url}, read as text: between {@code ://} and its path, or {@code ""}. */
  static String host(String url) {
    int at = url.indexOf("://");
    if (at < 0) {
      return "";
    }
    int start = at + 3;
    int end = url.length();
    for (char c : new char[] {'/', '?', '#'}) {
      int i = url.indexOf(c, start);
      if (i >= 0 && i < end) {
        end = i;
      }
    }
    var authority = url.substring(start, end);
    int user = authority.lastIndexOf('@');
    if (user >= 0) {
      authority = authority.substring(user + 1);
    }
    int colon = authority.indexOf(':');
    return (colon < 0 ? authority : authority.substring(0, colon)).strip();
  }

  /**
   * The path of {@code url}, read as text: from its first {@code /} to its query, or {@code ""}.
   */
  static String path(String url) {
    int at = url.indexOf("://");
    int start = at < 0 ? 0 : at + 3;
    int slash = url.indexOf('/', start);
    if (slash < 0) {
      return "";
    }
    int end = url.length();
    for (char c : new char[] {'?', '#'}) {
      int i = url.indexOf(c, slash);
      if (i >= 0 && i < end) {
        end = i;
      }
    }
    return url.substring(slash, end);
  }

  /** {@code words} as one line {@link Shells#words} reads back. */
  public static String quote(List<String> words) {
    var out = new ArrayList<String>();
    for (var w : words) {
      if (w.isEmpty()) {
        out.add("\"\"");
      } else if (w.contains("\"")) {
        out.add("'" + w + "'");
      } else if (w.chars().anyMatch(c -> Character.isWhitespace(c) || c == '\'')) {
        out.add("\"" + w + "\"");
      } else {
        out.add(w);
      }
    }
    return String.join(" ", out);
  }

  private static final Pattern SECRET_KEY =
      Pattern.compile("(?i).*(TOKEN|KEY|SECRET|PASSWORD|PASSWD|AUTH|BEARER|CREDENTIAL).*");
  private static final Pattern TOKEN_PREFIX =
      Pattern.compile(
          "^(?:Bearer\\s+\\S+|Basic\\s+\\S+|ghp_|gho_|ghs_|github_pat_|glpat-|sk-|sk_|pk_|rk_|xox[abposr]-|AKIA|AIza|ya29\\.|eyJ).*",
          Pattern.DOTALL);
  private static final Pattern TOKENISH = Pattern.compile("[A-Za-z0-9_\\-.=+/:]{20,}");

  /**
   * Whether a variable is a secret: its name says so (token, key, secret, password, auth, bearer),
   * or its value looks like a token (a known prefix, or 20 and more letters and digits, mixed, with
   * no blank). A reference is never one: it names a secret, it does not hold one.
   */
  public static boolean looksSecret(String key, String value) {
    if (References.has(value)) {
      return false;
    }
    if (SECRET_KEY.matcher(key).matches()) {
      return true;
    }
    if (value.isBlank()) {
      return false;
    }
    if (TOKEN_PREFIX.matcher(value).matches()) {
      return true;
    }
    return TOKENISH.matcher(value).matches()
        && value.chars().anyMatch(Character::isDigit)
        && value.chars().anyMatch(Character::isLetter)
        && !value.startsWith("http")
        && !value.startsWith("/");
  }

  /**
   * Whether {@code after} is {@code before} with one character typed or deleted, so the change was
   * a keystroke; any other change (several characters at once, or a selection replaced, whatever
   * its length) is a paste.
   */
  public static boolean keystroke(String before, String after) {
    int d = after.length() - before.length();
    if (Math.abs(d) != 1) {
      return false;
    }
    var longer = d > 0 ? after : before;
    var shorter = d > 0 ? before : after;
    int i = 0;
    while (i < shorter.length() && shorter.charAt(i) == longer.charAt(i)) {
      i++;
    }
    return shorter.regionMatches(i, longer, i + 1, shorter.length() - i);
  }

  /** Whether this holds a secret the dialog masks: in a variable, the arguments or the address. */
  public boolean holdsSecret() {
    return rows.stream().anyMatch(Row::secret) || !inline().isEmpty();
  }

  /** Whether {@code value} is a placeholder from a README rather than a value. */
  public static boolean placeholder(String value) {
    var v = value.strip();
    return v.matches("<[^>]*>")
        || v.matches("(?i)(your|my)[-_ ].*")
        || v.matches("(?i).*_here")
        || v.matches("(?i)x{4,}")
        || v.equals("...");
  }

  /**
   * A secret found in the arguments or in the address's query, which saving keeps in the store
   * unless {@link #inlineInFile}.
   *
   * @param word the argument it is in (its index in {@link Shells#words}), or {@code -1} for the
   *     address
   * @param key the name it is kept under: {@code ARG_<FLAG>}, {@code ARG_<index>} or {@code
   *     QUERY_<PARAM>}, upper case
   * @param label what the dialog calls it: the flag or the query parameter
   * @param value the secret
   */
  public record Inline(int word, String key, String label, String value) {
    public Inline {
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(label, "label");
      Objects.requireNonNull(value, "value");
    }
  }

  private static final Pattern FLAG = Pattern.compile("-{1,2}([A-Za-z][A-Za-z0-9_.-]*)");

  private static boolean secretName(String name) {
    return SECRET_KEY.matcher(name).matches();
  }

  private static boolean secretValue(String value) {
    return !value.isBlank() && !References.has(value) && !placeholder(value);
  }

  /**
   * The secrets in the arguments (a flag named like one, {@code --api-key sk-…} or {@code
   * --token=…}, or a word that starts as a token does) or in the address's query ({@code
   * ?apiKey=…}, or a value that starts as a token does), in order, each under its own key.
   */
  public List<Inline> inline() {
    var out = new ArrayList<Inline>();
    var keys = new HashSet<String>();
    for (var r : rows) {
      keys.add(r.key().strip());
    }
    if (transport == Transport.LOCAL) {
      var words = Shells.words(args);
      for (int i = 0; i < words.size(); i++) {
        var w = words.get(i);
        var flag = FLAG.matcher(w.contains("=") ? w.substring(0, w.indexOf('=')) : w);
        if (flag.matches() && secretName(flag.group(1))) {
          if (w.contains("=")) {
            var v = w.substring(w.indexOf('=') + 1);
            if (secretValue(v)) {
              out.add(inline(i, "ARG_" + up(flag.group(1)), flag.group(), v, keys));
            }
          } else if (i + 1 < words.size()
              && !words.get(i + 1).startsWith("-")
              && secretValue(words.get(i + 1))) {
            out.add(inline(i + 1, "ARG_" + up(flag.group(1)), w, words.get(i + 1), keys));
            i++;
          }
        } else if (!w.startsWith("-")
            && w.length() >= 16
            && TOKEN_PREFIX.matcher(w).matches()
            && secretValue(w)) {
          out.add(inline(i, "ARG_" + i, "argument " + (i + 1), w, keys));
        }
      }
      return out;
    }
    var at = url.indexOf('?');
    if (at < 0) {
      return out;
    }
    var end = url.indexOf('#', at);
    for (var pair : url.substring(at + 1, end < 0 ? url.length() : end).split("&")) {
      var eq = pair.indexOf('=');
      if (eq <= 0) {
        continue;
      }
      var k = pair.substring(0, eq);
      var v = pair.substring(eq + 1);
      if (secretValue(v) && (secretName(k) || TOKEN_PREFIX.matcher(v).matches())) {
        out.add(inline(-1, "QUERY_" + up(k), k, v, keys));
      }
    }
    return out;
  }

  private static Inline inline(int word, String key, String label, String value, Set<String> keys) {
    var k = key;
    for (int n = 2; !keys.add(k); n++) {
      k = key + "_" + n;
    }
    return new Inline(word, k, label, value);
  }

  private static String up(String s) {
    var out = s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_]", "_");
    return out.isEmpty() ? "_" : out;
  }

  /**
   * How it is reached: a command, or an address ({@code SSE} when its path ends in {@code /sse}).
   */
  public McpServers.Kind kind() {
    if (transport == Transport.LOCAL) {
      return McpServers.Kind.STDIO;
    }
    var p = path(url.strip());
    return p.endsWith("/sse") || p.endsWith("/sse/") ? McpServers.Kind.SSE : McpServers.Kind.HTTP;
  }

  private Map<String, String> values(Optional<References.Namespace> references) {
    var out = new LinkedHashMap<String, String>();
    for (var r : rows) {
      var k = r.key().strip();
      if (k.isEmpty()) {
        continue;
      }
      out.put(
          k,
          references.isPresent() && r.secret()
              ? References.secret(references.get().secretName(name.strip(), k))
              : r.value());
    }
    return out;
  }

  private McpServers.Server build(Optional<References.Namespace> references) {
    var n = name.strip();
    var kind = kind();
    var vars = values(references);
    var words = new ArrayList<>(Shells.words(args));
    var address = url.strip();
    if (references.isPresent() && !inlineInFile) {
      for (var x : inline()) {
        var ref = References.secret(references.get().secretName(n, x.key()));
        if (x.word() >= 0) {
          var w = words.get(x.word());
          words.set(
              x.word(),
              w.endsWith("=" + x.value())
                  ? w.substring(0, w.length() - x.value().length()) + ref
                  : ref);
        } else {
          address = address.replace(x.label() + "=" + x.value(), x.label() + "=" + ref);
        }
      }
    }
    return kind == McpServers.Kind.STDIO
        ? new McpServers.Server(n, kind, command.strip(), words, vars, "", Map.of())
        : new McpServers.Server(n, kind, "", List.of(), Map.of(), address, vars);
  }

  /**
   * The server as typed, values and all, to connect to; or why it cannot be one: no name, a name
   * the agent cannot take, no command, an address that is not one, a variable with no name twice, a
   * placeholder left in.
   */
  public Result<McpServers.Server> server() {
    var problem = nameProblem(name.strip());
    if (problem.isPresent()) {
      return Result.err(problem.get());
    }
    if (transport == Transport.LOCAL && command.isBlank()) {
      return Result.err("Give the command that starts it");
    }
    if (transport == Transport.REMOTE) {
      var u = url.strip();
      if (!(u.startsWith("http://") || u.startsWith("https://"))) {
        return Result.err("Give its address, starting with https://");
      }
      if (host(u).isEmpty()) {
        return Result.err("That address has no host");
      }
      if (host(u).chars().anyMatch(Character::isWhitespace)) {
        return Result.err("That is not an address: it holds a blank");
      }
    }
    var seen = new HashSet<String>();
    for (var r : rows) {
      var k = r.key().strip();
      if (k.isEmpty()) {
        if (!r.value().isBlank()) {
          return Result.err("A value has no name");
        }
        continue;
      }
      if (transport == Transport.LOCAL && !k.matches("[A-Za-z_][A-Za-z0-9_]*")) {
        return Result.err(
            "\""
                + k
                + "\" is not a variable's name: letters, digits and _, not starting with a digit");
      }
      if (transport == Transport.REMOTE && !References.validKey(k)) {
        return Result.err("\"" + k + "\" is not a header's name: letters, digits, -, _, . and @");
      }
      if (!seen.add(k)) {
        return Result.err(k + " is there twice");
      }
      if (placeholder(r.value())) {
        return Result.err(
            "Put the real value in " + k + " (it still says " + r.value().strip() + ")");
      }
    }
    return Result.ok(build(Optional.empty()));
  }

  /** Whether {@code name} is a name a server may have. */
  public static Optional<String> nameProblem(String name) {
    if (name.isBlank()) {
      return Optional.of("Give it a name");
    }
    return Plugins.validName(name)
        ? Optional.empty()
        : Optional.of(
            "A name is letters, digits, dots, dashes and underscores, starting with a letter or"
                + " digit");
  }

  /**
   * Why {@link #scope} refuses this, if it does: a project's {@code .mcp.json} is shared through
   * git, so a secret's value is never written in it; {@code where} names the store.
   */
  public Optional<String> refused(String where) {
    if (scope.holdsValues()) {
      return Optional.empty();
    }
    if (inlineInFile && !inline().isEmpty()) {
      return Optional.of(
          ".mcp.json is shared through git, so it never holds a secret: keep "
              + inline().getFirst().label()
              + " in "
              + where
              + ".");
    }
    for (var r : rows) {
      if (!r.store()
          && !r.key().isBlank()
          && looksSecret(r.key(), r.value())
          && !References.has(r.value())) {
        return Optional.of(
            ".mcp.json is shared through git, so it never holds a secret: keep "
                + r.key().strip()
                + " in "
                + where
                + ", or write ${env:VAR}.");
      }
    }
    return Optional.empty();
  }

  /**
   * What saving writes: the server for the file, a secret's value replaced by its reference, and
   * the values for the secret store by name ({@link References.Namespace#secretName}).
   */
  public record Saving(McpServers.Server file, Map<String, String> secrets) {
    public Saving {
      Objects.requireNonNull(file, "file");
      secrets = Map.copyOf(secrets);
    }
  }

  /**
   * What saving writes, its secrets named in {@code namespace}, the namespace of {@link #scope} for
   * the project ({@link McpScope#namespace}); see {@link Saving}. Call it once {@link #server} is
   * ok, whose checks make every name one a secret can have.
   */
  public Saving saving(References.Namespace namespace) {
    var secrets = new LinkedHashMap<String, String>();
    for (var r : rows) {
      var k = r.key().strip();
      if (!k.isEmpty() && r.secret()) {
        secrets.put(namespace.secretName(name.strip(), k), r.value());
      }
    }
    if (!inlineInFile) {
      for (var x : inline()) {
        secrets.put(namespace.secretName(name.strip(), x.key()), x.value());
      }
    }
    return new Saving(build(Optional.of(namespace)), secrets);
  }

  private static final Pattern PIPED_TO_SHELL =
      Pattern.compile("(?s).*\\b(curl|wget)\\b.*\\|\\s*(sudo\\s+)?(ba|z|da)?sh\\b.*");

  /**
   * A warning when the command fetches code from the network to run it: {@code npx -y}, {@code
   * uvx}, {@code bunx}, {@code pipx run}, {@code pnpm dlx}, {@code docker run}, or {@code curl} or
   * {@code wget} piped to a shell.
   */
  public Optional<String> downloads() {
    if (transport != Transport.LOCAL) {
      return Optional.empty();
    }
    var program = command.strip();
    var base = program.substring(Math.max(program.lastIndexOf('/'), program.lastIndexOf('\\')) + 1);
    var words = Shells.words(args);
    var first = words.isEmpty() ? "" : words.getFirst();
    boolean fetches =
        switch (base) {
          case "npx" -> words.contains("-y") || words.contains("--yes");
          case "uvx", "bunx" -> true;
          case "pipx" -> first.equals("run");
          case "pnpm" -> first.equals("dlx");
          case "docker", "podman" -> first.equals("run");
          default -> false;
        };
    if (fetches) {
      return Optional.of(
          "This downloads code and runs it on your machine with your rights. Add only servers"
              + " you trust.");
    }
    if (PIPED_TO_SHELL.matcher(program + " " + args).matches()) {
      return Optional.of(
          "This pipes a download into a shell. Read the script first; add only what you trust.");
    }
    return Optional.empty();
  }

  /**
   * What will run, as a line: the variables first, a secret's value masked, then the command and
   * its arguments; or the address it connects to.
   */
  public String commandLine() {
    var out = new StringBuilder();
    if (transport == Transport.REMOTE) {
      out.append(kind() == McpServers.Kind.SSE ? "SSE " : "HTTP ").append(maskedAddress());
      for (var r : rows) {
        if (!r.key().isBlank()) {
          out.append("\n")
              .append(r.key().strip())
              .append(": ")
              .append(hidden(r) ? "••••" : r.value());
        }
      }
      return out.toString();
    }
    for (var r : rows) {
      if (!r.key().isBlank()) {
        out.append(r.key().strip())
            .append('=')
            .append(hidden(r) ? "••••" : quote(List.of(r.value())))
            .append(' ');
      }
    }
    out.append(quote(List.of(command.strip())));
    var a = maskedArgs();
    if (!a.isEmpty()) {
      out.append(' ').append(quote(a));
    }
    return out.toString();
  }

  /** The arguments as words, each secret found in them ({@link #inline}) as {@code ••••}. */
  public List<String> maskedArgs() {
    var words = new ArrayList<>(Shells.words(args));
    if (transport != Transport.LOCAL) {
      return words;
    }
    for (var x : inline()) {
      var w = words.get(x.word());
      words.set(
          x.word(),
          w.endsWith("=" + x.value())
              ? w.substring(0, w.length() - x.value().length()) + "••••"
              : "••••");
    }
    return words;
  }

  /** The address, each secret found in its query ({@link #inline}) as {@code ••••}. */
  public String maskedAddress() {
    var out = url.strip();
    if (transport != Transport.REMOTE) {
      return out;
    }
    for (var x : inline()) {
      out = out.replace(x.label() + "=" + x.value(), x.label() + "=••••");
    }
    return out;
  }

  private static boolean hidden(Row r) {
    return r.secret() || looksSecret(r.key(), r.value());
  }

  /** The draft of {@code s}, as the dialog shows a server it is given. */
  public static McpDraft of(McpServers.Server s, McpScope scope) {
    var rows = new ArrayList<Row>();
    (s.kind() == McpServers.Kind.STDIO ? s.env() : s.headers())
        .forEach((k, v) -> rows.add(Row.of(k, v)));
    return new McpDraft(
        s.name(),
        s.kind() == McpServers.Kind.STDIO ? Transport.LOCAL : Transport.REMOTE,
        s.command(),
        quote(s.args()),
        s.url(),
        rows,
        scope,
        false,
        false);
  }

  /** {@code value} masked for a row that hides it: its first characters and dots. */
  public static String masked(String value) {
    if (value.isEmpty()) {
      return "";
    }
    var lead = value.startsWith("Bearer ") ? 11 : 4;
    return value.length() <= lead + 4 ? "••••••••" : value.substring(0, lead) + "••••••••";
  }
}
