package lotus.agent.opencode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Session;

/**
 * OpenCode as a backend (ADR 0083): one {@code opencode serve} on loopback, started when first needed with the password
 * it prints, which is kept in memory only, and its sessions driven over HTTP: a session per Lotuspad session, a
 * prompt per request, its event stream read as {@link AgentEvent}s ({@link OpenCodeEvents}), its permission requests
 * as approval cards. The account is OpenCode's own: Lotuspad signs it in through the server ({@link SignIn}) and never
 * reads its credentials. Engine: owns the server's process; {@link #run} blocks its thread until the run ends, the
 * rest may be called from any thread; closing stops the server and may be done more than once.
 */
public final class OpenCode implements AutoCloseable {

    /** The backend's name, as the transcript and the limits say it. */
    public static final String NAME = "OpenCode";

    /** The line that installs OpenCode on this machine, for messages and to copy. */
    public static final String INSTALL = install(lotus.api.Platform.current());

    /** How long {@code opencode serve} may take to print its address and password. */
    static final Duration STARTUP = Duration.ofSeconds(30);

    /**
     * The line that installs OpenCode 2, which this backend speaks to, on {@code platform}: its install script, or
     * its npm package through {@code npm.cmd} on Windows (Windows PowerShell's default policy blocks {@code npm.ps1}).
     * OpenCode 1's script and its npm package {@code opencode-ai} are not it. Pure.
     */
    public static String install(lotus.api.Platform platform) {
        return switch (platform) {
            case MAC, LINUX -> "curl -fsSL https://opencode.ai/v2/install | bash";
            case WINDOWS -> "npm.cmd install -g @opencode/cli";
        };
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Path opencode;
    private final List<Path> path;
    private final Duration startup;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    /** The running server: its process, address and {@code Authorization} header. */
    record Server(Process process, URI base, String auth) {
    }

    private Server server; // guarded by this

    /** OpenCode's session for each Lotuspad session. */
    private final Map<String, String> ids = new ConcurrentHashMap<>();
    /** The questions waiting in each session: the permission request for each call. */
    private final Map<String, Map<String, String>> asked = new ConcurrentHashMap<>();
    /** What the user said of each call asked about in a session, until every one waiting has an answer. */
    private final Map<String, Map<String, Boolean>> decided = new ConcurrentHashMap<>();
    /** The mode and model each OpenCode session was last set to. */
    private final Map<String, Session.Mode> modes = new ConcurrentHashMap<>();
    private final Map<String, String> models = new ConcurrentHashMap<>();

    /** OpenCode at {@code opencode}, run with {@code path} first on its {@code PATH}. */
    public OpenCode(Path opencode, List<Path> path) {
        this(opencode, path, STARTUP);
    }

    /** OpenCode whose server must say where it listens within {@code startup}. */
    OpenCode(Path opencode, List<Path> path, Duration startup) {
        this.opencode = Objects.requireNonNull(opencode, "opencode");
        this.path = List.copyOf(path);
        this.startup = Objects.requireNonNull(startup, "startup");
    }

    /** The {@code opencode} program in one of {@code dirs} or in {@code ~/.opencode/bin}, if it is installed. */
    public static Optional<Path> find(List<Path> dirs) {
        var all = new ArrayList<>(dirs);
        all.add(Path.of(System.getProperty("user.home"), ".opencode", "bin"));
        return lotus.process.Programs.find(all, "opencode");
    }

    /**
     * What a request in {@code mode} may do without asking, as OpenCode's permission rules: Auto everything, Accept
     * Edits edits and reads, Ask reads only, Plan reads and refuses the rest. Later rules win. Pure.
     */
    static ArrayNode rules(Session.Mode mode) {
        var out = JSON.createArrayNode();
        switch (mode) {
            case AUTO -> rule(out, "*", "allow");
            case ACCEPT_EDITS -> {
                rule(out, "*", "ask");
                for (var a : List.of("read", "list", "glob", "grep", "edit", "write", "patch")) {
                    rule(out, a, "allow");
                }
            }
            case ASK -> {
                rule(out, "*", "ask");
                for (var a : List.of("read", "list", "glob", "grep")) {
                    rule(out, a, "allow");
                }
            }
            case PLAN -> {
                rule(out, "*", "deny");
                for (var a : List.of("read", "list", "glob", "grep")) {
                    rule(out, a, "allow");
                }
            }
        }
        return out;
    }

    private static void rule(ArrayNode out, String action, String effect) {
        out.addObject().put("action", action).put("resource", "*").put("effect", effect);
    }

    /** {@code provider/model} as OpenCode's model reference; empty for OpenCode's default. Pure. */
    static Optional<ObjectNode> model(String model) {
        int slash = model.indexOf('/');
        if (slash <= 0 || slash == model.length() - 1) {
            return Optional.empty();
        }
        var ref = JSON.createObjectNode();
        ref.put("providerID", model.substring(0, slash)).put("id", model.substring(slash + 1));
        return Optional.of(ref);
    }

    /**
     * The running server, started if there is none. A server that has not printed its address and password within
     * {@link #startup}, whatever else it prints or however long it stays silent, is stopped and reported.
     */
    synchronized Server server() throws IOException {
        if (server != null && server.process().isAlive()) {
            return server;
        }
        var pb = new ProcessBuilder(opencode.toString(), "serve", "--hostname", "127.0.0.1", "--port", "0");
        var dirs = new ArrayList<String>();
        dirs.add(opencode.getParent().toString());
        path.forEach(p -> dirs.add(p.toString()));
        var own = System.getenv("PATH");
        if (own != null) {
            dirs.add(own);
        }
        pb.environment().put("PATH", String.join(java.io.File.pathSeparator, dirs));
        pb.redirectErrorStream(true);
        var process = pb.start();
        var in = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
        var ready = new java.util.concurrent.CompletableFuture<Started>();
        Thread.ofVirtual().name("opencode-out").start(() -> read(in, ready)); // a full pipe would stop the server
        Started started;
        try {
            started = ready.get(startup.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException e) {
            process.destroyForcibly();
            throw new IOException("OpenCode's server did not say where it listens within " + startup.toSeconds()
                    + " s. Lotuspad needs OpenCode 2; install it with: " + INSTALL);
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while OpenCode's server started", e);
        }
        var url = started.url().orElseThrow();
        var password = started.password().orElseThrow();
        var auth = "Basic " + Base64.getEncoder().encodeToString(("opencode:" + password)
                .getBytes(StandardCharsets.UTF_8));
        server = new Server(process, URI.create(url), auth);
        return server;
    }

    /** What a line {@code opencode serve} prints as it starts says: its address, or its password. Pure. */
    record Started(Optional<String> url, Optional<String> password) {
    }

    static Started started(String line) {
        var s = line.strip();
        var lower = s.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("server listening on ")) {
            var url = s.substring("server listening on ".length()).strip();
            return new Started(url.startsWith("http://127.0.0.1:") ? Optional.of(url) : Optional.empty(),
                    Optional.empty());
        }
        if (lower.startsWith("server password ")) {
            var p = s.substring("server password ".length()).strip();
            return new Started(Optional.empty(), p.isEmpty() ? Optional.empty() : Optional.of(p));
        }
        return new Started(Optional.empty(), Optional.empty());
    }

    /**
     * Reads the server's output to its end: completes {@code ready} with the address and password once both are
     * printed, then drains the log, which is not shown; fails it when the output ends first.
     */
    private static void read(BufferedReader in, java.util.concurrent.CompletableFuture<Started> ready) {
        Optional<String> url = Optional.empty();
        Optional<String> password = Optional.empty();
        try (in) {
            String line;
            while ((line = in.readLine()) != null) {
                if (ready.isDone()) {
                    continue;
                }
                var started = started(line);
                url = started.url().isPresent() ? started.url() : url;
                password = started.password().isPresent() ? started.password() : password;
                if (url.isPresent() && password.isPresent()) {
                    ready.complete(new Started(url, password));
                }
            }
        } catch (IOException ignored) {
            // the server ended
        }
        ready.completeExceptionally(new IOException("OpenCode's server ended its output"));
    }

    private JsonNode call(String method, String path, JsonNode body) throws IOException {
        var s = server();
        var request = HttpRequest.newBuilder(s.base().resolve(path)).timeout(Duration.ofSeconds(60))
                .header("Authorization", s.auth()).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        }
        if (response.statusCode() / 100 != 2) {
            throw new IOException("OpenCode answered " + response.statusCode() + ": " + message(response.body()));
        }
        var text = response.body();
        return text == null || text.isBlank() ? JSON.createObjectNode() : JSON.readTree(text);
    }

