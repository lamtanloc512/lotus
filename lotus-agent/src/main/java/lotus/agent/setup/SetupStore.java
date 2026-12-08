package lotus.agent.setup;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import lotus.agent.AtomicFile;
import lotus.agent.Hooks;
import lotus.agent.Lifecycle;
import lotus.agent.McpServers;
import lotus.agent.PluginStore;
import lotus.agent.References;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.scope.SkillFiles;
import lotus.agent.secrets.Secrets;

/**
 * Lotuspad's agent setup on disk: what it has for a project ({@link #read}), the switches ({@code
 * setup.json}, global in the settings folder and per project in its {@code .lotuspad}), and the run
 * folders each target is handed ({@link #claude}, {@link #codexHome}) under {@code
 * ~/.lotuspad/run}. Reads Claude Code's and Codex's own files, never writes them, but for Codex's
 * {@code auth.json} ({@link RunFolder#heal}). Engine: reads and writes the disk; switches change
 * one at a time; call it off the UI thread.
 */
public final class SetupStore {

  private static final Object LOCK = new Object();

  private final Path settings;
  private final Path home;
  private final Path codexDir;
  private final Secrets secrets;

  /**
   * The setup in {@code settings} ({@code ~/.lotuspad}), with Claude Code's files under {@code
   * home} and Codex's in {@code codexDir}, and no secrets: a server that refers to one is not
   * started.
   */
  public SetupStore(Path settings, Path home, Path codexDir) {
    this(settings, home, codexDir, Secrets.none());
  }

  /** As above, with the servers' secrets in {@code secrets}. */
  public SetupStore(Path settings, Path home, Path codexDir, Secrets secrets) {
    this.settings = settings.toAbsolutePath().normalize();
    this.home = home.toAbsolutePath().normalize();
    this.codexDir = codexDir.toAbsolutePath().normalize();
    this.secrets = Objects.requireNonNull(secrets, "secrets");
  }

  /**
   * The setup in {@code settings}, for this user: Codex's folder is {@code $CODEX_HOME}, else
   * {@code ~/.codex}.
   */
  public static SetupStore of(Path settings) {
    var home = Path.of(System.getProperty("user.home"));
    var env = System.getenv("CODEX_HOME");
    return new SetupStore(
        settings,
        home,
        env == null || env.isBlank() ? home.resolve(".codex") : Path.of(env),
        Secrets.platform(settings));
  }

  /** Where the servers' secrets are kept. */
  public Secrets secrets() {
    return secrets;
  }

  /**
   * How references resolve now: the secrets of {@link #secrets} and this process's environment. A
   * secret the store cannot read (a locked keychain, access denied) is left out with the store's
   * reason, not as missing.
   */
  public References.Lookup lookup() {
    var failed = new ConcurrentHashMap<String, String>();
    return References.lookup(
        name -> {
          try {
            return secrets.get(References.SERVICE, name);
          } catch (IOException e) {
            failed.put(name, String.valueOf(e.getMessage()));
            return Optional.empty();
          }
        },
        System.getenv(),
        name -> Optional.ofNullable(failed.get(name)));
  }

  /** The settings folder. */
  public Path settings() {
    return settings;
  }

  /** Claude Code's folder, {@code ~/.claude}. */
  public Path claudeDir() {
    return home.resolve(".claude");
  }

  /** Claude Code's file of the user's servers, {@code ~/.claude.json}. */
  public Path claudeJson() {
    return home.resolve(".claude.json");
  }

  /** Codex's own folder. */
  public Path codexDir() {
    return codexDir;
  }

  /** What was imported. */
  public Ledger ledger() {
    return read(settings.resolve(Ledger.FILE)).map(Ledger::parse).orElse(Ledger.EMPTY);
  }

  /** Writes the ledger. */
  void ledger(Ledger ledger) throws IOException {
    AtomicFile.writeString(settings.resolve(Ledger.FILE), ledger.render());
  }

  /** The switches of {@code project}, or the global ones when it is empty. */
  public Switches switches(Optional<Path> project) {
    return read(file(project)).map(Switches::parse).orElse(Switches.EMPTY);
  }

  private Path file(Optional<Path> project) {
    return project
        .map(p -> p.toAbsolutePath().normalize().resolve(".lotuspad").resolve(Switches.FILE))
        .orElse(settings.resolve(Switches.FILE));
  }

