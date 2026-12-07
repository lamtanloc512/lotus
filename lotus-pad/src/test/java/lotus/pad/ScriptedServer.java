package lotus.pad;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.eclipse.lsp4j.DefinitionParams;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidCloseTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DidSaveTextDocumentParams;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.HoverParams;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializeResult;
import org.eclipse.lsp4j.InitializedParams;
import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.LocationLink;
import org.eclipse.lsp4j.MarkupContent;
import org.eclipse.lsp4j.ReferenceParams;
import org.eclipse.lsp4j.ServerCapabilities;
import org.eclipse.lsp4j.TextDocumentSyncKind;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.LanguageServer;
import org.eclipse.lsp4j.services.TextDocumentService;
import org.eclipse.lsp4j.services.WorkspaceService;

/**
 * A language server for tests, run as a process of its own ({@link #command}) so it can hang, die and leave children as
 * a real one does. It writes what it hears to a log file, one line each ({@code initialize}, {@code didOpen <uri>},
 * {@code hover}, {@code cancelled hover}, {@code resolve <label> <data>}...), and behaves as its flags say (it offers
 * {@code List} and {@code LinkedList} as completions, and resolves one with a detail, documentation and an import):
 * <ul>
 *   <li>{@code hang-hover}: a hover is never answered (only cancelled)
 *   <li>{@code hang-references}: references are never answered
 *   <li>{@code die-on-hover}: the first hover of all its lives ends the process (a file beside the log remembers it)
 *   <li>{@code die-at-start}: the process ends a moment after {@code initialized}
 *   <li>{@code status}: says it loads its project as jdtls does ({@code language/status}, then other jdtls notices), and
 *       that its service is ready once a file named like the log with {@code .go} appears
 *   <li>{@code child}: starts a child process that sleeps, and logs {@code child <pid>}
 * </ul>
 * Arguments it does not know (jdtls's {@code -data}) are left alone.
 */
public final class ScriptedServer implements LanguageServer {

    private final Path log;
    private final Set<String> flags;
    private LanguageClient client;
    private org.eclipse.lsp4j.jsonrpc.RemoteEndpoint endpoint;

    private ScriptedServer(Path log, Set<String> flags) {
        this.log = log;
        this.flags = flags;
    }

    /** The command that runs this server with {@code flags}, logging to {@code log}. */
    static List<String> command(Path log, String... flags) {
        var java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var out = new java.util.ArrayList<>(List.of(java, "-cp", System.getProperty("java.class.path"),
                ScriptedServer.class.getName(), log.toString()));
        out.addAll(List.of(flags));
        return out;
    }

