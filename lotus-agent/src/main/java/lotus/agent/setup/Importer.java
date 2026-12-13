package lotus.agent.setup;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lotus.agent.AtomicFile;
import lotus.agent.Hooks;
import lotus.agent.Lifecycle;
import lotus.agent.McpServers;
import lotus.agent.PluginStore;
import lotus.agent.Plugins;
import lotus.agent.Skills;

/**
 * Copies into Lotuspad what Claude Code and Codex have and it has not imported yet ({@link
 * Import#plan}): MCP servers, skills, commands, subagents, installed plugins with their on/off, and
 * Claude Code's lifecycle hooks (from {@code ~/.claude/settings.json}, into {@code
 * ~/.lotuspad/hooks.json}). Reads their files, never writes them. Engine: reads and writes the
 * disk; one import at a time; call it off the UI thread.
 */
public final class Importer {

  private static final Object LOCK = new Object();

  /** The largest skill folder copied. */
  static final long SKILL_BYTES = 16L << 20;

  private final SetupStore store;

  /** Importing into {@code store}. */
  public Importer(SetupStore store) {
    this.store = store;
  }

  /**
   * What an import did.
   *
   * @param copied what was copied in, by source key
   * @param problems what could not be read or copied
   */
  public record Result(List<String> copied, List<String> problems) {
    public Result {
      copied = List.copyOf(copied);
      problems = List.copyOf(problems);
    }
  }

  /** Something found, with what copying it takes. */
  private record Source(Import.Found found, Copy copy) {}

  @FunctionalInterface
  private interface Copy {
    void run() throws IOException;
  }

  /** What was found, with what copying it takes, the plan, and what could not be read. */
  private record Prepared(
      List<Source> sources,
      Import.Plan plan,
      Map<String, Source> bySource,
      List<String> problems) {}

  /** Finds what Claude Code and Codex have and plans the import; reads, changes nothing. */
  private Prepared prepared() {
    var problems = new ArrayList<String>();
    var sources = new ArrayList<Source>();
    claude(sources, problems);
    codex(sources, problems);
    var plan = Import.plan(store.ledger(), have(), sources.stream().map(Source::found).toList());
    var bySource = new HashMap<String, Source>();
    sources.forEach(s -> bySource.putIfAbsent(s.found().source(), s));
    return new Prepared(sources, plan, bySource, problems);
  }

  /**
   * What an import would copy in now, and the ledger it would leave, so a page can show what it
   * would change before it is applied; nothing is copied or written.
   */
  public Import.Plan preview() {
    synchronized (LOCK) {
      return prepared().plan();
    }
  }

  /** Copies in what is new; never throws: what fails is named. */
  public Result run() {
    synchronized (LOCK) {
      var prepared = prepared();
      var problems = new ArrayList<>(prepared.problems());
      var copied = new ArrayList<String>();
      for (var f : prepared.plan().copy()) {
        var source = prepared.bySource().get(f.source());
        if (source == null) {
          problems.add(f.source() + ": it is not there any more");
          continue;
        }
        try {
          source.copy().run();
          copied.add(f.source());
        } catch (IOException | RuntimeException e) {
          problems.add(f.source() + ": " + e.getMessage());
        }
      }
      try {
        store.ledger(prepared.plan().after());
      } catch (IOException e) {
        problems.add(Ledger.FILE + ": " + e.getMessage());
      }
      return new Result(copied, problems);
    }
  }

  /** The items Lotuspad has of its own: its servers, plugins, skills, commands and subagents. */
  private Set<Item> have() {
    var out = new HashSet<Item>();
    var settings = store.settings();
    SetupStore.read(settings.resolve("mcp.json"))
        .ifPresent(
            t -> McpServers.parseEither(t).servers().forEach(s -> out.add(Item.mcp(s.name()))));
    try {
      PluginStore.of(settings).index().plugins().forEach(p -> out.add(Item.plugin(p.id())));
    } catch (IOException e) {
      // no index: no plugins
    }
    for (var folder : SetupStore.list(settings.resolve("skills"))) {
      SetupStore.read(folder.resolve("SKILL.md"))
          .ifPresent(t ->
              out.add(Item.skill(Skills.skill(folder.getFileName().toString(), "", t).name())));
      out.add(Item.skill(folder.getFileName().toString()));
    }
    for (var file : SetupStore.list(settings.resolve("commands"))) {
      bare(file).ifPresent(n -> out.add(Item.command(n)));
    }
    SetupStore.read(settings.resolve(Hooks.FILE))
        .ifPresent(t -> Lifecycle.parse(t).commands().forEach(c -> out.add(Item.hook(c))));
    for (var file : SetupStore.list(settings.resolve("agents"))) {
      bare(file)
          .ifPresent(n -> {
            out.add(Item.agent(n));
            SetupStore.read(file).ifPresent(t -> out.add(Item.agent(Skills.agent(n, t).name())));
          });
    }
    return out;
  }