  /**
   * Sets {@code item} {@code on} for {@code target} (every target when empty) in {@code project}'s
   * layer, or the global one; an empty {@code on} clears the switch, so it inherits again.
   */
  public void set(Optional<Path> project, Item item, Optional<Target> target, Optional<Boolean> on)
      throws IOException {
    synchronized (LOCK) {
      var before = switches(project);
      var after =
          on.map(b -> before.set(item, target, b)).orElseGet(() -> before.clear(item, target));
      AtomicFile.writeString(file(project), after.render());
    }
  }

  /**
   * What Lotuspad has for {@code root} and how it is switched. A project's servers count only while
   * it is {@code trusted}. Never throws: what cannot be read is named.
   */
  public Snapshot read(Path root, boolean trusted) {
    var dir = root.toAbsolutePath().normalize();
    var problems = new ArrayList<String>();
    var ledger = ledger();
    var store = PluginStore.of(settings);
    var listed = store.installed();
    problems.addAll(listed.problems());
    var plugins = Switches.EMPTY;
    var ids = new HashMap<String, String>();
    for (var p : listed.plugins()) {
      ids.putIfAbsent(p.manifest().name(), p.entry().id());
      if (!p.entry().enabled()) {
        plugins = plugins.set(Item.plugin(p.entry().id()), Optional.empty(), false);
      }
    }
    var servers = new LinkedHashMap<String, Effective.Entry>();
    servers(settings.resolve("mcp.json"), problems)
        .forEach(s ->
            servers.put(
                s.name(),
                new Effective.Entry(
                    Item.mcp(s.name()),
                    own(ledger, Item.mcp(s.name())),
                    "",
                    new Effective.Payload.Server(s))));
    if (trusted) {
      for (var file :
          List.of(dir.resolve(".mcp.json"), dir.resolve(".lotuspad").resolve("mcp.json"))) {
        servers(file, problems)
            .forEach(s -> {
              servers.remove(s.name());
              servers.put(
                  s.name(),
                  new Effective.Entry(
                      Item.mcp(s.name()), Origin.PROJECT, "", new Effective.Payload.Server(s)));
            });
      }
    }
    servers(McpScope.LOCAL.file(settings, dir), problems)
        .forEach(s -> {
          servers.remove(s.name());
          servers.put(
              s.name(),
              new Effective.Entry(
                  Item.mcp(s.name()), Origin.LOCAL, "", new Effective.Payload.Server(s)));
        });
    var out = new ArrayList<>(servers.values());
    for (var p : listed.plugins()) {
      var id = p.entry().id();
      out.add(
          new Effective.Entry(
              Item.plugin(id),
              own(ledger, Item.plugin(id)),
              "",
              new Effective.Payload.Folder(p.root())));
      var theirs = PluginStore.servers(List.of(p));
      problems.addAll(theirs.problems());
      theirs
          .servers()
          .forEach(s ->
              out.add(
                  new Effective.Entry(
                      Item.mcp(s.name()), Origin.PLUGIN, id, new Effective.Payload.Server(s))));
    }
    var files = new SkillFiles(settings, dir, listed::plugins);
    for (var f : files.skillsFound()) {
      var item = Item.skill(f.value().name());
      out.add(
          new Effective.Entry(
              item,
              origin(f, item, ledger),
              plugin(f, ids),
              new Effective.Payload.Folder(f.file().getParent())));
    }
    for (var f : files.commandsFound()) {
      var item = Item.command(f.value().name());
      out.add(
          new Effective.Entry(
              item, origin(f, item, ledger), plugin(f, ids), new Effective.Payload.File(f.file())));
    }
    for (var f : files.agentsFound()) {
      var item = Item.agent(f.value().name());
      out.add(
          new Effective.Entry(
              item, origin(f, item, ledger), plugin(f, ids), new Effective.Payload.File(f.file())));
    }
    var hooks = new LinkedHashMap<Item, Effective.Entry>();
    for (var c : hooks(settings.resolve(Hooks.FILE), problems)) {
      var item = Item.hook(c);
      hooks.putIfAbsent(
          item, new Effective.Entry(item, own(ledger, item), "", new Effective.Payload.Hook(c)));
    }
    if (trusted) {
      for (var file : projectHooks(dir)) {
        for (var c : hooks(file, problems)) {
          var item = Item.hook(c);
          hooks.putIfAbsent(
              item, new Effective.Entry(item, Origin.PROJECT, "", new Effective.Payload.Hook(c)));
        }
      }
    }
    out.addAll(hooks.values());
    return new Snapshot(
        out,
        plugins,
        ledger.defaults(),
        switches(Optional.empty()),
        switches(Optional.of(dir)),
        problems);
  }

