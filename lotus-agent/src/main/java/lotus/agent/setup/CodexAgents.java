package lotus.agent.setup;

import java.util.LinkedHashMap;
import lotus.agent.Skills;

/**
 * Subagents in Codex's shape ({@code agents/<name>.toml}: {@code name}, {@code description},
 * {@code developer_instructions}, {@code model}) and in Lotuspad's (Markdown with a front matter, {@link Skills#agent}).
 * Pure.
 *
 * <p>Law ({@code CodexTomlLawsTest}): {@code read(name, toml(a))} has {@code a}'s name, description, instructions and
 * model; {@code Skills.agent(name, markdown(read(name, t)))} is {@code read(name, t)}.
 */
public final class CodexAgents {

    private CodexAgents() {
    }

    /** The subagent the Codex file {@code text} ({@code name.toml}) describes; its tools are all it is allowed. */
    public static Skills.AgentDef read(String name, String text) {
        var fields = new LinkedHashMap<String, String>();
        for (var p : Toml.pairs(text)) {
            if (p.table().isEmpty() && p.key().size() == 1 && p.value() instanceof Toml.Value.Str(var s)) {
                fields.put(p.key().getFirst(), s);
            }
        }
        var n = fields.getOrDefault("name", "");
        return new Skills.AgentDef(n.isBlank() ? name : n, fields.getOrDefault("description", ""),
                java.util.Set.of(), fields.getOrDefault("developer_instructions", "").strip(),
                fields.getOrDefault("model", ""));
    }

    /** {@code a} as Codex's subagent file. */
    public static String toml(Skills.AgentDef a) {
        var out = new StringBuilder();
        out.append("name = ").append(Toml.quote(a.name())).append('\n');
        out.append("description = ").append(Toml.quote(a.description())).append('\n');
        if (!a.model().isBlank()) {
            out.append("model = ").append(Toml.quote(a.model())).append('\n');
        }
        out.append("developer_instructions = ").append(Toml.quote(a.prompt())).append('\n');
        return out.toString();
    }

    /** {@code a} as Lotuspad's subagent file, which {@link Skills#agent} reads back. */
    public static String markdown(Skills.AgentDef a) {
        var fields = new LinkedHashMap<String, String>();
        fields.put("name", a.name());
        fields.put("description", oneLine(a.description()));
        if (!a.model().isBlank()) {
            fields.put("model", a.model());
        }
        if (!a.tools().isEmpty()) {
            fields.put("tools", String.join(", ", new java.util.TreeSet<>(a.tools())));
        }
        return Skills.render(new Skills.Doc(fields, a.prompt().strip() + "\n"));
    }

    private static String oneLine(String s) {
        return s.replaceAll("\\s+", " ").strip();
    }
}
