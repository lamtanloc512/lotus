package lotus.agent.codex;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Predicate;
import lotus.agent.AgentEvent;
import lotus.agent.Permissions;
import lotus.agent.Session;

/**
 * The coding agent on OpenAI's Codex through {@code codex app-server}, its JSON-RPC protocol: one long-lived process
 * holds a thread per session, and Codex stops to ask before a command or a patch the mode does not allow, which
 * Lotuspad shows as an approval card, as for its own agent. A request is a turn; {@link #run} reads the thread's
 * messages until the turn ends or asks, {@link #answer} replies and reads on, {@link #stop} interrupts the turn.
 *
 * <p>Sub-agents run on threads of their own. The reader routes each such thread's messages to the inbox of the thread
 * at the top ({@code Proc.adopt}, from the spawn, and with what the child said before it was known), so the turn
 * reports them as the sub-agent's ({@link AgentEvent.Within}); a sub-agent's question is the user's like any, and the
 * turn ends only when its own thread and every sub-agent it set to work have finished.
 *
 * <p>Engine (OOP): owns the process and a reader thread that routes its answers, notifications and requests;
 * thread-safe. A process that ends is started again by the next request, with new threads.
 */
public final class CodexServer implements AutoCloseable {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final JsonNode ENDED = JSON.createObjectNode().put("method", "lotus/ended");
    private static final long ANSWER_SECONDS = 60;

    private final Codex codex;
    private final java.time.Duration quiet;
    private final Object lock = new Object();
    private Proc proc;

    private final Map<String, String> threads = new ConcurrentHashMap<>(); // session → thread
    private final Map<String, Turn> turns = new ConcurrentHashMap<>(); // session → its running turn
    private final Map<Path, String> known = new ConcurrentHashMap<>(); // the last text of each file seen

    /** One running process. */
    private static final class Proc {
        final Process process;
        final OutputStream out;
        final AtomicLong ids = new AtomicLong();
        final Map<Long, CompletableFuture<JsonNode>> waiting = new ConcurrentHashMap<>();
        final Map<String, LinkedBlockingQueue<JsonNode>> inboxes = new ConcurrentHashMap<>(); // by thread
        final Map<String, String> parents = new ConcurrentHashMap<>(); // a sub-agent's thread → the thread that started it
        volatile boolean alive = true;

        Proc(Process process) {
            this.process = process;
            this.out = process.getOutputStream();
        }

        LinkedBlockingQueue<JsonNode> inbox(String thread) {
            return inboxes.computeIfAbsent(thread, t -> new LinkedBlockingQueue<>());
        }

        /** The thread at the top of {@code thread}'s sub-agents: the one a turn reads. */
        String root(String thread) {
            var t = thread;
            for (int i = 0; i < 64 && parents.containsKey(t); i++) {
                t = parents.get(t);
            }
            return t;
        }

        /**
         * A sub-agent's thread learned: its messages go to its root's inbox from now on, and what it said before it was
         * known (a child often speaks before its parent's spawn ends) follows there, in order. Reader thread only.
         */
        void adopt(AppServerEvents.Spawn spawn) {
            if (parents.containsKey(spawn.child()) || root(spawn.parent()).equals(spawn.child())) {
                return;
            }
            parents.put(spawn.child(), spawn.parent());
            var said = inboxes.remove(spawn.child());
            if (said != null) {
                inbox(root(spawn.child())).addAll(said);
            }
        }

