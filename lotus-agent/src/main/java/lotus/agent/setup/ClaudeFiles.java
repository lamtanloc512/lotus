package lotus.agent.setup;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import lotus.agent.Json;
import lotus.agent.McpServers;

/**
 * Claude Code's own files as Lotuspad reads them, never writes them: the user's MCP servers in
 * {@code ~/.claude.json}, the installed plugins ({@code ~/.claude/plugins/installed_plugins.json})
 * with whether {@code ~/.claude/settings.json} turns each on, that settings file without what
 * Lotuspad decides itself, and the user's instructions ({@code ~/.claude/CLAUDE.md} with its
 * {@code @} imports). Pure: texts in, values out.
 */
public final class ClaudeFiles {

  private ClaudeFiles() {}

  /**
   * The members of {@code settings.json} Lotuspad decides itself and so leaves out of what it hands
   * Claude Code.
   */
  static final List<String> DECIDED = List.of("enabledPlugins", "extraKnownMarketplaces");

  /** The user's MCP servers {@code claudeJson} ({@code ~/.claude.json}) lists. */
  public static McpServers.Read servers(String claudeJson) {
    var root = Json.object(claudeJson);
    if (root.isEmpty()) {
      return new McpServers.Read(
          List.of(), claudeJson.isBlank() ? List.of() : List.of("not a JSON object"));
    }
    return root.get().get("mcpServers").orElse(null) instanceof Json.Obj servers
        ? McpServers.servers(servers)
        : new McpServers.Read(List.of(), List.of());
  }

  /**
   * Whether Claude Code's own settings name MCP server {@code server} for the project {@code root},
   * as {@code claude mcp list} and {@code claude mcp login} read them with none of Lotuspad's
   * flags: the user's servers and those {@code claudeJson} ({@code ~/.claude.json}) keeps for
   * {@code root} alone, the project's {@code projectMcp} ({@code <root>/.mcp.json}), or for {@code
   * plugin:<plugin>:<name>} a plugin among {@code plugins} that Claude Code turns on. A server
   * Lotuspad set up for its own sessions alone is in none of them.
   */
  public static boolean lists(
      String server, String claudeJson, Path root, String projectMcp, List<Plugin> plugins) {
    if (server.startsWith("plugin:")) {
      var rest = server.substring("plugin:".length());
      int colon = rest.indexOf(':');
      var plugin = colon < 0 ? rest : rest.substring(0, colon);
      return plugins.stream().anyMatch(p -> p.enabled() && p.name().equals(plugin));
    }
    var user = Json.object(claudeJson);
    var local =
        user.flatMap(o -> o.get("projects"))
            .flatMap(ps ->
                ps instanceof Json.Obj o
                    ? o.fields().entrySet().stream()
                        .filter(e -> e.getKey().equals(root.toString()))
                        .map(Map.Entry::getValue)
                        .findFirst()
                    : Optional.empty());
    return names(user.map(o -> (Json) o)).contains(server)
        || names(local).contains(server)
        || names(Json.object(projectMcp).map(o -> (Json) o)).contains(server);
  }

  private static Set<String> names(Optional<Json> holder) {
    return holder
        .flatMap(h -> h instanceof Json.Obj o ? o.get("mcpServers") : Optional.empty())
        .map(m -> m instanceof Json.Obj o ? o.fields().keySet() : Set.<String>of())
        .orElse(Set.of());
  }

  /**
   * An installed plugin.
   *
   * @param id {@code name@market}
   * @param folder where Claude Code keeps it
   * @param version its version, or {@code ""}
   * @param enabled whether Claude Code uses it
   */
  public record Plugin(String id, Path folder, String version, boolean enabled) {
    public Plugin {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(folder, "folder");
      Objects.requireNonNull(version, "version");
    }

    /** Its name, before {@code @}. */
    public String name() {
      int at = id.indexOf('@');
      return at < 0 ? id : id.substring(0, at);
    }

