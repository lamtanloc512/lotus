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
import java.util.function.Supplier;
import lotus.agent.PluginStore;
import lotus.agent.Plugins;
import lotus.agent.Skills;

/**
 * Skills and custom commands on disk: the user's ({@code ~/.lotuspad/skills}, {@code
 * ~/.lotuspad/commands}), then the project's ({@code .lotuspad/...}, and {@code .claude/...}, which
 * other agents use), a project's one taking the place of the user's of the same name. They are text
 * the agent reads, never commands Lotuspad runs, so a project's own are read too. The plugins that
 * are on add theirs first, named after the plugin ({@code acme:review}), with {@value Plugins#ROOT}
 * and {@value Plugins#DATA} put in their text. The {@code skill} tool gives the agent a skill's
 * text, or another file of its folder. Made for a folder alone, it gives only what the switches
 * leave on for Lotuspad's own agent (ADR 0082: {@code setup.json} in the settings folder, then the
 * project's). Engine: reads the disk.
 */
public final class SkillFiles {

  private final List<Path> skillDirs;
  private final List<Path> commandDirs;
  private final List<Path> agentDirs;
  private final Supplier<List<PluginStore.Installed>> plugins;
  private final java.util.function.Predicate<lotus.agent.setup.Item> uses;

  /**
   * The skills and commands of {@code settingsFolder} (the user's), of the plugins on in its {@code
   * plugins} folder, and of the project at {@code root}.
   */
  public SkillFiles(Path settingsFolder, Path root) {
    this(
        settingsFolder,
        root,
        () ->
            PluginStore.of(settingsFolder).installed().enabled().stream()
                .filter(p ->
                    own(settingsFolder, root)
                        .on(
                            lotus.agent.setup.Item.plugin(p.entry().id()),
                            lotus.agent.setup.Target.LOTUS))
                .toList(),
        item -> own(settingsFolder, root).on(item, lotus.agent.setup.Target.LOTUS));
  }

  /**
   * The skills and commands of {@code settingsFolder}, of {@code plugins} as they are when asked,
   * and of {@code root}.
   */
  public SkillFiles(Path settingsFolder, Path root, Supplier<List<PluginStore.Installed>> plugins) {
    this(settingsFolder, root, plugins, item -> true);
  }

  /** As above, giving only the items {@code uses} accepts. */
  public SkillFiles(
      Path settingsFolder,
      Path root,
      Supplier<List<PluginStore.Installed>> plugins,
      java.util.function.Predicate<lotus.agent.setup.Item> uses) {
    this.plugins = plugins;
    this.uses = java.util.Objects.requireNonNull(uses, "uses");
    skillDirs =
        List.of(
            settingsFolder.resolve("skills"),
            root.resolve(".claude/skills"),
            root.resolve(".lotuspad/skills"));
    commandDirs =
        List.of(
            settingsFolder.resolve("commands"),
            root.resolve(".claude/commands"),
            root.resolve(".lotuspad/commands"));
    agentDirs =
        List.of(
            settingsFolder.resolve("agents"),
            root.resolve(".claude/agents"),
            root.resolve(".lotuspad/agents"));
  }

  /**
   * A skill, command or subagent with the file it was read from and the plugin that gives it.
   *
   * @param value what was read
   * @param file its file
   * @param plugin the plugin that gives it, or empty for the user's and the project's own
   */
  public record Found<T>(T value, Path file, java.util.Optional<String> plugin) {
    public Found {
      java.util.Objects.requireNonNull(value, "value");
      java.util.Objects.requireNonNull(file, "file");
      java.util.Objects.requireNonNull(plugin, "plugin");
    }
  }

  /** The skills found, by name; later folders take the place of earlier ones. */
  public List<Skills.Skill> skills() {
    return skillsFound().stream().map(Found::value).toList();
  }

  /**
   * The switches of {@code settingsFolder} with {@code root}'s over them, as the disk has them now.
   */
  private static lotus.agent.setup.Switches own(Path settingsFolder, Path root) {
    return read(settingsFolder.resolve(lotus.agent.setup.Ledger.FILE))
        .map(lotus.agent.setup.Ledger::parse)
        .orElse(lotus.agent.setup.Ledger.EMPTY)
        .defaults()
        .combine(switches(settingsFolder.resolve(lotus.agent.setup.Switches.FILE)))
        .combine(switches(root.resolve(".lotuspad").resolve(lotus.agent.setup.Switches.FILE)));
  }

