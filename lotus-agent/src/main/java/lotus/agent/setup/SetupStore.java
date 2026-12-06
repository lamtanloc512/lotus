package lotus.agent.setup;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.AtomicFile;
import lotus.agent.McpServers;
import lotus.agent.PluginStore;
import lotus.agent.scope.SkillFiles;

/**
 * Lotuspad's agent setup on disk: what it has for a project ({@link #read}), the switches ({@code setup.json}, global in
 * the settings folder and per project in its {@code .lotuspad}), and the run folders each target is handed
 * ({@link #claude}, {@link #codexHome}) under {@code ~/.lotuspad/run}. Reads Claude Code's and Codex's own files, never
 * writes them, but for Codex's {@code auth.json} ({@link RunFolder#heal}). Engine: reads and writes the disk; switches
 * change one at a time; call it off the UI thread.
 */
public final class SetupStore {

    private static final Object LOCK = new Object();

    private final Path settings;
    private final Path home;
    private final Path codexDir;

    /**
     * The setup in {@code settings} ({@code ~/.lotuspad}), with Claude Code's files under {@code home} and Codex's in
     * {@code codexDir}.
     */
    public SetupStore(Path settings, Path home, Path codexDir) {
        this.settings = settings.toAbsolutePath().normalize();
        this.home = home.toAbsolutePath().normalize();
        this.codexDir = codexDir.toAbsolutePath().normalize();
    }

    /** The setup in {@code settings}, for this user: Codex's folder is {@code $CODEX_HOME}, else {@code ~/.codex}. */
    public static SetupStore of(Path settings) {
        var home = Path.of(System.getProperty("user.home"));
        var env = System.getenv("CODEX_HOME");
        return new SetupStore(settings, home, env == null || env.isBlank() ? home.resolve(".codex") : Path.of(env));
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
        return project.map(p -> p.toAbsolutePath().normalize().resolve(".lotuspad").resolve(Switches.FILE))
                .orElse(settings.resolve(Switches.FILE));
    }

    /**
     * Sets {@code item} {@code on} for {@code target} (every target when empty) in {@code project}'s layer, or the global
     * one; an empty {@code on} clears the switch, so it inherits again.
     */
    public void set(Optional<Path> project, Item item, Optional<Target> target, Optional<Boolean> on) throws IOException {
        synchronized (LOCK) {
            var before = switches(project);
            var after = on.map(b -> before.set(item, target, b)).orElseGet(() -> before.clear(item, target));
            AtomicFile.writeString(file(project), after.render());
        }
    }