    /** The lines the server wrote to {@code log} so far. */
    static List<String> lines(Path log) {
        try {
            return Files.exists(log) ? Files.readAllLines(log) : List.of();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    public static void main(String[] args) throws Exception {
        var server = new ScriptedServer(Path.of(args[0]), new java.util.HashSet<>(List.of(args)));
        var launcher = new LSPLauncher.Builder<LanguageClient>().setLocalService(server)
                .setRemoteInterface(LanguageClient.class).setInput(System.in).setOutput(System.out).create();
        server.client = launcher.getRemoteProxy();
        server.endpoint = launcher.getRemoteEndpoint();
        launcher.startListening().get();
        System.exit(0);
    }

    private synchronized void say(String line) {
        try {
            Files.writeString(log, line + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private void status(String type, String message) {
        endpoint.notify("language/status", Map.of("type", type, "message", message));
    }

    @Override
    public CompletableFuture<InitializeResult> initialize(InitializeParams params) {
        say("initialize");
        if (flags.contains("status")) {
            status("Starting", "Init...");
            status("Starting", "45% Importing Maven project(s)");
            endpoint.notify("language/eventNotification", Map.of("eventType", 100, "data", List.of()));
        }
        if (flags.contains("child")) {
            try {
                var child = new ProcessBuilder("/bin/sleep", "600").start();
                say("child " + child.pid());
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
        var caps = new ServerCapabilities();
        caps.setTextDocumentSync(TextDocumentSyncKind.Full);
        caps.setHoverProvider(true);
        caps.setDefinitionProvider(true);
        caps.setReferencesProvider(true);
        caps.setCompletionProvider(new org.eclipse.lsp4j.CompletionOptions(true, List.of(".")));
        return CompletableFuture.completedFuture(new InitializeResult(caps));
    }

    @Override
    public void initialized(InitializedParams params) {
        say("initialized");
        if (flags.contains("die-at-start")) {
            Thread.ofPlatform().start(() -> {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    return;
                }
                say("dying");
                Runtime.getRuntime().halt(4);
            });
        }
        if (flags.contains("status")) {
            Thread.ofPlatform().daemon().start(() -> {
                var go = Path.of(log + ".go");
                while (!Files.exists(go)) {
                    try {
                        Thread.sleep(20);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                status("ProjectStatus", "OK");
                status("ServiceReady", "ServiceReady");
                say("ready");
            });
        }
    }

    @Override
    public CompletableFuture<Object> shutdown() {
        say("shutdown");
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public void exit() {
        say("exit");
        System.exit(0);
    }

    @Override
    public TextDocumentService getTextDocumentService() {
        return new TextDocumentService() {
            @Override
            public void didOpen(DidOpenTextDocumentParams params) {
                say("didOpen " + params.getTextDocument().getUri());
            }

            @Override
            public void didChange(DidChangeTextDocumentParams params) {
                say("didChange");
            }

            @Override
            public void didClose(DidCloseTextDocumentParams params) {
                say("didClose");
            }

            @Override
            public void didSave(DidSaveTextDocumentParams params) {
                say("didSave");
            }

            @Override
            public CompletableFuture<Hover> hover(HoverParams params) {
                say("hover");
                if (flags.contains("die-on-hover") && !Files.exists(Path.of(log + ".died"))) {
                    try {
                        Files.createFile(Path.of(log + ".died"));
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                    say("dying");
                    Runtime.getRuntime().halt(3);
                }
                if (flags.contains("hang-hover")) {
                    var never = new CompletableFuture<Hover>();
                    never.whenComplete((h, e) -> {
                        if (never.isCancelled()) {
                            say("cancelled hover");
                        }
                    });
                    return never;
                }
                return CompletableFuture.completedFuture(new Hover(new MarkupContent("markdown", "a name")));
            }

            @Override
            public CompletableFuture<Either<List<? extends Location>, List<? extends LocationLink>>> definition(
                    DefinitionParams params) {
                say("definition");
                return CompletableFuture.completedFuture(Either.forLeft(List.of(new Location(
                        params.getTextDocument().getUri(), new org.eclipse.lsp4j.Range(
                        new org.eclipse.lsp4j.Position(0, 0), new org.eclipse.lsp4j.Position(0, 1))))));
            }

            @Override
            public CompletableFuture<Either<List<org.eclipse.lsp4j.CompletionItem>, org.eclipse.lsp4j.CompletionList>>
                    completion(org.eclipse.lsp4j.CompletionParams params) {
                say("completion");
                var list = new org.eclipse.lsp4j.CompletionItem("List");
                list.setData(Map.of("fqn", "java.util.List"));
                return CompletableFuture.completedFuture(Either.forLeft(List.of(list,
                        new org.eclipse.lsp4j.CompletionItem("LinkedList"))));
            }

            @Override
            public CompletableFuture<org.eclipse.lsp4j.CompletionItem> resolveCompletionItem(
                    org.eclipse.lsp4j.CompletionItem item) {
                say("resolve " + item.getLabel() + " " + item.getData());
                var done = new org.eclipse.lsp4j.CompletionItem(item.getLabel());
                done.setDetail("interface java.util.List<E>");
                done.setDocumentation(new MarkupContent("markdown", "An ordered collection."));
                done.setAdditionalTextEdits(List.of(new org.eclipse.lsp4j.TextEdit(new org.eclipse.lsp4j.Range(
                        new org.eclipse.lsp4j.Position(0, 0), new org.eclipse.lsp4j.Position(0, 0)),
                        "import java.util.List;\n")));
                return CompletableFuture.completedFuture(done);
            }

            @Override
            public CompletableFuture<List<? extends Location>> references(ReferenceParams params) {
                say("references");
                if (flags.contains("hang-references")) {
                    var never = new CompletableFuture<List<? extends Location>>();
                    never.whenComplete((r, e) -> {
                        if (never.isCancelled()) {
                            say("cancelled references");
                        }
                    });
                    return never;
                }
                return CompletableFuture.completedFuture(List.of());
            }
        };
    }

    @Override
    public WorkspaceService getWorkspaceService() {
        return new WorkspaceService() {
            @Override
            public void didChangeConfiguration(org.eclipse.lsp4j.DidChangeConfigurationParams params) {
            }

            @Override
            public void didChangeWatchedFiles(org.eclipse.lsp4j.DidChangeWatchedFilesParams params) {
            }
        };
    }
}