  private void claude(List<Source> out, List<String> problems) {
    var settings = store.settings();
    var dir = store.claudeDir();
    SetupStore.read(store.claudeJson())
        .ifPresent(text -> {
          var read = ClaudeFiles.servers(text);
          read.problems().forEach(p -> problems.add(".claude.json: " + p));
          read.servers()
              .forEach(s ->
                  out.add(
                      new Source(
                          Import.Found.of(Origin.CLAUDE_CODE, Item.mcp(s.name())),
                          () -> addServer(s))));
        });
    skills(dir.resolve("skills"), Origin.CLAUDE_CODE, out);
    for (var file : SetupStore.list(dir.resolve("commands"))) {
      bare(file)
          .ifPresent(n ->
              out.add(
                  new Source(
                      Import.Found.of(Origin.CLAUDE_CODE, Item.command(n)),
                      () -> copyFile(file, settings.resolve("commands").resolve(n + ".md")))));
    }
    for (var file : SetupStore.list(dir.resolve("agents"))) {
      bare(file)
          .ifPresent(n ->
              SetupStore.read(file)
                  .ifPresent(t -> {
                    var name = Skills.agent(n, t).name();
                    out.add(
                        new Source(
                            Import.Found.of(Origin.CLAUDE_CODE, Item.agent(name)),
                            () ->
                                copyFile(
                                    file,
                                    settings
                                        .resolve("agents")
                                        .resolve(Projection.safe(name) + ".md"))));
                  }));
    }
    SetupStore.read(dir.resolve("settings.json"))
        .ifPresent(text -> {
          for (var c : Lifecycle.parse(text).commands()) {
            out.add(
                new Source(Import.Found.of(Origin.CLAUDE_CODE, Item.hook(c)), () -> addHook(c)));
          }
        });
    var installed = SetupStore.read(dir.resolve("plugins").resolve("installed_plugins.json"));
    if (installed.isPresent()) {
      var enabled = SetupStore.read(dir.resolve("settings.json")).orElse("");
      for (var p : ClaudeFiles.plugins(installed.get(), enabled)) {
        if (!Plugins.validName(p.name())
            || !p.market().isEmpty() && !Plugins.validName(p.market())) {
          problems.add(p.id() + ": not a plugin name Lotuspad keeps");
          continue;
        }
        out.add(
            new Source(
                Import.Found.of(Origin.CLAUDE_CODE, Item.plugin(p.id())),
                () ->
                    PluginStore.of(settings)
                        .adopt(p.folder(), p.name(), p.market(), p.version(), p.enabled())));
      }
    }
  }

  private void codex(List<Source> out, List<String> problems) {
    var settings = store.settings();
    var dir = store.codexDir();
    var config = SetupStore.read(dir.resolve("config.toml")).orElse("");
    var read = CodexToml.servers(config);
    for (var s : read.servers()) {
      boolean off = read.off().contains(s.name());
      out.add(
          new Source(
              Import.Found.of(Origin.CODEX, Item.mcp(s.name())),
              () -> {
                addServer(s);
                if (off) {
                  store.set(
                      Optional.empty(), Item.mcp(s.name()), Optional.empty(), Optional.of(false));
                }
              }));
    }
    skills(dir.resolve("skills"), Origin.CODEX, out);
    for (var file : SetupStore.list(dir.resolve("agents"))) {
      var base = file.getFileName().toString();
      if (!base.endsWith(".toml")) {
        continue;
      }
      SetupStore.read(file)
          .ifPresent(t -> {
            var agent = CodexAgents.read(base.substring(0, base.length() - 5), t);
            out.add(
                new Source(
                    Import.Found.of(Origin.CODEX, Item.agent(agent.name())),
                    () -> {
                      var target =
                          settings.resolve("agents").resolve(Projection.safe(agent.name()) + ".md");
                      if (Files.exists(target)) {
                        throw new IOException(target + " is there already");
                      }
                      AtomicFile.writeString(target, CodexAgents.markdown(agent));
                    }));
          });
    }
    for (var e : CodexToml.plugins(config).entrySet()) {
      var id = e.getKey();
      int at = id.indexOf('@');
      var name = at < 0 ? id : id.substring(0, at);
      var market = at < 0 ? "" : id.substring(at + 1);
      if (!Plugins.validName(name) || !market.isEmpty() && !Plugins.validName(market)) {
        problems.add(id + ": not a plugin name Lotuspad keeps");
        continue;
      }
      var folder =
          newest(
              dir.resolve("plugins")
                  .resolve("cache")
                  .resolve(market.isEmpty() ? "_" : market)
                  .resolve(name));
      if (folder.isEmpty()) {
        continue; // Codex keeps no copy of it: a plugin of its own app, not one on disk
      }
      out.add(
          new Source(
              Import.Found.of(Origin.CODEX, Item.plugin(id)),
              () ->
                  PluginStore.of(settings)
                      .adopt(
                          folder.get(),
                          name,
                          market,
                          folder.get().getFileName().toString(),
                          e.getValue())));
    }
  }

