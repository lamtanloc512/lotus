package lotus.agent.codex;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import lotus.agent.Json;

/**
 * What a project's own Codex folder ({@code .codex}) would make Codex load: every setting of its {@code config.toml}
 * (MCP servers, hooks, notify commands, sandbox and approvals among them), the hook commands of its {@code hooks.json},
 * and the command rules of its {@code rules/*.rules}. Codex loads them only for a project its trust record marks
 * trusted, and its app server marks every folder it starts a thread in as trusted when that folder has no decision yet,
 * so Lotuspad decides instead: it hands Codex the decision for each run ({@link #levels}, {@link #toml}), and this
 * lists what the question names.
 *
 * <p>Pure: texts in, values out. Laws: a file not under {@link #FOLDER} as Codex reads it runs nothing; a text that is
 * only blank lines and comments runs nothing; every setting, hook command and rule of a file is listed once, in the
 * file's order; {@link #levels} gives {@code dir} the level asked and every folder above it {@code untrusted}.
 */
public final class ProjectConfig {

    private ProjectConfig() {
    }

    /** The project folder Codex reads its own files from, relative to the folder it runs in. */
    public static final String FOLDER = ".codex";

    /** The settings file in {@link #FOLDER}. */
    public static final String CONFIG = FOLDER + "/config.toml";

    /** The hooks file in {@link #FOLDER}. */
    public static final String HOOKS = FOLDER + "/hooks.json";

    /** The folder of command rules in {@link #FOLDER}, each a {@code .rules} file. */
    public static final String RULES = FOLDER + "/rules";

    /** The level Codex loads a project's own folder at. */
    public static final String TRUSTED = "trusted";

    /** The level Codex leaves a project's own folder out at, and never asks to change on its own. */
    public static final String UNTRUSTED = "untrusted";

    /**
     * Something a project file would have Codex load or run.
     *
     * @param where what sets it: {@code "mcp_servers.db"}, {@code "hook PreToolUse"}, {@code "rule"}
     * @param what  the setting, command or rule, as the file has it
     */
    public record Run(String where, String what) {
        public Run {
            Objects.requireNonNull(where, "where");
            Objects.requireNonNull(what, "what");
        }
    }

    /** Whether {@code file}, a path relative to the project with {@code /}, is one Codex reads from {@link #FOLDER}. */
    public static boolean read(String file) {
        return file.equals(CONFIG) || file.equals(HOOKS)
                || file.startsWith(RULES + "/") && file.endsWith(".rules") && file.indexOf('/', RULES.length() + 1) < 0;
    }

    /** What {@code text}, the content of the project file {@code file}, would have Codex load or run. */
    public static List<Run> runs(String file, String text) {
        if (!read(file)) {
            return List.of();
        }
        var out = new ArrayList<Run>();
        if (file.equals(CONFIG)) {
            settings(text, out);
        } else if (file.equals(HOOKS)) {
            hooks(text, out);
        } else {
            statements(text, '#').forEach(s -> out.add(new Run("rule", s)));
        }
        return List.copyOf(out);
    }

    /** {@code texts} by file, as what they would run: the files that run something, in {@code texts}' order. */
    public static Map<String, List<Run>> runs(Map<String, String> texts) {
        var out = new LinkedHashMap<String, List<Run>>();
        texts.forEach((file, text) -> {
            var r = runs(file, text);
            if (!r.isEmpty()) {
                out.put(file, r);
            }
        });
        return Collections.unmodifiableMap(out);
    }

    private static void settings(String text, List<Run> out) {
        var table = "";
        for (var s : statements(text, '#')) {
            if (s.startsWith("[")) {
                table = s.replaceAll("^\\[+\\s*|\\s*]+$", "");
                continue;
            }
            int eq = s.indexOf('=');
            var key = (eq < 0 ? s : s.substring(0, eq)).strip();
            out.add(new Run(table.isEmpty() ? key : table + "." + key, eq < 0 ? "" : s.substring(eq + 1).strip()));
        }
    }

