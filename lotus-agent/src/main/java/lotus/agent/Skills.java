package lotus.agent;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Skills and custom commands as text: a Markdown file that may open with a front matter block ({@code ---} lines
 * of {@code key: value}). A skill ({@code <name>/SKILL.md}) tells the agent how to do one kind of task; the agent
 * sees each skill's name and description and reads the rest when it needs it. A custom command
 * ({@code commands/<name>.md}) is a request the user types as {@code /name arguments}: its text with
 * {@code $ARGUMENTS} replaced by the arguments ({@code $1}, {@code $2}... by each word). Pure.
 *
 * <p>Laws ({@code SkillsLawsTest}): the front matter and the body read back as written; a template without
 * {@code $ARGUMENTS} gets the arguments after it, so nothing typed is lost.
 */
public final class Skills {

    private Skills() {
    }

    /**
     * A Markdown file split into its front matter and its body.
     *
     * @param fields the front matter's {@code key: value} lines, in order
     * @param body   the text after it
     */
    public record Doc(Map<String, String> fields, String body) {
        public Doc {
            fields = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(fields));
            Objects.requireNonNull(body, "body");
        }

        /** The value of {@code key}, if the front matter has it. */
        public Optional<String> field(String key) {
            return Optional.ofNullable(fields.get(key)).filter(v -> !v.isBlank());
        }
    }

    /** A skill: its name, what it is for, and where its SKILL.md is. */
    public record Skill(String name, String description, String file) {
        public Skill {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(file, "file");
        }
    }

    /**
     * A subagent the agent may hand work to ({@code agents/<name>.md}): what it is for, the tools it may use (none
     * named: all it is allowed), its instructions, and the model it runs on ({@code ""}: the session's own; its front
     * matter's {@code model:}, stripped).
     */
    public record AgentDef(String name, String description, java.util.Set<String> tools, String prompt, String model) {
        public AgentDef {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(description, "description");
            tools = java.util.Set.copyOf(tools);
            Objects.requireNonNull(prompt, "prompt");
            model = Objects.requireNonNull(model, "model").strip();
        }

        /** A subagent on the session's own model. */
        public AgentDef(String name, String description, java.util.Set<String> tools, String prompt) {
            this(name, description, tools, prompt, "");
        }
    }

    /** The subagent there is when none is defined, or besides those defined. */
    public static final AgentDef GENERAL = new AgentDef("general", "A helper for a focused search, a review or a"
            + " self-contained change", java.util.Set.of(), "", "");

    /** The subagent {@code text} (a file {@code name.md}) describes. */
    public static AgentDef agent(String name, String text) {
        var doc = read(text);
        var tools = new java.util.LinkedHashSet<String>();
        for (var t : doc.field("tools").orElse("").split("[,\\s]+")) {
            if (!t.isBlank()) {
                tools.add(t.strip());
            }
        }
        return new AgentDef(doc.field("name").orElse(name), doc.field("description").orElseGet(() -> firstLine(doc.body())),
                tools, doc.body().strip(), doc.field("model").orElse(""));
    }

    /** The subagents as the prompt lists them: one line each. */
    public static String agentListing(List<AgentDef> agents) {
        var out = new StringBuilder();
        for (var a : agents) {
            out.append("- ").append(a.name()).append(": ").append(a.description()).append('\n');
        }
        return out.toString();
    }

    /** A command the user types as {@code /name}: what it is for and its template. */
    public record Command(String name, String description, String template) {
        public Command {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(template, "template");
        }
    }

    /**
     * What the user may type as {@code /name}: the commands, then each skill no command already names, sent as a
     * request to use that skill. Laws: every command is kept, first and in order; every skill's name is offered
     * exactly once; no two share a name.
     */
    public static List<Command> invocable(List<Command> commands, List<Skill> skills) {
        var out = new LinkedHashMap<String, Command>();
        commands.forEach(c -> out.putIfAbsent(c.name(), c));
        skills.forEach(s -> out.putIfAbsent(s.name(), new Command(s.name(), s.description(),
                "Use the `" + s.name() + "` skill for this request.\n\n$ARGUMENTS")));
        return List.copyOf(out.values());
    }

    /**
     * The commands a backend runs itself ({@code nativeNames}, as Claude Code lists them: its skills, its plugins'
     * commands and its MCP servers' prompts as {@code mcp__server__prompt}), each sent as typed, {@code /name} and
     * the arguments; then {@code own} under the names left. A name in {@code reserved} (what Lotuspad answers itself)
     * is not taken from the backend. Laws: every native name not reserved is offered once and expands to itself and
     * the arguments; every name of {@code own} is offered; no two share a name.
     */
    public static List<Command> withNative(List<String> nativeNames, List<Command> own, java.util.Set<String> reserved) {
        var described = new LinkedHashMap<String, String>();
        own.forEach(c -> described.putIfAbsent(c.name(), c.description()));
        var out = new LinkedHashMap<String, Command>();
        for (var name : nativeNames) {
            if (!reserved.contains(name) && !name.isBlank()) {
                out.putIfAbsent(name, new Command(name, described.getOrDefault(name, nativeDescription(name)),
                        "/" + name + " $ARGUMENTS"));
            }
        }
        own.forEach(c -> out.putIfAbsent(c.name(), c));
        return List.copyOf(out.values());
    }

    private static String nativeDescription(String name) {
        if (name.startsWith("mcp__")) {
            var rest = name.substring(5);
            int cut = rest.indexOf("__");
            return cut < 0 ? "An MCP prompt" : "MCP prompt of " + rest.substring(0, cut);
        }
        return "Claude Code's";
    }

    /** {@code text} split into its front matter (when it opens with a {@code ---} line) and its body. */
    public static Doc read(String text) {
        var t = text.replace("\r\n", "\n");
        if (!t.startsWith("---\n")) {
            return new Doc(Map.of(), t);
        }
        int end = t.indexOf("\n---", 3);
        if (end < 0) {
            return new Doc(Map.of(), t);
        }
        var fields = new LinkedHashMap<String, String>();
        for (var line : t.substring(4, end).split("\n")) {
            int colon = line.indexOf(':');
            if (colon > 0) {
                var value = line.substring(colon + 1).strip();
                if (value.length() >= 2 && (value.startsWith("\"") && value.endsWith("\"")
                        || value.startsWith("'") && value.endsWith("'"))) {
                    value = value.substring(1, value.length() - 1);
                }
                fields.put(line.substring(0, colon).strip(), value);
            }
        }
        int after = t.indexOf('\n', end + 4);
        return new Doc(fields, after < 0 ? "" : t.substring(after + 1));
    }

    /** {@code doc} as text {@link #read} reads. */
    public static String render(Doc doc) {
        if (doc.fields().isEmpty()) {
            return doc.body();
        }
        var out = new StringBuilder("---\n");
        doc.fields().forEach((k, v) -> out.append(k).append(": ").append(v).append('\n'));
        return out.append("---\n").append(doc.body()).toString();
    }

    /** The skill {@code text} (a SKILL.md in folder {@code folder}) describes. */
    public static Skill skill(String folder, String file, String text) {
        var doc = read(text);
        var description = doc.field("description").orElseGet(() -> firstLine(doc.body()));
        return new Skill(doc.field("name").orElse(folder), description, file);
    }

    /** The command {@code text} (a file {@code name.md}) describes. */
    public static Command command(String name, String text) {
        var doc = read(text);
        return new Command(name, doc.field("description").orElseGet(() -> firstLine(doc.body())), doc.body());
    }

    /** {@code template} with the arguments put in; appended when it does not ask for them. */
    public static String expand(String template, String arguments) {
        var args = arguments.strip();
        if (!template.contains("$ARGUMENTS") && !template.matches("(?s).*\\$[1-9].*")) {
            return args.isEmpty() ? template.strip() : template.strip() + "\n\n" + args;
        }
        var words = args.isEmpty() ? new String[0] : args.split("\\s+");
        var out = template.replace("$ARGUMENTS", args);
        for (int i = 9; i >= 1; i--) {
            out = out.replace("$" + i, i <= words.length ? words[i - 1] : "");
        }
        return out.strip();
    }

    /**
     * A typed {@code /name arguments}: the name and the rest; empty for text that is not a command (it must start
     * with {@code /} followed by a letter).
     */
    public static Optional<Map.Entry<String, String>> slash(String request) {
        var t = request.strip();
        if (t.length() < 2 || t.charAt(0) != '/' || !Character.isLetter(t.charAt(1))) {
            return Optional.empty();
        }
        int space = t.indexOf(' ');
        int line = t.indexOf('\n');
        int end = space < 0 ? line : line < 0 ? space : Math.min(space, line);
        var name = end < 0 ? t.substring(1) : t.substring(1, end);
        if (!name.matches("[A-Za-z][A-Za-z0-9_:.-]*")) {
            return Optional.empty();
        }
        return Optional.of(Map.entry(name, end < 0 ? "" : t.substring(end + 1).strip()));
    }

    /** The skills as the prompt lists them: one line each. */
    public static String listing(List<Skill> skills) {
        var out = new StringBuilder();
        for (var s : skills) {
            out.append("- ").append(s.name()).append(": ").append(s.description()).append('\n');
        }
        return out.toString();
    }

    private static String firstLine(String body) {
        return body.lines().map(String::strip).filter(l -> !l.isEmpty()).findFirst().orElse("")
                .replaceFirst("^#+\\s*", "");
    }
}
