package lotus.agent.setup;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import lotus.agent.McpServers;
import lotus.agent.References;
import lotus.agent.Skills;

/**
 * What a target is handed for a run, as files in a folder of its own and the command line or
 * environment that points the target at them. Pure: the shell ({@link RunFolder}) writes the files
 * under {@code ~/.lotuspad/run}, in a folder named by {@link #key}, so equal sets share a folder.
 *
 * <p>Laws ({@code ProjectionLawsTest}): Claude Code's {@code mcp.json} reads back as the servers it
 * is handed; Codex's {@code config.toml} reads back as the servers it is handed, named as Codex
 * accepts; the key depends on the files alone; an entry not handed in is in no file.
 */
public final class Projection {

  private Projection() {}

  /** A file to put in the run folder. */
  public sealed interface File {
    /** A file with this text. */
    record Text(String text) implements File {
      public Text {
        Objects.requireNonNull(text, "text");
      }
    }

    /** A link to a file or folder elsewhere. */
    record Link(Path target) implements File {
      public Link {
        Objects.requireNonNull(target, "target");
      }
    }
  }

  /**
   * A run's files, by path relative to the run folder ({@code /} between parts), in order.
   *
   * @param files the files
   */
  public record Files(Map<String, File> files) {
    public Files {
      files = Collections.unmodifiableMap(new TreeMap<>(files));
    }

    /** A name for these files: the same files give the same name. */
    public String key() {
      try {
        var digest = MessageDigest.getInstance("SHA-256");
        files.forEach((path, file) -> {
          digest.update(path.getBytes(StandardCharsets.UTF_8));
          digest.update((byte) 0);
          var body =
              switch (file) {
                case File.Text(var text) -> "T" + text;
                case File.Link(var target) -> "L" + target;
              };
          digest.update(body.getBytes(StandardCharsets.UTF_8));
          digest.update((byte) 0);
        });
        return HexFormat.of().formatHex(digest.digest(), 0, 8);
      } catch (NoSuchAlgorithmException e) {
        throw new IllegalStateException("no SHA-256", e);
      }
    }
  }

  /** The plugin Lotuspad's own items go in when Claude Code loads no added directory. */
  public static final String OWN_PLUGIN = "lotuspad";

  /**
   * What Claude Code is given.
   *
   * @param effective what it gets ({@link Effective#of})
   * @param root the project
   * @param trusted whether the project's own Claude Code files may load
   * @param settings the user's {@code settings.json} as handed over ({@link ClaudeFiles#settings}),
   *     if any
   * @param memory the user's instructions ({@link ClaudeFiles#memory}), or {@code ""}
   */
  public record Claude(
      List<Effective.Entry> effective,
      Path root,
      boolean trusted,
      Optional<String> settings,
      String memory) {
    public Claude {
      effective = List.copyOf(effective);
      Objects.requireNonNull(root, "root");
      Objects.requireNonNull(settings, "settings");
      Objects.requireNonNull(memory, "memory");
    }
  }

  /**
   * Claude Code's name for the MCP server entry {@code e}: its own name, or for a plugin's server
   * {@code plugin:<plugin>:<name>}, with the plugin's name before its {@code @marketplace}.
   */
  public static String claudeServer(Effective.Entry e) {
    var name = e.item().name();
    if (!e.inPlugin()) {
      return name;
    }
    var plugin = e.plugin();
    int at = plugin.indexOf('@');
    return "plugin:" + (at < 0 ? plugin : plugin.substring(0, at)) + ":" + name;
  }