    /**
     * What Lotuspad has for {@code root} and how it is switched. A project's servers count only while it is
     * {@code trusted}. Never throws: what cannot be read is named.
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
        servers(settings.resolve("mcp.json"), problems).forEach(s -> servers.put(s.name(),
                new Effective.Entry(Item.mcp(s.name()), own(ledger, Item.mcp(s.name())), "",
                        new Effective.Payload.Server(s))));
        if (trusted) {
            for (var file : List.of(dir.resolve(".mcp.json"), dir.resolve(".lotuspad").resolve("mcp.json"))) {
                servers(file, problems).forEach(s -> {
                    servers.remove(s.name());
                    servers.put(s.name(), new Effective.Entry(Item.mcp(s.name()), Origin.PROJECT, "",
                            new Effective.Payload.Server(s)));
                });
            }
        }
        var out = new ArrayList<>(servers.values());
        for (var p : listed.plugins()) {
            var id = p.entry().id();
            out.add(new Effective.Entry(Item.plugin(id), own(ledger, Item.plugin(id)), "",
                    new Effective.Payload.Folder(p.root())));
            var theirs = PluginStore.servers(List.of(p));
            problems.addAll(theirs.problems());
            theirs.servers().forEach(s -> out.add(new Effective.Entry(Item.mcp(s.name()), Origin.PLUGIN, id,
                    new Effective.Payload.Server(s))));
        }
        var files = new SkillFiles(settings, dir, listed::plugins);
        for (var f : files.skillsFound()) {
            var item = Item.skill(f.value().name());
            out.add(new Effective.Entry(item, origin(f, item, ledger), plugin(f, ids),
                    new Effective.Payload.Folder(f.file().getParent())));
        }
        for (var f : files.commandsFound()) {
            var item = Item.command(f.value().name());
            out.add(new Effective.Entry(item, origin(f, item, ledger), plugin(f, ids), new Effective.Payload.File(f.file())));
        }
        for (var f : files.agentsFound()) {
            var item = Item.agent(f.value().name());
            out.add(new Effective.Entry(item, origin(f, item, ledger), plugin(f, ids), new Effective.Payload.File(f.file())));
        }
        return new Snapshot(out, plugins, ledger.defaults(), switches(Optional.empty()), switches(Optional.of(dir)),
                problems);
    }

    private static Origin own(Ledger ledger, Item item) {
        return ledger.origin(item).orElse(Origin.LOTUS);
    }

    private Origin origin(SkillFiles.Found<?> f, Item item, Ledger ledger) {
        if (f.plugin().isPresent()) {
            return Origin.PLUGIN;
        }
        return f.file().toAbsolutePath().normalize().startsWith(settings) ? own(ledger, item) : Origin.PROJECT;
    }

    private static String plugin(SkillFiles.Found<?> f, Map<String, String> ids) {
        return f.plugin().map(name -> ids.getOrDefault(name, name)).orElse("");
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
     * Claude Code's flags for a run in {@code root}, its run folder written if it was not; {@code trusted}: whether the
     * project's own Claude Code files may load.
     */
    public List<String> claude(Path root, boolean trusted) throws IOException {
        var snapshot = read(root, trusted);
        var dir = claudeDir();
        var settingsText = read(dir.resolve("settings.json")).flatMap(ClaudeFiles::settings);
        var memory = new StringBuilder();
        read(dir.resolve("CLAUDE.md")).ifPresent(t -> memory.append(ClaudeFiles.memory(t, dir, home, SetupStore::read))
                .append("\n"));
        for (var rule : list(dir.resolve("rules"))) {
            if (rule.getFileName().toString().endsWith(".md")) {
                read(rule).ifPresent(t -> memory.append('\n').append(ClaudeFiles.memory(t, rule.getParent(), home,
                        SetupStore::read)).append('\n'));
            }
        }
        var files = Projection.claude(new Projection.Claude(snapshot.effective(Target.CLAUDE_CODE), root, trusted,
                settingsText, memory.toString().strip()));
        var folder = RunFolder.write(settings.resolve("run").resolve("claude"), files);
        return Projection.claudeFlags(files, folder, trusted);
    }

    /** Codex's {@code CODEX_HOME} for a run in {@code root}, written if it was not, its sign-in linked again. */
    public Path codexHome(Path root, boolean trusted) throws IOException {
        var snapshot = read(root, trusted);
        var effective = snapshot.effective(Target.CODEX);
        var agents = new HashMap<Path, String>();
        for (var e : effective) {
            if (e.item().kind() == Item.Kind.AGENT && e.payload() instanceof Effective.Payload.File(var file)) {
                read(file).ifPresent(t -> agents.put(file, t));
            }
        }
        var keep = new LinkedHashMap<String, Path>();
        for (var name : Projection.CODEX_KEPT) {
            if (Files.exists(codexDir.resolve(name))) {
                keep.put(name, codexDir.resolve(name));
            }
        }
        var files = Projection.codex(new Projection.Codex(effective, read(codexDir.resolve("config.toml")).orElse(""),
                agents, keep));
        var folder = RunFolder.write(settings.resolve("run").resolve("codex"), files);
        heal(folder);
        return folder;
    }

    /** Links Codex's sign-in in {@code home}, a run folder, again ({@link RunFolder#heal}); never throws. */
    public void heal(Path home) {
        try {
            RunFolder.heal(home, codexDir, "auth.json");
        } catch (IOException e) {
            System.err.println("lotuspad: could not link Codex's sign-in again: " + e.getMessage());
        }
    }

    static Optional<String> read(Path file) {
        try {
            return Files.isRegularFile(file) && Files.size(file) < 4_000_000 ? Optional.of(Files.readString(file))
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
