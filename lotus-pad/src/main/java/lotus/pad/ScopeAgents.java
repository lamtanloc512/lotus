package lotus.pad;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Agents;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.codex.Codex;
import lotus.agent.opencode.OpenCode;
import lotus.agent.opencode.SignIn;
import lotus.agent.scope.ConsoleLogin;
import java.util.function.Supplier;

/**
 * The agent port on AgentScope: one {@link Agents} for the open folder, made again when the folder or the
 * key changes. Engine (OOP): thread-safe; closes the agent it replaces.
 *
 * <p>The window asks {@link #ready}, {@link #settings} and the like from its own thread, so no slow work runs under
 * this object's lock: an agent is made (its MCP servers connected, up to a minute each) under a lock of its own
 * folder, and the agents a change or an eviction drops are closed after the lock is let go.
 */
final class ScopeAgents implements AgentPort, AutoCloseable {

    private volatile AgentSettings settings;
    /** {@code ~/.lotuspad}: the user's hooks, MCP servers and instructions, and what the agent remembers. */
    private final Path settingsFolder;
    private final Maker maker;

    /** How the agent of a folder is made: {@link Agents#of}, or a scripted one in tests. */
    @FunctionalInterface
    interface Maker {
        Agents make(Path root, AgentSettings settings, lotus.agent.scope.AgentOptions options, Supplier<String> tokens,
                    Path settingsFolder);
    }
    private volatile lotus.agent.scope.AgentOptions options;
    /**
     * The agent of each folder sessions work in (worktrees run side by side) with each model settings sessions run
     * on, the least used dropped past a few; one still running is kept until its run ends ({@link #retired}).
     */
    private final java.util.LinkedHashMap<Key, Agents> agents = new java.util.LinkedHashMap<>(4, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<Key, Agents> eldest) {
            if (size() > MAX_FOLDERS) {
                retire(eldest.getValue());
                return true;
            }
            return false;
        }
    };

    /** Which agent: the folder and the model settings it was made with. */
    private record Key(Path dir, AgentSettings settings) {
    }

    /** Agents no longer used for new runs whose run was going on: still stopped by {@link #stop}, closed when idle. */
    private final java.util.List<Agents> retired = new java.util.ArrayList<>(); // under this

    /** The model settings each session runs on ({@link #use}); the others run on {@link #settings}. */
    private final Map<String, AgentSettings> chosen = new java.util.concurrent.ConcurrentHashMap<>();
    /** How many folders keep an agent at once. */
    static final int MAX_FOLDERS = 6;
    private final java.util.Optional<ConsoleLogin> login;
    private final Supplier<java.util.Optional<Codex>> findCodex;
    private volatile java.util.Optional<Codex> codex = java.util.Optional.empty();
    private java.util.Optional<lotus.agent.codex.CodexServer> server = java.util.Optional.empty();
    private final java.util.Set<String> onServer = java.util.concurrent.ConcurrentHashMap.newKeySet(); // sessions
    private final Supplier<java.util.Optional<ClaudeCode>> findClaude;
    private volatile java.util.Optional<ClaudeCode> claude = java.util.Optional.empty();
    /** Held while Codex or Claude Code is looked for; not the port's own lock, which a run holds for seconds. */
    private final Object finding = new Object();
    /** What the agent may use, kept by Lotuspad for every provider (ADR 0082). */
    private final lotus.agent.setup.SetupStore setup;
    /** Finds OpenCode; nothing by default ({@link #openCode(Supplier)}). */
    private volatile Supplier<java.util.Optional<OpenCode>> findOpenCode = java.util.Optional::empty;
    /** OpenCode, once found (ADR 0083). */
    private java.util.Optional<OpenCode> openCode = java.util.Optional.empty(); // guarded by finding

    /** Codex with each {@code CODEX_HOME} Lotuspad wrote, and its app server, by that folder. */
    private final Map<Path, Codex> homes = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Path, lotus.agent.codex.CodexServer> servers = new java.util.concurrent.ConcurrentHashMap<>();
    /** The app server each session last ran on. */
    private final Map<String, lotus.agent.codex.CodexServer> serverOf = new java.util.concurrent.ConcurrentHashMap<>();

    /** Without Console sign-in or Codex. */
    ScopeAgents(lotus.agent.scope.AgentOptions options) {
        this(options, java.util.Optional.empty(), java.util.Optional.empty());
    }

    /**
     * Signing in to a Console account with {@code login}, when the {@code ant} command line is installed, and
     * running on {@code codex}, when OpenAI's Codex command line is.
     */
    ScopeAgents(lotus.agent.scope.AgentOptions options, java.util.Optional<ConsoleLogin> login,
                java.util.Optional<Codex> codex) {
        this(options, login, () -> codex);
    }

    /**
     * Signing in with {@code login}, and running on the Codex {@code findCodex} finds: looked for again until it is
     * found, so Codex installed while Lotuspad runs is used without a restart.
     */
    ScopeAgents(lotus.agent.scope.AgentOptions options, java.util.Optional<ConsoleLogin> login,
                Supplier<java.util.Optional<Codex>> findCodex) {
        this(options, login, findCodex, java.util.Optional::empty);
    }

    /**
     * Signing in with {@code login}, and running on the Codex {@code findCodex} finds or the Claude Code
     * {@code findClaude} finds: each looked for again until it is found. Settings with no model set up run on
     * whichever of the two is installed ({@link AgentSettings#orInstalled}).
     */
    ScopeAgents(lotus.agent.scope.AgentOptions options, java.util.Optional<ConsoleLogin> login,
                Supplier<java.util.Optional<Codex>> findCodex, Supplier<java.util.Optional<ClaudeCode>> findClaude) {
        this(installed(AgentSettings.load(), findCodex, findClaude), options, login, findCodex, findClaude,
                Agents.settingsFolder(), Agents::of, lotus.agent.setup.SetupStore.of(Agents.settingsFolder()));
    }

    private static AgentSettings installed(AgentSettings s, Supplier<java.util.Optional<Codex>> findCodex,
                                           Supplier<java.util.Optional<ClaudeCode>> findClaude) {
        return s.ready() ? s : s.orInstalled(findClaude.get().isPresent(), findCodex.get().isPresent());
    }

    /**
     * With {@code settings} at first, the settings folder {@code settingsFolder} and agents made by {@code maker}; it
     * imports from no Claude Code or Codex, and hands them nothing of the user's own files.
     */
    ScopeAgents(AgentSettings settings, lotus.agent.scope.AgentOptions options, java.util.Optional<ConsoleLogin> login,
                Supplier<java.util.Optional<Codex>> findCodex, Supplier<java.util.Optional<ClaudeCode>> findClaude,
                Path settingsFolder, Maker maker) {
        this(settings, options, login, findCodex, findClaude, settingsFolder, maker, new lotus.agent.setup.SetupStore(
                settingsFolder, settingsFolder.resolve(NO_HOME), settingsFolder.resolve(NO_HOME).resolve(".codex")));
    }

    /** A folder that is never there, standing for a home with no Claude Code or Codex in it. */
    private static final String NO_HOME = ".no-home";

    /** As above, with what the agent may use kept and imported by {@code setup} (ADR 0082). */
    ScopeAgents(AgentSettings settings, lotus.agent.scope.AgentOptions options, java.util.Optional<ConsoleLogin> login,
                Supplier<java.util.Optional<Codex>> findCodex, Supplier<java.util.Optional<ClaudeCode>> findClaude,
                Path settingsFolder, Maker maker, lotus.agent.setup.SetupStore setup) {
        this.settings = settings;
        this.settingsFolder = settingsFolder;
        this.setup = setup;
        this.maker = maker;
        this.options = options;
        lotus.agent.UiBlocks.on(options.generativeUi());
        this.login = login;
        this.findCodex = findCodex;
        this.findClaude = findClaude;
    }

    /** Claude Code, if it is installed (looked for again while it is not). */
    private java.util.Optional<ClaudeCode> claude() {
        synchronized (finding) {
            if (claude.isEmpty()) {
                claude = findClaude.get();
                claude.ifPresent(c -> {
                    c.crew(this::crewAt);
                    c.trustProjects(dir -> ClaudeTrust.trusted(dir, Path.of(System.getProperty("user.home"))));
                    c.setup(setup::claude);
                    c.answerQuestions(true);
                });
            }
            return claude;
        }
    }

    /** Claude Code, or why the agent cannot run on it. */
    private ClaudeCode claudeOrFail() throws IOException {
        return claude().orElseThrow(() -> new IOException("Install Claude Code first: " + ClaudeCode.INSTALL));
    }

    /** Codex, if it is installed (looked for again while it is not). */
    private java.util.Optional<Codex> codex() {
        synchronized (finding) {
            if (codex.isEmpty()) {
                codex = findCodex.get();
                codex.ifPresent(c -> {
                    c.crew(this::crewAt);
                    c.trustProjects(dir -> CodexTrust.trusted(dir, Path.of(System.getProperty("user.home"))));
                });
            }
            return codex;
        }
    }

    /**
     * Codex for a run in {@code root}, with the {@code CODEX_HOME} Lotuspad writes for what it may use there (ADR 0082),
     * and that folder.
     */
    private java.util.Optional<Map.Entry<Path, Codex>> codexIn(Path root) throws IOException {
        var base = codex();
        if (base.isEmpty()) {
            return java.util.Optional.empty();
        }
        var home = setup.codexHome(root, CodexTrust.trusted(root, Path.of(System.getProperty("user.home"))));
        return java.util.Optional.of(Map.entry(home, homes.computeIfAbsent(home, h -> base.get().at(h))));
    }

    /** The app server of Codex with {@code CODEX_HOME} at {@code home}. */
    private lotus.agent.codex.CodexServer serverAt(Path home, Codex c) {
        return servers.computeIfAbsent(home, h -> {
            var s = new lotus.agent.codex.CodexServer(c);
            s.crew(this::crewAt);
            return s;
        });
    }

    /**
     * The settings session {@code session} runs on: those it chose ({@link #use}) with the keys and sign-in of the
     * settings now, or the settings now.
     */
    AgentSettings settingsOf(String session) {
        var now = settings;
        var picked = chosen.get(session);
        if (picked == null) {
            return now;
        }
        return now.sendingAs(picked);
    }

    @Override
    public void use(String session, AgentSettings picked) {
        chosen.put(session, picked);
    }

    /** {@code a} not used for new runs: closed now when idle, else kept to be stopped and closed when it is. */
    private synchronized void retire(Agents a) {
        if (a.running()) {
            retired.add(a);
        } else {
            Thread.ofVirtual().name("agents-close").start(a::close);
        }
    }

    /**
     * Closes the agents no session runs on any more (made with settings that are not the ones now nor any session's)
     * and the retired ones whose run ended. Under this.
     */
    private synchronized void prune() {
        var used = new java.util.HashSet<AgentSettings>();
        used.add(settings);
        chosen.keySet().forEach(id -> used.add(settingsOf(id)));
        var gone = new java.util.ArrayList<Agents>();
        for (var it = agents.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            if (!used.contains(e.getKey().settings()) && !e.getValue().running()) {
                gone.add(e.getValue());
                it.remove();
            }
        }
        for (var it = retired.iterator(); it.hasNext(); ) {
            var a = it.next();
            if (!a.running()) {
                gone.add(a);
                it.remove();
            }
        }
        if (!gone.isEmpty()) {
            Thread.ofVirtual().name("agents-close").start(() -> gone.forEach(Agents::close));
        }
    }

    /** Whether the user's rules let {@code call} run without asking. */
    private boolean allowed(lotus.agent.Permissions.Call call) {
        return lotus.agent.Permissions.allowed(options.allowedCommands(), call);
    }

    private volatile LanguagePort languages = LanguagePort.NONE;
    private volatile Map<String, String> mcpEnv = Map.of();
    /** What the MCP servers' connection said, to tell the next run once. */
    private java.util.List<String> mcpProblems = java.util.List.of();

    /** What every MCP server command gets in its environment: the user's {@code PATH}, so {@code npx} is found. */
    void mcpEnvironment(Map<String, String> env) {
        mcpEnv = Map.copyOf(env);
    }

    /** The hooks the user's {@code ~/.lotuspad/hooks.json} lists. */
    lotus.agent.Hooks.Read hooks() {
        var file = settingsFolder.resolve("hooks.json");
        try {
            return java.nio.file.Files.isRegularFile(file) ? lotus.agent.Hooks.parse(java.nio.file.Files.readString(file))
                    : new lotus.agent.Hooks.Read(java.util.List.of(), java.util.List.of());
        } catch (IOException e) {
            return new lotus.agent.Hooks.Read(java.util.List.of(), java.util.List.of(e.getMessage()));
        }
    }

    /**
     * The MCP servers Lotuspad's own agent may use in {@code root} (ADR 0082): the user's, the project's while it is
     * trusted, and those of the plugins, as the switches leave them on for it; and what could not be read of them.
     */
    lotus.agent.McpServers.Read mcpServers(Path root) {
        var snapshot = setup.read(root, ClaudeTrust.trusted(root, Path.of(System.getProperty("user.home"))));
        return new lotus.agent.McpServers.Read(lotus.agent.setup.Projection.servers(
                snapshot.effective(lotus.agent.setup.Target.LOTUS)), snapshot.problems());
    }

    /** The language servers whose problems the agent is told of after its edits. */
    void languages(LanguagePort port) {
        languages = java.util.Objects.requireNonNull(port, "port");
    }

    /** {@code root}'s language servers as the agent asks them: problems as lines, {@code 12:5 error: …}. */
    private lotus.agent.scope.Checks checks(Path root) {
        return (file, text, launch) -> {
            var port = languages;
            if (port.language(file).isEmpty()) {
                return java.util.Optional.empty();
            }
            try {
                var found = port.check(root, file, text, java.time.Duration.ofSeconds(launch ? 20 : 3), launch);
                return java.util.Optional.of(found.stream().map(d -> (d.span().start().line() + 1) + ":"
                        + (d.span().start().character() + 1) + " " + d.severity().name().toLowerCase(java.util.Locale.ROOT)
                        + ": " + d.message().strip().replace('\n', ' ') + (d.source().isEmpty() ? "" : " (" + d.source() + ")"))
                        .toList());
            } catch (Exception e) {
                return java.util.Optional.empty();
            }
        };
    }

    /** Why each MCP server that did not connect failed, by folder, as the agent of the folder was made. */
    private final Map<Path, Map<String, String>> failures = new java.util.concurrent.ConcurrentHashMap<>();

    @Override
    public AgentSetup setup(Path root) {
        var dir = root.toAbsolutePath().normalize();
        Agents made;
        synchronized (this) {
            made = agents.get(new Key(dir, settings));
        }
        var connections = made == null ? AgentSetup.Connections.NONE
                : new AgentSetup.Connections(true, made.mcpTools(), failures.getOrDefault(dir, Map.of()));
        return AgentSetup.read(settingsFolder, dir, lotus.agent.PluginStore.of(settingsFolder), connections,
                java.util.Optional.of(setup), ClaudeTrust.trusted(dir, Path.of(System.getProperty("user.home"))));
    }

    @Override
    public java.util.Optional<Path> settingsFolder() {
        return java.util.Optional.of(settingsFolder);
    }

    @Override
    public java.util.Optional<lotus.agent.PluginStore> plugins() {
        return java.util.Optional.of(lotus.agent.PluginStore.of(settingsFolder));
    }

    @Override
    public void reload() {
        reset();
    }

    @Override
    public java.util.Optional<lotus.agent.setup.SetupStore> setupStore() {
        return java.util.Optional.of(setup);
    }

    @Override
    public lotus.agent.setup.Importer.Result importSetup() {
        var result = new lotus.agent.setup.Importer(setup).run();
        if (!result.copied().isEmpty()) {
            reset();
        }
        return result;
    }

    /** One lock per folder, so making an agent for one never holds up another folder's or the window's. */
    private final java.util.concurrent.ConcurrentHashMap<Path, Object> making = new java.util.concurrent.ConcurrentHashMap<>();

    private Agents on(Path root, AgentSettings now) {
        var dir = root.toAbsolutePath().normalize();
        var key = new Key(dir, now);
        synchronized (this) {
            var made = agents.get(key);
            if (made != null) {
                return made;
            }
        }
        synchronized (making.computeIfAbsent(dir, d -> new Object())) {
            while (true) {
                lotus.agent.scope.AgentOptions opts;
                synchronized (this) {
                    var made = agents.get(key);
                    if (made != null) {
                        return made;
                    }
                    opts = options;
                }
                Supplier<String> tokens = login.<Supplier<String>>map(l -> l).orElse(() -> {
                    throw new IllegalStateException("Install the Anthropic command line: " + ConsoleLogin.INSTALL);
                });
                var made = maker.make(dir, now, opts, tokens, settingsFolder);
                made.checks(checks(dir));
                if (serving) {
                    made.crew(desk);
                }
                var hooks = hooks();
                made.hooks(hooks.afterEdit());
                var mcp = mcpServers(dir);
                var problems = new java.util.ArrayList<>(hooks.problems().stream().map(p -> "hooks.json: " + p).toList());
                problems.addAll(mcp.problems());
                var failed = made.connect(mcp.servers(), mcpEnv); // slow: no lock but this folder's
                problems.addAll(failed);
                var why = new java.util.HashMap<String, String>();
                var tools = made.mcpTools();
                for (var s : mcp.servers()) {
                    if (!tools.containsKey(s.name())) {
                        why.put(s.name(), failed.stream().filter(f -> f.startsWith(s.name() + ": "))
                                .map(f -> f.substring(s.name().length() + 2)).findFirst().orElse("did not answer"));
                    }
                }
                synchronized (this) {
                    if (options == opts && !closed) {
                        failures.put(dir, Map.copyOf(why));
                        mcpProblems = java.util.List.copyOf(problems);
                        agents.put(key, made);
                        return made;
                    }
                }
                made.close(); // the options changed while it was made: make it again with them
            }
        }
    }

    private boolean closed; // under this

    /**
     * Ends everything this started: every agent with its background commands, Claude Code's and Codex's processes,
     * Codex's app server and the crew's server. Idempotent; any thread (the app calls it from its shutdown hook);
     * blocks for a few seconds at most while processes end. Nothing is made after it.
     */
    @Override
    public void close() {
        var all = new java.util.ArrayList<Agents>();
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            all.addAll(agents.values());
            all.addAll(retired);
            agents.clear();
            retired.clear();
        }
        all.forEach(Agents::close);
        claude.ifPresent(ClaudeCode::close);
        synchronized (this) {
            server.ifPresent(lotus.agent.codex.CodexServer::close);
            server = java.util.Optional.empty();
        }
        codex.ifPresent(Codex::close);
        servers.values().forEach(lotus.agent.codex.CodexServer::close);
        homes.values().forEach(Codex::close);
        synchronized (finding) {
            openCode.ifPresent(OpenCode::close); // stops OpenCode's server
        }
        synchronized (crewLock) {
            if (crewServer != null) {
                crewServer.close();
                crewServer = null;
            }
        }
    }

    @Override
    public void run(Path root, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
        run(root, session, java.util.Optional.<String>empty(), lotus.agent.Outgoing.of(request), mode, emit);
    }

    /**
     * Lotuspad's own agent keeps each session's conversation under {@code memory}, across launches, and sends the
     * replay only when it does not remember it; Codex and Claude Code remember theirs under {@link Outgoing#backend()}
     * ({@link AgentEvent.Backend}), and send the replay when they have none or lost it.
     */
    @Override
    public void run(Path root, String session, String memory, lotus.agent.Outgoing out, Session.Mode mode,
                    Consumer<AgentEvent> emit) {
        run(root, session, java.util.Optional.of(memory), out, mode, emit);
    }

    /** The name of the backend the settings run: Codex's, Claude Code's, or Lotuspad's own agent's. */
    @Override
    public String backend() {
        return switch (settings.provider()) {
            case CLAUDE_CODE -> ClaudeCode.NAME;
            case CODEX -> Codex.NAME;
            case OPENCODE -> OpenCode.NAME;
            case ANTHROPIC, OPENAI -> Agents.NAME;
        };
    }

    @Override
    public String backend(AgentSettings s) {
        return switch (s.provider()) {
            case CLAUDE_CODE -> ClaudeCode.NAME;
            case CODEX -> Codex.NAME;
            case OPENCODE -> OpenCode.NAME;
            case ANTHROPIC, OPENAI -> Agents.NAME;
        };
    }

    /** When each backend's limits were last asked for, so a launch and a switch of sessions ask once a minute. */
    private final Map<String, Long> limitsAsked = new java.util.concurrent.ConcurrentHashMap<>();

    @Override
    public lotus.agent.RateLimits readLimits(String backend) throws IOException {
        long now = System.nanoTime();
        var last = limitsAsked.get(backend);
        if (!backend.equals(Codex.NAME) || last != null && now - last < java.util.concurrent.TimeUnit.MINUTES.toNanos(1)) {
            return lotus.agent.RateLimits.NONE;
        }
        limitsAsked.put(backend, now);
        var c = codex();
        return c.isEmpty() ? lotus.agent.RateLimits.NONE : c.get().limits();
    }

    @Override
    public Map<String, lotus.agent.RateLimits> savedLimits() {
        try {
            var now = java.time.Instant.now().getEpochSecond();
            var out = new java.util.LinkedHashMap<String, lotus.agent.RateLimits>();
            lotus.agent.RateLimits.parse(java.nio.file.Files.readString(limitsFile())).forEach((backend, limits) -> {
                var current = limits.current(now);
                if (!current.isEmpty()) {
                    out.put(backend, current);
                }
            });
            return out;
        } catch (IOException | RuntimeException e) {
            return Map.of();
        }
    }

    @Override
    public void saveLimits(Map<String, lotus.agent.RateLimits> limits) throws IOException {
        var file = limitsFile();
        java.nio.file.Files.createDirectories(file.getParent());
        var temp = file.resolveSibling(file.getFileName() + ".tmp");
        java.nio.file.Files.writeString(temp, lotus.agent.RateLimits.render(limits));
        java.nio.file.Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    }

    /** The most forms kept between launches; the ones changed longest ago go first. */
    static final int FORMS = 200;

    @Override
    public Map<String, lotus.a2ui.Json> savedForms() {
        try {
            var file = formsFile();
            if (!java.nio.file.Files.isRegularFile(file)) {
                return Map.of();
            }
            return lotus.a2ui.Json.object(java.nio.file.Files.readString(file)).map(o -> Map.copyOf(o.fields()))
                    .orElse(Map.of());
        } catch (IOException e) {
            return Map.of();
        }
    }

    @Override
    public synchronized void saveForms(Map<String, lotus.a2ui.Json> forms) throws IOException {
        var kept = new java.util.LinkedHashMap<String, lotus.a2ui.Json>();
        forms.entrySet().stream().skip(Math.max(0, forms.size() - FORMS)).forEach(e -> kept.put(e.getKey(), e.getValue()));
        var file = formsFile();
        java.nio.file.Files.createDirectories(file.getParent());
        var temp = file.resolveSibling(file.getFileName() + ".tmp");
        java.nio.file.Files.writeString(temp, new lotus.a2ui.Json.Obj(kept).render());
        java.nio.file.Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    }

    /** Where the forms are kept between launches: {@code forms.json} in Lotuspad's agent folder. */
    private static Path formsFile() {
        return Agents.settingsFolder().resolve("forms.json");
    }

    /** Where the limits are kept between launches: {@code limits.tsv} in Lotuspad's agent folder. */
    private static Path limitsFile() {
        return Agents.settingsFolder().resolve("limits.tsv");
    }

    @Override
    public java.util.Optional<Path> sandboxSettings(String backend) {
        return switch (backend) {
            case Codex.NAME -> java.util.Optional.of(Codex.config());
            case ClaudeCode.NAME -> java.util.Optional.of(ClaudeCode.settings());
            default -> java.util.Optional.empty();
        };
    }

    @Override
    public Path allowGitWrites(String backend, Path root) throws IOException {
        var dir = lotus.agent.SandboxWrites.gitDir(root);
        switch (backend) {
            case Codex.NAME -> Codex.allowWrites(dir);
            case ClaudeCode.NAME -> ClaudeCode.allowWrites(dir);
            default -> throw new IOException("This agent runs its commands without a sandbox");
        }
        return dir;
    }

    @Override
    public boolean follow(String session, Runnable woke, Consumer<AgentEvent> emit) {
        return onClaude(session).map(c -> c.follow(session, woke, emit)).orElse(false);
    }

    @Override
    public boolean follows(String session) {
        return onClaude(session).map(c -> c.follows(session)).orElse(false);
    }

    /** Claude Code, when it was found and session {@code session} runs on it. */
    private java.util.Optional<ClaudeCode> onClaude(String session) {
        boolean on = settingsOf(session).provider() == AgentSettings.Provider.CLAUDE_CODE;
        synchronized (this) {
            return on ? claude : java.util.Optional.empty();
        }
    }

    private void run(Path root, String session, java.util.Optional<String> memory, lotus.agent.Outgoing out,
                     Session.Mode mode, Consumer<AgentEvent> emit) {
        var now = settingsOf(session);
        if (now.provider() == AgentSettings.Provider.CLAUDE_CODE) {
            var c = claude();
            if (c.isEmpty()) {
                emit.accept(new AgentEvent.Finished("Install Claude Code first: " + ClaudeCode.INSTALL, false));
                return;
            }
            c.get().run(root, session, out, mode, now.model(), now.effort().claude, this::allowed, emit);
            return;
        }
        if (now.provider() == AgentSettings.Provider.OPENCODE) {
            var o = openCode();
            if (o.isEmpty()) {
                emit.accept(new AgentEvent.Finished("Install OpenCode first: " + OpenCode.INSTALL, false));
                return;
            }
            o.get().run(root, session, out.text(), mode, now.model(), emit);
            return;
        }
        if (now.provider() == AgentSettings.Provider.CODEX) {
            java.util.Optional<Map.Entry<Path, Codex>> found;
            try {
                found = codexIn(root);
            } catch (IOException e) {
                emit.accept(new AgentEvent.Finished("Could not set Codex up with what it may use: " + e.getMessage(),
                        false));
                return;
            }
            if (found.isEmpty()) {
                emit.accept(new AgentEvent.Finished("Install Codex first: " + Codex.INSTALL, false));
                return;
            }
            var home = found.get().getKey();
            var c = found.get().getValue();
            try {
                var app = serverAt(home, c); // Codex stops to ask, as the agent does
                onServer.add(session);
                serverOf.put(session, app);
                if (app.runIfAvailable(root, session, out, mode, now.model(), now.effort().claude, this::allowed, emit)) {
                    return;
                }
                onServer.remove(session);
                serverOf.remove(session);
                c.run(root, session, out, mode, now.model(), now.effort().claude, emit); // never asks
            } finally {
                setup.heal(home);
            }
            return;
        }
        var agent = on(root, now);
        java.util.List<String> problems;
        synchronized (this) {
            problems = mcpProblems;
            mcpProblems = java.util.List.of();
        }
        if (!problems.isEmpty()) {
            emit.accept(new AgentEvent.Note("Some of your agent settings could not be used: "
                    + String.join("; ", problems)));
        }
        if (memory.isPresent()) {
            agent.run(session, memory.get(), out.request(), out.given(), mode, emit);
        } else {
            agent.run(session, out.text(), mode, emit);
        }
    }

    @Override
    public void answer(Path root, String session, Map<String, Boolean> allowed, Session.Mode mode,
                       Consumer<AgentEvent> emit) {
        answer(root, session, allowed, Map.of(), mode, emit);
    }

    @Override
    public void answer(Path root, String session, Map<String, Boolean> allowed, Map<String, String> inputs,
                       Session.Mode mode, Consumer<AgentEvent> emit) {
        var now = settingsOf(session);
        if (now.provider() == AgentSettings.Provider.CLAUDE_CODE && claude().isPresent()) {
            claude().get().answer(session, allowed, inputs, emit);
            return;
        }
        if (now.provider() == AgentSettings.Provider.OPENCODE && openCode().isPresent()) {
            openCode().get().answer(session, allowed, emit);
            return;
        }
        var app = serverOf.get(session);
        if (onServer.contains(session) && app != null) { // Codex's app server asked
            app.answer(session, allowed, emit);
            return;
        }
        if (now.provider() == AgentSettings.Provider.CODEX && codex().isPresent()) { // codex exec never stops to ask
            emit.accept(new AgentEvent.Finished("", false));
            return;
        }
        on(root, now).answer(session, allowed, mode, emit);
    }

    @Override
    public boolean steer(Path root, String session, String id, String text) {
        var provider = settingsOf(session).provider();
        if (provider == AgentSettings.Provider.CLAUDE_CODE) {
            return claude().map(c -> c.steer(session, id, text)).orElse(false);
        }
        var app = java.util.Optional.ofNullable(serverOf.get(session));
        Agents agent;
        synchronized (this) {
            agent = agents.get(new Key(root.toAbsolutePath().normalize(), settingsOf(session)));
        }
        if (onServer.contains(session)) {
            return app.map(s -> s.steer(session, id, text)).orElse(false);
        }
        if (provider == AgentSettings.Provider.CODEX) {
            return false; // codex exec reads nothing more once it runs
        }
        return agent != null && agent.steer(session, id, text);
    }

    @Override
    public boolean background(Path root, String session, String call) {
        var provider = settingsOf(session).provider();
        if (provider == AgentSettings.Provider.CLAUDE_CODE) {
            var c = claude;
            return c.isPresent() && c.get().background(session, call);
        }
        if (provider != AgentSettings.Provider.CODEX && !onServer.contains(session)) {
            Agents agent;
            synchronized (this) {
                agent = agents.get(new Key(root.toAbsolutePath().normalize(), settingsOf(session)));
            }
            return agent != null && agent.background(session);
        }
        return false; // Codex runs its commands itself and cannot move one
    }

    @Override
    public java.util.Optional<String> stopBackground(Path root, String session, String name) {
        var provider = settingsOf(session).provider();
        if (provider == AgentSettings.Provider.CLAUDE_CODE) {
            var c = claude;
            if (c.isEmpty()) {
                return java.util.Optional.of("No background command " + name);
            }
            return switch (c.get().stopTask(session, name)) {
                case STOPPED -> java.util.Optional.of(name + " is stopped");
                case GONE -> java.util.Optional.of("No background command " + name);
                case NO_ANSWER -> java.util.Optional.empty();
            };
        }
        if (provider == AgentSettings.Provider.CODEX || onServer.contains(session)) {
            return java.util.Optional.empty();
        }
        Agents agent;
        synchronized (this) {
            agent = agents.get(new Key(root.toAbsolutePath().normalize(), settingsOf(session)));
        }
        if (agent == null) {
            return java.util.Optional.empty();
        }
        try {
            return java.util.Optional.of(agent.stopBackground(name));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return java.util.Optional.empty();
        }
    }

    @Override
    public synchronized void stop(String session) {
        openCode.ifPresent(o -> o.stop(session));
        codex.ifPresent(c -> c.stop(session)); // only one that was found can be running
        server.ifPresent(s -> s.stop(session));
        homes.values().forEach(c -> c.stop(session));
        servers.values().forEach(s -> s.stop(session));
        claude.ifPresent(c -> c.stop(session));
        agents.values().forEach(a -> a.stop(session));
        retired.forEach(a -> a.stop(session));
    }

    @Override
    public java.util.List<String> commands(Path root) {
        AgentSettings now;
        synchronized (this) {
            now = settings;
        }
        return now.provider() == AgentSettings.Provider.CLAUDE_CODE
                ? claude().map(c -> c.commands(root)).orElse(java.util.List.of()) : java.util.List.of();
    }

    @Override
    public lotus.agent.Context context(Path root) throws IOException {
        AgentSettings now;
        synchronized (this) {
            now = settings;
        }
        return switch (now.provider()) {
            case CLAUDE_CODE -> claude().map(c -> c.context(root)).orElse(lotus.agent.Context.EMPTY);
            case CODEX -> Codex.context(root);
            case OPENCODE -> lotus.agent.Context.EMPTY;
            case ANTHROPIC, OPENAI -> {
                try {
                    yield on(root, now).carried(lotus.agent.scope.Caching.of(now).why());
                } catch (RuntimeException e) {
                    throw new IOException(e.getMessage() == null ? e.toString() : e.getMessage(), e);
                }
            }
        };
    }

    @Override
    public String summarize(Path root, String prompt) throws IOException {
        AgentSettings now;
        synchronized (this) {
            now = settings;
        }
        if (now.provider() == AgentSettings.Provider.CLAUDE_CODE) {
            var c = claudeOrFail();
            var id = "summary-" + java.util.UUID.randomUUID();
            var text = new StringBuilder();
            var error = new StringBuilder();
            c.run(root, id, lotus.agent.Outgoing.of(prompt), Session.Mode.PLAN, now.model(), now.effort().claude,
                    call -> false, e -> {
                if (e instanceof AgentEvent.Text(var b, var delta)) {
                    text.append(delta);
                } else if (e instanceof AgentEvent.Finished(var why, var stopped) && !why.isEmpty()) {
                    error.append(why);
                } else if (e instanceof AgentEvent.Approval) {
                    c.stop(id); // a summary uses no tools
                }
            });
            c.forget(id);
            if (text.isEmpty()) {
                throw new IOException(error.isEmpty() ? "Claude Code wrote no summary" : error.toString());
            }
            return text.toString().strip();
        }
        if (now.provider() == AgentSettings.Provider.OPENCODE) {
            var o = openCodeOrFail();
            var id = "summary-" + java.util.UUID.randomUUID();
            var text = new StringBuilder();
            var error = new StringBuilder();
            o.run(root, id, prompt, lotus.agent.Session.Mode.PLAN, now.model(), e -> {
                if (e instanceof AgentEvent.Text(var b, var delta)) {
                    text.append(delta);
                } else if (e instanceof AgentEvent.Finished(var why, var stopped) && !why.isEmpty()) {
                    error.append(why);
                }
            });
            o.forget(id);
            if (text.isEmpty()) {
                throw new IOException(error.isEmpty() ? "OpenCode wrote no summary" : error.toString());
            }
            return text.toString().strip();
        }
        if (now.provider() == AgentSettings.Provider.CODEX) {
            var c = codex().orElseThrow(() -> new IOException("Install Codex first: " + Codex.INSTALL));
            var id = "summary-" + java.util.UUID.randomUUID();
            var text = new StringBuilder();
            var error = new StringBuilder();
            c.run(root, id, lotus.agent.Outgoing.of(prompt), lotus.agent.Session.Mode.PLAN, now.model(),
                    now.effort().claude, e -> {
                if (e instanceof AgentEvent.Text(var b, var delta)) {
                    text.append(delta);
                } else if (e instanceof AgentEvent.Finished(var why, var stopped) && !why.isEmpty()) {
                    error.append(why);
                }
            });
            c.forget(id);
            if (text.isEmpty()) {
                throw new IOException(error.isEmpty() ? "Codex wrote no summary" : error.toString());
            }
            return text.toString().strip();
        }
        try {
            Supplier<String> tokens = login.<Supplier<String>>map(l -> l).orElse(() -> {
                throw new IllegalStateException("Install the Anthropic command line: " + ConsoleLogin.INSTALL);
            });
            var text = Agents.ask(now, tokens, prompt);
            if (text.isEmpty()) {
                throw new IOException("The model wrote no summary");
            }
            return text;
        } catch (RuntimeException e) {
            throw new IOException(e.getMessage() == null ? e.toString() : e.getMessage(), e);
        }
    }

    @Override
    public synchronized void forget(String session) {
        codex.ifPresent(c -> c.forget(session));
        server.ifPresent(s -> s.forget(session));
        homes.values().forEach(c -> c.forget(session));
        servers.values().forEach(s -> s.forget(session));
        serverOf.remove(session);
        claude.ifPresent(c -> c.forget(session));
        openCode.ifPresent(o -> o.forget(session));
        agents.values().forEach(a -> a.forget(session));
    }

    @Override
    public void forget(String session, String memory) {
        synchronized (this) {
            codex.ifPresent(c -> c.forget(session));
            server.ifPresent(s -> s.forget(session));
            homes.values().forEach(c -> c.forget(session));
            servers.values().forEach(s -> s.forget(session));
            claude.ifPresent(c -> c.forget(session));
            openCode.ifPresent(o -> o.forget(session));
            agents.values().forEach(a -> a.forgotten(session, memory));
        }
        lotus.agent.scope.Memories.of(settingsFolder).forget(memory); // also when no agent of this launch ran it
    }

    @Override
    public void discard(String memory) {
        Agents.discard(settingsFolder, memory);
    }

    @Override
    public boolean ready() {
        return settings.ready();
    }

    @Override
    public String model() {
        var now = settings;
        if (now.model().isBlank()) {
            return switch (now.provider()) {
                case CODEX -> Codex.DEFAULT;
                case CLAUDE_CODE -> ClaudeCode.DEFAULT;
                case OPENCODE -> "OpenCode's default";
                case ANTHROPIC, OPENAI -> "";
            };
        }
        return now.model();
    }

    @Override
    public AgentSettings settings() {
        return settings;
    }

    @Override
    public synchronized void configure(AgentSettings next, lotus.agent.scope.AgentOptions nextOptions)
            throws IOException {
        if (!next.equals(settings)) {
            next.save();
        }
        settings = next; // for the sessions that chose none, and new ones: the others keep theirs
        options = nextOptions;
        lotus.agent.UiBlocks.on(nextOptions.generativeUi());
        if (!agents.values().stream().allMatch(a -> a.retune(nextOptions))) {
            reset(); // the next run builds the agents with these
        }
        prune();
    }

    @Override
    public boolean canSignIn() {
        return login.isPresent();
    }

    @Override
    public String signIn() throws IOException {
        var l = login.orElseThrow(() -> new IOException("Install the Anthropic command line first: "
                + ConsoleLogin.INSTALL));
        l.login(); // not holding the lock: this waits for the browser
        synchronized (this) {
            settings = settings.withAuth(AgentSettings.Auth.CONSOLE);
            settings.save();
            reset();
            return settings.model();
        }
    }

    @Override
    public String codexStatus() throws IOException {
        var c = codex();
        return c.isEmpty() ? "Not installed: " + Codex.INSTALL : c.get().account();
    }

    @Override
    public String signOutOf(AgentSettings.Provider provider) throws IOException {
        return switch (provider) {
            case CLAUDE_CODE -> claudeOrFail().logout();
            case CODEX -> {
                var c = codex().orElseThrow(() -> new IOException("Install Codex first: " + Codex.INSTALL));
                synchronized (this) {
                    server.ifPresent(lotus.agent.codex.CodexServer::close); // it kept the account it started with
                    server = java.util.Optional.empty();
                }
                servers.values().forEach(lotus.agent.codex.CodexServer::close);
                servers.clear();
                serverOf.clear();
                c.logout();
                yield c.account();
            }
            case OPENCODE -> throw new IOException("Sign out in OpenCode: opencode auth logout");
            case ANTHROPIC, OPENAI -> throw new IOException("Nothing to sign out of");
        };
    }

    @Override
    public String claudeCodeStatus() throws IOException {
        var c = claude();
        return c.isEmpty() ? "Not installed: " + ClaudeCode.INSTALL : c.get().account();
    }

    @Override
    public java.util.List<lotus.agent.scope.Catalog.Entry> models(AgentSettings s) throws IOException {
        if (s.provider() == AgentSettings.Provider.CLAUDE_CODE) {
            return claudeOrFail().models();
        }
        if (s.provider() == AgentSettings.Provider.CODEX) {
            return codex().orElseThrow(() -> new IOException("Install Codex first: " + Codex.INSTALL)).models();
        }
        if (s.provider() == AgentSettings.Provider.OPENCODE) {
            return openCodeOrFail().models();
        }
        return lotus.agent.scope.Catalog.fetch(s, () -> login.orElseThrow(() -> new IllegalStateException(
                "Install the Anthropic command line: " + ConsoleLogin.INSTALL)).get());
    }

    @Override
    public java.util.Map<String, java.util.List<lotus.agent.scope.Catalog.Entry>> keptModels() throws IOException {
        var file = settingsFolder.resolve(ModelLists.FILE);
        return java.nio.file.Files.exists(file) ? ModelLists.parse(java.nio.file.Files.readString(file))
                : java.util.Map.of();
    }

    @Override
    public void keepModels(java.util.Map<String, java.util.List<lotus.agent.scope.Catalog.Entry>> lists)
            throws IOException {
        java.nio.file.Files.createDirectories(settingsFolder);
        lotus.agent.AtomicFile.writeString(settingsFolder.resolve(ModelLists.FILE), ModelLists.print(lists));
    }

    @Override
    public java.util.List<Bots.Bot> bots() throws IOException {
        var file = settingsFolder.resolve(BOTS);
        if (!java.nio.file.Files.exists(file)) {
            return java.util.List.of();
        }
        var read = Bots.decode(java.nio.file.Files.readString(file));
        if (read instanceof lotus.api.Result.Err<java.util.List<Bots.Bot>> e) {
            throw new IOException(BOTS + ": " + e.message());
        }
        return ((lotus.api.Result.Ok<java.util.List<Bots.Bot>>) read).value();
    }

    @Override
    public void keepBots(java.util.List<Bots.Bot> bots) throws IOException {
        java.nio.file.Files.createDirectories(settingsFolder);
        var file = settingsFolder.resolve(BOTS);
        var next = settingsFolder.resolve(BOTS + ".new");
        java.nio.file.Files.writeString(next, Bots.encode(bots));
        java.nio.file.Files.move(next, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    }

    /** The file the bots are kept in, in the settings folder. */
    static final String BOTS = "bots.txt";

    private final CrewDesk desk = new CrewDesk();

    /** The crew over MCP for Claude Code and Codex, started at the first run that wants it. */
    private lotus.agent.CrewServer crewServer; // under crewLock
    private final Object crewLock = new Object();

    /** Where session {@code session} reaches the crew over MCP, the server started if it was not. */
    private java.util.Optional<String> crewAt(String session) {
        if (!serving) {
            return java.util.Optional.empty();
        }
        synchronized (crewLock) {
            try {
                if (crewServer == null) {
                    crewServer = lotus.agent.CrewServer.start(desk);
                }
                return java.util.Optional.of(crewServer.url(session));
            } catch (IOException e) {
                return java.util.Optional.empty();
            }
        }
    }

    /** Whether the window takes the crew's calls: only the app's own window does ({@link #serveCrew}). */
    private volatile boolean serving;

    /** Runs on the OpenCode {@code find} finds, looked for again until it is found (ADR 0083). */
    ScopeAgents openCode(Supplier<java.util.Optional<OpenCode>> find) {
        findOpenCode = java.util.Objects.requireNonNull(find, "find");
        return this;
    }

    private java.util.Optional<OpenCode> openCode() {
        synchronized (finding) {
            if (openCode.isEmpty()) {
                openCode = findOpenCode.get();
            }
            return openCode;
        }
    }

    private OpenCode openCodeOrFail() throws IOException {
        return openCode().orElseThrow(() -> new IOException("Install OpenCode first: " + OpenCode.INSTALL));
    }

    @Override
    public boolean canUseOpenCode() {
        return openCode().isPresent();
    }

    @Override
    public SignIn.Attempt startOpenCodeSignIn() throws IOException {
        return openCodeOrFail().signIn();
    }

    @Override
    public SignIn.Status finishOpenCodeSignIn(SignIn.Attempt attempt) throws IOException {
        var o = openCodeOrFail();
        var until = System.nanoTime() + java.time.Duration.ofMinutes(10).toNanos();
        var status = SignIn.Status.PENDING;
        try {
            while (!status.ended() && System.nanoTime() < until) {
                Thread.sleep(2000);
                status = o.status(attempt);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            o.cancel(attempt);
            throw new IOException("The sign-in was stopped", e);
        }
        if (!status.ended()) {
            o.cancel(attempt);
            status = SignIn.Status.EXPIRED;
        }
        if (status == SignIn.Status.COMPLETE) {
            synchronized (this) {
                settings = new AgentSettings(AgentSettings.Provider.OPENCODE, settings.apiKey(), "", "",
                        settings.effort(), AgentSettings.Auth.KEY, settings.keys());
                settings.save();
                reset();
            }
        }
        return status;
    }

    @Override
    public String openCodeStatus() throws IOException {
        var o = openCode();
        return o.isEmpty() ? "Not installed: " + OpenCode.INSTALL : o.get().account();
    }

    /**
     * Has the window take the agents' crew calls ({@link #crew}): the app's window, whose loop runs commands on threads
     * of their own. A port made elsewhere (a test's headless window, which runs a command to its end before the next)
     * gives no desk, so no command waits for calls for ever.
     */
    ScopeAgents serveCrew() {
        serving = true;
        return this;
    }

    @Override
    public CrewDesk crew() {
        return serving ? desk : CrewDesk.NONE;
    }

    @Override
    public boolean canUseClaudeCode() {
        return claude().isPresent();
    }

    @Override
    public boolean canUseCodex() {
        return codex().isPresent();
    }

    @Override
    public String signInCodex() throws IOException {
        var c = codex().orElseThrow(() -> new IOException("Install Codex first: " + Codex.INSTALL));
        if (!c.signedIn()) {
            c.login(); // not holding the lock: this waits for the browser
        }
        synchronized (this) {
            settings = new AgentSettings(AgentSettings.Provider.CODEX, settings.apiKey(), "", "", settings.effort(),
                    AgentSettings.Auth.KEY);
            settings.save();
            reset();
            return Codex.DEFAULT;
        }
    }

    @Override
    public void signOut() throws IOException {
        if (login.isPresent()) {
            login.get().logout();
        }
        synchronized (this) {
            settings = settings.withAuth(AgentSettings.Auth.KEY);
            settings.save();
            reset();
        }
    }

    /** Drops every agent, so the next run builds them with the settings now; they are closed off this thread. */
    private synchronized void reset() {
        var gone = java.util.List.copyOf(agents.values());
        agents.clear();
        gone.forEach(this::retire); // a run going on goes on, and can still be stopped
        prune();
    }

    @Override
    public synchronized String saveKey(String key) throws IOException {
        settings = settings.withKey(key);
        settings.save();
        reset(); // the next run builds the agents with the new key
        return settings.model();
    }
}