  private static Origin own(Ledger ledger, Item item) {
    return ledger.origin(item).orElse(Origin.LOTUS);
  }

  private Origin origin(SkillFiles.Found<?> f, Item item, Ledger ledger) {
    if (f.plugin().isPresent()) {
      return Origin.PLUGIN;
    }
    return f.file().toAbsolutePath().normalize().startsWith(settings)
        ? own(ledger, item)
        : Origin.PROJECT;
  }

  private static String plugin(SkillFiles.Found<?> f, Map<String, String> ids) {
    return f.plugin().map(name -> ids.getOrDefault(name, name)).orElse("");
  }

  /**
   * The project files whose lifecycle hooks Lotuspad's own agent runs once the project is trusted:
   * Claude Code's {@code .claude/settings.json} and {@code .claude/settings.local.json}, and
   * Lotuspad's {@code .lotuspad/hooks.json}.
   */
  static List<Path> projectHooks(Path dir) {
    return List.of(
        dir.resolve(".claude").resolve("settings.json"),
        dir.resolve(".claude").resolve("settings.local.json"),
        dir.resolve(".lotuspad").resolve(Hooks.FILE));
  }

  private static List<Lifecycle.Command> hooks(Path file, List<String> problems) {
    var text = read(file);
    if (text.isEmpty()) {
      return List.of();
    }
    var parsed = Lifecycle.parse(text.get());
    parsed.problems().forEach(p -> problems.add(file.getFileName() + ": " + p));
    return parsed.commands();
  }

  /**
   * Claude Code's own {@code settings} with the hooks it gets here: its own but those switched off
   * for it, and those switched on for it that came from elsewhere than Claude Code. A hook imported
   * from Claude Code is never handed back to it, so one the user deleted there stays deleted. A
   * project's hooks Claude Code reads itself. Idempotent: applied to what it gives, it gives that.
   */
  static Optional<String> claudeHooks(Optional<String> settings, Snapshot snapshot) {
    var on = new ArrayList<Lifecycle.Command>();
    for (var e : snapshot.effective(Target.CLAUDE_CODE)) {
      if (e.origin() != Origin.PROJECT
          && e.origin() != Origin.CLAUDE_CODE
          && e.payload() instanceof Effective.Payload.Hook(var c)) {
        on.add(c);
      }
    }
    var own = settings.map(t -> Lifecycle.parse(t).commands()).orElse(List.of());
    Predicate<Lifecycle.Command> off =
        c ->
            snapshot
                .entry(Item.hook(c))
                .filter(e -> !snapshot.on(e, Target.CLAUDE_CODE))
                .isPresent();
    var add = on.stream().filter(c -> !own.contains(c)).distinct().toList();
    if (add.isEmpty() && own.stream().noneMatch(off)) {
      return settings;
    }
    return Lifecycle.edit(settings.orElse(""), off, add).or(() -> settings);
  }

  private static List<McpServers.Server> servers(Path file, List<String> problems) {
    var text = read(file);
    if (text.isEmpty()) {
      return List.of();
    }
    var parsed = McpServers.parseEither(text.get());
    parsed.problems().forEach(p -> problems.add(file.getFileName() + ": " + p));
    return parsed.servers();
  }

  /**
   * Claude Code's flags for a run in {@code root}, its run folder written if it was not; {@code
   * trusted}: whether the project's own Claude Code files may load.
   */
  public List<String> claude(Path root, boolean trusted) throws IOException {
    var snapshot = read(root, trusted);
    var dir = claudeDir();
    var settingsText =
        claudeHooks(read(dir.resolve("settings.json")), snapshot).flatMap(ClaudeFiles::settings);
    var memory = new StringBuilder();
    read(dir.resolve("CLAUDE.md"))
        .ifPresent(
            t -> memory.append(ClaudeFiles.memory(t, dir, home, SetupStore::read)).append("\n"));
    for (var rule : list(dir.resolve("rules"))) {
      if (rule.getFileName().toString().endsWith(".md")) {
        read(rule)
            .ifPresent(t ->
                memory
                    .append('\n')
                    .append(ClaudeFiles.memory(t, rule.getParent(), home, SetupStore::read))
                    .append('\n'));
      }
    }
    var files =
        Projection.claude(
            new Projection.Claude(
                startable(snapshot.effective(Target.CLAUDE_CODE), root, Target.CLAUDE_CODE)
                    .effective(),
                root,
                trusted,
                settingsText,
                memory.toString().strip()));
    var folder = RunFolder.write(settings.resolve("run").resolve("claude"), files);
    return Projection.claudeFlags(files, folder, trusted);
  }

