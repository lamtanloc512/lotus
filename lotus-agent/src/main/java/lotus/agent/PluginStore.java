package lotus.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The plugins and marketplaces the user added, kept in a folder ({@code ~/.lotuspad/plugins}): {@value
 * PluginIndex#FILE}, the marketplaces fetched from git in {@code markets/<name>}, each plugin in
 * {@code installed/<marketplace>/<name>} with the manifest it was installed by, and what it keeps in
 * {@code data/<marketplace>/<name>}. A marketplace in a folder on this computer is read where it is. An install
 * copies into a staging folder, reads and checks the plugin there, then moves it into place and writes the index, so
 * a failed install leaves what was there. Engine: reads and writes the disk and runs {@code git}; one change at a
 * time; call it from a command.
 */
public final class PluginStore {

    /** At most what a plugin may hold. */
    static final long BYTES = 64L << 20;

    /** At most how many files a plugin may hold. */
    static final int FILES = 10_000;

    /** Fetches a git repository. */
    @FunctionalInterface
    public interface Git {

        /**
         * Puts the repository at {@code url} in the new folder {@code into}: its branch or tag {@code ref} ({@code ""}
         * for its default), at the commit {@code sha} when it is not {@code ""}.
         */
        void fetch(String url, String ref, String sha, Path into) throws IOException;

        /** How long one git command may take. */
        Duration LIMIT = Duration.ofMinutes(3);

        /** The {@code git} command line: a shallow clone, asking nothing in the terminal. */
        Git CLI = (url, ref, sha, into) -> {
            var clone = new ArrayList<>(List.of("git", "-c", "http.lowSpeedLimit=1000", "-c", "http.lowSpeedTime=60", "clone", "--quiet", "--depth", "1"));
            if (!ref.isEmpty()) {
                clone.addAll(List.of("--branch", ref));
            }
            clone.addAll(List.of("--", url, into.toString()));
            run(clone, null);
            if (!sha.isEmpty()) {
                run(List.of("git", "-c", "http.lowSpeedLimit=1000", "-c", "http.lowSpeedTime=60", "fetch", "--quiet", "--depth", "1", "origin", sha), into);
                run(List.of("git", "checkout", "--quiet", "FETCH_HEAD"), into);
            }
        };

        private static void run(List<String> command, Path dir) throws IOException {
            GitProcess.run(command, dir, LIMIT);
        }
    }

    /**
     * An installed plugin.
     *
     * @param entry    its line in the index
     * @param manifest what it is and where its parts are
     * @param root     its folder
     * @param data     the folder it keeps things in
     */
    public record Installed(PluginIndex.Plugin entry, Plugins.Manifest manifest, Path root, Path data) {
        public Installed {
            Objects.requireNonNull(entry, "entry");
            Objects.requireNonNull(manifest, "manifest");
            Objects.requireNonNull(root, "root");
            Objects.requireNonNull(data, "data");
        }
    }

    /**
     * The installed plugins, in id order, and those that could not be read (each with why).
     *
     * @param plugins  the plugins read
     * @param problems one line per plugin left out
     */
    public record Listed(List<Installed> plugins, List<String> problems) {

        /** Nothing installed. */
        public static final Listed EMPTY = new Listed(List.of(), List.of());

        public Listed {
            plugins = List.copyOf(plugins);
            problems = List.copyOf(problems);
        }

        /** The plugins that are on. */
        public List<Installed> enabled() {
            return plugins.stream().filter(p -> p.entry().enabled()).toList();
        }
    }

    /**
     * A marketplace the user added, with its list as it reads now.
     *
     * @param market   its line in the index
     * @param list     its plugins, if its list could be read
     * @param problems what could not be read of it
     */
    public record Shelf(PluginIndex.Market market, Optional<Plugins.Marketplace> list, List<String> problems) {
        public Shelf {
            Objects.requireNonNull(market, "market");
            Objects.requireNonNull(list, "list");
            problems = List.copyOf(problems);
        }
    }

    private static final Object LOCK = new Object();

    private final Path root;
    private final Git git;
    private final Path home;

    /**
     * The plugins kept in {@code root}, fetched with {@code git}; {@code home} is where a marketplace written
     * {@code ~/…} is.
     */
    public PluginStore(Path root, Git git, Path home) {
        this.root = root.toAbsolutePath().normalize();
        this.git = Objects.requireNonNull(git, "git");
        this.home = home.toAbsolutePath().normalize();
    }

    /** The plugins of the settings folder {@code settingsFolder} ({@code ~/.lotuspad}): its {@code plugins}. */
    public static PluginStore of(Path settingsFolder) {
        return new PluginStore(settingsFolder.resolve("plugins"), Git.CLI, Path.of(System.getProperty("user.home")));
    }

    /** Its folder. */
    public Path root() {
        return root;
    }

    /** What the user added. */
    public PluginIndex index() throws IOException {
        synchronized (LOCK) {
            var file = root.resolve(PluginIndex.FILE);
            return Files.isRegularFile(file) ? PluginIndex.parse(Files.readString(file)) : PluginIndex.EMPTY;
        }
    }

    /** The installed plugins; never throws, naming what cannot be read. */
    public Listed installed() {
        PluginIndex index;
        try {
            index = index();
        } catch (IOException e) {
            return new Listed(List.of(), List.of(PluginIndex.FILE + ": " + e.getMessage()));
        }
        var plugins = new ArrayList<Installed>();
        var problems = new ArrayList<String>();
        for (var p : index.plugins()) {
            var folder = root.resolve(p.folder());
            var file = folder.resolve(Plugins.MANIFEST);
            try {
                var manifest = Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                        ? Plugins.manifest(Files.readString(file), p.name()).value()
                        : Files.isDirectory(folder) ? Optional.of(Plugins.Manifest.bare(p.name())) : Optional.<Plugins.Manifest>empty();
                if (manifest.isEmpty()) {
                    problems.add(p.id() + ": its folder or manifest is gone");
                } else {
                    plugins.add(new Installed(p, renamed(manifest.get(), p.name()), folder, root.resolve(p.data())));
                }
            } catch (IOException e) {
                problems.add(p.id() + ": " + e.getMessage());
            }
        }
        return new Listed(plugins, problems);
    }

    /** The marketplaces added, each with its list as it reads now. */
    public List<Shelf> markets() {
        try {
            return index().markets().stream().map(this::shelf).toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private Shelf shelf(PluginIndex.Market m) {
        var file = folder(m).resolve(Plugins.MARKETPLACE);
        try {
            var read = Plugins.marketplace(Files.readString(file));
            return new Shelf(m, read.value(), read.problems());
        } catch (IOException e) {
            return new Shelf(m, Optional.empty(), List.of("cannot read " + Plugins.MARKETPLACE + ": " + e.getMessage()));
        }
    }

    /** Where the marketplace {@code m}'s files are. */
    public Path folder(PluginIndex.Market m) {
        return switch (m.place()) {
            case Plugins.Local(var path) -> local(path);
            case Plugins.Remote r -> root.resolve("markets").resolve(m.name());
        };
    }

    private Path local(String path) {
        return (path.startsWith("~/") ? home.resolve(path.substring(2)) : Path.of(path)).toAbsolutePath().normalize();
    }

    /**
     * Adds the marketplace at {@code where}, fetching it when it is a git repository; one of the same name is
     * replaced.
     *
     * @throws IOException when it cannot be fetched or holds no list that can be read (the message says why)
     */
    public Shelf addMarket(Plugins.Where where) throws IOException {
        synchronized (LOCK) {
            var staging = staging();
            try {
                Path folder = switch (where) {
                    case Plugins.Local(var path) -> local(path);
                    case Plugins.Remote r -> {
                        var into = staging.resolve("market");
                        git.fetch(r.url(), r.ref(), "", into);
                        yield into;
                    }
                };
                var file = folder.resolve(Plugins.MARKETPLACE);
                if (!Files.isRegularFile(file)) {
                    throw new IOException(where.text() + " has no " + Plugins.MARKETPLACE);
                }
                var read = Plugins.marketplace(Files.readString(file));
                var list = read.value().orElseThrow(() -> new IOException(String.join("; ", read.problems())));
                var market = new PluginIndex.Market(list.name(), where.text());
                if (where instanceof Plugins.Remote) {
                    var target = root.resolve("markets").resolve(list.name());
                    if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                        Files.move(target, staging.resolve("replaced"), StandardCopyOption.ATOMIC_MOVE);
                    }
                    Files.createDirectories(target.getParent());
                    Files.move(folder, target, StandardCopyOption.ATOMIC_MOVE);
                }
                write(read().with(market));
                return new Shelf(market, read.value(), read.problems());
            } finally {
                delete(staging);
            }
        }
    }

    /** What {@link #add} added: a marketplace, or a plugin installed from a folder. */
    public sealed interface Added {
        /** A marketplace, with its list. */
        record Market(Shelf shelf) implements Added {
        }

        /** A plugin installed from a folder that holds no marketplace. */
        record Plugin(Installed installed) implements Added {
        }
    }

    /**
     * Adds what the user wrote: {@code owner/repo} or a git address is a marketplace; a folder is a marketplace when it
     * holds {@value Plugins#MARKETPLACE}, else a plugin installed from it.
     *
     * @throws IOException when {@code text} names none of these, or what it names cannot be added (the message says why)
     */
    public Added add(String text) throws IOException {
        var where = Plugins.Where.parse(text).orElseThrow(() -> new IOException(
                "Give owner/repo, a git address, or a folder (/…, ~/…)"));
        if (where instanceof Plugins.Local(var path)) {
            var folder = local(path);
            if (!Files.isDirectory(folder)) {
                throw new IOException(folder + " is not a folder");
            }
            if (!Files.isRegularFile(folder.resolve(Plugins.MARKETPLACE))) {
                return new Added.Plugin(installFolder(folder));
            }
        }
        return new Added.Market(addMarket(where));
    }

    /** Fetches the marketplace {@code name} again, for its newest list. */
    public Shelf refreshMarket(String name) throws IOException {
        var m = index().market(name).orElseThrow(() -> new IOException("no marketplace " + name));
        return addMarket(m.place());
    }

    /** Removes the marketplace {@code name} and what was fetched of it; its plugins stay installed. */
    public void removeMarket(String name) throws IOException {
        synchronized (LOCK) {
            var before = read();
            var m = before.market(name);
            if (m.isEmpty()) {
                return;
            }
            write(before.withoutMarket(name));
            if (m.get().place() instanceof Plugins.Remote) {
                delete(root.resolve("markets").resolve(name));
            }
        }
    }

    /**
     * Installs the plugin {@code plugin} of the marketplace {@code market}; one of the same id is replaced, and the
     * new one is on.
     *
     * @throws IOException when it cannot be fetched or read, or comes in a way Lotuspad does not install
     */
    public Installed install(String market, String plugin) throws IOException {
        synchronized (LOCK) {
            var m = read().market(market).orElseThrow(() -> new IOException("no marketplace " + market));
            var shelf = shelf(m);
            var list = shelf.list().orElseThrow(() -> new IOException(market + ": " + String.join("; ", shelf.problems())));
            var entry = list.plugin(plugin).orElseThrow(() -> new IOException(market + " has no plugin " + plugin));
            var staging = staging();
            try {
                var staged = staging.resolve("plugin");
                switch (entry.source()) {
                    case Plugins.Folder(var path) -> copy(within(folder(m), path), staged);
                    case Plugins.Git(var url, var ref, var sha, var path) -> {
                        var clone = staging.resolve("clone");
                        git.fetch(url, ref, sha, clone);
                        copy(within(clone, path), staged);
                    }
                    case Plugins.Unsupported(var kind) -> throw new IOException(plugin + " comes as " + kind
                            + ", which Lotuspad does not install");
                }
                var manifest = manifest(staged, entry.manifest());
                var version = !manifest.version().isEmpty() ? manifest.version() : entry.version();
                return place(staging, staged, new PluginIndex.Plugin(plugin, market, version, true), manifest);
            } finally {
                delete(staging);
            }
        }
    }

    /**
     * Installs the plugin in {@code folder}, named by its manifest or else by the folder; one of the same name from
     * a folder is replaced, and the new one is on.
     */
    public Installed installFolder(Path folder) throws IOException {
        synchronized (LOCK) {
            if (!Files.isDirectory(folder)) {
                throw new IOException(folder + " is not a folder");
            }
            var staging = staging();
            try {
                var staged = staging.resolve("plugin");
                copy(folder.toRealPath(), staged);
                var fallback = String.valueOf(folder.toAbsolutePath().normalize().getFileName())
                        .replaceAll("[^A-Za-z0-9._-]", "-").replaceAll("^[^A-Za-z0-9]+", "");
                var manifest = manifest(staged, Plugins.validName(fallback) ? Plugins.Manifest.bare(fallback) : null);
                return place(staging, staged, new PluginIndex.Plugin(manifest.name(), "", manifest.version(), true),
                        manifest);
            } finally {
                delete(staging);
            }
        }
    }

    /**
     * Installs, as {@code name@market} at {@code version}, the plugin another agent keeps in {@code folder}: its
     * manifest is {@value Plugins#MANIFEST}, else Codex's {@code .codex-plugin/plugin.json} in the same shape, else
     * the name alone; on as {@code enabled} says. One of the same id is replaced.
     *
     * @throws IOException when it cannot be read or copied (the message says why)
     */
    public Installed adopt(Path folder, String name, String market, String version, boolean enabled) throws IOException {
        synchronized (LOCK) {
            if (!Files.isDirectory(folder)) {
                throw new IOException(folder + " is not a folder");
            }
            var staging = staging();
            try {
                var staged = staging.resolve("plugin");
                copy(folder.toRealPath(), staged);
                var codex = staged.resolve(".codex-plugin").resolve("plugin.json");
                var own = staged.resolve(Plugins.MANIFEST);
                if (!Files.isRegularFile(own, LinkOption.NOFOLLOW_LINKS)
                        && Files.isRegularFile(codex, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(own.getParent());
                    Files.copy(codex, own);
                }
                var manifest = manifest(staged, Plugins.Manifest.bare(name));
                return place(staging, staged, new PluginIndex.Plugin(name, market,
                        version.isEmpty() ? manifest.version() : version, enabled), manifest);
            } finally {
                delete(staging);
            }
        }
    }

    /** Removes the plugin {@code id}, its folder and what it kept; nothing when it is not installed. */
    public void uninstall(String id) throws IOException {
        synchronized (LOCK) {
            var before = read();
            var p = before.plugin(id);
            if (p.isEmpty()) {
                return;
            }
            write(before.without(id));
            delete(root.resolve(p.get().folder()));
            delete(root.resolve(p.get().data()));
        }
    }

    /** Turns the plugin {@code id} on or off. */
    public void enable(String id, boolean on) throws IOException {
        synchronized (LOCK) {
            var before = read();
            var p = before.plugin(id).orElseThrow(() -> new IOException("no plugin " + id));
            write(before.with(p.enabled(on)));
        }
    }

    /**
     * The MCP servers of {@code plugins}: those in their {@code .mcp.json} and other files, then those in their
     * manifests, named {@code plugin:<plugin>:<name>} with their folders put in; never throws. Names are unique: two
     * plugins of the same name (from two marketplaces) give a server's name once, the first's, and the other is named
     * as a problem.
     */
    public static McpServers.Read servers(List<Installed> plugins) {
        var servers = new ArrayList<McpServers.Server>();
        var names = new java.util.HashSet<String>();
        var problems = new ArrayList<String>();
        for (var p : plugins) {
            var found = new ArrayList<McpServers.Server>();
            for (var path : p.manifest().mcpPaths()) {
                var file = p.root().resolve(path).normalize();
                if (!file.startsWith(p.root()) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                try {
                    var read = McpServers.parseEither(Files.readString(file));
                    found.addAll(read.servers());
                    read.problems().forEach(x -> problems.add(p.entry().id() + ": " + path + ": " + x));
                } catch (IOException e) {
                    problems.add(p.entry().id() + ": " + path + ": " + e.getMessage());
                }
            }
            found.addAll(p.manifest().mcpServers());
            for (var s : found) {
                var named = Plugins.server(s, p.manifest().name(), p.root(), p.data());
                if (names.add(named.name())) {
                    servers.add(named);
                } else {
                    problems.add(p.entry().id() + ": " + named.name() + " is named by another plugin too; that one's"
                            + " is used");
                }
            }
        }
        return new McpServers.Read(servers, problems);
    }

    // ---- inside --------------------------------------------------------------------------------------

    private Installed place(Path staging, Path staged, PluginIndex.Plugin entry, Plugins.Manifest manifest)
            throws IOException {
        var file = staged.resolve(Plugins.MANIFEST);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(file.getParent());
            Files.writeString(file, Plugins.render(manifest));
        }
        var target = root.resolve(entry.folder());
        var before = read();
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            Files.move(target, staging.resolve("replaced"), StandardCopyOption.ATOMIC_MOVE);
        }
        Files.createDirectories(target.getParent());
        Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE);
        write(before.with(entry));
        return new Installed(entry, manifest, target, root.resolve(entry.data()));
    }

    /** The plugin's manifest in {@code staged}, else {@code fallback}, named as the plugin is installed. */
    private static Plugins.Manifest manifest(Path staged, Plugins.Manifest fallback) throws IOException {
        var file = staged.resolve(Plugins.MANIFEST);
        if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.size(file) > 1 << 20) {
                throw new IOException(Plugins.MANIFEST + " is too large");
            }
            var read = Plugins.manifest(Files.readString(file), fallback == null ? "" : fallback.name());
            var m = read.value().orElseThrow(() -> new IOException(String.join("; ", read.problems())));
            return fallback == null ? m : renamed(m, fallback.name());
        }
        if (fallback == null) {
            throw new IOException("no " + Plugins.MANIFEST + ", and the folder's name cannot name a plugin");
        }
        return fallback;
    }

    private static Plugins.Manifest renamed(Plugins.Manifest m, String name) {
        return m.name().equals(name) ? m : new Plugins.Manifest(name, m.version(), m.description(), m.author(),
                m.homepage(), m.keywords(), m.commands(), m.agents(), m.skills(), m.mcpFiles(), m.mcpServers(),
                m.unused());
    }

    private static Path within(Path folder, String path) throws IOException {
        var base = folder.toRealPath();
        var target = base.resolve(path).normalize();
        if (!target.startsWith(base) || !Files.isDirectory(target)) {
            throw new IOException(path + " is not a folder inside " + folder.getFileName());
        }
        if (!target.toRealPath().startsWith(base)) {
            throw new IOException(path + " leads outside " + folder.getFileName());
        }
        return target.toRealPath();
    }

    private static void copy(Path from, Path to) throws IOException {
        long bytes = BYTES;
        int files = FILES;
        try (var walk = Files.walk(from)) {
            for (var p : (Iterable<Path>) walk::iterator) {
                var relative = from.relativize(p);
                if (Files.isSymbolicLink(p) || relative.startsWith(".git")) {
                    continue;
                }
                if (--files < 0) {
                    throw new IOException("the plugin holds more than " + FILES + " files");
                }
                var target = to.resolve(relative.toString());
                if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(target);
                } else {
                    bytes -= Files.size(p);
                    if (bytes < 0) {
                        throw new IOException("the plugin is larger than " + (BYTES >> 20) + " MB");
                    }
                    Files.createDirectories(target.getParent());
                    Files.copy(p, target);
                }
            }
        }
    }

    private Path staging() throws IOException {
        return Files.createDirectories(root.resolve(".staging").resolve(UUID.randomUUID().toString()));
    }

    private PluginIndex read() throws IOException {
        var file = root.resolve(PluginIndex.FILE);
        return Files.isRegularFile(file) ? PluginIndex.parse(Files.readString(file)) : PluginIndex.EMPTY;
    }

    private void write(PluginIndex index) throws IOException {
        Files.createDirectories(root);
        var tmp = root.resolve(PluginIndex.FILE + "." + UUID.randomUUID() + ".tmp");
        Files.writeString(tmp, index.render());
        Files.move(tmp, root.resolve(PluginIndex.FILE), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
    }

    private static void delete(Path p) {
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (var walk = Files.walk(p)) {
            for (var f : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(f);
            }
        } catch (IOException e) {
            System.err.println("lotuspad: could not remove " + p + ": " + e.getMessage());
        }
    }
}
