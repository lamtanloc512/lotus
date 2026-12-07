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
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import lotus.agent.Patience;
import lotus.core.Report;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Predicate;
import lotus.agent.AgentEvent;
import lotus.agent.Outgoing;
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
 * <p>A backend that goes wrong ends the turn instead of hanging it. A process that dies mid-turn ends it with a notice
 * saying so (and why, from its standard error); a silent one is shown as waiting and given up after
 * {@link Patience#limit()}; Stop interrupts the turn and, when Codex does not end it within {@link #STOP_GRACE}, ends
 * the app server (or, with other sessions running on it, forgets the thread). No wait on the backend is longer than
 * its limit and none holds a lock another call needs: Stop and the answers never wait for a process to start.
 *
 * <p>Engine (OOP): owns the process and a reader thread that routes its answers, notifications and requests;
 * thread-safe. A process that ends is started again by the next request, which resumes each session's thread
 * ({@code thread/resume}) and says so when Codex cannot.
 */
public final class CodexServer implements AutoCloseable {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final JsonNode ENDED = JSON.createObjectNode().put("method", "lotus/ended");

    /** An HTTP 401 standing as a status of its own, never inside a word, a number or a path. */
    private static final java.util.regex.Pattern UNAUTHORIZED = java.util.regex.Pattern.compile("(?<![\\w/\\\\.-])401(?![\\w/\\\\.-])");

    /**
     * Whether an error says Codex refused the account: a 401 status, not a 401 that a temporary folder's name or
     * another number happens to hold.
     */
    static boolean signedOut(String message) {
        return message != null && UNAUTHORIZED.matcher(message).find();
    }

    /** How long Codex has to answer a request such as {@code turn/start}. */
    static final Duration ANSWER = Duration.ofSeconds(60);

    /** How long an interrupted turn has to end before it is given up on. */
    public static final Duration STOP_GRACE = Duration.ofSeconds(5);

    /** How long the questions that only describe sub-agents are waited for. */
    private static final Duration QUICK = Duration.ofSeconds(3);

    private final Codex codex;
    private final Duration quiet;
    private final Patience patience;
    private final Duration answerLimit;
    private final Duration grace;
    private final Object startLock = new Object();
    private volatile Proc proc;

    private final Map<String, String> threads = new ConcurrentHashMap<>(); // session → thread, kept across processes
    private final Map<String, Turn> turns = new ConcurrentHashMap<>(); // session → its running turn
    /** How many files' last texts are kept: the files a long session edited lately. */
    static final int KNOWN = 256;

    private final Map<Path, String> known = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<Path, String>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Path, String> eldest) {
                    return size() > KNOWN;
                }
            }); // the last text of each file seen lately

    /** One running process. */
    private static final class Proc {
        final Process process;
        final OutputStream out;
        final AtomicLong ids = new AtomicLong();
        final Map<Long, CompletableFuture<JsonNode>> waiting = new ConcurrentHashMap<>();
        final Map<String, LinkedBlockingQueue<JsonNode>> inboxes = new ConcurrentHashMap<>(); // by thread
        final Map<String, String> parents = new ConcurrentHashMap<>(); // a sub-agent's thread → the thread that started it
        final java.util.Set<String> busy = ConcurrentHashMap.newKeySet(); // threads with a turn in progress
        volatile boolean limitsRead; // the account's limits were asked for
        final java.util.Set<String> loaded = ConcurrentHashMap.newKeySet(); // threads this process knows
        final Map<String, Boolean> trust = new ConcurrentHashMap<>(); // whether each loaded thread loads its project's own files
        final StringBuilder err = new StringBuilder(); // the end of its standard error
        volatile boolean alive = true;
        volatile Thread errReader; // what keeps err, ended when the process's standard error closes

        Proc(Process process) {
            this.process = process;
            this.out = process.getOutputStream();
        }

        /** Whether it can take a request: its reader has not seen it end, and it was not ended meanwhile. */
        boolean running() {
            return alive && process.isAlive();
        }

        /**
         * Whether the process ended, waiting up to {@code grace} for it: a write that failed because it closed its input
         * as it died fails before its reader sees the end.
         */
        boolean ended(Duration grace) {
            if (!alive) {
                return true;
            }
            try {
                return process.waitFor(grace.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return !process.isAlive();
            }
        }

        /** Why the process ended, for a notice: {@code stopped unexpectedly (exit 1: the last line it said)}. */
        String endedWhy() {
            try {
                process.waitFor(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            var exit = process.isAlive() ? "" : "exit " + process.exitValue();
            var reader = errReader;
            if (!process.isAlive() && reader != null) {
                try {
                    reader.join(java.time.Duration.ofMillis(500)); // what it said last may still be on its way
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            String last;
            synchronized (err) {
                last = err.toString().lines().filter(l -> !l.isBlank()).reduce((a, b) -> b).orElse("").strip();
            }
            if (last.length() > 200) {
                last = last.substring(0, 200) + "…";
            }
            var detail = String.join(": ", java.util.stream.Stream.of(exit, last).filter(x -> !x.isEmpty()).toList());
            return "Codex's app server stopped unexpectedly" + (detail.isEmpty() ? "" : " (" + detail + ")");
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
         * Whether {@code thread} may be shown as a sub-agent of {@code of}: never {@code of} or a thread above it (a
         * child's activity names its parent too), and a thread whose parent is known only when it descends from
         * {@code of} (a child's message to a sibling names the sibling).
         */
        boolean under(String thread, String of) {
            var t = of;
            for (int i = 0; i < 64 && !t.isEmpty(); i++) {
                if (t.equals(thread)) {
                    return false;
                }
                t = parents.getOrDefault(t, "");
            }
            if (!parents.containsKey(thread)) {
                return true;
            }
            t = thread;
            for (int i = 0; i < 64 && parents.containsKey(t); i++) {
                t = parents.get(t);
                if (t.equals(of)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * A sub-agent's thread learned: its messages go to its root's inbox from now on, and what it said before it was
         * known (a child often speaks before its parent's spawn ends) follows there, in order. A session's own thread
         * is never adopted: a child that speaks of the thread that started it does not make that thread its child.
         * Reader thread only.
         */
        void adopt(AppServerEvents.Spawn spawn) {
            if (loaded.contains(spawn.child()) || parents.containsKey(spawn.child())
                    || root(spawn.parent()).equals(spawn.child())) {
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

        /** {@link #call(String, JsonNode, Duration, BooleanSupplier)} with the usual limit, which nothing cancels. */
        JsonNode call(String method, JsonNode params) throws IOException {
            return call(method, params, ANSWER, () -> false);
        }

        /**
         * Asks {@code method} and waits for the answer: at most {@code limit}, and no longer once the process is gone
         * or {@code cancelled} says so ({@link Stopped}).
         */
        JsonNode call(String method, JsonNode params, Duration limit, BooleanSupplier cancelled) throws IOException {
            long id = ids.incrementAndGet();
            var answer = new CompletableFuture<JsonNode>();
            waiting.put(id, answer);
            try {
                if (!alive) { // the reader finished before the call was filed: nobody would complete it
                    throw new IOException("Codex's app server ended");
                }
                var msg = JSON.createObjectNode().put("jsonrpc", "2.0").put("id", id).put("method", method);
                msg.set("params", params);
                send(msg);
                long deadline = System.nanoTime() + limit.toNanos();
                while (true) {
                    try {
                        var reply = answer.get(100, TimeUnit.MILLISECONDS);
                        if (reply.has("error")) {
                            throw new IOException(method + ": " + reply.path("error").path("message").asText("failed"));
                        }
                        return reply.path("result");
                    } catch (java.util.concurrent.TimeoutException e) {
                        if (cancelled.getAsBoolean()) {
                            throw new Stopped();
                        }
                        if (System.nanoTime() - deadline > 0) {
                            throw new IOException("Codex did not answer " + method + " within " + Math.max(1, limit.toSeconds()) + " s");
                        }
                    }
                }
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

    /** The user stopped the turn while a call was waited for. */
    private static final class Stopped extends IOException {
        private static final long serialVersionUID = 1L;

        Stopped() {
            super("stopped");
        }
    }

    /** A turn in progress: where it runs and what waits for an answer. */
    private static final class Turn {
        final Path root;
        volatile String thread = "";
        volatile Proc proc;
        volatile boolean stopped;
        volatile String id = "";
        final Predicate<Permissions.Call> allowed;
        final Map<String, JsonNode> asking = new LinkedHashMap<>(); // call → the request to answer
        final Map<String, String> inputs = new HashMap<>(); // call → its input, for "always allow"
        final Map<String, Map<String, String>> before = new HashMap<>(); // patch → each file's text before
        final Map<String, lotus.agent.scope.FolderSnapshot> commands = new HashMap<>(); // the folder before each
        final java.util.Set<String> shown = new java.util.HashSet<>(); // calls already on a card
        final java.util.Set<String> pending = new java.util.LinkedHashSet<>(); // reported calls awaiting results
        final java.util.Set<String> running = ConcurrentHashMap.newKeySet(); // sub-agents' threads at work
        final Map<String, String> childTurns = new ConcurrentHashMap<>(); // a sub-agent's thread → its turn
        final java.util.Set<String> described = new java.util.HashSet<>(); // sub-agents whose thread was read
        final java.util.Set<String> tasked = new java.util.HashSet<>(); // sub-agents whose task is known
        final java.util.Set<String> steers = ConcurrentHashMap.newKeySet(); // steers taken, not yet in the thread
        boolean ended; // the turn's own thread finished; its sub-agents still work

        Turn(Path root, Predicate<Permissions.Call> allowed) {
            this.root = root;
            this.allowed = allowed;
        }
    }

    /** Running {@code codex}'s app server. */
    public CodexServer(Codex codex) {
        this(codex, Duration.ofSeconds(30));
    }

    /**
     * Running {@code codex}'s app server; once a turn's own thread finished, a silence of {@code quiet} has the
     * sub-agents still counted as working asked whether they are ({@code thread/read}), so a child whose end never
     * comes cannot hold the run open.
     */
    CodexServer(Codex codex, Duration quiet) {
        this(codex, quiet, Patience.DEFAULT, ANSWER, STOP_GRACE);
    }

    /**
     * As above, with {@code patience} for a silent backend, {@code answer} for each request it must answer, and
     * {@code grace} for an interrupted turn to end.
     */
    CodexServer(Codex codex, Duration quiet, Patience patience, Duration answer, Duration grace) {
        this.codex = Objects.requireNonNull(codex, "codex");
        this.quiet = Objects.requireNonNull(quiet, "quiet");
        this.patience = Objects.requireNonNull(patience, "patience");
        this.answerLimit = Objects.requireNonNull(answer, "answer");
        this.grace = Objects.requireNonNull(grace, "grace");
    }

    /**
     * The running process, started (and initialized) if there is none. Only a start waits on the lock, so a call that
     * only needs the running process (Stop, an answer) never waits for one.
     */
    private Proc proc() throws IOException {
        return proc(() -> false);
    }

    /** {@link #proc()}, giving up on a process still starting once {@code cancelled} says so ({@link Stopped}). */
    private Proc proc(BooleanSupplier cancelled) throws IOException {
        var running = proc;
        if (running != null && running.running()) {
            return running;
        }
        synchronized (startLock) {
            running = proc;
            if (running != null && running.running()) {
                return running;
            }
            var p = new Proc(codex.appServer());
            Thread.ofPlatform().daemon().name("codex-app-server").start(() -> read(p)); // a blocked pipe read never holds a carrier of the virtual threads
            p.errReader = Thread.ofPlatform().daemon().name("codex-app-server-err").start(() -> errors(p));
            var init = JSON.createObjectNode();
            init.putObject("clientInfo").put("name", "lotuspad").put("title", "Lotuspad").put("version", "0.1");
            try {
                p.call("initialize", init, answerLimit, cancelled);
                p.send(JSON.createObjectNode().put("jsonrpc", "2.0").put("method", "initialized"));
            } catch (Stopped e) {
                p.process.destroyForcibly();
                throw e;
            } catch (IOException e) {
                var why = p.ended(Duration.ofMillis(500)) ? p.endedWhy() : e.getMessage();
                p.process.destroyForcibly();
                throw new IOException(why, e);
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

    /** Keeps the end of {@code p}'s standard error, to say why it ended. */
    private static void errors(Proc p) {
        try (var in = new BufferedReader(new InputStreamReader(p.process.getErrorStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                synchronized (p.err) {
                    p.err.append(line).append('\n');
                    if (p.err.length() > 2_000) {
                        p.err.delete(0, p.err.length() - 2_000);
                    }
                }
            }
        } catch (IOException e) {
            // the process went away
        }
    }

    /**
     * Routes each message of {@code p}: answers to their callers, the rest to their thread's inbox. A message that
     * cannot be read is skipped; a reader that fails otherwise ends the process, so no turn waits for a dead reader.
     */
    private static void read(Proc p) {
        try (var in = new BufferedReader(new InputStreamReader(p.process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                try {
                    route(p, line);
                } catch (IOException e) {
                    throw e;
                } catch (RuntimeException e) {
                    Report.line("Codex's app server: a message could not be handled: " + e);
                }
            }
        } catch (IOException e) {
            // the process went away
        } catch (Throwable e) {
            Report.line("Codex's app server reader died: " + e);
            p.process.destroyForcibly();
        } finally {
            p.alive = false;
            p.waiting.values().forEach(f -> f.completeExceptionally(new IOException("ended")));
            p.inboxes.values().forEach(q -> q.add(ENDED));
        }
    }

    private static void route(Proc p, String line) throws IOException {
        JsonNode msg;
        try {
            msg = JSON.readTree(line);
        } catch (IOException e) {
            return; // not a message
        }
        if (msg == null) {
            return;
        }
        if (!msg.has("method")) {
            var answer = p.waiting.get(msg.path("id").asLong(-1));
            if (answer != null) {
                answer.complete(msg);
            }
            return;
        }
        var thread = AppServerEvents.thread(msg);
        var method = msg.path("method").asText();
        if (!thread.isEmpty()) {
            if (method.equals("turn/started")) {
                p.busy.add(thread);
            } else if (method.equals("turn/completed")) {
                p.busy.remove(thread);
            }
            p.inbox(p.root(thread)).add(msg);
            AppServerEvents.spawned(msg).forEach(p::adopt);
        } else if (method.equals("account/rateLimits/updated")) { // the account's: a turn that runs reports it
            for (var busy : List.copyOf(p.busy)) {
                p.inbox(p.root(busy)).add(msg);
            }
        } else if (msg.has("id")) { // a request for no thread we know: refuse it
            var error = JSON.createObjectNode().put("jsonrpc", "2.0");
            error.set("id", msg.path("id"));
            error.putObject("error").put("code", -32601).put("message", "not supported by Lotuspad");
            p.send(error);
        }
    }

    /**
     * Tells {@code emit} the account's usage limits as Codex reads them ({@code account/rateLimits/read}), once a
     * process, so they show before a turn's own updates come; nothing when Codex does not answer in a few seconds or
     * has none.
     */
    private static void limits(Proc p, Consumer<AgentEvent> emit) {
        if (p.limitsRead) {
            return;
        }
        p.limitsRead = true;
        try {
            var answer = p.call("account/rateLimits/read", JSON.createObjectNode().put("excludeResetCreditDetails", true),
                    Duration.ofSeconds(5), () -> false);
            for (var e : AppServerEvents.limits(answer.path("rateLimits"))) {
                if (e instanceof AppServerEvents.Agent(var event)) {
                    emit.accept(event);
                }
            }
        } catch (IOException | RuntimeException e) {
            // an older Codex, or one signed in with an API key: no limits to show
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

    /**
     * The turn's sandbox policy for {@code mode}: Auto may also reach the network, and a mode that writes may write
     * {@code roots} too, the folders Codex's settings name ({@link Codex#writableRoots}), which a turn's policy would
     * otherwise drop.
     */
    static ObjectNode sandboxPolicy(Session.Mode mode, List<String> roots) {
        var p = JSON.createObjectNode();
        return switch (mode) {
            case PLAN, ASK -> p.put("type", "readOnly");
            case ACCEPT_EDITS, AUTO -> {
                p.put("type", "workspaceWrite").put("networkAccess", mode == Session.Mode.AUTO);
                var array = p.putArray("writableRoots");
                roots.forEach(array::add);
                yield p;
            }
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
    public void run(Path root, String session, Outgoing out, Session.Mode mode, String model, String effort,
                    Predicate<Permissions.Call> allowed, Consumer<AgentEvent> emit) {
        run(root, session, out, mode, model, effort, allowed, emit, true);
    }

    /**
     * {@link #run} unless the app server cannot be started (an older Codex has none): then nothing is reported and
     * the result is {@code false}, so the caller can run Codex another way. Stop reaches the turn even while the
     * process is still starting.
     */
    public boolean runIfAvailable(Path root, String session, Outgoing out, Session.Mode mode, String model,
                                  String effort, Predicate<Permissions.Call> allowed, Consumer<AgentEvent> emit) {
        return run(root, session, out, mode, model, effort, allowed, emit, false);
    }

    private boolean run(Path root, String session, Outgoing out, Session.Mode mode, String model, String effort,
                        Predicate<Permissions.Call> allowed, Consumer<AgentEvent> emit, boolean reportStart) {
        var dir = root.toAbsolutePath().normalize();
        out.resumes(Codex.NAME, Optional.ofNullable(threads.get(session)))
                .ifPresentOrElse(t -> threads.put(session, t), () -> threads.remove(session));
        var had = threads.get(session);
        var turn = new Turn(dir, allowed);
        turns.put(session, turn); // from here on Stop reaches it, even while its thread is being made
        try {
            Proc p;
            String thread;
            for (int attempt = 0; ; attempt++) {
                try {
                    p = proc(() -> turn.stopped);
                } catch (IOException e) {
                    if (!reportStart && !(e instanceof Stopped)) {
                        turns.remove(session, turn);
                        return false;
                    }
                    throw e;
                }
                turn.proc = p;
                thread = open(p, turn, session, dir, mode, model, !out.replay().isEmpty(), emit);
                if (attempt > 0 || !stillBusy(p, turn, thread)) {
                    break;
                }
                abandon(session, p, thread); // an interrupted turn Codex never ended: a new process or thread
            }
            turn.thread = thread;
            if (!thread.equals(had)) {
                emit.accept(new AgentEvent.Backend(Codex.NAME, thread)); // the conversation Codex knows the session by
            }
            var request = thread.equals(had) ? out.request() : out.text(); // a new thread is told what came before
            limits(p, emit);
            p.inbox(thread).clear(); // what an earlier, stopped turn left
            var params = JSON.createObjectNode().put("threadId", thread).put("cwd", dir.toString())
                    .put("approvalPolicy", approvals(mode)).put("effort", effort);
            params.set("sandboxPolicy", sandboxPolicy(mode, Codex.writableRoots()));
            if (!model.isBlank() && !model.equals(Codex.DEFAULT)) {
                params.put("model", model);
            }
            var input = params.putArray("input");
            input.addObject().put("type", "text").put("text", request);
            for (var image : lotus.agent.Attachments.images(request)) { // pictures the request mentions
                lotus.agent.Attachments.picture(dir, image).ifPresent(file ->
                        input.addObject().put("type", "localImage").put("path", file.toString()));
            }
            p.busy.add(thread);
            try {
                turn.id = p.call("turn/start", params, answerLimit, () -> turn.stopped).path("turn").path("id")
                        .asText("");
            } catch (IOException e) {
                p.busy.remove(thread);
                throw e;
            }
        } catch (Stopped e) {
            turns.remove(session, turn);
            emit.accept(new AgentEvent.Finished("", true));
            return true;
        } catch (IOException e) {
            turns.remove(session, turn);
            emit.accept(new AgentEvent.Finished(signedOut(e.getMessage())
                    ? "Codex is not signed in: use Sign in to Codex in Settings, or run codex login"
                    : "Codex: " + e.getMessage(), false));
            return true;
        }
        pump(session, turn, emit);
        return true;
    }

    /** Whether {@code thread} still has a turn Codex was asked to interrupt: waited for a little, as long as the grace. */
    private boolean stillBusy(Proc p, Turn turn, String thread) throws IOException {
        long deadline = System.nanoTime() + grace.toNanos();
        while (p.alive && p.busy.contains(thread)) {
            if (turn.stopped) {
                throw new Stopped();
            }
            if (System.nanoTime() - deadline > 0) {
                return true;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted", e);
            }
        }
        return false;
    }


    /** Where each session reaches Lotuspad's crew ({@link lotus.agent.CrewServer#url}); nowhere by default. */
    private volatile java.util.function.Function<String, java.util.Optional<String>> crewAt =
            s -> java.util.Optional.empty();

    /** Gives each session's runs Lotuspad's crew, at the address {@code at} names for it. */
    public void crew(java.util.function.Function<String, java.util.Optional<String>> at) {
        crewAt = java.util.Objects.requireNonNull(at, "at");
    }

    /**
     * {@code session}'s thread on {@code p}: the one it had, resumed when this process does not know it (the
     * process was started again), or a new one; a thread Codex cannot resume is replaced and the session told.
     */
    private String open(Proc p, Turn turn, String session, Path dir, Session.Mode mode, String model,
                        boolean replayed, Consumer<AgentEvent> emit) throws IOException {
        var thread = threads.get(session);
        String lost = null;
        var params = JSON.createObjectNode().put("cwd", dir.toString()).put("approvalPolicy", approvals(mode))
                .put("sandbox", switch (mode) {
                    case PLAN, ASK -> "read-only";
                    case ACCEPT_EDITS, AUTO -> "workspace-write";
                });
        if (lotus.agent.UiBlocks.on()) {
            params.put("developerInstructions", lotus.agent.UiBlocks.INSTRUCTIONS);
        }
        if (!model.isBlank() && !model.equals(Codex.DEFAULT)) {
            params.put("model", model);
        }
        var config = params.putObject("config");
        crewAt.apply(session).ifPresent(url -> config
                .put("mcp_servers." + lotus.agent.CrewServer.NAME + ".url", url)
                .put("mcp_servers." + lotus.agent.CrewServer.NAME + ".default_tools_approval_mode", "approve"));
        var project = codex.trusts(dir).orElse(false);
        var projects = config.putObject("projects"); // decided here, so Codex never records a trust of its own
        Codex.levels(dir, project).forEach((folder, level) -> projects.putObject(folder).put("trust_level", level));
        if (thread != null && p.loaded.contains(thread) && !Boolean.valueOf(project).equals(p.trust.get(thread))) {
            unload(p, turn, thread); // opened under another decision: loaded again under this one
        }
        if (thread != null && !p.loaded.contains(thread)) {
            try {
                p.call("thread/resume", params.deepCopy().put("threadId", thread), answerLimit, () -> turn.stopped);
                p.loaded.add(thread);
                p.trust.put(thread, project);
            } catch (Stopped e) {
                throw e;
            } catch (IOException e) {
                if (!p.alive) {
                    throw e;
                }
                lost = e.getMessage();
                thread = null;
                threads.remove(session);
            }
        }
        if (thread == null) {
            thread = p.call("thread/start", params, answerLimit, () -> turn.stopped).path("thread").path("id").asText();
            if (thread.isEmpty()) {
                throw new IOException("Codex started no thread");
            }
            threads.put(session, thread);
            p.loaded.add(thread);
            p.trust.put(thread, project);
            if (lost != null) {
                emit.accept(new AgentEvent.Note("Codex could not pick the earlier conversation up again (" + lost
                        + "), so this request starts a new thread" + (replayed ? ", told what was said so far."
                        : ": Codex does not remember what came before.")));
            }
        }
        return thread;
    }

    /**
     * Lets {@code p} let go of {@code thread}, so the next resume loads it again with the settings it is given; a
     * Codex that cannot is left as it is, and the thread keeps its settings until the process is started again.
     */
    private void unload(Proc p, Turn turn, String thread) throws IOException {
        try {
            p.call("thread/unsubscribe", JSON.createObjectNode().put("threadId", thread), answerLimit,
                    () -> turn.stopped);
            p.loaded.remove(thread);
            p.trust.remove(thread);
        } catch (Stopped e) {
            throw e;
        } catch (IOException e) {
            if (!p.alive) {
                throw e;
            }
        }
    }

    /**
     * Answers the calls {@code session}'s turn asked about ({@code true}: let it run; {@code always}: and the
     * like of it for the rest of the session), then reports on as {@link #run} does.
     */
    public void answer(String session, Map<String, Boolean> allowed, Consumer<AgentEvent> emit) {
        var turn = turns.get(session);
        var p = turn == null ? null : turn.proc;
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

    /**
     * Interrupts {@code session}'s turn, if one is going; what it asked is cancelled. The turn the caller waits in
     * ends at once. When Codex has not ended its own turn after {@link #STOP_GRACE}, the app server is ended if no
     * other session works on it, else the session's thread is forgotten, so the next request is never held up by it.
     */
    public void stop(String session) {
        var turn = turns.get(session);
        if (turn == null) {
            return;
        }
        turn.stopped = true;
        var p = turn.proc;
        var thread = turn.thread;
        if (p == null || !p.alive || thread.isEmpty()) {
            return; // the call or the pump waiting sees `stopped`
        }
        synchronized (turn) {
            turn.asking.values().forEach(r -> p.reply(r, "cancel"));
            turn.asking.clear();
        }
        var interrupts = new LinkedHashMap<String, String>();
        interrupts.put(thread, turn.id);
        turn.childTurns.forEach((child, id) -> {
            if (turn.running.contains(child)) {
                interrupts.put(child, id); // its sub-agents stop with it
            }
        });
        interrupts.forEach((target, id) -> {
            var params = JSON.createObjectNode().put("threadId", target).put("turnId", id);
            Thread.ofVirtual().start(() -> {
                try {
                    p.call("turn/interrupt", params, grace, () -> false);
                } catch (IOException e) {
                    // the turn ended meanwhile, or Codex ignores the interrupt: the watchdog below deals with that
                }
            });
        });
        p.inbox(thread).add(JSON.createObjectNode().put("method", "lotus/stopped")
                .set("params", JSON.createObjectNode().put("threadId", thread)));
        watch(session, turn, p, thread);
    }

    /**
     * Gives up on the turn Codex does not end on {@code thread}: the process is ended when nothing else works on it,
     * else the session's thread is forgotten.
     */
    private void abandon(String session, Proc p, String thread) {
        boolean alone = p.busy.stream().allMatch(t -> p.root(t).equals(thread));
        if (alone) {
            Report.line("Codex did not end an interrupted turn in " + Math.max(1, grace.toSeconds()) + " s: ending its app server");
            p.process.destroyForcibly();
            try {
                p.process.waitFor(2, TimeUnit.SECONDS); // gone before the next request looks for a process
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            p.alive = false;
        } else {
            Report.line("Codex did not end an interrupted turn in " + Math.max(1, grace.toSeconds()) + " s: forgetting its thread");
            threads.remove(session, thread);
            p.busy.remove(thread);
        }
    }

    /** After the grace, ends {@code thread}'s turn if Codex still runs it and no later turn took the session. */
    private void watch(String session, Turn turn, Proc p, String thread) {
        Thread.ofVirtual().name("codex-stop-watchdog").start(() -> {
            try {
                Thread.sleep(grace);
            } catch (InterruptedException e) {
                return;
            }
            var now = turns.get(session);
            if (p.alive && p.busy.contains(thread) && (now == null || now == turn)) {
                turns.remove(session, turn);
                abandon(session, p, thread);
            }
        });
    }

    /**
     * Sends {@code text} into {@code session}'s running turn as steer {@code id} ({@code turn/steer}, with {@code id}
     * as its client message id): the model reads it at its next step, and the turn reports {@link AgentEvent.Steered}
     * once Codex puts it into the thread (a {@code userMessage} item carrying that id). {@code false} when there is no
     * turn to steer or Codex refuses: the turn ended, it is a review or compact turn, or another turn runs on the
     * thread. A turn still starting is waited for, as long as Codex has to answer a request.
     */
    public boolean steer(String session, String id, String text) {
        var turn = turns.get(session);
        long deadline = System.nanoTime() + answerLimit.toNanos();
        while (turn != null && turn.id.isEmpty() && !turn.stopped && turns.get(session) == turn) {
            if (System.nanoTime() - deadline > 0) {
                return false;
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        if (turn == null || turn.stopped || turns.get(session) != turn || turn.proc == null) {
            return false;
        }
        var params = JSON.createObjectNode().put("threadId", turn.thread).put("expectedTurnId", turn.id)
                .put("clientUserMessageId", id);
        params.putArray("input").addObject().put("type", "text").put("text", text);
        turn.steers.add(id); // before the call: the item can come before the answer
        try {
            turn.proc.call("turn/steer", params, answerLimit, () -> turn.stopped);
            return true;
        } catch (IOException e) {
            turn.steers.remove(id);
            return false;
        }
    }

    /** Forgets {@code session}'s thread: its next request starts a new one. */
    public void forget(String session) {
        threads.remove(session);
        turns.remove(session);
    }

    /** Reads {@code turn}'s messages until it ends or waits for an answer. */
    private void pump(String session, Turn turn, Consumer<AgentEvent> out) {
        var p = turn.proc;
        var inbox = p.inbox(turn.thread);
        Consumer<AgentEvent> emit = event -> {
            switch (event) {
                case AgentEvent.ToolCall call -> turn.pending.add(call.call());
                case AgentEvent.ToolResult result -> turn.pending.remove(result.call());
                default -> { }
            }
            out.accept(event);
        };
        long heard = System.nanoTime(); // the last message
        long asked = heard; // the last look at the sub-agents
        boolean shown = false;
        try {
            while (true) {
                var wait = turn.ended ? Duration.ofMillis(Math.min(patience.tick().toMillis(), quiet.toMillis()))
                        : patience.tick();
                var msg = inbox.poll(wait.toMillis(), TimeUnit.MILLISECONDS);
                long now = System.nanoTime();
                if (turn.stopped) {
                    turns.remove(session, turn);
                    for (var call : List.copyOf(turn.pending)) {
                        emit.accept(new AgentEvent.ToolResult(call, "Stopped", AgentEvent.Outcome.DENIED));
                    }
                    emit.accept(new AgentEvent.Finished("", true));
                    return;
                }
                if (msg == null && !p.alive) {
                    msg = ENDED; // the reader's mark may have gone to an inbox made after it ended
                }
                if (msg == null) {
                    var silent = Duration.ofNanos(now - heard);
                    if (turn.ended && Duration.ofNanos(now - Math.max(heard, asked)).compareTo(quiet) >= 0) {
                        asked = now; // the turn's thread is done and its sub-agents are silent: ask if they still work
                        if (idle(p, session, turn, emit)) {
                            return;
                        }
                    }
                    switch (patience.judge(silent)) {
                        case FINE -> {
                        }
                        case WAITING -> {
                            emit.accept(new AgentEvent.Status(Patience.waiting("Codex", silent)));
                            shown = true;
                        }
                        case GIVE_UP -> {
                            if (shown) {
                                emit.accept(new AgentEvent.Status(""));
                            }
                            emit.accept(new AgentEvent.Finished(patience.gaveUp("Codex"), false));
                            abandonInterrupted(session, turn, p);
                            return;
                        }
                    }
                    continue;
                }
                heard = now;
                if (shown) {
                    emit.accept(new AgentEvent.Status(""));
                    shown = false;
                }
                var method = msg.path("method").asText();
                if (msg == ENDED) {
                    turns.remove(session, turn);
                    emit.accept(turn.stopped ? new AgentEvent.Finished("", true) : new AgentEvent.Finished(
                            p.endedWhy() + ". Send your request again to carry on.", false));
                    return;
                }
                if (method.equals("lotus/stopped")) {
                    continue; // a wake-up left by an earlier turn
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

    /** A turn given up for its silence: Codex is asked to stop it, and if it still runs later, it is abandoned. */
    private void abandonInterrupted(String session, Turn turn, Proc p) {
        turn.stopped = true;
        turns.remove(session, turn);
        if (!p.alive || turn.thread.isEmpty()) {
            return;
        }
        var thread = turn.thread;
        var params = JSON.createObjectNode().put("threadId", thread).put("turnId", turn.id);
        Thread.ofVirtual().start(() -> {
            try {
                p.call("turn/interrupt", params, grace, () -> false);
            } catch (IOException e) {
                // a process that does not answer is ended below
            }
            try {
                Thread.sleep(grace);
            } catch (InterruptedException e) {
                return;
            }
            var now = turns.get(session);
            if (p.alive && p.busy.contains(thread) && now == null) {
                abandon(session, p, thread);
            }
        });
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
                if (event instanceof AgentEvent.SubAgent sub && !p.under(sub.id(), agent.isEmpty() ? turn.thread : agent)) {
                    return false;
                }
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
            case AppServerEvents.Input(var client) -> {
                if (agent.isEmpty() && turn.steers.remove(client)) {
                    emit.accept(new AgentEvent.Steered(client));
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
                var why = stopped ? "" : signedOut(message)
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
     * gone) is done; {@code true} when the run is over then. An answer that does not come leaves it as it was.
     */
    private boolean idle(Proc p, String session, Turn turn, Consumer<AgentEvent> emit) {
        for (var agent : List.copyOf(turn.running)) {
            String status;
            try {
                status = p.call("thread/read", JSON.createObjectNode().put("threadId", agent).put("includeTurns", false),
                        quick(), () -> turn.stopped).path("thread").path("status").path("type").asText("");
            } catch (IOException e) {
                if (!p.alive || turn.stopped) {
                    continue;
                }
                status = "";
            }
            if (!status.equals("active")) {
                emit.accept(AgentEvent.SubAgent.state(agent, lotus.agent.Session.AgentState.DONE));
                turn.running.remove(agent);
            }
        }
        return over(session, turn, emit);
    }

    private Duration quick() {
        return answerLimit.compareTo(QUICK) < 0 ? answerLimit : QUICK;
    }

    /**
     * Reads sub-agent {@code agent}'s thread for its nickname, role and model (and its task when none was said). It
     * waits a few seconds at most and gives way to Stop at once.
     */
    private void describe(Proc p, Turn turn, String agent, Consumer<AgentEvent> emit) {
        try {
            var thread = p.call("thread/read", JSON.createObjectNode().put("threadId", agent).put("includeTurns", false),
                    quick(), () -> turn.stopped).path("thread");
            var d = AppServerEvents.described(thread, !turn.tasked.contains(agent));
            if (!(d.name() + d.role() + d.task() + d.model()).isEmpty()) {
                emit.accept(new AgentEvent.SubAgent(agent, d.name(), d.role(), d.task(), d.model(),
                        lotus.agent.Session.AgentState.RUNNING, ""));
            }
        } catch (IOException e) {
            // an older Codex, or the thread is gone, or it is slow: the agent keeps the name it has
        }
    }

    /** A patch's input for its card, including the file paths used by permission rules. */
    private static String patchInput(Path root, List<CodexEvents.Change> changes) {
        var input = JSON.createObjectNode();
        if (changes.size() == 1) {
            input.put("path", relative(root, root.resolve(changes.getFirst().path())));
        } else {
            input.put("files", String.join(", ", changes.stream()
                    .map(c -> relative(root, root.resolve(c.path()))).toList()));
        }
        if (!changes.isEmpty() && changes.stream().allMatch(c -> c.diff().isPresent())) {
            var patches = input.putArray("patches");
            for (var change : changes) {
                patches.addObject().put("kind", change.kind().name().toLowerCase(java.util.Locale.ROOT))
                        .put("diff", change.diff().orElseThrow());
            }
        }
        return input.toString();
    }

    private static String relative(Path root, Path file) {
        var f = file.normalize();
        return f.startsWith(root) ? root.relativize(f).toString().replace('\\', '/') : f.toString();
    }

    /** Ends the process. */
    @Override
    public void close() {
        var p = proc;
        proc = null;
        if (p != null) {
            p.process.destroy();
        }
    }
}