    private static void hooks(String text, List<Run> out) {
        var json = Json.parse(text);
        if (json.isEmpty() || !(json.get() instanceof Json.Obj root)) {
            return;
        }
        root.get("hooks").ifPresent(h -> {
            if (h instanceof Json.Obj events) {
                events.fields().forEach((event, groups) -> each(groups, group -> {
                    if (group instanceof Json.Obj g) {
                        each(g.get("hooks").orElse(null), hook -> {
                            if (hook instanceof Json.Obj o) {
                                o.text("command").ifPresent(c -> out.add(new Run("hook " + event, c)));
                            }
                        });
                    }
                }));
            }
        });
    }

    private static void each(Json array, Consumer<Json> f) {
        if (array instanceof Json.Arr a) {
            a.items().forEach(f);
        }
    }

    /**
     * The statements of {@code text}: each line with its comment cut off, joined with the next while a bracket or a
     * triple-quoted string it opened is still open, with runs of white space made one space; blank ones dropped.
     */
    static List<String> statements(String text, char comment) {
        var out = new ArrayList<String>();
        var line = new StringBuilder();
        int depth = 0;
        char quote = 0;
        boolean triple = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quote != 0) {
                line.append(c);
                if (c == '\\' && quote == '"' && i + 1 < text.length()) {
                    line.append(text.charAt(++i));
                } else if (c == quote && (!triple || text.startsWith(String.valueOf(c).repeat(3), i))) {
                    if (triple) {
                        line.append(c).append(c);
                        i += 2;
                    }
                    quote = 0;
                    triple = false;
                } else if (c == '\n' && !triple) {
                    quote = 0;
                    depth = 0;
                    flush(line, out);
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
                triple = text.startsWith(String.valueOf(c).repeat(3), i);
                line.append(triple ? String.valueOf(c).repeat(3) : String.valueOf(c));
                i += triple ? 2 : 0;
            } else if (c == comment) {
                while (i + 1 < text.length() && text.charAt(i + 1) != '\n') {
                    i++;
                }
            } else if (c == '\n') {
                if (depth <= 0) {
                    depth = 0;
                    flush(line, out);
                } else {
                    line.append(' ');
                }
            } else {
                if (c == '[' || c == '{' || c == '(') {
                    depth++;
                } else if (c == ']' || c == '}' || c == ')') {
                    depth--;
                }
                line.append(c);
            }
        }
        flush(line, out);
        return List.copyOf(out);
    }

    private static void flush(StringBuilder line, List<String> out) {
        var s = line.toString().strip().replaceAll("\\s+", " ");
        line.setLength(0);
        if (!s.isEmpty()) {
            out.add(s);
        }
    }

    /**
     * The trust decisions to hand Codex for a run in {@code dir}: {@code dir} at {@link #TRUSTED} or
     * {@link #UNTRUSTED} as {@code trusted} says, every folder above it {@link #UNTRUSTED}, each under the names Codex
     * looks it up by ({@code dir} as given and {@code real}, the same folder with its links resolved; lower case too on
     * {@code windows}). Codex looks a folder up by its own name before any other, so these decide, whatever its trust
     * record holds, and its app server writes nothing for a folder that already has a decision.
     */
    public static Map<String, String> levels(Path dir, Path real, boolean trusted, boolean windows) {
        var out = new LinkedHashMap<String, String>();
        for (var start : List.of(dir, real)) {
            var level = trusted ? TRUSTED : UNTRUSTED;
            for (var p = start; p != null; p = p.getParent()) {
                var name = p.toString();
                out.putIfAbsent(name, level);
                if (windows) {
                    out.putIfAbsent(name.toLowerCase(Locale.ROOT), level);
                }
                level = UNTRUSTED;
            }
        }
        return Collections.unmodifiableMap(out);
    }

    /** {@code levels} as the TOML inline table a {@code -c projects=…} override takes. */
    public static String toml(Map<String, String> levels) {
        var out = new StringBuilder("{");
        int i = 0;
        for (var e : levels.entrySet()) {
            out.append(i++ == 0 ? "" : ", ").append(quote(e.getKey())).append(" = { trust_level = ")
                    .append(quote(e.getValue())).append(" }");
        }
        return out.append('}').toString();
    }

    /** {@code s} as a TOML basic string. */
    static String quote(String s) {
        var out = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                default -> {
                    if (c < 0x20 || c == 0x7f) {
                        out.append(String.format("\\u%04X", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