  /** Claude Code's files for {@code c}. */
  public static Files claude(Claude c) {
    var files = new TreeMap<String, File>();
    files.put("mcp.json", new File.Text(McpServers.render(servers(c.effective()))));
    var claudeDir = c.root().toAbsolutePath().normalize().resolve(".claude");
    var names = new HashSet<String>();
    var pluginNames = new HashSet<String>();
    for (var e : c.effective()) {
      if (e.item().kind() == Item.Kind.PLUGIN
          && e.payload() instanceof Effective.Payload.Folder(var folder)) {
        var name = e.item().name();
        if (pluginNames.add(name.contains("@") ? name.substring(0, name.indexOf('@')) : name)) {
          files.put("plugins/" + safe(name), new File.Link(folder));
        }
        continue;
      }
      if (e.inPlugin() || e.item().kind() == Item.Kind.MCP || !names.add(e.item().key())) {
        continue;
      }
      var path =
          switch (e.payload()) {
            case Effective.Payload.Folder(var p) -> p;
            case Effective.Payload.File(var p) -> p;
            case Effective.Payload.Server s -> null;
            case Effective.Payload.Hook h -> null;
          };
      if (path == null || c.trusted() && path.toAbsolutePath().normalize().startsWith(claudeDir)) {
        continue; // Claude Code loads a trusted project's own .claude itself
      }
      var base = c.trusted() ? "home/.claude/" : "plugins/" + OWN_PLUGIN + "/";
      var name = safe(e.item().name());
      switch (e.item().kind()) {
        case SKILL -> files.put(base + "skills/" + name, new File.Link(path));
        case COMMAND -> files.put(base + "commands/" + name + ".md", new File.Link(path));
        case AGENT -> files.put(base + "agents/" + name + ".md", new File.Link(path));
        case MCP, PLUGIN, HOOK -> {}
      }
    }
    if (files.keySet().stream().anyMatch(p -> p.startsWith("plugins/" + OWN_PLUGIN + "/"))) {
      files.put(
          "plugins/" + OWN_PLUGIN + "/.claude-plugin/plugin.json",
          new File.Text(
              "{\"name\": \""
                  + OWN_PLUGIN
                  + "\", \"description\": \"Your skills, commands and subagents from"
                  + " Lotuspad\"}\n"));
    }
    c.settings().ifPresent(s -> files.put("settings.json", new File.Text(s)));
    if (!c.memory().isBlank()) {
      files.put("memory.md", new File.Text(c.memory()));
    }
    return new Files(files);
  }

  /**
   * Claude Code's flags for {@code files} written in {@code folder}, for a project trusted as
   * {@code trusted}.
   */
  public static List<String> claudeFlags(Files files, Path folder, boolean trusted) {
    var out =
        new ArrayList<>(
            List.of(
                "--setting-sources",
                trusted ? "project,local" : "",
                "--strict-mcp-config",
                "--mcp-config",
                folder.resolve("mcp.json").toString()));
    var paths = files.files().keySet();
    if (paths.stream().anyMatch(p -> p.startsWith("plugins/"))) {
      out.addAll(List.of("--plugin-dir", folder.resolve("plugins").toString()));
    }
    if (paths.stream().anyMatch(p -> p.startsWith("home/"))) {
      out.addAll(List.of("--add-dir", folder.resolve("home").toString()));
    }
    if (paths.contains("settings.json")) {
      out.addAll(List.of("--settings", folder.resolve("settings.json").toString()));
    }
    if (paths.contains("memory.md")) {
      out.addAll(List.of("--append-system-prompt-file", folder.resolve("memory.md").toString()));
    }
    return List.copyOf(out);
  }

  /**
   * What Codex is given.
   *
   * @param effective what it gets ({@link Effective#of})
   * @param config the user's {@code config.toml}, or {@code ""}
   * @param agents the text of each subagent file handed in, by its path
   * @param keep what of Codex's own folder stays linked, by name ({@code auth.json}, {@code
   *     sessions}…)
   */
  public record Codex(
      List<Effective.Entry> effective,
      String config,
      Map<Path, String> agents,
      Map<String, Path> keep) {
    public Codex {
      effective = List.copyOf(effective);
      Objects.requireNonNull(config, "config");
      agents = Map.copyOf(agents);
      keep = Map.copyOf(keep);
    }
  }

  /**
   * What of Codex's own folder a run keeps linked, so its sign-in, threads, instructions and rules
   * carry on.
   */
  public static final List<String> CODEX_KEPT =
      List.of("auth.json", "sessions", "archived_sessions", "AGENTS.md", "rules", "hooks.json");