  /**
   * What Claude Code is handed ({@link ClaudeCode#setup}): the flags of {@link #claude}, and for
   * each process its own copy of the servers resolved ({@link #claudeLaunch}).
   */
  public ClaudeCode.Setup claudeSetup() {
    return new ClaudeCode.Setup() {
      @Override
      public List<String> flags(Path dir, boolean project) throws IOException {
        return claude(dir, project);
      }

      @Override
      public ClaudeCode.Launch launch(List<String> flags) throws IOException {
        return claudeLaunch(flags);
      }
    };
  }

  /**
   * Codex's {@code CODEX_HOME} for a run in {@code root}, written if it was not, its sign-in linked
   * again.
   */
  public Path codexHome(Path root, boolean trusted) throws IOException {
    var snapshot = read(root, trusted);
    var effective = startable(snapshot.effective(Target.CODEX), root, Target.CODEX).effective();
    var agents = new HashMap<Path, String>();
    for (var e : effective) {
      if (e.item().kind() == Item.Kind.AGENT
          && e.payload() instanceof Effective.Payload.File(var file)) {
        read(file).ifPresent(t -> agents.put(file, t));
      }
    }
    var keep = new LinkedHashMap<String, Path>();
    for (var name : Projection.CODEX_KEPT) {
      if (Files.exists(codexDir.resolve(name))) {
        keep.put(name, codexDir.resolve(name));
      }
    }
    var files =
        Projection.codex(
            new Projection.Codex(
                effective, read(codexDir.resolve("config.toml")).orElse(""), agents, keep));
    var folder = RunFolder.write(settings.resolve("run").resolve("codex"), files);
    heal(folder);
    return folder;
  }

  /**
   * What {@code entries} keep once the servers whose references do not resolve now are left out,
   * and a line for each of those.
   *
   * @param effective the entries to hand over
   * @param missing one line per server left out: {@code name: missing secret:name/KEY}
   */
  public record Startable(List<Effective.Entry> effective, List<String> missing) {
    public Startable {
      effective = List.copyOf(effective);
      missing = List.copyOf(missing);
    }
  }

  /**
   * Where the secrets of {@code e}'s server are named in the project {@code root}: the user's file
   * (made in Lotuspad or imported), the project's, the local one, or a plugin's.
   */
  public static References.Namespace namespace(Effective.Entry e, Path root) {
    return switch (e.origin()) {
      case LOTUS, CLAUDE_CODE, CODEX -> McpScope.USER.namespace(root);
      case PROJECT -> McpScope.PROJECT.namespace(root);
      case LOCAL -> McpScope.LOCAL.namespace(root);
      case PLUGIN -> References.Namespace.plugin(e.plugin());
    };
  }

  /**
   * The servers of {@code entries} in {@code root}, once per name, each resolved in its own
   * namespace ({@link #namespace}, {@link References#resolve(McpServers.Server,
   * References.Namespace, References.Lookup)}): those ready, and those left out with what they lack
   * or refer to and may not.
   */
  public References.Plan resolved(List<Effective.Entry> entries, Path root) {
    var lookup = lookup();
    var ready = new ArrayList<McpServers.Server>();
    var missing = new ArrayList<References.Outcome.Missing>();
    var names = new HashSet<String>();
    for (var e : entries) {
      if (e.payload() instanceof Effective.Payload.Server(var s) && names.add(s.name())) {
        switch (References.resolve(s, namespace(e, root), lookup)) {
          case References.Outcome.Ready(var r) -> ready.add(r);
          case References.Outcome.Missing m -> missing.add(m);
        }
      }
    }
    return new References.Plan(ready, missing);
  }

  /**
   * {@code entries} in {@code root} without the servers whose references do not resolve now ({@link
   * #resolved}), and for Codex without those it cannot be handed ({@link Projection#forwarding}).
   */
  public Startable startable(List<Effective.Entry> entries, Path root, Target target) {
    var plan = resolved(entries, root);
    var gone = new HashSet<String>();
    var lines = new ArrayList<String>();
    for (var m : plan.missing()) {
      gone.add(m.server().name());
      lines.add(m.line());
    }
    if (target == Target.CODEX) {
      var forwarding =
          Projection.forwarding(
              Projection.servers(entries).stream().filter(s -> !gone.contains(s.name())).toList());
      lines.addAll(forwarding.lines());
      gone.addAll(forwarding.left().keySet());
    }
    if (gone.isEmpty()) {
      return new Startable(entries, List.of());
    }
    var kept =
        entries.stream()
            .filter(e ->
                !(e.payload() instanceof Effective.Payload.Server(var s)
                    && gone.contains(s.name())))
            .toList();
    return new Startable(kept, lines);
  }