  private static lotus.agent.setup.Switches switches(Path file) {
    return read(file)
        .map(lotus.agent.setup.Switches::parse)
        .orElse(lotus.agent.setup.Switches.EMPTY);
  }

  /** The skills found, each with its file and plugin. */
  public List<Found<Skills.Skill>> skillsFound() {
    var out = new LinkedHashMap<String, Found<Skills.Skill>>();
    for (var p : plugins.get()) {
      var plugin = java.util.Optional.of(p.manifest().name());
      for (var path : p.manifest().skillPaths()) {
        var dir = p.root().resolve(path).normalize();
        if (!dir.startsWith(p.root())) {
          continue;
        }
        var folders = Files.isRegularFile(dir.resolve("SKILL.md")) ? List.of(dir) : list(dir);
        for (var folder : folders) {
          var file = folder.resolve("SKILL.md");
          var name =
              folder.equals(p.root()) ? p.manifest().name() : folder.getFileName().toString();
          read(file)
              .ifPresent(text -> {
                var s = Skills.skill(name, file.toString(), text);
                var named =
                    new Skills.Skill(
                        Plugins.named(p.manifest().name(), s.name()), s.description(), s.file());
                out.put(named.name(), new Found<>(named, file, plugin));
              });
        }
      }
    }
    for (var dir : skillDirs) {
      for (var folder : list(dir)) {
        var file = folder.resolve("SKILL.md");
        read(file)
            .ifPresent(text -> {
              var s = Skills.skill(folder.getFileName().toString(), file.toString(), text);
              out.put(s.name(), new Found<>(s, file, java.util.Optional.empty()));
            });
      }
    }
    return out.values().stream()
        .filter(f -> uses.test(lotus.agent.setup.Item.skill(f.value().name())))
        .toList();
  }

  /** The custom commands found, by name; later folders take the place of earlier ones. */
  public List<Skills.Command> commands() {
    return commandsFound().stream().map(Found::value).toList();
  }

  /** The custom commands found, each with its file and plugin. */
  public List<Found<Skills.Command>> commandsFound() {
    var out = new LinkedHashMap<String, Found<Skills.Command>>();
    for (var p : plugins.get()) {
      var plugin = java.util.Optional.of(p.manifest().name());
      for (var path : p.manifest().commandPaths()) {
        var start = p.root().resolve(path).normalize();
        if (!start.startsWith(p.root())) {
          continue;
        }
        for (var file : markdown(start, 3)) {
          var relative =
              Files.isDirectory(start)
                  ? start.relativize(file).toString()
                  : file.getFileName().toString();
          var name =
              Plugins.named(
                  p.manifest().name(),
                  relative
                      .substring(0, relative.length() - 3)
                      .replace(java.io.File.separatorChar, ':'));
          read(file)
              .ifPresent(text -> {
                var c = Skills.command(name, text);
                out.put(
                    name,
                    new Found<>(
                        new Skills.Command(
                            name,
                            c.description(),
                            Plugins.substitute(c.template(), p.root(), p.data())),
                        file,
                        plugin));
              });
        }
      }
    }
    for (var dir : commandDirs) {
      for (var file : list(dir)) {
        var name = file.getFileName().toString();
        if (name.endsWith(".md")) {
          var bare = name.substring(0, name.length() - 3);
          read(file)
              .ifPresent(text ->
                  out.put(
                      bare,
                      new Found<>(Skills.command(bare, text), file, java.util.Optional.empty())));
        }
      }
    }
    return out.values().stream()
        .filter(f -> uses.test(lotus.agent.setup.Item.command(f.value().name())))
        .toList();
  }

  /**
   * The subagents defined, by name, after the general one; later folders take the place of earlier
   * ones.
   */
  public List<Skills.AgentDef> agents() {
    var out = new LinkedHashMap<String, Skills.AgentDef>();
    out.put(Skills.GENERAL.name(), Skills.GENERAL);
    agentsFound().forEach(f -> out.put(f.value().name(), f.value()));
    return List.copyOf(out.values());
  }

