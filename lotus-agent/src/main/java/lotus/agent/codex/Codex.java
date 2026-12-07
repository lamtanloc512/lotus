package lotus.agent.codex;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Outgoing;
import lotus.agent.Session;

/**
 * The coding agent as OpenAI's Codex command line runs it: each request is {@code codex exec --json} in the
 * folder (resuming the session's thread after the first), and its events become the transcript. Codex signs in
 * by itself ({@code codex login}, with a ChatGPT account or an API key), so Lotuspad never holds the account's
 * credentials. Codex does not stop to ask in this mode: Plan and Ask run read-only, Edits may write the folder,
 * Auto may also reach the network. Engine (OOP): runs processes; thread-safe; {@link #stop} ends a run.
 */
public final class Codex {

    /** The model name that stands for Codex's own default. */
    public static final String DEFAULT = "codex";

    /**
     * The name a session keeps Codex's conversation under ({@link Session.Backend#name()}), the same as the provider's
     * name in the settings, so a session knows which backend its thread belongs to.
     */
    public static final String NAME = "CODEX";

    /** How the command line is installed on this machine, for messages and to copy. */
    public static final String INSTALL = install(lotus.api.Platform.current());

    /**
     * The line that installs Codex on {@code platform}: npm on macOS and Linux, OpenAI's Windows installer on
     * Windows, which needs no Node.js and works in Command Prompt and PowerShell alike. Pure.
     */
    public static String install(lotus.api.Platform platform) {
        return switch (platform) {
            case MAC, LINUX -> "npm install -g @openai/codex";
            case WINDOWS -> "powershell -ExecutionPolicy ByPass -c \"irm https://chatgpt.com/codex/install.ps1 | iex\"";
        };
    }

    private final Path codex;
    private final List<Path> path;
    private final Map<String, String> threads = new ConcurrentHashMap<>();
    private final Map<String, Process> running = new ConcurrentHashMap<>();
    private final Map<Path, String> known = new ConcurrentHashMap<>();

    /** Running the {@code codex} program at {@code codex}, with this process's {@code PATH}. */
    public Codex(Path codex) {
        this(codex, List.of());
    }

    /**
     * Running the {@code codex} program at {@code codex} with {@code path} as its {@code PATH} (after its own
     * folder), as a terminal would: the npm package is a script for {@code node}, which an app started from the
     * Dock does not find, and the commands Codex runs need the user's programs too.
     */
    public Codex(Path codex, List<Path> path) {
        this(codex, path, Optional.empty());
    }

    private Codex(Path codex, List<Path> path, Optional<Path> home) {
        this.codex = Objects.requireNonNull(codex, "codex");
        this.path = List.copyOf(path);
        this.ownHome = Objects.requireNonNull(home, "home");
    }

    /** The {@code CODEX_HOME} this runner gives Codex, if not Codex's own folder. */
    private final Optional<Path> ownHome;

    /**
     * This Codex run with {@code CODEX_HOME} at {@code home}, a folder Lotuspad wrote (ADR 0082): a runner of its own,
     * with this one's crew and trust, so its threads and processes are its own.
     */
    public Codex at(Path home) {
        var c = new Codex(codex, path, Optional.of(home));
        c.crewAt = crewAt;
        c.trusted = trusted;
        return c;
    }

    /** The {@code CODEX_HOME} this runner gives Codex, if not Codex's own folder. */
    public Optional<Path> codexHome() {
        return ownHome;
    }

    /** The {@code PATH} Codex runs with: its own folder, {@code path}, then this process's. */
    String searchPath() {
        var dirs = new java.util.LinkedHashSet<String>();
        var own = codex.toAbsolutePath().getParent();
        if (own != null) {
            dirs.add(own.toString());
        }
        path.forEach(p -> dirs.add(p.toString()));
        var inherited = System.getenv("PATH");
        if (inherited != null) {
            for (var d : inherited.split(java.io.File.pathSeparator)) {
                if (!d.isBlank()) {
                    dirs.add(d);
                }
            }
        }
        return String.join(java.io.File.pathSeparator, dirs);
    }