  /**
   * The servers {@code target} would be handed in {@code root} that are not started, because a
   * secret or a variable they refer to is missing: a line each.
   */
  public List<String> missing(Path root, boolean trusted, Target target) {
    return startable(read(root, trusted).effective(target), root, target).missing();
  }

  /**
   * Claude Code's flags for one process, from {@code flags} ({@link #claude}): when the {@code
   * --mcp-config} they name refers to secrets or variables, a copy with them resolved, written
   * owner-only (mode 600) beside it under a name of its own, which the caller deletes when the
   * process ends. Flags without references come back as they are, with no file.
   */
  public ClaudeCode.Launch claudeLaunch(List<String> flags) throws IOException {
    int at = flags.indexOf("--mcp-config");
    if (at < 0 || at + 1 >= flags.size()) {
      return new ClaudeCode.Launch(flags, List.of());
    }
    var config = Path.of(flags.get(at + 1));
    var text = read(config);
    if (text.isEmpty()) {
      return new ClaudeCode.Launch(flags, List.of());
    }
    var servers = McpServers.parse(text.get()).servers();
    if (servers.stream().noneMatch(References::has)) {
      return new ClaudeCode.Launch(flags, List.of());
    }
    var plan = References.resolve(servers, lookup());
    var resolved = config.resolveSibling("mcp-" + UUID.randomUUID() + ".json");
    AtomicFile.writePrivateString(resolved, McpServers.render(plan.ready()));
    var out = new ArrayList<>(flags);
    out.set(at + 1, resolved.toString());
    return new ClaudeCode.Launch(out, List.of(resolved));
  }

  /**
   * Deletes the resolved copies of Claude Code's servers ({@link #claudeLaunch}) that a process
   * left in the run folders when it ended without Lotuspad deleting them (a crash, a kill), those
   * last written more than {@code age} before {@code now}, so a copy a process is starting with
   * stays. Never throws: a file it cannot delete is named on the error stream.
   *
   * @return the files deleted
   */
  public List<Path> sweep(Duration age, Instant now) {
    var out = new ArrayList<Path>();
    var before = FileTime.from(now.minus(age));
    for (var folder : list(settings.resolve("run").resolve("claude"))) {
      for (var file : list(folder)) {
        var name = file.getFileName().toString();
        if (!(name.startsWith("mcp-") && name.endsWith(".json"))) {
          continue;
        }
        try {
          if (Files.getLastModifiedTime(file).compareTo(before) < 0 && Files.deleteIfExists(file)) {
            out.add(file);
          }
        } catch (IOException e) {
          System.err.println("lotuspad: could not delete " + file + ": " + e.getMessage());
        }
      }
    }
    return out;
  }

  /**
   * The variables Codex's process gets for a run in {@code root}: the values its {@code
   * config.toml} forwards by name ({@link Projection#codexEnvironment}), resolved now; a server
   * whose values do not resolve was left out of the file, and its names are left out here.
   */
  public Map<String, String> codexEnvironment(Path root, boolean trusted) {
    var effective =
        startable(read(root, trusted).effective(Target.CODEX), root, Target.CODEX).effective();
    var lookup = lookup();
    var out = new HashMap<String, String>();
    Projection.codexEnvironment(Projection.servers(effective))
        .forEach((name, template) -> {
          var missing = new HashSet<String>();
          var value = References.resolve(template, lookup, missing);
          if (missing.isEmpty()) {
            out.put(name, value);
          }
        });
    return out;
  }

  /**
   * Links Codex's sign-in in {@code home}, a run folder, again ({@link RunFolder#heal}); never
   * throws.
   */
  public void heal(Path home) {
    try {
      RunFolder.heal(home, codexDir, "auth.json");
    } catch (IOException e) {
      System.err.println("lotuspad: could not link Codex's sign-in again: " + e.getMessage());
    }
  }

  static Optional<String> read(Path file) {
    try {
      return Files.isRegularFile(file) && Files.size(file) < 4_000_000
          ? Optional.of(Files.readString(file))
          : Optional.empty();
    } catch (IOException | RuntimeException e) {
      return Optional.empty();
    }
  }

  static List<Path> list(Path dir) {
    if (!Files.isDirectory(dir)) {
      return List.of();
    }
    try (var entries = Files.list(dir)) {
      return entries.sorted().toList();
    } catch (IOException e) {
      return List.of();
    }
  }
}