  /** The subagents defined in files, each with its file and plugin; the general one has none. */
  public List<Found<Skills.AgentDef>> agentsFound() {
    var out = new LinkedHashMap<String, Found<Skills.AgentDef>>();
    for (var p : plugins.get()) {
      var plugin = java.util.Optional.of(p.manifest().name());
      for (var path : p.manifest().agentPaths()) {
        var start = p.root().resolve(path).normalize();
        if (!start.startsWith(p.root())) {
          continue;
        }
        for (var file : markdown(start, 1)) {
          var base = file.getFileName().toString();
          read(file)
              .ifPresent(text -> {
                var a = Skills.agent(base.substring(0, base.length() - 3), text);
                var named =
                    new Skills.AgentDef(
                        Plugins.named(p.manifest().name(), a.name()),
                        a.description(),
                        a.tools(),
                        Plugins.substitute(a.prompt(), p.root(), p.data()),
                        a.model());
                out.put(named.name(), new Found<>(named, file, plugin));
              });
        }
      }
    }
    for (var dir : agentDirs) {
      for (var file : list(dir)) {
        var name = file.getFileName().toString();
        if (name.endsWith(".md")) {
          read(file)
              .ifPresent(text -> {
                var a = Skills.agent(name.substring(0, name.length() - 3), text);
                out.put(a.name(), new Found<>(a, file, java.util.Optional.empty()));
              });
        }
      }
    }
    return out.values().stream()
        .filter(f -> uses.test(lotus.agent.setup.Item.agent(f.value().name())))
        .toList();
  }

  @Tool(
      converter = PlainText.class,
      name = "skill",
      readOnly = true,
      description =
          "Read one of the skills listed in your instructions: its"
              + " SKILL.md, which says how to do that kind of task, or another file of its folder.")
  public String skill(
      @ToolParam(name = "name", description = "The skill's name") String name,
      @ToolParam(
              name = "file",
              description = "A file of the skill's folder, relative to it;" + " empty for SKILL.md",
              required = false)
          String file) {
    var found =
        skills().stream()
            .filter(s -> s.name().equals(name == null ? "" : name.strip()))
            .findFirst();
    if (found.isEmpty()) {
      return "No skill "
          + name
          + ". There are: "
          + String.join(", ", skills().stream().map(Skills.Skill::name).toList());
    }
    var folder = Path.of(found.get().file()).getParent();
    var target =
        file == null || file.isBlank()
            ? Path.of(found.get().file())
            : folder.resolve(file).normalize();
    if (!target.startsWith(folder)) {
      return "Error: " + file + " is outside the skill's folder";
    }
    var owner = plugins.get().stream().filter(p -> target.startsWith(p.root())).findFirst();
    return read(target)
        .map(text ->
            owner.map(p -> Plugins.substitute(text, p.root(), p.data())).orElse(text)
                + (file == null || file.isBlank()
                    ? "\n\n(The skill's folder: "
                        + folder
                        + "; read its other files with this tool's file argument.)"
                    : ""))
        .orElse("Error: no file " + file);
  }

  /**
   * The {@code .md} files of {@code start}: itself when it is one, else those in it at most {@code
   * depth} deep.
   */
  private static List<Path> markdown(Path start, int depth) {
    if (Files.isRegularFile(start)) {
      return start.getFileName().toString().endsWith(".md") ? List.of(start) : List.of();
    }
    if (!Files.isDirectory(start)) {
      return List.of();
    }
    try (var walk = Files.walk(start, depth)) {
      return walk.filter(f ->
              Files.isRegularFile(f, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                  && f.getFileName().toString().endsWith(".md"))
          .sorted()
          .limit(500)
          .toList();
    } catch (IOException e) {
      return List.of();
    }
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
          ? java.util.Optional.of(Files.readString(file, StandardCharsets.UTF_8))
          : java.util.Optional.empty();
    } catch (IOException e) {
      return java.util.Optional.empty();
    }
  }
}