    private static String message(String body) {
        try {
            var m = JSON.readTree(body).path("message").asText("");
            return m.isEmpty() ? body : m;
        } catch (IOException | RuntimeException e) {
            return body;
        }
    }

    /** A run going on in a session: the event stream it reads, where it is read up to, and each call's file before. */
    private static final class Turn {
        final java.util.stream.Stream<String> lines;
        final java.util.Iterator<String> it;
        final Path root;
        OpenCodeEvents.Reader reader;
        final Map<String, Map.Entry<String, String>> before = new java.util.HashMap<>(); // call → its file and text

        Turn(java.util.stream.Stream<String> lines, Path root, OpenCodeEvents.Reader reader) {
            this.lines = lines;
            this.it = lines.iterator();
            this.root = root;
            this.reader = reader;
        }
    }

    /** Each session's run that paused for the user's answer. */
    private final Map<String, Turn> paused = new ConcurrentHashMap<>();

    /**
     * Runs {@code request} in Lotuspad's {@code session}, in {@code root}, in {@code mode}, on {@code model}
     * ({@code provider/model}, or {@code ""} for OpenCode's default), and reports what happens to {@code emit} until
     * the run ends ({@link AgentEvent.Finished}) or asks ({@link AgentEvent.Approval}); blocks meanwhile, and never
     * throws. {@link #answer} goes on from a question.
     */
    public void run(Path root, String session, String request, Session.Mode mode, String model,
                    Consumer<AgentEvent> emit) {
        close(paused.remove(session));
        try {
            var id = session(root, session, mode, model);
            emit.accept(new AgentEvent.Backend(NAME, id));
            var s = server();
            var events = HttpRequest.newBuilder(s.base().resolve("/api/event")).header("Authorization", s.auth())
                    .header("Accept", "text/event-stream").GET().build();
            HttpResponse<java.util.stream.Stream<String>> stream;
            try {
                stream = http.send(events, HttpResponse.BodyHandlers.ofLines());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                emit.accept(new AgentEvent.Finished("", true));
                return;
            }
            var turn = new Turn(stream.body(), root,
                    OpenCodeEvents.Reader.of(id, root.toAbsolutePath().normalize().toString()));
            try {
                call("POST", "/api/session/" + enc(id) + "/prompt", JSON.createObjectNode().put("text", request));
            } catch (IOException e) {
                close(turn);
                throw e;
            }
            pump(session, turn, emit);
        } catch (IOException | RuntimeException e) {
            emit.accept(new AgentEvent.Finished(e.getMessage() == null ? "OpenCode failed" : e.getMessage(), false));
        }
    }