    ProcessBuilder process(List<String> command) {
        var pb = new ProcessBuilder(command);
        pb.environment().put("PATH", searchPath());
        ownHome.ifPresent(h -> pb.environment().put("CODEX_HOME", h.toString()));
        return pb;
    }

    /** The {@code codex} program in one of {@code dirs}, if it is installed. */
    public static Optional<Path> find(List<Path> dirs) {
        return lotus.process.Programs.find(dirs, "codex");
    }

    /** Whether Codex is signed in ({@code codex login status}). */
    public boolean signedIn() {
        try {
            run(Duration.ofSeconds(20), "login", "status");
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Signs Codex in: {@code codex login} opens the browser on ChatGPT's sign-in page and waits, up to ten
     * minutes, for the user to finish there.
     */
    public void login() throws IOException {
        run(Duration.ofMinutes(10), "login");
    }

    /**
     * The models this Codex offers ({@code model/list} of {@code codex app-server}), the default first; asked of a
     * short-lived app server, which answers without an account.
     *
     * @throws IOException if Codex cannot be asked
     */
    public List<lotus.agent.scope.Catalog.Entry> models() throws IOException {
        return listed(appServer("model/list").get("model/list"));
    }

    /**
     * The models {@code answer} to {@code model/list} lists, the default first, with the efforts each takes. The
     * list carries no context window: Codex reports it with the first token usage of a thread.
     */
    static List<lotus.agent.scope.Catalog.Entry> listed(com.fasterxml.jackson.databind.JsonNode answer) {
        var out = new ArrayList<lotus.agent.scope.Catalog.Entry>();
        for (var m : answer.path("data")) {
            if (m.path("hidden").asBoolean(false)) {
                continue;
            }
            var efforts = new ArrayList<lotus.agent.scope.AgentSettings.Effort>();
            for (var level : m.path("supportedReasoningEfforts")) { // minimal and the like are not ours: left out
                lotus.agent.scope.AgentSettings.Effort.named(level.path("reasoningEffort").asText("")).ifPresent(efforts::add);
            }
            var e = new lotus.agent.scope.Catalog.Entry(m.path("model").asText(m.path("id").asText()),
                    m.path("displayName").asText(""), 0, lotus.agent.scope.Catalog.Api.CHAT, "", efforts);
            if (m.path("isDefault").asBoolean(false)) {
                out.addFirst(e);
            } else {
                out.add(e);
            }
        }
        return out;
    }

    /** Whether Codex is signed in, and how, in a few words ({@code account/read}). */
    public String account() throws IOException {
        var a = appServer("account/read").get("account/read").path("account");
        if (a.isMissingNode() || a.isNull()) {
            return "Not signed in";
        }
        var type = a.path("type").asText("");
        var plan = a.path("planType").asText("");
        return "Signed in" + (type.equalsIgnoreCase("chatgpt") ? " with ChatGPT" : type.isEmpty() ? "" : " (" + type + ")")
                + (plan.isEmpty() ? "" : ", " + plan + " plan");
    }

    /**
     * What the signed-in account has used of its limits, as a short-lived app server reads them
     * ({@code account/rateLimits/read}); none for an account without limits, such as an API key's.
     */
    public lotus.agent.RateLimits limits() throws IOException {
        var events = AppServerEvents.limits(appServer("account/rateLimits/read").get("account/rateLimits/read")
                .path("rateLimits"));
        return events.stream().<lotus.agent.RateLimits>mapMulti((e, out) -> {
            if (e instanceof AppServerEvents.Agent(lotus.agent.AgentEvent.Limits(var backend, var limits))) {
                out.accept(limits);
            }
        }).findFirst().orElse(lotus.agent.RateLimits.NONE);
    }

    /** The answers of a short-lived {@code codex app-server} to {@code methods} (no parameters), by method. */
    private Map<String, com.fasterxml.jackson.databind.JsonNode> appServer(String... methods) throws IOException {
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        var p = process(List.of(codex.toString(), "app-server")).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        var answers = new java.util.HashMap<String, com.fasterxml.jackson.databind.JsonNode>();
        try (var in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
             var out = new java.io.PrintStream(p.getOutputStream(), true, StandardCharsets.UTF_8)) {
            out.println("{\"jsonrpc\":\"2.0\",\"id\":0,\"method\":\"initialize\",\"params\":{\"clientInfo\":"
                    + "{\"name\":\"lotuspad\",\"version\":\"0.1\"}}}");
            out.println("{\"jsonrpc\":\"2.0\",\"method\":\"initialized\"}");
            for (int i = 0; i < methods.length; i++) {
                out.println("{\"jsonrpc\":\"2.0\",\"id\":" + (i + 1) + ",\"method\":\"" + methods[i] + "\",\"params\":{}}");
            }
            var watchdog = Thread.ofVirtual().start(() -> {
                try {
                    if (!p.waitFor(30, TimeUnit.SECONDS)) {
                        p.destroy();
                    }
                } catch (InterruptedException e) {
                    p.destroy();
                }
            });
            String line;
            while (answers.size() < methods.length && (line = in.readLine()) != null) {
                var msg = json.readTree(line);
                int id = msg.path("id").asInt(-1);
                if (id >= 1 && id <= methods.length) {
                    if (msg.has("error")) {
                        throw new IOException(methods[id - 1] + ": " + msg.path("error").path("message").asText());
                    }
                    answers.put(methods[id - 1], msg.path("result"));
                }
            }
            watchdog.interrupt();
        } finally {
            p.destroy();
        }
        if (answers.size() < methods.length) {
            throw new IOException("Codex's app server did not answer");
        }
        return answers;
    }

    /** A long-lived {@code codex app-server} for {@link CodexServer}, which reads its standard error. */
    Process appServer() throws IOException {
        return process(List.of(codex.toString(), "app-server")).start();
    }

    /** Signs Codex out. */
    public void logout() throws IOException {
        run(Duration.ofSeconds(20), "logout");
    }

    /**
     * The command line for a request in {@code session}: a new thread, or the session's thread resumed.
     *
     * @param model  the model, or {@code ""} for Codex's own default
     * @param effort Codex's {@code model_reasoning_effort}
     */
    List<String> command(String session, Session.Mode mode, String model, String effort) {
        return command(session, mode, model, effort, List.of());
    }


    /** Where each session reaches Lotuspad's crew ({@link lotus.agent.CrewServer#url}); nowhere by default. */
    private volatile java.util.function.Function<String, java.util.Optional<String>> crewAt =
            s -> java.util.Optional.empty();

    /** Gives each session's runs Lotuspad's crew, at the address {@code at} names for it. */
    public void crew(java.util.function.Function<String, java.util.Optional<String>> at) {
        crewAt = java.util.Objects.requireNonNull(at, "at");
    }

    /**
     * Whether Lotuspad trusts a folder's own Codex files ({@link ProjectConfig}): none by default; {@code null} when
     * Codex's own record decides.
     */
    private volatile java.util.function.Predicate<Path> trusted = dir -> false;

    /**
     * Lets Codex load the own files ({@link ProjectConfig#FOLDER}) of the folders {@code trusts} accepts, from the next
     * run on; every other folder, and every folder above the one a run is in, is handed to Codex as untrusted.
     */
    public void trustProjects(java.util.function.Predicate<Path> trusts) {
        trusted = java.util.Objects.requireNonNull(trusts, "trusts");
    }

    /**
     * Leaves the decision to Codex's own trust record, as {@code codex exec} run in a terminal would: no decision is
     * handed over, so a folder the record does not name loads none of its own files. For a run by the user's own
     * command, never for an app server, which records a folder with no decision as trusted.
     */
    public void trustByCodex() {
        trusted = null;
    }

    /** Whether a run in {@code dir} may load its own Codex files; empty when Codex decides ({@link #trustByCodex}). */
    Optional<Boolean> trusts(Path dir) {
        var t = trusted;
        return t == null ? Optional.empty() : Optional.of(t.test(dir));
    }

    /**
     * The trust decisions for a run in {@code dir} ({@link ProjectConfig#levels}), its links resolved where they can
     * be. Reads the disk.
     */
    static Map<String, String> levels(Path dir, boolean trusted) {
        Path real;
        try {
            real = dir.toRealPath();
        } catch (IOException | RuntimeException missing) {
            real = dir;
        }
        return ProjectConfig.levels(dir, real, trusted, java.io.File.separatorChar == '\\');
    }

    /** {@link #command(String, Session.Mode, String, String)} attaching {@code images} (files) to the request. */
    List<String> command(String session, Session.Mode mode, String model, String effort, List<Path> images) {
        return command(session, mode, model, effort, images, Map.of());
    }

    /**
     * {@link #command(String, Session.Mode, String, String, List)} handing Codex {@code levels}, its trust decisions by
     * folder ({@link ProjectConfig#levels}), when there are any.
     */
    List<String> command(String session, Session.Mode mode, String model, String effort, List<Path> images,
                         Map<String, String> levels) {
        var c = new ArrayList<String>();
        c.add(codex.toString());
        c.add("exec");
        var thread = threads.get(session);
        if (thread != null) {
            c.add("resume");
        }
        c.addAll(List.of("--json", "--skip-git-repo-check", "-c", "approval_policy=\"never\"", "-c",
                "sandbox_mode=\"" + sandbox(mode) + "\""));
        if (mode == Session.Mode.AUTO) {
            c.addAll(List.of("-c", "sandbox_workspace_write.network_access=true"));
        }
        if (!levels.isEmpty()) {
            c.addAll(List.of("-c", "projects=" + ProjectConfig.toml(levels)));
        }
        if (!model.isBlank() && !model.equals(DEFAULT)) {
            c.addAll(List.of("-m", model));
        }
        c.addAll(List.of("-c", "model_reasoning_effort=\"" + effort + "\""));
        if (lotus.agent.UiBlocks.on()) {
            c.addAll(List.of("-c", "developer_instructions=" + lotus.agent.UiBlocks.toml()));
        }
        crewAt.apply(session).ifPresent(url -> c.addAll(List.of("-c", "mcp_servers." + lotus.agent.CrewServer.NAME
                + ".url=\"" + url + "\"", "-c", "mcp_servers." + lotus.agent.CrewServer.NAME
                + ".default_tools_approval_mode=\"approve\""))); // exec never asks: the user's bots are theirs to start
        for (var image : images) {
            c.addAll(List.of("-i", image.toString()));
        }
        if (thread != null) {
            c.add(thread);
        }
        c.add("-"); // the request comes on standard input
        return c;
    }

    /** What Codex may do in {@code mode}, as it never stops to ask here. */
    static String sandbox(Session.Mode mode) {
        return switch (mode) {
            case PLAN, ASK -> "read-only";
            case ACCEPT_EDITS, AUTO -> "workspace-write";
        };
    }

    /**
     * Runs {@code out}'s request in {@code session} on {@code root}, reporting through {@code emit} until the turn
     * ends; blocks meanwhile. A process that resumes the session's thread ({@link Outgoing#resumes}) is sent the
     * request alone, and one that starts a new thread is sent {@link Outgoing#text()}, the replay when the caller gave
     * one. A thread Codex cannot resume, which it ends without starting, is dropped and the turn runs on a new one.
     */
    public void run(Path root, String session, Outgoing out, Session.Mode mode, String model, String effort,
                    Consumer<AgentEvent> emit) {
        var dir = root.toAbsolutePath().normalize();
        out.resumes(NAME, Optional.ofNullable(threads.get(session)))
                .ifPresentOrElse(t -> threads.put(session, t), () -> threads.remove(session));
        var had = threads.get(session);
        if (had == null) {
            attempt(dir, session, out.text(), false, mode, model, effort, emit);
        } else if (attempt(dir, session, out.request(), true, mode, model, effort, emit)) {
            threads.remove(session, had);
            emit.accept(new AgentEvent.Backend(NAME, ""));
            emit.accept(new AgentEvent.Note("Codex could not pick the earlier conversation up again, so this request"
                    + " starts a new thread" + (out.replay().isEmpty() ? ": Codex does not remember what came before."
                    : ", told what was said so far.")));
            attempt(dir, session, out.text(), false, mode, model, effort, emit);
        }
    }

    /**
     * One process for {@link #run}, reporting as it does; when it {@code resumed} a thread and ended before Codex
     * started it, nothing is reported and the result is {@code true}: the thread is gone.
     */
    private boolean attempt(Path dir, String session, String request, boolean resumed, Session.Mode mode,
                            String model, String effort, Consumer<AgentEvent> emit) {
        Process p;
        try {
            var images = lotus.agent.Attachments.images(request).stream()
                    .flatMap(path -> lotus.agent.Attachments.picture(dir, path).stream()).toList(); // pictures go as images
            var pb = process(command(session, mode, model, effort, images, trusts(dir).map(t -> levels(dir, t)).orElse(Map.of()))).directory(dir.toFile());
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            p = pb.start();
        } catch (IOException e) {
            emit.accept(new AgentEvent.Finished("Could not start Codex: " + e.getMessage(), false));
            return false;
        }
        running.put(session, p);
        var ended = false;
        var started = false;
        var gone = false;
        var commands = new java.util.HashMap<String, lotus.agent.scope.FolderSnapshot>(); // the folder before each
        try {
            try (var in = p.getOutputStream()) {
                in.write(request.getBytes(StandardCharsets.UTF_8));
            }
            try (var lines = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = lines.readLine()) != null) {
                    for (var e : CodexEvents.parse(line)) {
                        switch (e) {
                            case CodexEvents.Started(var thread) -> {
                                started = true;
                                if (!thread.equals(threads.put(session, thread))) {
                                    emit.accept(new AgentEvent.Backend(NAME, thread));
                                }
                            }
                            case CodexEvents.Agent(var event) -> {
                                if (event instanceof AgentEvent.ToolCall call && call.name().equals("execute")) {
                                    commands.put(call.call(), lotus.agent.scope.FolderSnapshot.take(dir));
                                }
                                emit.accept(event);
                                if (event instanceof AgentEvent.ToolResult result && commands.containsKey(result.call())) {
                                    for (var f : commands.remove(result.call()).since().files()) { // what it changed
                                        known.put(dir.resolve(f.path()).normalize(), f.after());
                                        emit.accept(f);
                                    }
                                }
                            }
                            case CodexEvents.Changed changed -> changed(dir, changed, emit);
                            case CodexEvents.Done(var output) -> {
                                emit.accept(new AgentEvent.Usage(0, 0, output, 0));
                                emit.accept(new AgentEvent.Finished("", false));
                                ended = true;
                            }
                            case CodexEvents.Failed(var message) -> {
                                if (resumed && !started) {
                                    break; // the thread is gone: the caller starts a new one
                                }
                                emit.accept(new AgentEvent.Finished(message.contains("401 Unauthorized")
                                        ? "Codex is not signed in: use Sign in to Codex in Settings, or run codex login"
                                        : message, false));
                                ended = true;
                            }
                        }
                    }
                }
            }
            p.waitFor();
        } catch (IOException e) {
            // the process went away: stopped, or it failed
        } catch (InterruptedException e) {
            p.destroy();
            Thread.currentThread().interrupt();
        } finally {
            boolean stopped = running.remove(session) == null;
            if (!ended && !stopped && resumed && !started) {
                gone = true;
            } else if (!ended) {
                emit.accept(stopped ? new AgentEvent.Finished("", true) : new AgentEvent.Finished(
                        p.isAlive() || p.exitValue() == 0 ? "Codex ended without an answer"
                                : "Codex failed (is it signed in? Run codex login)", false));
            }
        }
        return gone;
    }

