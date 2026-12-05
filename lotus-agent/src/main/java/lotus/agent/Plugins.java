package lotus.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Plugins for the agent in the shape other agents share, so the plugins already written for them install here: a
 * folder with an optional {@value #MANIFEST} and its parts in their usual folders: {@code skills/<name>/SKILL.md},
 * {@code commands/*.md}, {@code agents/*.md} and {@code .mcp.json}. A marketplace is a folder (usually a git
 * repository) with {@value #MARKETPLACE}, which lists plugins and where each comes from. Lotuspad uses a plugin's
 * skills, commands, subagents and MCP servers; its hooks, language servers, output styles and the rest are named as
 * not used. Reading is pure, names every mistake at once and never throws.
 *
 * <p>A plugin's parts are named after it: the skill {@code skills/review/SKILL.md} of {@code acme} is
 * {@code acme:review}, its command {@code commands/fix.md} is {@code /acme:fix}, its MCP server {@code db} is
 * {@code plugin:acme:db}. {@value #ROOT} in an MCP server's command, arguments and environment, and in a skill's,
 * command's or subagent's text, becomes the plugin's folder; {@value #DATA} a folder of its own that outlives updates.
 *
 * <p>Laws ({@code PluginsLawsTest}): {@link #manifest} of {@link #render} gives the manifest back; every path a
 * manifest or marketplace holds stays inside its folder; {@link Where#parse} of {@link Where#text} is the place;
 * reading never throws.
 */
public final class Plugins {

    private Plugins() {
    }

    /** Where a plugin's manifest is, from its folder. */
    public static final String MANIFEST = ".claude-plugin/plugin.json";

    /** Where a marketplace's list is, from its folder. */
    public static final String MARKETPLACE = ".claude-plugin/marketplace.json";

    /** Stands for the plugin's folder. */
    public static final String ROOT = "${CLAUDE_PLUGIN_ROOT}";

    /** Stands for a folder the plugin keeps across updates. */
    public static final String DATA = "${CLAUDE_PLUGIN_DATA}";

    /** What is read, if it could be, and every mistake found. */
    public record Read<T>(Optional<T> value, List<String> problems) {
        public Read {
            Objects.requireNonNull(value, "value");
            problems = List.copyOf(problems);
        }
    }

    /** Whether {@code name} may name a plugin or a marketplace: letters, digits, {@code . _ -}, at most 64, no {@code ..}. */
    public static boolean validName(String name) {
        return name != null && name.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}") && !name.contains("..");
    }

    /**
     * {@code raw} as a path inside a folder, written {@code ./a/b}, or {@code "."}; empty when it does not start with
     * {@code ./}, leaves the folder, or holds a backslash, a colon or a control character.
     */
    public static Optional<String> inside(String raw) {
        if (raw == null || raw.equals(".") || raw.equals("./")) {
            return raw == null ? Optional.empty() : Optional.of(".");
        }
        if (!raw.startsWith("./") || raw.indexOf('\\') >= 0 || raw.indexOf(':') >= 0
                || raw.chars().anyMatch(c -> c < 0x20)) {
            return Optional.empty();
        }
        var parts = new ArrayList<String>();
        for (var part : raw.substring(2).split("/")) {
            if (part.equals("..")) {
                return Optional.empty();
            }
            if (!part.isEmpty() && !part.equals(".")) {
                parts.add(part);
            }
        }
        return Optional.of(parts.isEmpty() ? "." : "./" + String.join("/", parts));
    }

    // ---- a plugin ----------------------------------------------------------------------------------

    /**
     * What a plugin says it is and where its parts are. Paths are inside its folder, written {@code ./a/b}.
     *
     * @param name        its name, which its parts are named after
     * @param version     its version, or {@code ""}
     * @param description one line about it, or {@code ""}
     * @param author      who wrote it, or {@code ""}
     * @param homepage    its page, or {@code ""}
     * @param keywords    words about it
     * @param commands    the folders and files of its commands, in place of {@code ./commands}; empty for that one
     * @param agents      the folders and files of its subagents, in place of {@code ./agents}; empty for that one
     * @param skills      folders of skills beside {@code ./skills}
     * @param mcpFiles    files of MCP servers beside {@code ./.mcp.json}
     * @param mcpServers  MCP servers written in the manifest itself
     * @param unused      the parts it gives that Lotuspad does not use, such as {@code hooks}
     */
    public record Manifest(String name, String version, String description, String author, String homepage,
                           List<String> keywords, Optional<List<String>> commands, Optional<List<String>> agents,
                           List<String> skills, List<String> mcpFiles, List<McpServers.Server> mcpServers,
                           List<String> unused) {
        public Manifest {
            if (!validName(name)) {
                throw new IllegalArgumentException("not a plugin name: " + name);
            }
            Objects.requireNonNull(version, "version");
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(author, "author");
            Objects.requireNonNull(homepage, "homepage");
            keywords = List.copyOf(keywords);
            commands = commands.map(List::copyOf);
            agents = agents.map(List::copyOf);
            skills = List.copyOf(skills);
            mcpFiles = List.copyOf(mcpFiles);
            mcpServers = List.copyOf(mcpServers);
            unused = List.copyOf(unused);
        }

        /** A plugin with no manifest: its name, and its parts in their usual folders. */
        public static Manifest bare(String name) {
            return new Manifest(name, "", "", "", "", List.of(), Optional.empty(), Optional.empty(), List.of(),
                    List.of(), List.of(), List.of());
        }

        /** The folders and files its commands are read from. */
        public List<String> commandPaths() {
            return commands.orElse(List.of("./commands"));
        }

        /** The folders and files its subagents are read from. */
        public List<String> agentPaths() {
            return agents.orElse(List.of("./agents"));
        }

        /** The folders its skills are read from. */
        public List<String> skillPaths() {
            var out = new ArrayList<String>();
            out.add("./skills");
            skills.stream().filter(s -> !out.contains(s)).forEach(out::add);
            return List.copyOf(out);
        }

        /** The files its MCP servers are read from, before those written in the manifest. */
        public List<String> mcpPaths() {
            var out = new ArrayList<String>();
            out.add("./.mcp.json");
            mcpFiles.stream().filter(s -> !out.contains(s)).forEach(out::add);
            return List.copyOf(out);
        }
    }

    /** The parts a plugin may give that Lotuspad does not use. */
    static final List<String> UNUSED = List.of("hooks", "lspServers", "outputStyles", "workflows", "channels",
            "userConfig", "dependencies", "experimental");

    /**
     * The manifest {@code json} describes; {@code fallback} names a plugin whose manifest names none (the
     * marketplace's entry, or its folder), or is {@code ""}.
     */
    public static Read<Manifest> manifest(String json, String fallback) {
        var root = Json.object(json == null ? "" : json);
        if (root.isEmpty()) {
            return new Read<>(Optional.empty(), List.of(json == null || json.isBlank() ? "the manifest is empty"
                    : "the manifest is not a JSON object"));
        }
        return manifest(root.get(), fallback);
    }

    /** The manifest the object {@code o} describes; see {@link #manifest(String, String)}. */
    public static Read<Manifest> manifest(Json.Obj o, String fallback) {
        var problems = new ArrayList<String>();
        var name = o.text("name").orElse(fallback == null ? "" : fallback);
        if (!validName(name)) {
            problems.add(name.isEmpty() ? "the manifest names no plugin" : "\"" + name + "\" cannot name a plugin");
            return new Read<>(Optional.empty(), problems);
        }
        var author = switch (o.get("author").orElse(null)) {
            case Json.Obj a -> a.text("name").orElse("");
            case Json.Str(var s) -> s;
            case null, default -> "";
        };
        var keywords = new ArrayList<String>();
        for (var k : o.array("keywords")) {
            if (k instanceof Json.Str(var s)) {
                keywords.add(s);
            }
        }
        var commands = o.get("commands").map(v -> paths(v, "commands", problems));
        var agents = o.get("agents").map(v -> paths(v, "agents", problems));
        var skills = o.get("skills").map(v -> paths(v, "skills", problems)).orElse(List.of());
        var mcpFiles = new ArrayList<String>();
        var mcpServers = new ArrayList<McpServers.Server>();
        o.get("mcpServers").ifPresent(v -> mcp(v, mcpFiles, mcpServers, problems));
        var unused = UNUSED.stream().filter(k -> o.get(k).isPresent()).toList();
        return new Read<>(Optional.of(new Manifest(name, o.text("version").orElse(""),
                oneLine(o.text("description").orElse("")), author, o.text("homepage").orElse(""), keywords, commands,
                agents, skills, mcpFiles, mcpServers, unused)), problems);
    }

    private static List<String> paths(Json value, String key, List<String> problems) {
        var raw = new ArrayList<Json>();
        switch (value) {
            case Json.Arr(var items) -> raw.addAll(items);
            case Json.Obj x -> {
                problems.add("\"" + key + "\" written as an object is not used");
                return List.of();
            }
            default -> raw.add(value);
        }
        var out = new ArrayList<String>();
        for (var item : raw) {
            if (item instanceof Json.Str(var s) && inside(s).isPresent()) {
                out.add(inside(s).get());
            } else {
                problems.add("\"" + key + "\": " + (item instanceof Json.Str(var s) ? s : "a value")
                        + " is not a path inside the plugin (./…)");
            }
        }
        return out;
    }

    private static void mcp(Json value, List<String> files, List<McpServers.Server> servers, List<String> problems) {
        var items = value instanceof Json.Arr(var list) ? list : List.of(value);
        for (var item : items) {
            switch (item) {
                case Json.Obj map -> {
                    var read = McpServers.servers(map);
                    servers.addAll(read.servers());
                    read.problems().forEach(p -> problems.add("mcpServers: " + p));
                }
                case Json.Str(var s) when s.endsWith(".json") && inside(s).isPresent() -> files.add(inside(s).get());
                case Json.Str(var s) -> problems.add("mcpServers: " + s + " is not used (a .json file inside the plugin is)");
                default -> problems.add("mcpServers: a value that is neither a file nor servers");
            }
        }
    }

    private static String oneLine(String s) {
        return s.strip().replaceAll("\\s+", " ");
    }

    /** {@code m} as a manifest {@link #manifest(String, String)} reads back. */
    public static String render(Manifest m) {
        var out = new StringBuilder("{\"name\": ").append(McpServers.quote(m.name()));
        field(out, "version", m.version());
        field(out, "description", m.description());
        if (!m.author().isEmpty()) {
            out.append(", \"author\": {\"name\": ").append(McpServers.quote(m.author())).append('}');
        }
        field(out, "homepage", m.homepage());
        if (!m.keywords().isEmpty()) {
            out.append(", \"keywords\": ").append(array(m.keywords()));
        }
        m.commands().ifPresent(c -> out.append(", \"commands\": ").append(array(c)));
        m.agents().ifPresent(a -> out.append(", \"agents\": ").append(array(a)));
        if (!m.skills().isEmpty()) {
            out.append(", \"skills\": ").append(array(m.skills()));
        }
        if (!m.mcpFiles().isEmpty() || !m.mcpServers().isEmpty()) {
            var parts = new ArrayList<String>();
            m.mcpFiles().forEach(f -> parts.add(McpServers.quote(f)));
            if (!m.mcpServers().isEmpty()) {
                var servers = McpServers.render(m.mcpServers());
                parts.add(servers.substring("{\"mcpServers\": ".length(), servers.length() - 1));
            }
            out.append(", \"mcpServers\": [").append(String.join(", ", parts)).append(']');
        }
        for (var u : m.unused()) {
            out.append(", ").append(McpServers.quote(u)).append(": {}");
        }
        return out.append('}').toString();
    }

    private static void field(StringBuilder out, String key, String value) {
        if (!value.isEmpty()) {
            out.append(", ").append(McpServers.quote(key)).append(": ").append(McpServers.quote(value));
        }
    }

    private static String array(List<String> items) {
        return "[" + String.join(", ", items.stream().map(McpServers::quote).toList()) + "]";
    }

    // ---- naming and substitution -------------------------------------------------------------------

    /** The name of {@code plugin}'s part {@code part}: {@code acme:review}. */
    public static String named(String plugin, String part) {
        return plugin + ":" + part;
    }

    /** {@code text} with {@link #ROOT} as {@code root} and {@link #DATA} as {@code data}. */
    public static String substitute(String text, Path root, Path data) {
        return text.replace(ROOT, root.toString()).replace(DATA, data.toString());
    }

    /**
     * {@code server} as {@code plugin} runs it: named {@code plugin:<plugin>:<name>}, with {@link #ROOT} and
     * {@link #DATA} put in its command, arguments, environment, address and headers.
     */
    public static McpServers.Server server(McpServers.Server server, String plugin, Path root, Path data) {
        var env = new LinkedHashMap<String, String>();
        server.env().forEach((k, v) -> env.put(k, substitute(v, root, data)));
        var headers = new LinkedHashMap<String, String>();
        server.headers().forEach((k, v) -> headers.put(k, substitute(v, root, data)));
        return new McpServers.Server("plugin:" + plugin + ":" + server.name(), server.kind(),
                substitute(server.command(), root, data), server.args().stream().map(a -> substitute(a, root, data)).toList(),
                env, substitute(server.url(), root, data), headers);
    }

    // ---- a marketplace -----------------------------------------------------------------------------

    /** Where a marketplace's plugin comes from. */
    public sealed interface Source {
    }

    /**
     * A folder inside the marketplace's.
     *
     * @param path the folder, {@code ./a/b}
     */
    public record Folder(String path) implements Source {
        public Folder {
            if (inside(path).filter(path::equals).isEmpty()) {
                throw new IllegalArgumentException("not a path inside the marketplace: " + path);
            }
        }
    }

    /**
     * A git repository, or a folder in one.
     *
     * @param url  what {@code git clone} takes
     * @param ref  the branch or tag, or {@code ""} for its default
     * @param sha  the commit, or {@code ""}
     * @param path the folder in it, {@code ./a/b}, or {@code "."}
     */
    public record Git(String url, String ref, String sha, String path) implements Source {
        public Git {
            if (!cloneable(url)) {
                throw new IllegalArgumentException("not a git address: " + url);
            }
            Objects.requireNonNull(ref, "ref");
            Objects.requireNonNull(sha, "sha");
            if (inside(path).filter(path::equals).isEmpty()) {
                throw new IllegalArgumentException("not a path inside the repository: " + path);
            }
        }
    }

    /**
     * A source Lotuspad does not take (a package, an archive, a command to run).
     *
     * @param kind what it is
     */
    public record Unsupported(String kind) implements Source {
        public Unsupported {
            Objects.requireNonNull(kind, "kind");
        }
    }

    /** Whether {@code url} is an address {@code git clone} may take: {@code https://} or {@code git@host:path}. */
    public static boolean cloneable(String url) {
        return url != null && url.chars().noneMatch(c -> c < 0x21) && !url.startsWith("-")
                && (url.matches("https://[A-Za-z0-9.-]+(:[0-9]+)?/\\S+") || url.matches("git@[A-Za-z0-9.-]+:\\S+"));
    }

    /** GitHub's address of {@code owner/repo}, if it is one. */
    public static Optional<String> github(String repo) {
        return repo != null && repo.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+") && !repo.contains("..")
                ? Optional.of("https://github.com/" + repo + (repo.endsWith(".git") ? "" : ".git")) : Optional.empty();
    }

    /**
     * A plugin a marketplace lists.
     *
     * @param name        its name in the marketplace
     * @param description one line about it, or {@code ""}
     * @param version     its version, or {@code ""}
     * @param category    its category, or {@code ""}
     * @param source      where it comes from
     * @param manifest    the entry read as a manifest, for a plugin that has none of its own
     */
    public record Entry(String name, String description, String version, String category, Source source,
                        Manifest manifest) {
        public Entry {
            if (!validName(name)) {
                throw new IllegalArgumentException("not a plugin name: " + name);
            }
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(version, "version");
            Objects.requireNonNull(category, "category");
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(manifest, "manifest");
        }
    }

    /**
     * A marketplace: its name, who keeps it, and its plugins in order.
     *
     * @param name        its name, written after {@code @} in {@code plugin@marketplace}
     * @param owner       who keeps it, or {@code ""}
     * @param description one line about it, or {@code ""}
     * @param plugins     its plugins
     */
    public record Marketplace(String name, String owner, String description, List<Entry> plugins) {
        public Marketplace {
            if (!validName(name)) {
                throw new IllegalArgumentException("not a marketplace name: " + name);
            }
            Objects.requireNonNull(owner, "owner");
            Objects.requireNonNull(description, "description");
            plugins = List.copyOf(plugins);
        }

        /** Its plugin {@code name}, if it lists one. */
        public Optional<Entry> plugin(String name) {
            return plugins.stream().filter(p -> p.name().equals(name)).findFirst();
        }
    }

    /** The marketplace {@code json} describes; an entry that cannot be read is left out and named. */
    public static Read<Marketplace> marketplace(String json) {
        var root = Json.object(json == null ? "" : json);
        if (root.isEmpty()) {
            return new Read<>(Optional.empty(), List.of("the marketplace is not a JSON object"));
        }
        var o = root.get();
        var problems = new ArrayList<String>();
        var name = o.text("name").orElse("");
        if (!validName(name)) {
            return new Read<>(Optional.empty(), List.of(name.isEmpty() ? "the marketplace has no name"
                    : "\"" + name + "\" cannot name a marketplace"));
        }
        var meta = o.get("metadata").orElse(null) instanceof Json.Obj m ? m : new Json.Obj(Map.of());
        var pluginRoot = meta.text("pluginRoot").flatMap(r -> inside(r.startsWith("./") || r.equals(".") ? r : "./" + r))
                .orElse(".");
        var owner = o.get("owner").orElse(null) instanceof Json.Obj ow ? ow.text("name").orElse("") : "";
        var description = oneLine(o.text("description").or(() -> meta.text("description")).orElse(""));
        var entries = new ArrayList<Entry>();
        var seen = new java.util.HashSet<String>();
        for (var item : o.array("plugins")) {
            if (!(item instanceof Json.Obj e)) {
                problems.add("a plugin that is not an object");
                continue;
            }
            var entryName = e.text("name").orElse("");
            if (!validName(entryName)) {
                problems.add((entryName.isEmpty() ? "a plugin with no name" : "\"" + entryName + "\"")
                        + " cannot name a plugin");
                continue;
            }
            if (!seen.add(entryName)) {
                problems.add(entryName + ": listed twice");
                continue;
            }
            var source = source(e.get("source").orElse(null), pluginRoot);
            if (source.isEmpty()) {
                problems.add(entryName + ": its source cannot be read");
                continue;
            }
            var manifest = manifest(e, entryName);
            manifest.problems().forEach(p -> problems.add(entryName + ": " + p));
            entries.add(new Entry(entryName, oneLine(e.text("description").orElse("")), e.text("version").orElse(""),
                    e.text("category").orElse(""), source.get(), manifest.value().orElse(Manifest.bare(entryName))));
        }
        return new Read<>(Optional.of(new Marketplace(name, owner, description, entries)), problems);
    }

    private static Optional<Source> source(Json value, String pluginRoot) {
        return switch (value) {
            case Json.Str(var s) when s.startsWith("./") || s.equals(".") -> inside(s).map(Folder::new);
            case Json.Str(var s) -> inside(pluginRoot.equals(".") ? "./" + s : pluginRoot + "/" + s).map(Folder::new);
            case Json.Obj o -> {
                var kind = o.text("source").orElse("").toLowerCase(Locale.ROOT);
                var ref = o.text("ref").orElse("");
                var sha = o.text("sha").filter(x -> x.matches("[0-9a-f]{40}")).orElse("");
                var path = o.text("path").map(p -> p.startsWith("./") || p.equals(".") ? p : "./" + p)
                        .flatMap(Plugins::inside).orElse(".");
                yield switch (kind) {
                    case "github" -> github(o.text("repo").orElse("")).map(url -> (Source) new Git(url, ref, sha, "."));
                    case "url" -> o.text("url").filter(Plugins::cloneable).map(url -> (Source) new Git(url, ref, sha, "."));
                    case "git-subdir" -> o.text("url").flatMap(u -> cloneable(u) ? Optional.of(u) : github(u))
                            .map(url -> (Source) new Git(url, ref, sha, path));
                    case "" -> Optional.empty();
                    default -> Optional.of(new Unsupported(kind));
                };
            }
            case null, default -> Optional.empty();
        };
    }

    // ---- where a marketplace is --------------------------------------------------------------------

    /** Where a marketplace is, as the user writes it when adding one. */
    public sealed interface Where {

        /** What the user writes for it. */
        String text();

        /**
         * Reads {@code text}: {@code owner/repo} or a git address ({@code https://…}, {@code git@host:path}), either
         * with {@code #ref}, or a folder ({@code /…}, {@code ~/…}, {@code ./…}, {@code ../…}).
         */
        static Optional<Where> parse(String text) {
            if (text == null) {
                return Optional.empty();
            }
            var t = text.strip();
            if (t.startsWith("/") || t.startsWith("~/") || t.startsWith("./") || t.startsWith("../")) {
                return t.chars().anyMatch(c -> c < 0x20) ? Optional.empty() : Optional.of(new Local(t));
            }
            var hash = t.lastIndexOf('#');
            var ref = hash < 0 ? "" : t.substring(hash + 1);
            var address = hash < 0 ? t : t.substring(0, hash);
            if (!ref.isEmpty() && !ref.matches("[A-Za-z0-9._/-]+") || ref.startsWith("-")) {
                return Optional.empty();
            }
            if (github(address).isPresent()) {
                return Optional.of(new Remote(address, ref));
            }
            return cloneable(address) ? Optional.of(new Remote(address, ref)) : Optional.empty();
        }
    }

    /**
     * A folder on this computer that holds {@value #MARKETPLACE}.
     *
     * @param path as written
     */
    public record Local(String path) implements Where {
        public Local {
            Objects.requireNonNull(path, "path");
        }

        @Override
        public String text() {
            return path;
        }
    }

    /**
     * A git repository that holds {@value #MARKETPLACE}.
     *
     * @param address {@code owner/repo} on GitHub, or a git address
     * @param ref     the branch or tag, or {@code ""}
     */
    public record Remote(String address, String ref) implements Where {
        public Remote {
            Objects.requireNonNull(address, "address");
            Objects.requireNonNull(ref, "ref");
        }

        /** What {@code git clone} takes. */
        public String url() {
            return github(address).orElse(address);
        }

        @Override
        public String text() {
            return ref.isEmpty() ? address : address + "#" + ref;
        }
    }
}