  /** Codex's {@code CODEX_HOME} for {@code c}. */
  public static Files codex(Codex c) {
    var files = new TreeMap<String, File>();
    var servers = new ArrayList<McpServers.Server>();
    var named = new HashSet<String>();
    for (var s : forwarding(servers(c.effective())).kept()) {
      var name = CodexToml.name(s.name());
      if (s.kind() != McpServers.Kind.SSE && named.add(name)) {
        var f = forwarded(s);
        servers.add(
            new McpServers.Server(
                name, f.kind(), f.command(), f.args(), f.env(), f.url(), f.headers()));
      }
    }
    var base = CodexToml.base(c.config());
    files.put(
        "config.toml",
        new File.Text(
            base
                + (base.isEmpty() || base.endsWith("\n") ? "" : "\n")
                + CodexToml.render(servers)));
    var skills = new HashSet<String>();
    for (var e : c.effective()) {
      var name = safe(e.item().name());
      switch (e.item().kind()) {
        case SKILL -> {
          if (e.payload() instanceof Effective.Payload.Folder(var folder) && skills.add(name)) {
            files.put("skills/" + name, new File.Link(folder));
          }
        }
        case AGENT -> {
          if (e.payload() instanceof Effective.Payload.File(var file)
              && c.agents().containsKey(file)) {
            var a = Skills.agent(e.item().name(), c.agents().get(file));
            var def =
                new Skills.AgentDef(
                    e.item().name(), a.description(), a.tools(), a.prompt(), a.model());
            files.putIfAbsent("agents/" + name + ".toml", new File.Text(CodexAgents.toml(def)));
          }
        }
        case MCP, PLUGIN, COMMAND, HOOK -> {}
      }
    }
    c.keep().forEach((name, target) -> files.put(name, new File.Link(target)));
    return new Files(files);
  }

  /**
   * {@code s} as Codex is handed it: each environment or header value that refers to a secret or a
   * variable ({@link References}) replaced by a variable of Codex's own environment, {@code
   * ${NAME}} ({@link #forwardedName}), which {@link CodexToml} writes as {@code env_vars} or {@code
   * env_http_headers}; so the file holds names, never values.
   */
  static McpServers.Server forwarded(McpServers.Server s) {
    if (!References.has(s)) {
      return s;
    }
    var env = new LinkedHashMap<String, String>();
    s.env()
        .forEach((k, v) ->
            env.put(k, References.has(v) ? "${" + forwardedName(s.name(), "ENV", k) + "}" : v));
    var headers = new LinkedHashMap<String, String>();
    s.headers()
        .forEach((k, v) ->
            headers.put(
                k, References.has(v) ? "${" + forwardedName(s.name(), "HEADER", k) + "}" : v));
    return new McpServers.Server(s.name(), s.kind(), s.command(), s.args(), env, s.url(), headers);
  }

  /**
   * The variable Codex is handed a server's value in: {@code LOTUS_MCP_<server>_<part>_<key>},
   * upper case, what a variable cannot hold made {@code _}; for a server's environment variable
   * whose name is already one, that name, as {@code env_vars} forwards a variable under its own
   * name.
   */
  static String forwardedName(String server, String part, String key) {
    if (part.equals("ENV")) {
      return key.matches("[A-Za-z_][A-Za-z0-9_]*")
          ? key
          : "LOTUS_MCP_" + up(server) + "_" + up(key);
    }
    return "LOTUS_MCP_" + up(server) + "_" + part + "_" + up(key);
  }