    /** Ends {@code session}'s run, if one is going. */
    public void stop(String session) {
        var p = running.remove(session);
        if (p != null) {
            p.destroy();
        }
    }

    /** Ends every session's run and what each started. Idempotent; any thread. */
    public void close() {
        for (var session : java.util.List.copyOf(running.keySet())) {
            var p = running.remove(session);
            if (p != null) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
            }
        }
    }

    /** Forgets {@code session}'s thread: its next request starts a new one. */
    public void forget(String session) {
        threads.remove(session);
    }

    /** A patch Codex applied, as cards and diffs: each file before (as last seen, or as committed) and after. */
    private void changed(Path root, CodexEvents.Changed changed, Consumer<AgentEvent> emit) {
        int i = 0;
        for (var c : changed.changes()) {
            var file = root.resolve(c.path()).normalize();
            var rel = file.startsWith(root) ? root.relativize(file).toString().replace('\\', '/') : c.path();
            var call = changed.call() + "-" + i++;
            emit.accept(new AgentEvent.ToolCall(call, c.kind() == CodexEvents.Kind.ADD ? "write_file" : "edit_file",
                    CodexEvents.object("path", rel), rel));
            emit.accept(new AgentEvent.ToolResult(call, changed.ok() ? "Done" : "The patch did not apply",
                    changed.ok() ? AgentEvent.Outcome.DONE : AgentEvent.Outcome.FAILED));
            if (!changed.ok()) {
                continue;
            }
            var before = c.kind() == CodexEvents.Kind.ADD ? "" : known.computeIfAbsent(file, f -> committed(root, rel));
            var after = c.kind() == CodexEvents.Kind.DELETE ? "" : read(file);
            known.put(file, after);
            emit.accept(new AgentEvent.FileChanged(rel, before, after));
        }
    }

    /** {@code rel} as the last commit has it, or {@code ""} outside git (or when git takes longer than ten seconds). */
    static String committed(Path root, String rel) {
        return lotus.agent.scope.FolderSnapshot.run(List.of("git", "show", "HEAD:" + rel), root, Duration.ofSeconds(10))
                .orElse("");
    }

    static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            return "";
        }
    }

    /** Runs {@code codex args} and returns its output, or fails with its reason. */
    private String run(Duration limit, String... args) throws IOException {
        var command = new ArrayList<String>();
        command.add(codex.toString());
        command.addAll(List.of(args));
        var p = process(command).redirectErrorStream(true).start();
        try {
            p.getOutputStream().close();
            var out = new java.io.ByteArrayOutputStream();
            var reader = Thread.ofVirtual().start(() -> {
                try (var in = p.getInputStream()) {
                    in.transferTo(out);
                } catch (IOException e) {
                    // the process went away
                }
            });
            if (!p.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS)) {
                p.destroy();
                throw new IOException("codex " + String.join(" ", args) + " did not finish");
            }
            reader.join();
            var text = out.toString(StandardCharsets.UTF_8).strip();
            if (p.exitValue() != 0) {
                var lines = text.lines().filter(l -> !l.isBlank() && !l.startsWith("WARNING")).toList();
                throw new IOException(lines.isEmpty() ? "codex " + String.join(" ", args) + " failed" : lines.getLast());
            }
            return text;
        } catch (InterruptedException e) {
            p.destroy();
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        }
    }

    /**
     * What Codex puts in front of a request in {@code root}, as far as files say: the user's
     * {@code $CODEX_HOME/AGENTS.md} (default {@code ~/.codex}), the project's {@code AGENTS.md}, and the MCP servers
     * its {@code config.toml} names; its own prompt and tools are its own and not measured.
     */
    public static lotus.agent.Context context(Path root) {
        var parts = new java.util.ArrayList<lotus.agent.Context.Part>();
        var every = lotus.agent.Context.Sent.EVERY;
        int unmeasured = lotus.agent.Context.UNMEASURED;
        parts.add(new lotus.agent.Context.Part(lotus.agent.Context.Kind.SYSTEM, "Codex's prompt", "Codex", unmeasured,
                every, "Codex writes it and does not show it"));
        parts.add(lotus.agent.UiBlocks.part(lotus.agent.UiBlocks.on()));
        var home = home();
        var dir = root.toAbsolutePath().normalize();
        for (var file : java.util.List.of(home.resolve("AGENTS.md"), dir.resolve("AGENTS.md"))) {
            if (java.nio.file.Files.isRegularFile(file)) {
                long size;
                try {
                    size = java.nio.file.Files.size(file);
                } catch (java.io.IOException e) {
                    size = unmeasured;
                }
                parts.add(new lotus.agent.Context.Part(lotus.agent.Context.Kind.INSTRUCTIONS, "AGENTS.md", file.toString(),
                        (int) Math.min(size, Integer.MAX_VALUE), every,
                        file.startsWith(home) ? "Yours, for every project" : "The project's"));
            }
        }
        parts.add(new lotus.agent.Context.Part(lotus.agent.Context.Kind.TOOL, "Codex's tools", "Codex", unmeasured,
                every, "A shell, patches, the plan, and what the settings add"));
        try {
            var config = java.nio.file.Files.readString(config());
            for (var server : mcpServers(config)) {
                parts.add(new lotus.agent.Context.Part(lotus.agent.Context.Kind.MCP, server, "config.toml", unmeasured,
                        every, ""));
            }
        } catch (java.io.IOException | RuntimeException e) {
            // no config: no servers
        }
        return new lotus.agent.Context(parts, "Codex keeps its thread on OpenAI's side, which caches it.");
    }

    /** Codex's own folder: {@code $CODEX_HOME}, else {@code ~/.codex}. */
    static Path home() {
        var env = System.getenv("CODEX_HOME");
        return env == null || env.isBlank() ? Path.of(System.getProperty("user.home"), ".codex") : Path.of(env);
    }

    /** Codex's settings file, which it and Lotuspad read: {@code config.toml} in {@link #home()}. */
    public static Path config() {
        return home().resolve("config.toml");
    }

    /**
     * The absolute folders Codex's settings let the {@code workspace-write} sandbox write besides the workspace
     * ({@link CodexSandbox#roots}); none when there are no settings. Reads the file.
     */
    public static List<String> writableRoots() {
        try {
            return CodexSandbox.roots(Files.readString(config())).stream().filter(Codex::absolute).toList();
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }

    private static boolean absolute(String path) {
        try {
            return Path.of(path).isAbsolute();
        } catch (java.nio.file.InvalidPathException e) {
            return false;
        }
    }

    /**
     * Lets Codex's {@code workspace-write} sandbox write {@code dir} from the next turn on, for every run of Codex: adds
     * it to {@code writable_roots} in {@link #config()} ({@link CodexSandbox#allow}, {@link
     * lotus.agent.SandboxWrites#rewrite}). Throws when the file cannot be read or written, or says the table in a way
     * only a person should rewrite.
     */
    public static void allowWrites(Path dir) throws IOException {
        var root = dir.toAbsolutePath().normalize().toString();
        lotus.agent.SandboxWrites.rewrite(config(), toml -> CodexSandbox.allow(toml, root),
                config() + " sets " + CodexSandbox.TABLE + " inline; add " + root + " to its writable_roots");
    }

    /** The MCP servers a Codex {@code config.toml} names: its {@code [mcp_servers.NAME]} tables, once each. */
    public static java.util.List<String> mcpServers(String config) {
        var out = new java.util.LinkedHashSet<String>();
        var m = java.util.regex.Pattern.compile("(?m)^\\s*\\[mcp_servers\\.(\"[^\"]+\"|[A-Za-z0-9_-]+)[\\]. ]")
                .matcher(config);
        while (m.find()) {
            out.add(m.group(1).replace("\"", ""));
        }
        return java.util.List.copyOf(out);
    }
}