    /** Reports {@code turn}'s events until it ends, or asks and is kept for the answer. */
    private void pump(String session, Turn turn, Consumer<AgentEvent> emit) {
        try {
            while (turn.it.hasNext()) {
                var step = OpenCodeEvents.step(turn.reader, turn.it.next());
                turn.reader = step.next();
                for (var e : step.events()) {
                    emit.accept(e);
                    switch (e) {
                        case AgentEvent.ToolCall c when !c.path().isEmpty() -> turn.before.put(c.call(),
                                Map.entry(c.path(), text(turn.root, c.path())));
                        case AgentEvent.ToolResult r when turn.before.containsKey(r.call()) -> {
                            var was = turn.before.remove(r.call());
                            var now = text(turn.root, was.getKey());
                            if (r.outcome() == AgentEvent.Outcome.DONE && !now.equals(was.getValue())) {
                                emit.accept(new AgentEvent.FileChanged(was.getKey(), was.getValue(), now));
                            }
                        }
                        default -> {
                        }
                    }
                }
                if (step.ask().isPresent()) {
                    var ask = step.ask().get();
                    var call = ask.call().isEmpty() ? ask.request() : ask.call();
                    asked.computeIfAbsent(session, k -> new ConcurrentHashMap<>()).put(call, ask.request());
                    paused.put(session, turn);
                    emit.accept(new AgentEvent.Approval(ask.request(), List.of(call)));
                    return;
                }
                if (step.end().isPresent()) {
                    var end = step.end().get();
                    asked.remove(session);
                    decided.remove(session);
                    close(turn);
                    emit.accept(new AgentEvent.Finished(end.error(), end.stopped()));
                    return;
                }
            }
            close(turn);
            emit.accept(new AgentEvent.Finished("OpenCode's server stopped", false));
        } catch (RuntimeException e) {
            close(turn);
            emit.accept(new AgentEvent.Finished(e.getMessage() == null ? "OpenCode failed" : e.getMessage(), false));
        }
    }