  private static String up(String s) {
    return s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_]", "_");
  }

  /**
   * What Codex can be handed of some servers whose values it gets by name ({@link #forwarded}).
   *
   * @param kept the servers it is handed, in order
   * @param env each variable Codex's process is given, to the value as written, references and all
   * @param left each server left out, by name, to why, in order
   */
  public record Forwarding(
      List<McpServers.Server> kept, Map<String, String> env, Map<String, String> left) {
    public Forwarding {
      kept = List.copyOf(kept);
      env = Collections.unmodifiableMap(new TreeMap<>(env));
      left = Collections.unmodifiableMap(new LinkedHashMap<>(left));
    }

    /** A line for each server left out: {@code name: why}. */
    public List<String> lines() {
      return left.entrySet().stream().map(e -> e.getKey() + ": " + e.getValue()).toList();
    }
  }

  /** Variables of Codex's own a server may not set: Codex and the system read them. */
  private static final Set<String> CODEX_OWN =
      Set.of(
          "PATH",
          "HOME",
          "USER",
          "LOGNAME",
          "SHELL",
          "TMPDIR",
          "TEMP",
          "TMP",
          "PWD",
          "LANG",
          "TERM",
          "SYSTEMROOT",
          "COMSPEC",
          "PATHEXT",
          "APPDATA",
          "LOCALAPPDATA",
          "USERPROFILE",
          "SSL_CERT_FILE",
          "SSL_CERT_DIR",
          "HTTP_PROXY",
          "HTTPS_PROXY",
          "NO_PROXY",
          "ALL_PROXY",
          "RUST_LOG");

  private static final List<String> CODEX_OWN_PREFIXES =
      List.of("CODEX_", "OPENAI_", "LD_", "DYLD_", "LC_", "XDG_", "RUST_");

  /** Whether Codex or the system reads {@code name}, so a server's value may not replace it. */
  static boolean codexOwn(String name) {
    var up = name.toUpperCase(Locale.ROOT);
    return CODEX_OWN.contains(up) || CODEX_OWN_PREFIXES.stream().anyMatch(up::startsWith);
  }

  /**
   * {@code servers} as Codex can be handed them: each value that refers to a secret or a variable
   * goes by a variable of Codex's process ({@link #forwardedName}). A server is left out, with a
   * line saying why, when one of its variables is one Codex or the system reads ({@link
   * #codexOwn}), when an environment variable's name cannot be one, when its arguments or its
   * address hold a secret (Codex reads them as written), or when an earlier server already forwards
   * a variable of that name with another value; {@code env_vars} forwards a variable under its own
   * name, so two servers cannot each have their own {@code GITHUB_TOKEN}.
   *
   * <p>Laws ({@code ForwardedSecretsLawsTest}): every server is kept or left out, once; a kept
   * server's variables resolve to its own values; no variable is one of Codex's own.
   */
  public static Forwarding forwarding(List<McpServers.Server> servers) {
    var kept = new ArrayList<McpServers.Server>();
    var env = new TreeMap<String, String>();
    var owner = new HashMap<String, String>();
    var left = new LinkedHashMap<String, String>();
    for (var s : servers) {
      var claims = new LinkedHashMap<String, String>();
      Optional<String> why =
          References.hasInline(s)
              ? Optional.of("Codex cannot take a secret in a server's arguments or address")
              : Optional.empty();
      if (s.kind() != McpServers.Kind.SSE && why.isEmpty()) {
        for (var e : s.env().entrySet()) {
          if (References.has(e.getValue())) {
            if (!e.getKey().matches("[A-Za-z_][A-Za-z0-9_]*")) {
              why = Optional.of("Codex cannot forward the variable \"" + e.getKey() + "\"");
              break;
            }
            claims.put(forwardedName(s.name(), "ENV", e.getKey()), e.getValue());
          }
        }
        for (var e : s.headers().entrySet()) {
          if (References.has(e.getValue())) {
            var name = forwardedName(s.name(), "HEADER", e.getKey());
            var before = claims.putIfAbsent(name, e.getValue());
            if (before != null && !before.equals(e.getValue())) {
              why = Optional.of("two of its headers would go by one variable, " + name);
            }
          }
        }
      }
      for (var c : claims.entrySet()) {
        if (why.isPresent()) {
          break;
        }
        var name = c.getKey();
        if (codexOwn(name)) {
          why = Optional.of(name + " is Codex's own variable, which a server may not set");
        } else if (env.containsKey(name) && !env.get(name).equals(c.getValue())) {
          why =
              Optional.of(
                  "Codex gives one value of "
                      + name
                      + " to every server, and "
                      + owner.get(name)
                      + " has it");
        }
      }
      if (why.isPresent()) {
        left.putIfAbsent(s.name(), why.get());
        continue;
      }
      claims.forEach((name, value) -> {
        env.put(name, value);
        owner.putIfAbsent(name, s.name());
      });
      kept.add(s);
    }
    return new Forwarding(kept, env, left);
  }

  /**
   * The variables Codex must be given for {@code servers} ({@link #forwarding}): each name to the
   * value as written, references and all, for the run to resolve when Codex starts.
   */
  public static Map<String, String> codexEnvironment(List<McpServers.Server> servers) {
    return forwarding(servers).env();
  }

  /** The MCP servers of {@code entries}, once per name, in order. */
  public static List<McpServers.Server> servers(List<Effective.Entry> entries) {
    var out = new ArrayList<McpServers.Server>();
    var names = new HashSet<String>();
    for (var e : entries) {
      if (e.payload() instanceof Effective.Payload.Server(var s) && names.add(s.name())) {
        out.add(s);
      }
    }
    return out;
  }

  /** {@code name} as one file name: what a file system or a link cannot hold made {@code -}. */
  static String safe(String name) {
    var out = name.replaceAll("[/\\\\:*?\"<>|\\x00-\\x1f]", "-").replaceAll("^\\.+", "-");
    return out.isEmpty() ? "-" : out;
  }
}
