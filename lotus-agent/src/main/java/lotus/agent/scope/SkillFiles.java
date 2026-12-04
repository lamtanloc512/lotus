package lotus.agent.scope;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import lotus.agent.Skills;

/**
 * Skills and custom commands on disk: the user's ({@code ~/.lotuspad/skills}, {@code ~/.lotuspad/commands}), then
 * the project's ({@code .lotuspad/...}, and {@code .claude/...}, which other agents use), a project's one taking the
 * place of the user's of the same name. They are text the agent reads, never commands Lotuspad runs, so a
 * project's own are read too. The {@code skill} tool gives the agent a skill's text, or another file of its folder.
 * Engine: reads the disk.
 */
public final class SkillFiles {

    private final List<Path> skillDirs;
    private final List<Path> commandDirs;
    private final List<Path> agentDirs;

    /** The skills and commands of {@code settingsFolder} (the user's) and of the project at {@code root}. */
    public SkillFiles(Path settingsFolder, Path root) {
        skillDirs = List.of(settingsFolder.resolve("skills"), root.resolve(".claude/skills"),
                root.resolve(".lotuspad/skills"));
        commandDirs = List.of(settingsFolder.resolve("commands"), root.resolve(".claude/commands"),
                root.resolve(".lotuspad/commands"));
        agentDirs = List.of(settingsFolder.resolve("agents"), root.resolve(".claude/agents"),
                root.resolve(".lotuspad/agents"));
    }

    /** The skills found, by name; later folders take the place of earlier ones. */
    public List<Skills.Skill> skills() {
        var out = new LinkedHashMap<String, Skills.Skill>();
        for (var dir : skillDirs) {
            for (var folder : list(dir)) {
                var file = folder.resolve("SKILL.md");
                read(file).ifPresent(text -> {
                    var s = Skills.skill(folder.getFileName().toString(), file.toString(), text);
                    out.put(s.name(), s);
                });
            }
        }
        return List.copyOf(out.values());
    }

    /** The custom commands found, by name; later folders take the place of earlier ones. */
    public List<Skills.Command> commands() {
        var out = new LinkedHashMap<String, Skills.Command>();
        for (var dir : commandDirs) {
            for (var file : list(dir)) {
                var name = file.getFileName().toString();
                if (name.endsWith(".md")) {
                    read(file).ifPresent(text -> out.put(name.substring(0, name.length() - 3),
                            Skills.command(name.substring(0, name.length() - 3), text)));
                }
            }
        }
        return List.copyOf(out.values());
    }

    /** The subagents defined, by name, after the general one; later folders take the place of earlier ones. */
    public List<Skills.AgentDef> agents() {
        var out = new LinkedHashMap<String, Skills.AgentDef>();
        out.put(Skills.GENERAL.name(), Skills.GENERAL);
        for (var dir : agentDirs) {
            for (var file : list(dir)) {
                var name = file.getFileName().toString();
                if (name.endsWith(".md")) {
                    read(file).ifPresent(text -> {
                        var a = Skills.agent(name.substring(0, name.length() - 3), text);
                        out.put(a.name(), a);
                    });
                }
            }
        }
        return List.copyOf(out.values());
    }

    @Tool(converter = PlainText.class, name = "skill", readOnly = true, description = "Read one of the skills listed in your instructions: its"
            + " SKILL.md, which says how to do that kind of task, or another file of its folder.")
    public String skill(@ToolParam(name = "name", description = "The skill's name") String name,
                        @ToolParam(name = "file", description = "A file of the skill's folder, relative to it;"
                                + " empty for SKILL.md", required = false) String file) {
        var found = skills().stream().filter(s -> s.name().equals(name == null ? "" : name.strip())).findFirst();
        if (found.isEmpty()) {
            return "No skill " + name + ". There are: " + String.join(", ", skills().stream().map(Skills.Skill::name)
                    .toList());
        }
        var folder = Path.of(found.get().file()).getParent();
        var target = file == null || file.isBlank() ? Path.of(found.get().file()) : folder.resolve(file).normalize();
        if (!target.startsWith(folder)) {
            return "Error: " + file + " is outside the skill's folder";
        }
        return read(target).map(text -> text + (file == null || file.isBlank() ? "\n\n(The skill's folder: " + folder
                + "; read its other files with this tool's file argument.)" : "")).orElse("Error: no file " + file);
    }

    private static List<Path> list(Path dir) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (var entries = Files.list(dir)) {
            return entries.sorted().toList();
        } catch (IOException e) {
            return new ArrayList<>();
        }
    }

    private static java.util.Optional<String> read(Path file) {
        try {
            return Files.isRegularFile(file) && Files.size(file) < 200_000
                    ? java.util.Optional.of(Files.readString(file, StandardCharsets.UTF_8)) : java.util.Optional.empty();
        } catch (IOException e) {
            return java.util.Optional.empty();
        }
    }
}