    /** Its marketplace, after {@code @}, or {@code ""}. */
    public String market() {
      int at = id.indexOf('@');
      return at < 0 ? "" : id.substring(at + 1);
    }
  }

  /**
   * The plugins {@code installed} ({@code installed_plugins.json}) lists, each the user's install
   * where there are several, on when {@code settings} ({@code settings.json}) has it {@code true}
   * in {@code enabledPlugins}.
   */
  public static List<Plugin> plugins(String installed, String settings) {
    var on = new LinkedHashMap<String, Boolean>();
    Json.object(settings)
        .flatMap(s -> s.get("enabledPlugins"))
        .ifPresent(e -> {
          if (e instanceof Json.Obj o) {
            o.fields().forEach((id, v) -> on.put(id, v instanceof Json.Bool(var b) && b));
          }
        });
    var out = new ArrayList<Plugin>();
    var plugins = Json.object(installed).flatMap(o -> o.get("plugins")).orElse(null);
    if (plugins instanceof Json.Obj o) {
      o.fields()
          .forEach((id, installs) -> {
            if (!(installs instanceof Json.Arr(var items))) {
              return;
            }
            Json.Obj chosen = null;
            for (var i : items) {
              if (i instanceof Json.Obj install
                  && install.text("installPath").isPresent()
                  && (chosen == null || install.text("scope").orElse("").equals("user"))) {
                chosen = install;
              }
            }
            if (chosen != null) {
              out.add(
                  new Plugin(
                      id,
                      Path.of(chosen.text("installPath").orElseThrow()),
                      chosen.text("version").orElse(""),
                      on.getOrDefault(id, false)));
            }
          });
    }
    return List.copyOf(out);
  }

  /**
   * {@code settings} ({@code settings.json}) without {@link #DECIDED}; empty when it is not a JSON
   * object.
   */
  public static Optional<String> settings(String settings) {
    return Json.object(settings)
        .map(o -> {
          var fields = new LinkedHashMap<>(o.fields());
          DECIDED.forEach(fields::remove);
          return new Json.Obj(fields).render() + "\n";
        });
  }

  private static final Pattern IMPORT =
      Pattern.compile("(?<=^|\\s)@((?:~/|/|\\./|\\.\\./)?[A-Za-z0-9_][A-Za-z0-9_./-]*)");

  /** How deep imports are followed, as Claude Code follows them. */
  static final int DEPTH = 5;

  /**
   * {@code text}, a file in {@code folder}, with each {@code @path} that {@code read} finds put in
   * its place (followed {@value #DEPTH} deep; a path relative to {@code folder}, or {@code ~/} to
   * {@code home}); a path it does not find, and anything in a fenced code block, stays as written.
   */
  public static String memory(
      String text, Path folder, Path home, Function<Path, Optional<String>> read) {
    return expand(text, folder, home, read, 0);
  }

  private static String expand(
      String text, Path folder, Path home, Function<Path, Optional<String>> read, int depth) {
    if (depth >= DEPTH) {
      return text;
    }
    var out = new StringBuilder();
    boolean fenced = false;
    for (var line : text.split("\n", -1)) {
      if (line.strip().startsWith("```")) {
        fenced = !fenced;
      }
      if (fenced || !line.contains("@")) {
        out.append(line).append('\n');
        continue;
      }
      var m = IMPORT.matcher(line);
      var built = new StringBuilder();
      int last = 0;
      while (m.find()) {
        var path = m.group(1);
        var file =
            (path.startsWith("~/") ? home.resolve(path.substring(2)) : folder.resolve(path))
                .normalize();
        var found = read.apply(file);
        built.append(line, last, m.start());
        built.append(
            found
                .map(t ->
                    expand(
                            t,
                            file.getParent() == null ? folder : file.getParent(),
                            home,
                            read,
                            depth + 1)
                        .strip())
                .orElse(m.group()));
        last = m.end();
      }
      built.append(line.substring(last));
      out.append(built).append('\n');
    }
    return out.substring(0, out.length() - 1);
  }
}