    private static void close(Turn turn) {
        if (turn != null) {
            turn.lines.close();
        }
    }

    /** The text of {@code path} in {@code root}, {@code ""} when it is not there or not text a tool would edit. */
    private static String text(Path root, String path) {
        try {
            var file = root.resolve(path);
            return java.nio.file.Files.isRegularFile(file) && java.nio.file.Files.size(file) < 2_000_000
                    ? java.nio.file.Files.readString(file) : "";
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    private String session(Path root, String session, Session.Mode mode, String model) throws IOException {
        var known = ids.get(session);
        if (known != null) {
            if (modes.get(session) != mode) {
                call("PATCH", "/api/session/" + enc(known), JSON.createObjectNode().set("permissions", rules(mode)));
                modes.put(session, mode);
            }
            if (!model.equals(models.get(session))) {
                var ref = model(model);
                if (ref.isPresent()) {
                    call("POST", "/api/session/" + enc(known) + "/model", JSON.createObjectNode().set("model", ref.get()));
                }
                models.put(session, model);
            }
            return known;
        }
        var body = JSON.createObjectNode();
        body.putObject("location").put("directory", root.toAbsolutePath().normalize().toString());
        body.set("permissions", rules(mode));
        model(model).ifPresent(m -> body.set("model", m));
        var id = call("POST", "/api/session", body).path("data").path("id").asText("");
        if (id.isEmpty()) {
            throw new IOException("OpenCode did not start a session");
        }
        ids.put(session, id);
        modes.put(session, mode);
        models.put(session, model);
        return id;
    }

    /**
     * Answers the questions waiting in {@code session}, then reports on as {@link #run} does. OpenCode refuses every
     * request of a session when one is refused, so a request not shown yet is asked first ({@link
     * OpenCodeEvents#pending}), and the replies go out once every one has its answer: allowances first, then refusals,
     * each with a reason so the run goes on.
     */
    public void answer(String session, Map<String, Boolean> allowed, Consumer<AgentEvent> emit) {
        var id = ids.get(session);
        var turn = paused.remove(session);
        if (id == null || turn == null) {
            emit.accept(new AgentEvent.Finished("", false));
            return;
        }
        var waiting = asked.computeIfAbsent(session, k -> new ConcurrentHashMap<>());
        var said = decided.computeIfAbsent(session, k -> new ConcurrentHashMap<>());
        allowed.forEach((call, yes) -> {
            if (waiting.containsKey(call)) {
                said.put(call, yes);
            }
        });
        try {
            OpenCodeEvents.pending(call("GET", "/api/session/" + enc(id) + "/permission", null))
                    .forEach(a -> waiting.putIfAbsent(a.call().isEmpty() ? a.request() : a.call(), a.request()));
        } catch (IOException e) {
            emit.accept(new AgentEvent.Note("Could not ask OpenCode what waits: " + e.getMessage()));
        }
        var open = waiting.keySet().stream().filter(c -> !said.containsKey(c)).sorted().toList();
        if (!open.isEmpty()) {
            paused.put(session, turn);
            emit.accept(new AgentEvent.Approval(waiting.get(open.getFirst()), open));
            return;
        }
        var order = new ArrayList<>(waiting.keySet());
        order.sort(java.util.Comparator.comparing(c -> !said.get(c)));
        for (var call : order) {
            boolean yes = said.get(call);
            var body = JSON.createObjectNode().put("decision", yes ? "once" : "reject");
            if (!yes) {
                body.put("message", "The user did not allow this call.");
            }
            try {
                call("POST", "/api/session/" + enc(id) + "/permission/" + enc(waiting.get(call)) + "/reply", body);
            } catch (IOException ex) {
                emit.accept(new AgentEvent.Note("Could not answer OpenCode: " + ex.getMessage()));
            }
        }
        asked.remove(session);
        decided.remove(session);
        pump(session, turn, emit);
    }

    /** Stops {@code session}'s run, if one is going. */
    public void stop(String session) {
        var id = ids.get(session);
        if (id == null) {
            return;
        }
        try {
            call("POST", "/api/session/" + enc(id) + "/interrupt", null);
        } catch (IOException ignored) {
            // nothing was running
        }
    }

    /** Forgets {@code session}: its next request starts a new OpenCode session. */
    public void forget(String session) {
        close(paused.remove(session));
        decided.remove(session);
        ids.remove(session);
        asked.remove(session);
        modes.remove(session);
        models.remove(session);
    }

    /** Starts signing in to the OpenCode Console account in the browser. */
    public SignIn.Attempt signIn() throws IOException {
        var body = JSON.createObjectNode().put("methodID", SignIn.METHOD);
        var answer = call("POST", "/api/integration/" + SignIn.INTEGRATION + "/connect/oauth", body);
        return SignIn.attempt(answer).orElseThrow(() -> new IOException("OpenCode did not give a sign-in page"));
    }

    /** Where {@code attempt} is. */
    public SignIn.Status status(SignIn.Attempt attempt) throws IOException {
        return SignIn.status(call("GET", "/api/integration/" + SignIn.INTEGRATION + "/connect/oauth/"
                + enc(attempt.id()), null));
    }

    /** Cancels {@code attempt}; never throws. */
    public void cancel(SignIn.Attempt attempt) {
        try {
            call("DELETE", "/api/integration/" + SignIn.INTEGRATION + "/connect/oauth/" + enc(attempt.id()), null);
        } catch (IOException ignored) {
            // it ended already
        }
    }

    /** The models OpenCode offers, as {@code provider/model}. */
    public List<lotus.agent.scope.Catalog.Entry> models() throws IOException {
        return OpenCodeEvents.models(call("GET", "/api/model", null));
    }

    /** What Settings says of the OpenCode account: signed in, with the accounts' labels, or not. */
    public String account() {
        try {
            var listed = call("GET", "/api/integration", null);
            if (listed.path("data").isEmpty()) { // the server lists its integrations once it has read them
                Thread.sleep(500);
                listed = call("GET", "/api/integration", null);
            }
            return SignIn.account(SignIn.accounts(listed, SignIn.INTEGRATION));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Could not ask OpenCode";
        } catch (IOException e) {
            return "Could not ask OpenCode: " + e.getMessage();
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    @Override
    public synchronized void close() {
        if (server != null) {
            server.process().destroy();
            server = null;
        }
        paused.values().forEach(OpenCode::close);
        paused.clear();
        ids.clear();
        asked.clear();
    }
}
