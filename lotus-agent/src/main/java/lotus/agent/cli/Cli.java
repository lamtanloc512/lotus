package lotus.agent.cli;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.Replay;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.agent.SessionCodec;

/**
 * The agent from a terminal, without the app:
 * <pre>
 * lotus-agent [-C folder] [--mode ask|edits|plan|auto] [--yes] [--json] [--session file] request…
 * lotus-agent acp
 * </pre>
 * The first runs one request and prints the conversation (or JSON lines with {@code --json}); a call the mode would
 * ask about is refused unless {@code --yes} allows it, since nobody is there to answer. {@code --session} continues
 * the session kept in that file (Lotuspad's format) and keeps the new turn in it. {@code acp} serves the Agent Client
 * Protocol on standard input and output, for editors. Request text {@code -} reads the request from standard input.
 * Exit code 0 when the run ended well, 1 when it failed, 2 for wrong arguments.
 */
public final class Cli {

    private Cli() {
    }

    /** What the arguments ask for. */
    record Args(Path folder, Session.Mode mode, boolean yes, boolean json, Optional<Path> session, String request,
                boolean acp) {
    }

    /** The arguments read, or why they cannot be. Pure. */
    static lotus.api.Result<Args> parse(List<String> args) {
        Path folder = Path.of(".");
        var mode = Session.Mode.ACCEPT_EDITS;
        boolean yes = false;
        boolean json = false;
        Optional<Path> session = Optional.empty();
        var words = new ArrayList<String>();
        for (int i = 0; i < args.size(); i++) {
            var a = args.get(i);
            switch (a) {
                case "-C", "--mode", "--session" -> {
                    if (i + 1 >= args.size()) {
                        return lotus.api.Result.err(a + " needs a value");
                    }
                    var v = args.get(++i);
                    switch (a) {
                        case "-C" -> folder = Path.of(v);
                        case "--session" -> session = Optional.of(Path.of(v));
                        default -> {
                            var m = AcpServer.mode(v);
                            if (m == null) {
                                return lotus.api.Result.err("unknown mode " + v + ": ask, edits, plan or auto");
                            }
                            mode = m;
                        }
                    }
                }
                case "--yes", "-y" -> yes = true;
                case "--json" -> json = true;
                default -> {
                    if (a.startsWith("--")) {
                        return lotus.api.Result.err("unknown option " + a);
                    }
                    words.add(a);
                }
            }
        }
        if (words.size() == 1 && words.getFirst().equals("acp")) {
            return lotus.api.Result.ok(new Args(folder, mode, yes, json, session, "", true));
        }
        if (words.isEmpty()) {
            return lotus.api.Result.err("no request");
        }
        return lotus.api.Result.ok(new Args(folder, mode, yes, json, session, String.join(" ", words), false));
    }

    public static void main(String[] argv) throws IOException {
        System.exit(run(List.of(argv), System.out, System.err, s -> Engine.of(s, Engine.searchPath())));
    }

    /** Runs the command line; its exit code. */
    static int run(List<String> argv, PrintStream out, PrintStream err,
                   java.util.function.Function<Path, Engine> engines) throws IOException {
        var parsed = parse(argv);
        if (parsed instanceof lotus.api.Result.Err<Args>(var why)) {
            err.println("lotus-agent: " + why);
            err.println("usage: lotus-agent [-C folder] [--mode ask|edits|plan|auto] [--yes] [--json] [--session file] request...");
            err.println("       lotus-agent acp");
            return 2;
        }
        var a = parsed.fold(x -> x, e -> null);
        if (a.acp()) {
            new AcpServer(engines, System.in, out).serve();
            return 0;
        }
        var request = a.request().equals("-") ? new String(System.in.readAllBytes(), StandardCharsets.UTF_8) : a.request();
        var root = a.folder().toAbsolutePath().normalize();
        var session = a.session().filter(Files::isRegularFile).map(Cli::load).orElse(Session.start("cli", a.mode()));
        var message = session.items().isEmpty() ? request : Replay.message(session, request);
        var events = new ArrayList<AgentEvent>();
        var finished = new AgentEvent.Finished[1];
        java.util.function.Consumer<AgentEvent> emit = e -> {
            events.add(e);
            if (e instanceof AgentEvent.Finished f) {
                finished[0] = f;
            }
            if (a.json()) {
                out.println(Wire.json(e).toString());
            } else {
                Wire.plain(e).ifPresent(out::print);
            }
            out.flush();
        };
        try (var engine = engines.apply(root)) {
            var id = session.id();
            engine.run(id, message, a.mode(), emit);
            while (events.getLast() instanceof AgentEvent.Approval approval) {
                var answers = new HashMap<String, Boolean>();
                for (var call : approval.calls()) {
                    answers.put(call, a.yes());
                }
                if (!a.yes() && !a.json()) {
                    err.println("lotus-agent: refused what the mode asks about (" + approval.calls().size()
                            + " call(s)); --yes allows it");
                }
                engine.answer(id, answers, a.mode(), emit);
            }
        }
        if (a.session().isPresent()) {
            var s = session.ask(request);
            for (var e : events) {
                s = Session.apply(s, e);
            }
            Files.writeString(a.session().get(), SessionCodec.encode(new SavedSession(s, root.toString(),
                    System.currentTimeMillis())));
        }
        return finished[0] != null && finished[0].error().isEmpty() && !finished[0].stopped() ? 0 : 1;
    }

    private static Session load(Path file) {
        try {
            return SessionCodec.decode(Files.readString(file)).fold(SavedSession::session, e -> {
                throw new IllegalArgumentException(file + ": " + e);
            });
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