        synchronized void send(JsonNode msg) throws IOException {
            out.write((JSON.writeValueAsString(msg) + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }

        JsonNode call(String method, JsonNode params) throws IOException {
            long id = ids.incrementAndGet();
            var answer = new CompletableFuture<JsonNode>();
            waiting.put(id, answer);
            var msg = JSON.createObjectNode().put("jsonrpc", "2.0").put("id", id).put("method", method);
            msg.set("params", params);
            send(msg);
            try {
                var reply = answer.get(ANSWER_SECONDS, TimeUnit.SECONDS);
                if (reply.has("error")) {
                    throw new IOException(method + ": " + reply.path("error").path("message").asText("failed"));
                }
                return reply.path("result");
            } catch (java.util.concurrent.TimeoutException e) {
                throw new IOException("Codex did not answer " + method);
            } catch (java.util.concurrent.ExecutionException e) {
                throw new IOException("Codex's app server ended");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted", e);
            } finally {
                waiting.remove(id);
            }
        }

        void reply(JsonNode request, String decision) {
            var msg = JSON.createObjectNode().put("jsonrpc", "2.0");
            msg.set("id", request);
            msg.putObject("result").put("decision", decision);
            try {
                send(msg);
            } catch (IOException e) {
                // the process went away; the turn learns it from its inbox
            }
        }
    }

    /** A turn in progress: where it runs and what waits for an answer. */
    private static final class Turn {
        final Path root;
        final String thread;
        volatile String id = "";
        final Predicate<Permissions.Call> allowed;
        final Map<String, JsonNode> asking = new LinkedHashMap<>(); // call → the request to answer
        final Map<String, String> inputs = new HashMap<>(); // call → its input, for "always allow"
        final Map<String, Map<String, String>> before = new HashMap<>(); // patch → each file's text before
        final Map<String, lotus.agent.scope.FolderSnapshot> commands = new HashMap<>(); // the folder before each
        final java.util.Set<String> shown = new java.util.HashSet<>(); // calls already on a card
        final java.util.Set<String> running = ConcurrentHashMap.newKeySet(); // sub-agents' threads at work
        final Map<String, String> childTurns = new ConcurrentHashMap<>(); // a sub-agent's thread → its turn
        final java.util.Set<String> described = new java.util.HashSet<>(); // sub-agents whose thread was read
        final java.util.Set<String> tasked = new java.util.HashSet<>(); // sub-agents whose task is known
        boolean ended; // the turn's own thread finished; its sub-agents still work

        Turn(Path root, String thread, Predicate<Permissions.Call> allowed) {
            this.root = root;
            this.thread = thread;
            this.allowed = allowed;
        }
    }

    /** Running {@code codex}'s app server. */
    public CodexServer(Codex codex) {
        this(codex, java.time.Duration.ofSeconds(30));
    }

    /**
     * Running {@code codex}'s app server; once a turn's own thread finished, a silence of {@code quiet} has the
     * sub-agents still counted as working asked whether they are ({@code thread/read}), so a child whose end never
     * comes cannot hold the run open.
     */
    CodexServer(Codex codex, java.time.Duration quiet) {
        this.codex = Objects.requireNonNull(codex, "codex");
        this.quiet = Objects.requireNonNull(quiet, "quiet");
    }

    /** The running process, started (and initialized) if there is none. */
    private Proc proc() throws IOException {
        synchronized (lock) {
            if (proc != null && proc.alive) {
                return proc;
            }
            threads.clear(); // a new process knows none of the old threads
            var p = new Proc(codex.appServer());
            Thread.ofVirtual().name("codex-app-server").start(() -> read(p));
            var init = JSON.createObjectNode();
            init.putObject("clientInfo").put("name", "lotuspad").put("title", "Lotuspad").put("version", "0.1");
            try {
                p.call("initialize", init);
                p.send(JSON.createObjectNode().put("jsonrpc", "2.0").put("method", "initialized"));
            } catch (IOException e) {
                p.process.destroy();
                throw e;
            }
            proc = p;
            return p;
        }
    }

    /** Whether the app server runs (started now if it was not): an older Codex without one is run per request. */
    public boolean start() {
        try {
            proc();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Routes each message of {@code p}: answers to their callers, the rest to their thread's inbox. */
    private static void read(Proc p) {
        try (var in = new BufferedReader(new InputStreamReader(p.process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                JsonNode msg;
                try {
                    msg = JSON.readTree(line);
                } catch (IOException e) {
                    continue; // not a message
                }
                if (!msg.has("method")) {
                    var answer = p.waiting.get(msg.path("id").asLong(-1));
                    if (answer != null) {
                        answer.complete(msg);
                    }
                    continue;
                }
                var thread = AppServerEvents.thread(msg);
                if (!thread.isEmpty()) {
                    p.inbox(p.root(thread)).add(msg);
                    AppServerEvents.spawned(msg).forEach(p::adopt);
                } else if (msg.has("id")) { // a request for no thread we know: refuse it
                    var error = JSON.createObjectNode().put("jsonrpc", "2.0");
                    error.set("id", msg.path("id"));
                    error.putObject("error").put("code", -32601).put("message", "not supported by Lotuspad");
                    p.send(error);
                }
            }
        } catch (IOException e) {
            // the process went away
        } finally {
            p.alive = false;
            p.waiting.values().forEach(f -> f.completeExceptionally(new IOException("ended")));
            p.inboxes.values().forEach(q -> q.add(ENDED));
        }
    }

    /** What Codex may do in {@code mode} without asking: the sandbox. */
    static String sandbox(Session.Mode mode) {
        return Codex.sandbox(mode);
    }

    /** When Codex asks in {@code mode}: Plan and Auto never (Plan is read-only), Ask and Edits before what leaves the sandbox. */
    static String approvals(Session.Mode mode) {
        return switch (mode) {
            case PLAN, AUTO -> "never";
            case ASK, ACCEPT_EDITS -> "untrusted";
        };
    }

    /** The turn's sandbox policy for {@code mode}: Auto may also reach the network. */
    private static ObjectNode sandboxPolicy(Session.Mode mode) {
        var p = JSON.createObjectNode();
        return switch (mode) {
            case PLAN, ASK -> p.put("type", "readOnly");
            case ACCEPT_EDITS -> p.put("type", "workspaceWrite").put("networkAccess", false);
            case AUTO -> p.put("type", "workspaceWrite").put("networkAccess", true);
        };
    }

    /**
     * Runs {@code request} in {@code session} on {@code root}, reporting through {@code emit} until the turn ends
     * ({@link AgentEvent.Finished}) or asks ({@link AgentEvent.Approval}); blocks meanwhile. A call {@code allowed}
     * accepts is let through without asking.
     *
     * @param model  the model, or {@code ""} (or {@link Codex#DEFAULT}) for Codex's own default
     * @param effort Codex's reasoning effort
     */
    public void run(Path root, String session, String request, Session.Mode mode, String model, String effort,
                    Predicate<Permissions.Call> allowed, Consumer<AgentEvent> emit) {
        var dir = root.toAbsolutePath().normalize();
        Turn turn;
        try {
            var p = proc();
            var thread = threads.get(session);
            if (thread == null) {
                var params = JSON.createObjectNode().put("cwd", dir.toString()).put("approvalPolicy", approvals(mode))
                        .put("sandbox", switch (mode) {
                            case PLAN, ASK -> "read-only";
                            case ACCEPT_EDITS, AUTO -> "workspace-write";
                        });
                if (!model.isBlank() && !model.equals(Codex.DEFAULT)) {
                    params.put("model", model);
                }
                thread = p.call("thread/start", params).path("thread").path("id").asText();
                if (thread.isEmpty()) {
                    throw new IOException("Codex started no thread");
                }
                threads.put(session, thread);
            }
            turn = new Turn(dir, thread, allowed);
            p.inbox(thread).clear(); // what an earlier, stopped turn left
            turns.put(session, turn);
            var params = JSON.createObjectNode().put("threadId", thread).put("cwd", dir.toString())
                    .put("approvalPolicy", approvals(mode)).put("effort", effort);
            params.set("sandboxPolicy", sandboxPolicy(mode));
            if (!model.isBlank() && !model.equals(Codex.DEFAULT)) {
                params.put("model", model);
            }
            var input = params.putArray("input");
            input.addObject().put("type", "text").put("text", request);
            for (var image : lotus.agent.Attachments.images(request)) { // pictures the request mentions
                var file = dir.resolve(image).normalize();
                if (file.startsWith(dir) && Files.isRegularFile(file)) {
                    input.addObject().put("type", "localImage").put("path", file.toString());
                }
            }
            turn.id = p.call("turn/start", params).path("turn").path("id").asText("");
        } catch (IOException e) {
            turns.remove(session);
            emit.accept(new AgentEvent.Finished(e.getMessage() != null && e.getMessage().contains("401")
                    ? "Codex is not signed in: use Sign in to Codex in Settings, or run codex login"
                    : "Codex: " + e.getMessage(), false));
            return;
        }
        pump(session, turn, emit);
    }

    /**
     * Answers the calls {@code session}'s turn asked about ({@code true}: let it run; {@code always}: and the
     * like of it for the rest of the session), then reports on as {@link #run} does.
     */
    public void answer(String session, Map<String, Boolean> allowed, Consumer<AgentEvent> emit) {
        var turn = turns.get(session);
        Proc p;
        synchronized (lock) {
            p = proc;
        }
        if (turn == null || p == null) {
            emit.accept(new AgentEvent.Finished("", false));
            return;
        }
        synchronized (turn) {
            for (var e : List.copyOf(turn.asking.entrySet())) {
                var yes = allowed.getOrDefault(e.getKey(), false);
                p.reply(e.getValue(), yes ? "accept" : "decline");
                turn.asking.remove(e.getKey());
            }
        }
        pump(session, turn, emit);
    }

    /** Interrupts {@code session}'s turn, if one is going; what it asked is cancelled. */
    public void stop(String session) {
        var turn = turns.get(session);
        Proc p;
        synchronized (lock) {
            p = proc;
        }
        if (turn == null || p == null || !p.alive) {
            return;
        }
        synchronized (turn) {
            turn.asking.values().forEach(r -> p.reply(r, "cancel"));
            turn.asking.clear();
        }
        var interrupts = new LinkedHashMap<String, String>();
        interrupts.put(turn.thread, turn.id);
        turn.childTurns.forEach((thread, id) -> {
            if (turn.running.contains(thread)) {
                interrupts.put(thread, id); // its sub-agents stop with it
            }
        });
        interrupts.forEach((thread, id) -> {
            var params = JSON.createObjectNode().put("threadId", thread).put("turnId", id);
            Thread.ofVirtual().start(() -> {
                try {
                    p.call("turn/interrupt", params);
                } catch (IOException e) {
                    // the turn ended meanwhile
                }
            });
        });
        p.inbox(turn.thread).add(JSON.createObjectNode().put("method", "lotus/stopped")
                .set("params", JSON.createObjectNode().put("threadId", turn.thread)));
    }

    /** Forgets {@code session}'s thread: its next request starts a new one. */
    public void forget(String session) {
        threads.remove(session);
        turns.remove(session);
    }

    /** Reads {@code turn}'s messages until it ends or waits for an answer. */
    private void pump(String session, Turn turn, Consumer<AgentEvent> emit) {
        Proc p;
        synchronized (lock) {
            p = proc;
        }
        var inbox = p.inbox(turn.thread);
        try {
            while (true) {
                var msg = turn.ended ? inbox.poll(quiet.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS) : inbox.take();
                if (msg == null) { // the turn's thread is done and its sub-agents are silent: ask if they still work
                    if (idle(p, session, turn, emit)) {
                        return;
                    }
                    continue;
                }
                var method = msg.path("method").asText();
                if (msg == ENDED) {
                    turns.remove(session);
                    emit.accept(new AgentEvent.Finished("Codex's app server ended", false));
                    return;
                }
                if (method.equals("lotus/stopped")) {
                    turns.remove(session);
                    emit.accept(new AgentEvent.Finished("", true));
                    return;
                }
                var from = AppServerEvents.thread(msg);
                var agent = from.isEmpty() || from.equals(turn.thread) ? "" : from; // a sub-agent's thread, or the turn's
                if (agent.isEmpty() && method.equals("turn/completed") && !turn.id.isEmpty()
                        && !msg.path("params").path("turn").path("id").asText(turn.id).equals(turn.id)) {
                    continue; // an earlier turn's end
                }
                if (!agent.isEmpty() && method.equals("turn/started")) { // a sub-agent set to work, maybe again
                    turn.childTurns.put(agent, msg.path("params").path("turn").path("id").asText(""));
                    if (handle(p, session, turn, "", new AppServerEvents.Agent(
                            AgentEvent.SubAgent.state(agent, lotus.agent.Session.AgentState.RUNNING)), emit)) {
                        return;
                    }
                }
                for (var e : AppServerEvents.read(msg, agent.isEmpty() ? turn.thread : agent)) {
                    if (handle(p, session, turn, agent, e, emit)) {
                        return;
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            emit.accept(new AgentEvent.Finished("", true));
        }
    }

    /**
     * Acts on one event of the turn's thread ({@code agent} empty) or of sub-agent {@code agent}'s, whose events are
     * reported as its own ({@link AgentEvent.Within}); {@code true} when the run ends here (finished, or waiting for
     * an answer).
     */
    private boolean handle(Proc p, String session, Turn turn, String agent, AppServerEvents.Event e,
                           Consumer<AgentEvent> emit) {
        Consumer<AgentEvent> out = agent.isEmpty() ? emit : event -> emit.accept(new AgentEvent.Within(agent, event));
        switch (e) {
            case AppServerEvents.Agent(var event) -> {
                if (event instanceof AgentEvent.ToolCall call) {
                    if (!turn.shown.add(call.call())) {
                        return false; // already on a card, from its approval
                    }
                    turn.inputs.put(call.call(), call.input());
                }
                out.accept(event);
                if (event instanceof AgentEvent.ToolResult result) {
                    var before = turn.commands.remove(result.call());
                    if (before != null) {
                        for (var f : before.since().files()) { // what the command changed
                            known.put(turn.root.resolve(f.path()).normalize(), f.after());
                            out.accept(f);
                        }
                    }
                }
                if (event instanceof AgentEvent.SubAgent sub) {
                    if (!sub.task().isEmpty()) {
                        turn.tasked.add(sub.id());
                    }
                    if (sub.state() == lotus.agent.Session.AgentState.RUNNING) {
                        turn.running.add(sub.id());
                        if (turn.described.add(sub.id())) {
                            describe(p, turn, sub.id(), emit);
                        }
                    } else {
                        turn.running.remove(sub.id());
                        return over(session, turn, emit);
                    }
                }
                return false;
            }
            case AppServerEvents.CommandStarted(var call) -> {
                turn.commands.put(call, lotus.agent.scope.FolderSnapshot.take(turn.root));
                return false;
            }
            case AppServerEvents.Patching(var call, var changes) -> {
                var texts = new HashMap<String, String>();
                for (var c : changes) {
                    var file = turn.root.resolve(c.path()).normalize();
                    texts.put(c.path(), c.kind() == CodexEvents.Kind.ADD ? ""
                            : known.computeIfAbsent(file, f -> Files.isRegularFile(f) ? Codex.read(f)
                            : Codex.committed(turn.root, relative(turn.root, f))));
                }
                turn.before.put(call, texts);
                if (turn.shown.add(call)) {
                    var input = patchInput(turn.root, changes);
                    turn.inputs.put(call, input);
                    var first = changes.isEmpty() ? "" : relative(turn.root, turn.root.resolve(changes.getFirst().path()));
                    out.accept(new AgentEvent.ToolCall(call, changes.size() == 1
                            && changes.getFirst().kind() == CodexEvents.Kind.ADD ? "write_file" : "edit_file", input, first));
                }
                return false;
            }
            case AppServerEvents.Changed(var call, var changes, var outcome) -> {
                if (turn.shown.add(call)) {
                    out.accept(new AgentEvent.ToolCall(call, "edit_file", patchInput(turn.root, changes), ""));
                }
                out.accept(new AgentEvent.ToolResult(call, switch (outcome) {
                    case DONE -> "Done";
                    case DENIED -> "The user said no.";
                    case FAILED -> "The patch did not apply";
                }, outcome));
                var texts = turn.before.getOrDefault(call, Map.of());
                if (outcome == AgentEvent.Outcome.DONE) {
                    for (var c : changes) {
                        var file = turn.root.resolve(c.path()).normalize();
                        var rel = relative(turn.root, file);
                        var before = texts.containsKey(c.path()) ? texts.get(c.path())
                                : c.kind() == CodexEvents.Kind.ADD ? "" : known.computeIfAbsent(file, f -> Codex.committed(turn.root, rel));
                        var after = c.kind() == CodexEvents.Kind.DELETE ? "" : Codex.read(file);
                        known.put(file, after);
                        out.accept(new AgentEvent.FileChanged(rel, before, after));
                    }
                }
                return false;
            }
            case AppServerEvents.Ask(var request, var call, var tool, var asked) -> {
                var input = tool.equals("edit_file") ? turn.inputs.getOrDefault(call, asked) : asked;
                if (turn.allowed.test(Permissions.Call.of(tool, input))) {
                    p.reply(request, "accept"); // the user's rules allow it
                    return false;
                }
                if (turn.shown.add(call)) {
                    turn.inputs.put(call, input);
                    out.accept(new AgentEvent.ToolCall(call, tool, input, Permissions.Call.of(tool, input).path()));
                }
                synchronized (turn) {
                    turn.asking.put(call, request);
                }
                emit.accept(new AgentEvent.Approval(session, List.of(call)));
                return true;
            }
            case AppServerEvents.Done() -> {
                if (!agent.isEmpty()) { // a sub-agent's turn: the run goes on
                    out.accept(new AgentEvent.Finished("", false));
                    turn.running.remove(agent);
                    return over(session, turn, emit);
                }
                turn.ended = true;
                return over(session, turn, emit);
            }
            case AppServerEvents.Failed(var message, var stopped) -> {
                var why = stopped ? "" : message.contains("401")
                        ? "Codex is not signed in: use Sign in to Codex in Settings, or run codex login" : message;
                if (!agent.isEmpty()) {
                    out.accept(new AgentEvent.Finished(why, stopped));
                    turn.running.remove(agent);
                    return over(session, turn, emit);
                }
                turns.remove(session);
                emit.accept(new AgentEvent.Finished(why, stopped));
                return true;
            }
        }
    }

    /**
     * Whether the run is over: the turn's own thread finished and none of its sub-agents still works (it waits for
     * them, so what they do is still seen, and a sub-agent's end never ends the run).
     */
    private boolean over(String session, Turn turn, Consumer<AgentEvent> emit) {
        if (!turn.ended || !turn.running.isEmpty()) {
            return false;
        }
        turns.remove(session);
        emit.accept(new AgentEvent.Finished("", false));
        return true;
    }

    /**
     * Asks each sub-agent counted as working whether its thread still is: one that is not (idle, unloaded, failed,
     * gone) is done; {@code true} when the run is over then.
     */
    private boolean idle(Proc p, String session, Turn turn, Consumer<AgentEvent> emit) {
        for (var agent : List.copyOf(turn.running)) {
            String status;
            try {
                status = p.call("thread/read", JSON.createObjectNode().put("threadId", agent).put("includeTurns", false))
                        .path("thread").path("status").path("type").asText("");
            } catch (IOException e) {
                status = "";
            }
            if (!status.equals("active")) {
                emit.accept(AgentEvent.SubAgent.state(agent, lotus.agent.Session.AgentState.DONE));
                turn.running.remove(agent);
            }
        }
        return over(session, turn, emit);
    }

    /** Reads sub-agent {@code agent}'s thread for its nickname, role and model (and its task when none was said). */
    private static void describe(Proc p, Turn turn, String agent, Consumer<AgentEvent> emit) {
        try {
            var thread = p.call("thread/read", JSON.createObjectNode().put("threadId", agent).put("includeTurns", false))
                    .path("thread");
            var d = AppServerEvents.described(thread, !turn.tasked.contains(agent));
            if (!(d.name() + d.role() + d.task() + d.model()).isEmpty()) {
                emit.accept(new AgentEvent.SubAgent(agent, d.name(), d.role(), d.task(), d.model(),
                        lotus.agent.Session.AgentState.RUNNING, ""));
            }
        } catch (IOException e) {
            // an older Codex, or the thread is gone: the agent keeps the name it has
        }
    }

    /** A patch's input for its card and the permission rules: its one file's path, or the files. */
    private static String patchInput(Path root, List<CodexEvents.Change> changes) {
        if (changes.size() == 1) {
            return CodexEvents.object("path", relative(root, root.resolve(changes.getFirst().path())));
        }
        return CodexEvents.object("files", String.join(", ", changes.stream()
                .map(c -> relative(root, root.resolve(c.path()))).toList()));
    }

    private static String relative(Path root, Path file) {
        var f = file.normalize();
        return f.startsWith(root) ? root.relativize(f).toString().replace('\\', '/') : f.toString();
    }

    /** Ends the process. */
    @Override
    public void close() {
        synchronized (lock) {
            if (proc != null) {
                proc.process.destroy();
                proc = null;
            }
        }
    }
}