  /** The newest version folder of a plugin Codex keeps, if it holds parts Lotuspad uses. */
  private static Optional<Path> newest(Path plugin) {
    Path best = null;
    long when = Long.MIN_VALUE;
    for (var v : SetupStore.list(plugin)) {
      try {
        var real = v.toRealPath();
        if (!Files.isDirectory(real) || v.getFileName().toString().startsWith(".")) {
          continue;
        }
        boolean parts =
            Files.isRegularFile(real.resolve(".codex-plugin/plugin.json"))
                || Files.isRegularFile(real.resolve(Plugins.MANIFEST))
                || Files.isDirectory(real.resolve("skills"))
                || Files.isRegularFile(real.resolve(".mcp.json"));
        long t = Files.getLastModifiedTime(real).toMillis();
        if (parts && t > when) {
          best = real;
          when = t;
        }
      } catch (IOException e) {
        // unreadable: passed over
      }
    }
    return Optional.ofNullable(best);
  }

  private void skills(Path dir, Origin from, List<Source> out) {
    for (var folder : SetupStore.list(dir)) {
      var base = folder.getFileName().toString();
      if (base.startsWith(".")) {
        continue;
      }
      SetupStore.read(folder.resolve("SKILL.md"))
          .ifPresent(t -> {
            var name = Skills.skill(base, "", t).name();
            out.add(
                new Source(
                    Import.Found.of(from, Item.skill(name)),
                    () ->
                        copySkill(
                            folder,
                            store.settings().resolve("skills").resolve(Projection.safe(base)))));
          });
    }
  }

  private void addHook(Lifecycle.Command c) throws IOException {
    var file = store.settings().resolve(Hooks.FILE);
    var text = SetupStore.read(file).orElse("");
    var changed =
        Lifecycle.put(text, c)
            .orElseThrow(
                () -> new IOException(Hooks.FILE + " is not a JSON object with a hooks object"));
    AtomicFile.writeString(file, changed);
  }

  private void addServer(McpServers.Server s) throws IOException {
    var file = store.settings().resolve("mcp.json");
    var text = SetupStore.read(file).orElse("");
    var changed =
        McpServers.put(text, s)
            .orElseThrow(
                () -> new IOException("mcp.json is not a JSON object with an mcpServers object"));
    AtomicFile.writeString(file, changed);
  }

  private static void copyFile(Path from, Path to) throws IOException {
    if (Files.exists(to, LinkOption.NOFOLLOW_LINKS)) {
      throw new IOException(to + " is there already");
    }
    Files.createDirectories(to.getParent());
    Files.copy(from, to);
  }

  private static void copySkill(Path from, Path to) throws IOException {
    if (Files.exists(to, LinkOption.NOFOLLOW_LINKS)) {
      throw new IOException(to + " is there already");
    }
    var real = from.toRealPath();
    var staging = to.resolveSibling("." + to.getFileName() + "." + UUID.randomUUID());
    long bytes = SKILL_BYTES;
    try (var walk = Files.walk(real)) {
      for (var p : (Iterable<Path>) walk::iterator) {
        var relative = real.relativize(p);
        if (relative.startsWith(".git")) {
          continue;
        }
        var target = staging.resolve(relative.toString());
        if (Files.isDirectory(p)) {
          Files.createDirectories(target);
        } else if (Files.isRegularFile(p)) {
          bytes -= Files.size(p);
          if (bytes < 0) {
            throw new IOException("the skill is larger than " + (SKILL_BYTES >> 20) + " MB");
          }
          Files.createDirectories(target.getParent());
          Files.copy(p, target, StandardCopyOption.COPY_ATTRIBUTES);
        }
      }
      Files.move(staging, to, StandardCopyOption.ATOMIC_MOVE);
    } finally {
      if (Files.exists(staging)) {
        try (var walk = Files.walk(staging)) {
          for (var f : walk.sorted(Comparator.reverseOrder()).toList()) {
            Files.deleteIfExists(f);
          }
        }
      }
    }
  }

  private static Optional<String> bare(Path file) {
    var name = file.getFileName().toString();
    return name.endsWith(".md") && !name.startsWith(".") && Files.isRegularFile(file)
        ? Optional.of(name.substring(0, name.length() - 3))
        : Optional.empty();
  }

  /** The import as a map of counts by kind, for a summary: {@code {skill=12, mcp=3}}. */
  public static Map<Item.Kind, Integer> counts(List<String> sources) {
    var out = new EnumMap<Item.Kind, Integer>(Item.Kind.class);
    for (var s : sources) {
      int colon = s.indexOf(':');
      Item.parse(colon < 0 ? s : s.substring(colon + 1))
          .ifPresent(i -> out.merge(i.kind(), 1, Integer::sum));
    }
    return out;
  }
}
