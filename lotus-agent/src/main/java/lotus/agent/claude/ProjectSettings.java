package lotus.agent.claude;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;
import lotus.agent.Json;

/**
 * What a project's own Claude Code files would make Claude Code run or allow: the hooks, helpers
 * and status line of {@code .claude/settings.json} and {@code .claude/settings.local.json}, the
 * environment they set, the tools they allow without asking, the plugins and marketplaces they turn
 * on, and the servers of {@code .mcp.json}; and Lotuspad's own {@link #LOTUSPAD_FILES}, whose hooks
 * and servers its agent runs. Run with {@code -p}, Claude Code applies all of it without asking, so
 * a project's files count only once the user trusts them ({@link ClaudeCode#trustProjects}); this
 * lists what the question names.
 *
 * <p>Pure: texts in, values out. Laws: a text that is not a JSON object runs nothing (Claude Code
 * reads nothing from it either); a file not in {@link #TRUSTED} runs nothing; every hook command,
 * helper and server command of a file is listed, once each, in the file's order.
 */
public final class ProjectSettings {

  private ProjectSettings() {}

  /**
   * The project files Claude Code reads settings and servers from, relative to the folder it runs
   * in.
   */
  public static final List<String> FILES =
      List.of(".claude/settings.json", ".claude/settings.local.json", ".mcp.json");

  /**
   * Lotuspad's own project files that name commands its agent runs: lifecycle hooks (ADR 0102) and
   * MCP servers.
   */
  public static final List<String> LOTUSPAD_FILES =
      List.of(".lotuspad/hooks.json", ".lotuspad/mcp.json");

  /** Every project file that runs something once trusted: {@link #FILES}, then Lotuspad's. */
  public static final List<String> TRUSTED =
      Stream.concat(FILES.stream(), LOTUSPAD_FILES.stream()).toList();

  /** Settings that name a program Claude Code runs as it is. */
  private static final List<String> HELPERS =
      List.of("apiKeyHelper", "awsAuthRefresh", "awsCredentialExport", "otelHeadersHelper");

  /** Permission modes that let tools run without the host being asked. */
  private static final Set<String> LOOSE =
      Set.of("acceptEdits", "bypassPermissions", "dontAsk", "auto");

  /**
   * Something a project file would have Claude Code run or allow.
   *
   * @param where what sets it: {@code "hook PreToolUse"}, {@code "MCP server db"}, {@code "env"}
   * @param what the command or value, as the file has it
   */
  public record Run(String where, String what) {
    public Run {
      Objects.requireNonNull(where, "where");
      Objects.requireNonNull(what, "what");
    }
  }

  /**
   * What {@code text}, the content of the project file {@code file} (one of {@link #TRUSTED}),
   * would run or allow.
   */
  public static List<Run> runs(String file, String text) {
    if (!TRUSTED.contains(file)) {
      return List.of();
    }
    var json = Json.parse(text);
    if (json.isEmpty() || !(json.get() instanceof Json.Obj root)) {
      return List.of();
    }
    var out = new ArrayList<Run>();
    if (file.endsWith("mcp.json")) {
      servers(root, out);
    } else if (file.equals(".lotuspad/hooks.json")) {
      hooks(root, out);
    } else {
      settings(root, out);
    }
    return List.copyOf(out);
  }

  private static void settings(Json.Obj root, List<Run> out) {
    hooks(root, out);
    root.get("statusLine")
        .ifPresent(s -> {
          if (s instanceof Json.Obj o) {
            o.text("command").ifPresent(c -> out.add(new Run("statusLine", c)));
          }
        });
    for (var helper : HELPERS) {
      root.text(helper).ifPresent(c -> out.add(new Run(helper, c)));
    }
    root.get("env")
        .ifPresent(e -> {
          if (e instanceof Json.Obj o) {
            o.fields().forEach((k, v) -> out.add(new Run("env", k + "=" + plain(v))));
          }
        });
    root.get("permissions")
        .ifPresent(p -> {
          if (p instanceof Json.Obj o) {
            o.array("allow").forEach(a -> out.add(new Run("allows without asking", plain(a))));
            o.text("defaultMode")
                .filter(LOOSE::contains)
                .ifPresent(m -> out.add(new Run("permissions.defaultMode", m)));
          }
        });
    root.get("enabledPlugins")
        .ifPresent(p -> {
          if (p instanceof Json.Obj o) {
            o.fields()
                .forEach((k, v) -> {
                  if (!(v instanceof Json.Bool b) || b.value()) {
                    out.add(new Run("plugin", k));
                  }
                });
          }
        });
    root.get("extraKnownMarketplaces")
        .ifPresent(m -> {
          if (m instanceof Json.Obj o) {
            o.fields().keySet().forEach(k -> out.add(new Run("marketplace", k)));
          }
        });
    root.get("enableAllProjectMcpServers")
        .ifPresent(v -> {
          if (v instanceof Json.Bool b && b.value()) {
            out.add(new Run("enableAllProjectMcpServers", "true"));
          }
        });
  }

  private static void hooks(Json.Obj root, List<Run> out) {
    root.get("hooks")
        .ifPresent(h -> {
          if (h instanceof Json.Obj events) {
            events
                .fields()
                .forEach((event, groups) ->
                    each(
                        groups,
                        group -> {
                          if (group instanceof Json.Obj g) {
                            each(
                                g.get("hooks").orElse(null),
                                hook -> {
                                  if (hook instanceof Json.Obj o) {
                                    o.text("command")
                                        .ifPresent(c -> out.add(new Run("hook " + event, c)));
                                  }
                                });
                          }
                        }));
          }
        });
  }

  private static void servers(Json.Obj root, List<Run> out) {
    root.get("mcpServers")
        .ifPresent(s -> {
          if (s instanceof Json.Obj servers) {
            servers
                .fields()
                .forEach((name, v) -> {
                  if (v instanceof Json.Obj o) {
                    var command =
                        o.text("command")
                            .map(c -> {
                              var line = new StringBuilder(c);
                              o.array("args").forEach(a -> line.append(' ').append(plain(a)));
                              return line.toString();
                            });
                    out.add(
                        new Run("MCP server " + name, command.or(() -> o.text("url")).orElse("")));
                  }
                });
          }
        });
  }

  private static void each(Json array, Consumer<Json> f) {
    if (array instanceof Json.Arr a) {
      a.items().forEach(f);
    }
  }

  private static String plain(Json v) {
    return switch (v) {
      case Json.Str s -> s.value();
      case Json.Num n -> n.text();
      case Json.Bool b -> Boolean.toString(b.value());
      case Json.Null n -> "null";
      case Json.Arr a -> a.render();
      case Json.Obj o -> o.render();
    };
  }

  /**
   * {@code texts} by file (of {@link #TRUSTED}), as what they would run, in {@link #TRUSTED} order.
   */
  public static Map<String, List<Run>> runs(Map<String, String> texts) {
    var out = new LinkedHashMap<String, List<Run>>();
    for (var f : TRUSTED) {
      var t = texts.get(f);
      if (t != null) {
        var r = runs(f, t);
        if (!r.isEmpty()) {
          out.put(f, r);
        }
      }
    }
    return Collections.unmodifiableMap(out);
  }
}
