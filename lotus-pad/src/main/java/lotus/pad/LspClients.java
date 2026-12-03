package lotus.pad;

import lotus.api.Platform;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.CompletionCapabilities;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionItemCapabilities;
import org.eclipse.lsp4j.CompletionItemKind;
import org.eclipse.lsp4j.CompletionParams;
import org.eclipse.lsp4j.DefinitionParams;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DocumentHighlightCapabilities;
import org.eclipse.lsp4j.DocumentHighlightParams;
import org.eclipse.lsp4j.DidCloseTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DidSaveTextDocumentParams;
import org.eclipse.lsp4j.DocumentFormattingParams;
import org.eclipse.lsp4j.FormattingOptions;
import org.eclipse.lsp4j.HoverCapabilities;
import org.eclipse.lsp4j.HoverParams;
import org.eclipse.lsp4j.ImplementationCapabilities;
import org.eclipse.lsp4j.ImplementationParams;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializedParams;
import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.LocationLink;
import org.eclipse.lsp4j.MarkupKind;
import org.eclipse.lsp4j.MessageActionItem;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.PublishDiagnosticsCapabilities;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.ShowMessageRequestParams;
import org.eclipse.lsp4j.SignatureHelpCapabilities;
import org.eclipse.lsp4j.SignatureHelpParams;
import org.eclipse.lsp4j.SignatureInformation;
import org.eclipse.lsp4j.SignatureInformationCapabilities;
import org.eclipse.lsp4j.SynchronizationCapabilities;
import org.eclipse.lsp4j.TextDocumentClientCapabilities;
import org.eclipse.lsp4j.TextDocumentContentChangeEvent;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.TypeDefinitionCapabilities;
import org.eclipse.lsp4j.TypeDefinitionParams;
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier;
import org.eclipse.lsp4j.WorkspaceFolder;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.ApplyWorkspaceEditParams;
import org.eclipse.lsp4j.ApplyWorkspaceEditResponse;
import org.eclipse.lsp4j.CodeAction;
import org.eclipse.lsp4j.CodeActionCapabilities;
import org.eclipse.lsp4j.CodeActionContext;
import org.eclipse.lsp4j.CodeActionKindCapabilities;
import org.eclipse.lsp4j.CodeActionLiteralSupportCapabilities;
import org.eclipse.lsp4j.CodeActionParams;
import org.eclipse.lsp4j.CodeActionResolveSupportCapabilities;
import org.eclipse.lsp4j.Command;
import org.eclipse.lsp4j.ExecuteCommandParams;
import org.eclipse.lsp4j.PrepareRenameDefaultBehavior;
import org.eclipse.lsp4j.PrepareRenameParams;
import org.eclipse.lsp4j.PrepareRenameResult;
import org.eclipse.lsp4j.RenameCapabilities;
import org.eclipse.lsp4j.RenameParams;
import org.eclipse.lsp4j.ServerCapabilities;
import org.eclipse.lsp4j.TextDocumentEdit;
import org.eclipse.lsp4j.WorkspaceEditCapabilities;
import org.eclipse.lsp4j.jsonrpc.messages.Either3;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.LanguageServer;

/**
 * The language servers installed on this machine, spoken to through LSP4J: one server per language and
 * folder, started when the first file of its language opens, found on the login shell's {@code PATH} (an
 * app started from the Dock gets a short one). Documents are sent whole on each change.
 *
 * <p>A place a server names that is not in the project (a class in the JDK or in a jar, a crate in {@code ~/.cargo})
 * becomes a read-only copy on disk, so tabs, history and the model stay on paths ({@link Library}); the servers are
 * always asked about the original URI.
 *
 * <p>An engine (OOP): thread-safe; every method may block; {@link #close} stops the servers.
 */
final class LspClients implements LanguagePort, ServerManager, AutoCloseable {

    /**
     * A language and the servers that can serve it, in order of preference.
     *
     * @param id         the protocol's language id
     * @param extensions file extensions, lower case, without the dot
     * @param commands   commands that start a server speaking on its standard streams
     * @param install    a shell command that installs the first server, for each platform it works on
     */
    record Spec(String id, List<String> extensions, List<List<String>> commands, Map<Platform, String> install) {
        Spec {
            extensions = List.copyOf(extensions);
            commands = commands.stream().map(List::copyOf).toList();
            install = Map.copyOf(install);
        }

        /** {@code line} installs the server on every platform. */
        Spec(String id, List<String> extensions, List<List<String>> commands, String line) {
            this(id, extensions, commands, Map.of(Platform.MAC, line, Platform.LINUX, line, Platform.WINDOWS, line));
        }

        /** How to install the server on {@code p}, if there is a command for it. */
        Optional<String> install(Platform p) {
            return Optional.ofNullable(install.get(p));
        }
    }

    /** The servers Lotuspad knows how to start. */
    static final List<Spec> SPECS = List.of(
            new Spec("java", List.of("java"), List.of(List.of("jdtls")), Map.of(Platform.MAC, "brew install jdtls")),
            new Spec("python", List.of("py", "pyi"), List.of(List.of("pyright-langserver", "--stdio"),
                    List.of("basedpyright-langserver", "--stdio"), List.of("pylsp")), "npm i -g pyright"),
            new Spec("typescript", List.of("ts", "tsx", "js", "jsx", "mjs", "cjs"),
                    List.of(List.of("typescript-language-server", "--stdio")),
                    "npm i -g typescript typescript-language-server"),
            new Spec("rust", List.of("rs"), List.of(List.of("rust-analyzer")), "rustup component add rust-analyzer"),
            new Spec("go", List.of("go"), List.of(List.of("gopls")), "go install golang.org/x/tools/gopls@latest"),
            new Spec("c", List.of("c", "h", "cc", "cpp", "cxx", "hpp", "hh", "m", "mm"), List.of(List.of("clangd")),
                    Map.of(Platform.MAC, "xcode-select --install")),
            new Spec("kotlin", List.of("kt", "kts"), List.of(List.of("kotlin-language-server")),
                    Map.of(Platform.MAC, "brew install kotlin-language-server")),
            new Spec("swift", List.of("swift"), List.of(List.of("sourcekit-lsp"), List.of("xcrun", "sourcekit-lsp")),
                    Map.of(Platform.MAC, "xcode-select --install")),
            new Spec("scala", List.of("scala", "sc", "sbt"), List.of(List.of("metals")), "cs install metals"),
            new Spec("shellscript", List.of("sh", "bash", "zsh"), List.of(List.of("bash-language-server", "start")),
                    "npm i -g bash-language-server"),
            new Spec("css", List.of("css", "scss", "less"), List.of(List.of("vscode-css-language-server", "--stdio")),
                    "npm i -g vscode-langservers-extracted"),
            new Spec("html", List.of("html", "htm"), List.of(List.of("vscode-html-language-server", "--stdio")),
                    "npm i -g vscode-langservers-extracted"),
            new Spec("json", List.of("json", "jsonc"), List.of(List.of("vscode-json-language-server", "--stdio")),
                    "npm i -g vscode-langservers-extracted"),
            new Spec("yaml", List.of("yaml", "yml"), List.of(List.of("yaml-language-server", "--stdio")),
                    "npm i -g yaml-language-server"));

    /** How long a question may take before the editor gives up on it. */
    private static final long TIMEOUT_S = 10;

    private final List<Path> path;
    private final Path home;
    /** The servers Lotuspad downloaded itself: used when none is on the search path, or when the user chose them. */
    private final ManagedServers managed;
    /** Each {@code servers.json} read, with its time of change: read again when it changes. */
    private final Map<Path, Map.Entry<java.nio.file.attribute.FileTime, ServerConfig>> configs =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final LibraryStore library;
    private final BlockingQueue<Lsp.Event> events = new LinkedBlockingQueue<>();
    /** Compound changes are guarded by this; the map is concurrent so {@link #running} reads it without the lock. */
    private final Map<String, CompletableFuture<Server>> servers = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Path, Doc> docs = new HashMap<>(); // guarded by this
    private final java.util.Set<String> missing = new java.util.HashSet<>(); // guarded by this
    /** How many code actions are kept for resolving and running: those of the last few listings. */
    private static final int KEPT_ACTIONS = 200;
    private final Map<Long, Either<Command, CodeAction>> actions = new java.util.LinkedHashMap<>() { // guarded by this
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Either<Command, CodeAction>> eldest) {
            return size() > KEPT_ACTIONS;
        }
    };
    private long lastAction; // guarded by this
    private final Map<Path, List<org.eclipse.lsp4j.Diagnostic>> published = new HashMap<>(); // guarded by this

    /** A running server. */
    private record Server(String language, Path root, Process process, LanguageServer remote, boolean incrementalOnly,
                          ServerCapabilities capabilities, ClassFiles classFiles) {
    }

    /** What a server shows of a place that is not a file: its text (jdtls: attached source, else its decompiled view). */
    @FunctionalInterface
    interface ClassFiles {

        /** A server that cannot. */
        ClassFiles NONE = uri -> {
            throw new IOException("the language server cannot show " + uri);
        };

        /** The text of the place {@code uri}. Blocks. */
        String read(String uri) throws Exception;
    }

    /** jdtls: the standard server and the request it adds for a class file's text ({@code jdt://} places). */
    interface JdtServer extends LanguageServer {

        /** The source of a class, as attached to its jar or as jdtls decompiles it. */
        @org.eclipse.lsp4j.jsonrpc.services.JsonRequest("java/classFileContents")
        CompletableFuture<String> classFileContents(TextDocumentIdentifier uri);
    }

    /** What a server knows of a document: the last update sent, and its version. */
    private static final class Doc {
        long seq;
        int version;
        boolean open;
        String language;
        /** The text as the editor gave it, which is what the server has (less a byte order mark). */
        lotus.api.Rope text = lotus.api.Rope.empty();
        /** Opened for the agent, not by the editor: closed again once the server answered. */
        boolean agent;
    }

    /** How many times each file's problems were published: what {@link #check} waits on. */
    private final Map<Path, Long> publishes = new HashMap<>(); // guarded by this

    /** Servers found on {@code path}: the directories searched, in order; the user's settings in their home. */
    LspClients(List<Path> path) {
        this(path, Path.of(System.getProperty("user.home")));
    }

    /**
     * Servers found on {@code path}, set up by {@code home/.lotuspad/servers.json} and by each project's
     * {@code .lotuspad/servers.json}.
     */
    LspClients(List<Path> path, Path home) {
        this(path, home, new ManagedServers(home, new HttpTransport(), ManagedServers.Runner.system(),
                ServerSources.Target.current(), ManagedServers.ownJava()));
    }

    /** As above, with the servers Lotuspad keeps itself through {@code managed}: for tests, which fake the network. */
    LspClients(List<Path> path, Path home, ManagedServers managed) {
        this.path = List.copyOf(path);
        this.home = home.toAbsolutePath().normalize();
        this.library = new LibraryStore(this.home);
        this.managed = managed;
    }

    /** Servers found where the user's login shell looks, and where package managers put them. */
    static LspClients ofLoginShell() {
        return new LspClients(searchPath());
    }

    /**
     * Registers a server that is already running for {@code language} in {@code root}, as {@link #launch} would have
     * made it: for tests, which speak to a scripted one.
     */
    void attach(Path root, String language, LanguageServer remote, ServerCapabilities capabilities) {
        attach(root, language, remote, capabilities, ClassFiles.NONE);
    }

    /** As above, with the server able to show the text of places that are not files. */
    void attach(Path root, String language, LanguageServer remote, ServerCapabilities capabilities,
                ClassFiles classFiles) {
        synchronized (this) {
            servers.put(language + "@" + root, CompletableFuture.completedFuture(
                    new Server(language, root, null, remote, false, capabilities, classFiles)));
        }
    }

    /** What the servers say to the editor, for tests to say it. */
    LanguageClient client() {
        return new Client("", ServerConfig.EMPTY);
    }

    @Override
    public void changedOnDisk(List<Path> files) {
        if (files.isEmpty()) {
            return;
        }
        var changes = files.stream().map(f -> new org.eclipse.lsp4j.FileEvent(uri(f),
                org.eclipse.lsp4j.FileChangeType.Changed)).toList();
        List<CompletableFuture<Server>> all;
        synchronized (this) {
            all = new ArrayList<>(servers.values());
        }
        for (var f : all) {
            var server = f.getNow(null);
            if (server != null) {
                server.remote().getWorkspaceService().didChangeWatchedFiles(
                        new org.eclipse.lsp4j.DidChangeWatchedFilesParams(changes));
            }
        }
    }

    // ---- the language of a file ------------------------------------------------------------------

    static Optional<Spec> spec(Path file) {
        var name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        if (dot < 0) {
            return Optional.empty();
        }
        var ext = name.substring(dot + 1);
        return SPECS.stream().filter(s -> s.extensions().contains(ext)).findFirst();
    }

    @Override
    public Optional<String> language(Path file) {
        var spec = spec(file);
        if (spec.isEmpty()) {
            return Optional.empty();
        }
        var entry = config(folderOf(file)).of(spec.get().id());
        return command(spec.get(), entry).isPresent() ? Optional.of(spec.get().id()) : Optional.empty();
    }

    @Override
    public Optional<Missing> missing(Path file) {
        var spec = spec(file);
        if (spec.isEmpty()) {
            return Optional.empty();
        }
        var config = config(folderOf(file));
        var entry = config.of(spec.get().id());
        if (entry.off() || command(spec.get(), entry).isPresent()) {
            return Optional.empty();
        }
        var server = entry.command().orElse(spec.get().commands().getFirst()).getFirst();
        var source = ServerSources.of(spec.get().id());
        boolean builtIn = source.isPresent() && ServerSources.BUILT_IN.contains(spec.get().id());
        return Optional.of(new Missing(spec.get().id(), Path.of(server).getFileName().toString(),
                entry.command().isPresent() ? Optional.empty() : spec.get().install(Platform.current()),
                source.isPresent() && entry.command().isEmpty(),
                builtIn && entry.command().isEmpty() && entry.origin() != ServerConfig.Source.PATH
                        && config.installsByItself()));
    }

    private static Path folderOf(Path file) {
        var parent = file.toAbsolutePath().normalize().getParent();
        return parent == null ? file : parent;
    }

    /** The first of {@code spec}'s commands whose program is installed, with the program's full path. */
    Optional<List<String>> command(Spec spec) {
        return command(spec, ServerConfig.Entry.NONE);
    }

    /**
     * The command {@code entry} names when its program is there (a path, or a name on the search path), else the
     * first of {@code spec}'s whose program is installed; none when the entry turns the server off.
     */
    Optional<List<String>> command(Spec spec, ServerConfig.Entry entry) {
        if (entry.off()) {
            return Optional.empty();
        }
        if (entry.command().isPresent() || entry.origin() != ServerConfig.Source.MANAGED) {
            for (var c : entry.command().map(List::of).orElse(spec.commands())) {
                var found = find(c.getFirst());
                if (found.isPresent()) {
                    var full = new ArrayList<>(c);
                    full.set(0, found.get().toString());
                    return Optional.of(full);
                }
            }
        }
        if (entry.command().isPresent() || entry.origin() == ServerConfig.Source.PATH) {
            return Optional.empty();
        }
        return managed.command(spec.id());
    }

    /**
     * How the servers are set up for a project in {@code folder}: the user's {@code servers.json}, then the one in
     * the nearest {@code .lotuspad} folder at or above it (the home's own is the user's).
     */
    ServerConfig config(Path folder) {
        var config = read(home.resolve(".lotuspad").resolve(ServerConfig.FILE));
        for (var dir = folder.toAbsolutePath().normalize(); dir != null; dir = dir.getParent()) {
            if (dir.equals(home)) {
                break;
            }
            var file = dir.resolve(".lotuspad").resolve(ServerConfig.FILE);
            if (Files.isRegularFile(file)) {
                return config.then(read(file));
            }
        }
        return config;
    }

    /** {@code file}'s configuration, read again only when it changed; a file that cannot be read sets nothing. */
    private ServerConfig read(Path file) {
        java.nio.file.attribute.FileTime time;
        try {
            time = Files.getLastModifiedTime(file);
        } catch (java.io.IOException e) {
            configs.remove(file);
            return ServerConfig.EMPTY;
        }
        var kept = configs.get(file);
        if (kept != null && kept.getKey().equals(time)) {
            return kept.getValue();
        }
        ServerConfig config;
        try {
            var read = ServerConfig.parse(Files.readString(file));
            config = read.config();
            if (!read.problems().isEmpty()) {
                events.add(new Lsp.Notice("Language server settings", file + ": " + String.join("; ", read.problems())));
            }
        } catch (java.io.IOException | RuntimeException e) {
            config = ServerConfig.EMPTY;
        }
        configs.put(file, Map.entry(time, config));
        return config;
    }

    private Optional<Path> find(String program) {
        for (var dir : path) {
            var p = dir.resolve(program);
            if (Files.isRegularFile(p) && Files.isExecutable(p)) {
                return Optional.of(p);
            }
        }
        return Optional.empty();
    }

    // ---- documents ---------------------------------------------------------------------------------

    @Override
    public void open(Path root, Path file, String text, long seq) throws Exception {
        update(root, file, lotus.api.Rope.of(text), seq, false);
    }

    @Override
    public void change(Path root, Path file, lotus.api.Rope text, long seq) throws Exception {
        update(root, file, text, seq, false);
    }

    /**
     * Whether {@code server} takes changes as edits ({@code TextDocumentSyncKind.Incremental}), not the whole
     * text each time.
     */
    private static boolean incremental(Server server) {
        var sync = server.capabilities().getTextDocumentSync();
        if (sync == null) {
            return false;
        }
        var kind = sync.isLeft() ? sync.getLeft() : sync.getRight().getChange();
        return kind == org.eclipse.lsp4j.TextDocumentSyncKind.Incremental;
    }

    private void update(Path root, Path file, lotus.api.Rope text, long seq, boolean closing) throws Exception {
        var spec = spec(file);
        if (spec.isEmpty()) {
            return;
        }
        var server = server(root, spec.get());
        if (server.isEmpty()) {
            return;
        }
        synchronized (this) {
            var d = docs.computeIfAbsent(file, f -> new Doc());
            if (seq <= d.seq) {
                return; // a late update: a newer one was sent already
            }
            d.seq = seq;
            var before = d.text;
            d.text = text;
            d.agent = false; // the editor has it now
            if (library.originalOf(file).isPresent()) {
                // a library copy: the server has the place under its own URI and nothing of ours to follow
                d.open = true;
                d.language = spec.get().id();
                return;
            }
            var uri = uri(file);
            var remote = server.get().remote().getTextDocumentService();
            if (!d.open) {
                d.open = true;
                d.version = 1;
                d.language = spec.get().id();
                remote.didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(uri, languageId(file, spec.get()), 1,
                        withoutMark(text.toString()))));
            } else {
                d.version++;
                var edit = incremental(server.get()) ? Lsp.sync(before, text) : Optional.<Lsp.Edit>empty();
                var event = edit.map(e -> new TextDocumentContentChangeEvent(range(e.span()), e.text()))
                        .orElseGet(() -> new TextDocumentContentChangeEvent(withoutMark(text.toString())));
                remote.didChange(new DidChangeTextDocumentParams(new VersionedTextDocumentIdentifier(uri, d.version),
                        List.of(event)));
            }
        }
    }

    /**
     * What a server is sent of {@code text}: servers drop a leading byte order mark when they read a file, so an
     * open document is sent without it, and a closed file's columns agree with an open one's ({@link Lsp#index}
     * does not count the mark either).
     */
    static String withoutMark(String text) {
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    @Override
    public void save(Path file, long seq) throws Exception {
        var server = existing(file);
        synchronized (this) {
            var d = docs.get(file);
            if (server.isEmpty() || d == null || !d.open || seq <= d.seq) {
                return;
            }
            d.seq = seq;
            if (library.originalOf(file).isPresent()) {
                return;
            }
            server.get().remote().getTextDocumentService().didSave(new DidSaveTextDocumentParams(
                    new TextDocumentIdentifier(uri(file))));
        }
    }

    @Override
    public void close(Path file, long seq) throws Exception {
        var server = existing(file);
        synchronized (this) {
            var d = docs.get(file);
            if (server.isEmpty() || d == null || !d.open || seq <= d.seq) {
                return;
            }
            docs.remove(file);
            published.remove(file);
            if (library.originalOf(file).isPresent()) {
                return; // never opened with the server
            }
            server.get().remote().getTextDocumentService().didClose(new DidCloseTextDocumentParams(
                    new TextDocumentIdentifier(uri(file))));
        }
        events.add(new Lsp.Diagnostics(file, List.of()));
    }

    @Override
    public List<Lsp.Diagnostic> check(Path root, Path file, String text, java.time.Duration wait, boolean launch)
            throws Exception {
        var spec = spec(file);
        if (spec.isEmpty()) {
            return List.of();
        }
        Optional<Server> server;
        if (launch) {
            server = server(root, spec.get());
        } else {
            CompletableFuture<Server> f;
            synchronized (this) {
                f = servers.get(spec.get().id() + "@" + root);
            }
            server = f == null || !f.isDone() ? Optional.empty() : Optional.ofNullable(f.getNow(null));
        }
        if (server.isEmpty()) {
            return List.of();
        }
        var uri = uri(file);
        var remote = server.get().remote().getTextDocumentService();
        boolean opened = false;
        long seen;
        long until = System.nanoTime() + wait.toNanos();
        synchronized (this) {
            seen = publishes.getOrDefault(file, 0L);
            var d = docs.get(file);
            if (d == null || !d.open) { // the editor does not have it: tell the server, for as long as it takes
                var mine = new Doc();
                mine.open = true;
                mine.agent = true;
                mine.version = 1;
                mine.language = spec.get().id();
                mine.text = lotus.api.Rope.of(text);
                docs.put(file, mine);
                remote.didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(uri, languageId(file, spec.get()), 1,
                        withoutMark(text))));
                opened = true;
            } else if (d.text.equals(lotus.api.Rope.of(text)) && published.containsKey(file)) {
                seen = -1; // the server has this text and answered already
            }
            // else the editor has the file and will send the new text when it reloads it: wait for the answer
            while (seen >= 0 && publishes.getOrDefault(file, 0L) <= seen) {
                long left = until - System.nanoTime();
                if (left <= 0) {
                    break;
                }
                java.util.concurrent.TimeUnit.NANOSECONDS.timedWait(this, left);
            }
            var found = published.getOrDefault(file, List.of());
            if (opened && docs.get(file) != null && docs.get(file).agent) {
                docs.remove(file);
                published.remove(file);
                remote.didClose(new DidCloseTextDocumentParams(new TextDocumentIdentifier(uri)));
            }
            var out = new ArrayList<Lsp.Diagnostic>();
            for (var p : found) {
                if (p.getSeverity() == org.eclipse.lsp4j.DiagnosticSeverity.Hint) {
                    continue;
                }
                var severity = p.getSeverity() == null ? Lsp.Severity.ERROR : switch (p.getSeverity()) {
                    case Error -> Lsp.Severity.ERROR;
                    case Warning -> Lsp.Severity.WARNING;
                    case Information, Hint -> Lsp.Severity.INFO;
                };
                out.add(new Lsp.Diagnostic(span(p.getRange()), severity, p.getMessage(),
                        p.getSource() == null ? "" : p.getSource()));
            }
            return out;
        }
    }

    // ---- questions -------------------------------------------------------------------------------

    @Override
    public List<Lsp.Completion> complete(Path file, Lsp.Pos at) throws Exception {
        var server = existing(file);
        if (server.isEmpty()) {
            return List.of();
        }
        var result = server.get().remote().getTextDocumentService()
                .completion(new CompletionParams(new TextDocumentIdentifier(uri(file)), position(at)))
                .get(TIMEOUT_S, TimeUnit.SECONDS);
        if (result == null) {
            return List.of();
        }
        List<CompletionItem> items = result.isLeft() ? result.getLeft() : result.getRight().getItems();
        var out = new ArrayList<Lsp.Completion>();
        for (var item : items) {
            out.add(completion(item));
        }
        return out;
    }

    static Lsp.Completion completion(CompletionItem item) {
        boolean snippet = item.getInsertTextFormat() == org.eclipse.lsp4j.InsertTextFormat.Snippet;
        Optional<Lsp.Edit> edit = Optional.empty();
        String insert = item.getInsertText() != null ? item.getInsertText() : item.getLabel();
        if (item.getTextEdit() != null) {
            var e = item.getTextEdit();
            if (e.isLeft()) {
                insert = e.getLeft().getNewText();
                edit = Optional.of(new Lsp.Edit(span(e.getLeft().getRange()), insert));
            } else {
                insert = e.getRight().getNewText();
                edit = Optional.of(new Lsp.Edit(span(e.getRight().getInsert()), insert));
            }
        }
        if (snippet) {
            insert = Lsp.flatten(insert);
            var finalInsert = insert;
            edit = edit.map(x -> new Lsp.Edit(x.span(), finalInsert));
        }
        var detail = item.getDetail() != null ? item.getDetail().strip() : "";
        if (detail.isEmpty() && item.getLabelDetails() != null && item.getLabelDetails().getDescription() != null) {
            detail = item.getLabelDetails().getDescription();
        }
        return new Lsp.Completion(item.getLabel(), detail.lines().findFirst().orElse(""), insert, kind(item.getKind()),
                edit, item.getSortText() != null ? item.getSortText() : item.getLabel());
    }

    private static Lsp.Kind kind(CompletionItemKind k) {
        if (k == null) {
            return Lsp.Kind.OTHER;
        }
        return switch (k) {
            case Method, Constructor -> Lsp.Kind.METHOD;
            case Function -> Lsp.Kind.FUNCTION;
            case Field -> Lsp.Kind.FIELD;
            case Variable, Reference, TypeParameter -> Lsp.Kind.VARIABLE;
            case Class, Struct, Enum -> Lsp.Kind.CLASS;
            case Interface -> Lsp.Kind.INTERFACE;
            case Module, Folder, File -> Lsp.Kind.MODULE;
            case Property, EnumMember, Event -> Lsp.Kind.PROPERTY;
            case Keyword, Operator -> Lsp.Kind.KEYWORD;
            case Snippet -> Lsp.Kind.SNIPPET;
            case Constant, Value, Unit, Color, Text -> Lsp.Kind.CONSTANT;
        };
    }

    @Override
    @SuppressWarnings("deprecation") // older servers still answer with MarkedString
    public Optional<String> hover(Path file, Lsp.Pos at) throws Exception {
        var server = existing(file);
        if (server.isEmpty()) {
            return Optional.empty();
        }
        var hover = server.get().remote().getTextDocumentService()
                .hover(new HoverParams(new TextDocumentIdentifier(uri(file)), position(at))).get(TIMEOUT_S, TimeUnit.SECONDS);
        if (hover == null || hover.getContents() == null) {
            return Optional.empty();
        }
        var c = hover.getContents();
        if (c.isRight()) {
            return Optional.of(c.getRight().getValue()).filter(s -> !s.isBlank());
        }
        var parts = new ArrayList<String>();
        for (var part : c.getLeft()) {
            if (part.isLeft()) {
                parts.add(part.getLeft());
            } else {
                parts.add("```" + part.getRight().getLanguage() + "\n" + part.getRight().getValue() + "\n```");
            }
        }
        return Optional.of(String.join("\n\n", parts)).filter(s -> !s.isBlank());
    }

    @Override
    public List<Lsp.Location> definition(Path file, Lsp.Pos at) throws Exception {
        var server = existing(file);
        if (server.isEmpty()) {
            return List.of();
        }
        return locations(server.get(), server.get().remote().getTextDocumentService()
                .definition(new DefinitionParams(new TextDocumentIdentifier(uri(file)), position(at)))
                .get(TIMEOUT_S, TimeUnit.SECONDS));
    }

    @Override
    public Optional<Lsp.Signature> signature(Path file, Lsp.Pos at) throws Exception {
        var server = existing(file);
        if (server.isEmpty()) {
            return Optional.empty();
        }
        var help = server.get().remote().getTextDocumentService()
                .signatureHelp(new SignatureHelpParams(new TextDocumentIdentifier(uri(file)), position(at)))
                .get(TIMEOUT_S, TimeUnit.SECONDS);
        if (help == null || help.getSignatures() == null) {
            return Optional.empty();
        }
        var all = new ArrayList<Lsp.Signature>();
        for (var s : help.getSignatures()) {
            all.add(signature(s));
        }
        return Lsp.active(all, help.getActiveSignature() == null ? 0 : help.getActiveSignature());
    }

    static Lsp.Signature signature(SignatureInformation s) {
        var doc = s.getDocumentation();
        var text = doc == null ? null : doc.isLeft() ? doc.getLeft() : doc.getRight().getValue();
        return new Lsp.Signature(s.getLabel() == null ? "" : s.getLabel(), text == null ? "" : text.strip());
    }

    @Override
    public List<Lsp.Span> highlights(Path file, Lsp.Pos at) throws Exception {
        var server = existing(file);
        if (server.isEmpty()) {
            return List.of();
        }
        var found = server.get().remote().getTextDocumentService()
                .documentHighlight(new DocumentHighlightParams(new TextDocumentIdentifier(uri(file)), position(at)))
                .get(TIMEOUT_S, TimeUnit.SECONDS);
        var out = new ArrayList<Lsp.Span>();
        if (found != null) {
            for (var h : found) {
                out.add(span(h.getRange()));
            }
        }
        return out;
    }

    @Override
    public List<Lsp.Location> declaration(Path file, Lsp.Pos at) throws Exception {
        var server = existing(file);
        if (server.isEmpty() || !provides(server.get().capabilities().getDeclarationProvider())) {
            return List.of();
        }
        return locations(server.get(), server.get().remote().getTextDocumentService()
                .declaration(new org.eclipse.lsp4j.DeclarationParams(new TextDocumentIdentifier(uri(file)), position(at)))
                .get(TIMEOUT_S, TimeUnit.SECONDS));
    }

    /** Whether a server's provider option ({@code true}, or its options) says it offers the feature. */
    static boolean provides(Either<Boolean, ? extends Object> provider) {
        return provider != null && (provider.isRight() || Boolean.TRUE.equals(provider.getLeft()));
    }

    @Override
    public List<Lsp.Location> implementation(Path file, Lsp.Pos at) throws Exception {
        var server = existing(file);
        if (server.isEmpty()) {
            return List.of();
        }
        return locations(server.get(), server.get().remote().getTextDocumentService()
                .implementation(new ImplementationParams(new TextDocumentIdentifier(uri(file)), position(at)))
                .get(TIMEOUT_S, TimeUnit.SECONDS));
    }

    @Override
    public List<Lsp.Location> typeDefinition(Path file, Lsp.Pos at) throws Exception {
        var server = existing(file);
        if (server.isEmpty()) {
            return List.of();
        }
        return locations(server.get(), server.get().remote().getTextDocumentService()
                .typeDefinition(new TypeDefinitionParams(new TextDocumentIdentifier(uri(file)), position(at)))
                .get(TIMEOUT_S, TimeUnit.SECONDS));
    }

    /**
     * The places a server answered with, as locations or as links (their selection). A place outside the project
     * is a copy on disk ({@link #place}).
     */
    private List<Lsp.Location> locations(Server server,
                                         Either<List<? extends Location>, List<? extends LocationLink>> result)
            throws IOException {
        var found = new ArrayList<Map.Entry<String, Range>>();
        if (result != null && result.isLeft()) {
            for (var l : result.getLeft()) {
                found.add(Map.entry(l.getUri(), l.getRange()));
            }
        } else if (result != null) {
            for (var l : result.getRight()) {
                found.add(Map.entry(l.getTargetUri(), l.getTargetSelectionRange()));
            }
        }
        return places(server, found);
    }

    /** {@code found} (a URI and a range each) as locations; a place that cannot be shown is left out unless none can. */
    private List<Lsp.Location> places(Server server, List<Map.Entry<String, Range>> found) throws IOException {
        var out = new ArrayList<Lsp.Location>();
        IOException failure = null;
        for (var f : found) {
            try {
                out.add(new Lsp.Location(place(server, f.getKey()), span(f.getValue())));
            } catch (IOException e) {
                failure = failure == null ? e : failure;
            }
        }
        if (out.isEmpty() && failure != null) {
            throw failure;
        }
        return out;
    }

    /**
     * The file that shows the place {@code uri}, which {@code server} named: the file itself when it is in a project; else,
     * for a class in the JDK or a jar ({@code jdt://}) and for a file outside the projects (a crate in
     * {@code ~/.cargo}, the standard library, {@code node_modules} outside the folder), a read-only copy kept by
     * {@link LibraryStore}.
     *
     * @throws IOException when the place cannot be turned into a file: the server cannot show it, or the copy cannot be written
     */
    private Path place(Server server, String uri) throws IOException {
        var file = file(uri);
        if (file.isPresent() && (inProject(file.get(), server) || !Files.isRegularFile(file.get()))) {
            return file.get();
        }
        if (file.isEmpty() && !Library.foreign(uri)) {
            throw new IOException("cannot open " + uri);
        }
        var language = server.language();
        var kept = library.find(language, uri);
        if (kept.isPresent()) {
            return kept.get();
        }
        try {
            return library.keep(language, uri, file.isPresent() ? new String(Files.readAllBytes(file.get()),
                    StandardCharsets.UTF_8) : server.classFiles().read(uri));
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("cannot show " + uri + ": " + (e.getMessage() == null ? e : e.getMessage()), e);
        }
    }

    /** Whether {@code file} is in the folder of one of the projects the servers run in, spelled any way (links). */
    private boolean inProject(Path file, Server server) {
        var roots = new ArrayList<Path>();
        roots.add(server.root());
        for (var f : servers.values()) {
            var other = f.getNow(null);
            if (other != null) {
                roots.add(other.root());
            }
        }
        for (var root : roots) {
            if (file.startsWith(root)) {
                return true;
            }
        }
        try {
            var real = file.toRealPath();
            for (var root : roots) {
                if (real.startsWith(root.toRealPath())) {
                    return true;
                }
            }
        } catch (IOException e) {
            // not on disk, or a root that is gone: not in the project
        }
        return false;
    }

    @Override
    public List<Lsp.Location> references(Path file, Lsp.Pos at) throws Exception {
        var server = existing(file);
        if (server.isEmpty()) {
            return List.of();
        }
        var params = new org.eclipse.lsp4j.ReferenceParams(new TextDocumentIdentifier(uri(file)), position(at),
                new org.eclipse.lsp4j.ReferenceContext(true));
        var found = server.get().remote().getTextDocumentService().references(params).get(TIMEOUT_S, TimeUnit.SECONDS);
        var list = new ArrayList<Map.Entry<String, Range>>();
        if (found != null) {
            for (var l : found) {
                list.add(Map.entry(l.getUri(), l.getRange()));
            }
        }
        return places(server.get(), list);
    }

    @Override
    public List<Lsp.Call> incomingCalls(Path file, Lsp.Pos at) throws Exception {
        return calls(file, at, true);
    }

    @Override
    public List<Lsp.Call> outgoingCalls(Path file, Lsp.Pos at) throws Exception {
        return calls(file, at, false);
    }

    /** One level of the call hierarchy of the thing at {@code at}: who calls it, or whom it calls. */
    private List<Lsp.Call> calls(Path file, Lsp.Pos at, boolean incoming) throws Exception {
        var server = existing(file);
        if (server.isEmpty() || !provides(server.get().capabilities().getCallHierarchyProvider())) {
            return List.of();
        }
        var text = server.get().remote().getTextDocumentService();
        var items = text.prepareCallHierarchy(new org.eclipse.lsp4j.CallHierarchyPrepareParams(
                new TextDocumentIdentifier(uri(file)), position(at))).get(TIMEOUT_S, TimeUnit.SECONDS);
        var out = new ArrayList<Lsp.Call>();
        for (var item : items == null ? List.<org.eclipse.lsp4j.CallHierarchyItem>of() : items) {
            if (incoming) {
                var found = text.callHierarchyIncomingCalls(new org.eclipse.lsp4j.CallHierarchyIncomingCallsParams(item))
                        .get(TIMEOUT_S, TimeUnit.SECONDS);
                for (var call : found == null ? List.<org.eclipse.lsp4j.CallHierarchyIncomingCall>of() : found) {
                    out.addAll(call(server.get(), call.getFrom()));
                }
            } else {
                var found = text.callHierarchyOutgoingCalls(new org.eclipse.lsp4j.CallHierarchyOutgoingCallsParams(item))
                        .get(TIMEOUT_S, TimeUnit.SECONDS);
                for (var call : found == null ? List.<org.eclipse.lsp4j.CallHierarchyOutgoingCall>of() : found) {
                    out.addAll(call(server.get(), call.getTo()));
                }
            }
        }
        return out;
    }

    /** The call a hierarchy item is, if its place can be shown; a library's items are copies like any place. */
    private List<Lsp.Call> call(Server server, org.eclipse.lsp4j.CallHierarchyItem item) {
        try {
            return List.of(new Lsp.Call(item.getName(), new Lsp.Location(place(server, item.getUri()),
                    span(item.getSelectionRange()))));
        } catch (IOException e) {
            return List.of();
        }
    }

    // ---- symbols -----------------------------------------------------------------------------------

    @Override
    public List<Lsp.Symbol> documentSymbols(Path file) throws Exception {
        var server = existing(file);
        if (server.isEmpty()) {
            return List.of();
        }
        var request = server.get().remote().getTextDocumentService()
                .documentSymbol(new org.eclipse.lsp4j.DocumentSymbolParams(new TextDocumentIdentifier(uri(file))));
        try {
            return documentAnswer(file, request.get(TIMEOUT_S, TimeUnit.SECONDS));
        } catch (java.util.concurrent.ExecutionException e) {
            if (unsupported(e)) {
                return List.of();
            }
            throw e;
        } catch (java.util.concurrent.TimeoutException e) {
            request.cancel(true);
            throw e;
        }
    }

    /** How long a project symbol search waits for all the servers together before it shows what has answered. */
    static final Duration WORKSPACE_SYMBOLS_DEADLINE = Duration.ofSeconds(4);

    /** The requests of the last project symbol search, which a newer one cancels. */
    private final java.util.concurrent.atomic.AtomicReference<List<? extends CompletableFuture<?>>> searching =
            new java.util.concurrent.atomic.AtomicReference<>(List.of());

    @Override
    public List<Lsp.Symbol> workspaceSymbols(String query) throws Exception {
        var asked = new ArrayList<CompletableFuture<Either<List<? extends org.eclipse.lsp4j.SymbolInformation>,
                List<? extends org.eclipse.lsp4j.WorkspaceSymbol>>>>();
        for (var start : new ArrayList<>(servers.values())) {
            var server = start.getNow(null); // one still starting has no index to ask yet
            if (server != null) {
                asked.add(server.remote().getWorkspaceService().symbol(new org.eclipse.lsp4j.WorkspaceSymbolParams(query)));
            }
        }
        supersede(asked);
        return gather(asked, LspClients::workspaceAnswer, WORKSPACE_SYMBOLS_DEADLINE);
    }

    /** Records {@code requests} as the current search and cancels those of the one before it. */
    void supersede(List<? extends CompletableFuture<?>> requests) {
        cancelOpen(searching.getAndSet(List.copyOf(requests)));
    }

    /** Cancels the requests still open; LSP4J sends {@code $/cancelRequest} for each cancel, so a finished one is left alone. */
    private static void cancelOpen(List<? extends CompletableFuture<?>> requests) {
        for (var request : requests) {
            if (!request.isDone()) {
                request.cancel(true);
            }
        }
    }

    /**
     * The symbols the {@code asked} requests answer, all waited for under one deadline of {@code within}. A request
     * that failed or did not answer in time is left out when another answered, and is an error when none did; one
     * that was cancelled by a newer search counts for nothing. Every request still open at the end is cancelled (which
     * LSP4J sends as {@code $/cancelRequest}).
     */
    static <T> List<Lsp.Symbol> gather(List<? extends CompletableFuture<T>> asked,
                                       java.util.function.Function<T, List<Lsp.Symbol>> read, Duration within)
            throws Exception {
        long deadline = System.nanoTime() + within.toNanos();
        var out = new ArrayList<Lsp.Symbol>();
        Exception failure = null;
        boolean answered = false;
        try {
            for (var request : asked) {
                try {
                    out.addAll(read.apply(request.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)));
                    answered = true;
                } catch (java.util.concurrent.ExecutionException e) {
                    if (!unsupported(e) && failure == null) {
                        failure = e.getCause() instanceof Exception cause ? cause : e;
                    }
                } catch (java.util.concurrent.TimeoutException e) {
                    if (failure == null) {
                        failure = new java.io.IOException("a language server did not answer in time");
                    }
                } catch (java.util.concurrent.CancellationException e) {
                    // a newer search took over: this one's answer is not wanted
                }
            }
        } finally {
            cancelOpen(asked);
        }
        if (!answered && failure != null) {
            throw failure;
        }
        return out;
    }

    @Override
    public boolean running() {
        return servers.values().stream().anyMatch(f -> !f.isDone() || f.getNow(null) != null);
    }

    /** Whether the server said it does not know the request: it has no such feature, which is no failure. */
    private static boolean unsupported(java.util.concurrent.ExecutionException e) {
        return e.getCause() instanceof org.eclipse.lsp4j.jsonrpc.ResponseErrorException r
                && r.getResponseError().getCode() == org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode.MethodNotFound.getValue();
    }

    /** {@code file}'s symbols from a server's answer, in either shape: a tree of document symbols, or a flat list. */
    static List<Lsp.Symbol> documentAnswer(Path file,
            List<Either<org.eclipse.lsp4j.SymbolInformation, org.eclipse.lsp4j.DocumentSymbol>> answer) {
        var out = new ArrayList<Lsp.Symbol>();
        if (answer == null) {
            return out;
        }
        for (var item : answer) {
            if (item.isRight()) {
                out.addAll(Lsp.flattenOutline(file, List.of(outline(item.getRight()))));
            } else {
                info(item.getLeft()).ifPresent(out::add);
            }
        }
        return out;
    }

    private static Lsp.Outline outline(org.eclipse.lsp4j.DocumentSymbol d) {
        var children = new ArrayList<Lsp.Outline>();
        if (d.getChildren() != null) {
            for (var c : d.getChildren()) {
                children.add(outline(c));
            }
        }
        var name = d.getSelectionRange() != null ? d.getSelectionRange() : d.getRange();
        return new Lsp.Outline(d.getName() == null ? "" : d.getName(), symbolKind(d.getKind()), span(name), children);
    }

    /** The symbols a workspace answer holds, in either shape; those not in a file on disk are left out. */
    static List<Lsp.Symbol> workspaceAnswer(
            Either<List<? extends org.eclipse.lsp4j.SymbolInformation>, List<? extends org.eclipse.lsp4j.WorkspaceSymbol>> answer) {
        var out = new ArrayList<Lsp.Symbol>();
        if (answer == null) {
            return out;
        }
        if (answer.isLeft()) {
            for (var s : answer.getLeft()) {
                info(s).ifPresent(out::add);
            }
        } else {
            for (var s : answer.getRight()) {
                var at = s.getLocation();
                if (at.isLeft()) {
                    symbol(s.getName(), s.getKind(), s.getContainerName(), at.getLeft()).ifPresent(out::add);
                } else { // no range: the server wants the symbol resolved, which is not asked for; the file's start
                    file(at.getRight().getUri()).ifPresent(f -> out.add(new Lsp.Symbol(s.getName(), symbolKind(s.getKind()),
                            s.getContainerName() == null ? "" : s.getContainerName(),
                            new Lsp.Location(f, new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0))), 0)));
                }
            }
        }
        return out;
    }

    @SuppressWarnings("deprecation") // the flat shape is deprecated, and servers still answer with it
    private static Optional<Lsp.Symbol> info(org.eclipse.lsp4j.SymbolInformation s) {
        return symbol(s.getName(), s.getKind(), s.getContainerName(), s.getLocation());
    }

    private static Optional<Lsp.Symbol> symbol(String name, org.eclipse.lsp4j.SymbolKind kind, String container,
                                               Location at) {
        return file(at.getUri()).map(f -> new Lsp.Symbol(name == null ? "" : name, symbolKind(kind),
                container == null ? "" : container, new Lsp.Location(f, Lsp.nameSpan(span(at.getRange()))), 0));
    }

    /** The file a URI names, if it is one on disk (a server may also name a class inside a jar). */
    private static Optional<Path> file(String uri) {
        try {
            var u = URI.create(uri);
            return "file".equalsIgnoreCase(u.getScheme()) ? Optional.of(Path.of(u).toAbsolutePath().normalize())
                    : Optional.empty();
        } catch (IllegalArgumentException | java.nio.file.FileSystemNotFoundException e) {
            return Optional.empty();
        }
    }

    static Lsp.SymbolKind symbolKind(org.eclipse.lsp4j.SymbolKind k) {
        if (k == null) {
            return Lsp.SymbolKind.OTHER;
        }
        return switch (k) {
            case File, Module, Namespace, Package -> Lsp.SymbolKind.MODULE;
            case Class, Struct -> Lsp.SymbolKind.CLASS;
            case Interface -> Lsp.SymbolKind.INTERFACE;
            case Enum -> Lsp.SymbolKind.ENUM;
            case Method, Function -> Lsp.SymbolKind.FUNCTION;
            case Constructor -> Lsp.SymbolKind.CONSTRUCTOR;
            case Property, Field, EnumMember -> Lsp.SymbolKind.FIELD;
            case Variable -> Lsp.SymbolKind.VARIABLE;
            case Constant -> Lsp.SymbolKind.CONSTANT;
            case String, Number, Boolean, Array, Object, Key, Null, Event, Operator, TypeParameter -> Lsp.SymbolKind.OTHER;
        };
    }

    @Override
    public List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) throws Exception {
        var server = existing(file);
        if (server.isEmpty()) {
            return List.of();
        }
        var edits = server.get().remote().getTextDocumentService().formatting(new DocumentFormattingParams(
                new TextDocumentIdentifier(uri(file)), new FormattingOptions(tabSize, spaces)))
                .get(TIMEOUT_S, TimeUnit.SECONDS);
        var out = new ArrayList<Lsp.Edit>();
        if (edits != null) {
            for (var e : edits) {
                out.add(new Lsp.Edit(span(e.getRange()), e.getNewText()));
            }
        }
        return out;
    }

    @Override
    public List<Lsp.Edit> formatRange(Path file, Lsp.Span range, int tabSize, boolean spaces) throws Exception {
        var server = existing(file);
        if (server.isEmpty()) {
            return List.of();
        }
        if (!provides(server.get().capabilities().getDocumentRangeFormattingProvider())) {
            throw new IOException("the language server cannot format a selection");
        }
        var edits = server.get().remote().getTextDocumentService().rangeFormatting(
                new org.eclipse.lsp4j.DocumentRangeFormattingParams(new TextDocumentIdentifier(uri(file)),
                        new FormattingOptions(tabSize, spaces),
                        new Range(position(range.start()), position(range.end())))).get(TIMEOUT_S, TimeUnit.SECONDS);
        var out = new ArrayList<Lsp.Edit>();
        if (edits != null) {
            for (var e : edits) {
                out.add(new Lsp.Edit(span(e.getRange()), e.getNewText()));
            }
        }
        return out;
    }

    // ---- rename and code actions -----------------------------------------------------------------

    @Override
    public Lsp.Preparation prepareRename(Path file, Lsp.Pos at) throws Exception {
        var server = existing(file);
        if (server.isEmpty() || !prepares(server.get().capabilities())) {
            return new Lsp.Unprepared();
        }
        return preparation(server.get().remote().getTextDocumentService()
                .prepareRename(new PrepareRenameParams(new TextDocumentIdentifier(uri(file)), position(at)))
                .get(TIMEOUT_S, TimeUnit.SECONDS));
    }

    @Override
    public Lsp.WorkspaceEdit rename(Path file, Lsp.Pos at, String newName) throws Exception {
        var server = existing(file);
        if (server.isEmpty() || !renames(server.get().capabilities())) {
            throw new IllegalStateException("the language server for " + file.getFileName() + " does not rename symbols");
        }
        return workspaceEdit(server.get().remote().getTextDocumentService()
                .rename(new RenameParams(new TextDocumentIdentifier(uri(file)), position(at), newName))
                .get(TIMEOUT_S, TimeUnit.SECONDS), this::fileOf);
    }

    @Override
    public List<Lsp.Action> codeActions(Path file, Lsp.Span range, List<Lsp.Diagnostic> problems) throws Exception {
        var server = existing(file);
        if (server.isEmpty()) {
            return List.of();
        }
        List<org.eclipse.lsp4j.Diagnostic> context = new ArrayList<>();
        synchronized (this) {
            var sent = published.getOrDefault(file, List.of());
            for (var p : problems) {
                context.add(sent.stream().filter(d -> span(d.getRange()).equals(p.span())
                        && p.message().equals(d.getMessage())).findFirst().orElseGet(() -> diagnostic(p)));
            }
        }
        var found = server.get().remote().getTextDocumentService().codeAction(new CodeActionParams(
                new TextDocumentIdentifier(uri(file)), range(range), new CodeActionContext(context)))
                .get(TIMEOUT_S, TimeUnit.SECONDS);
        var out = new ArrayList<Lsp.Action>();
        if (found != null) {
            synchronized (this) {
                for (var item : found) {
                    if (item.isRight() && item.getRight().getDisabled() != null) {
                        continue; // not offered at this place, and the client did not ask to see these
                    }
                    long ref = ++lastAction;
                    actions.put(ref, item);
                    out.add(action(item, ref, this::fileOf));
                }
            }
        }
        return out;
    }

    @Override
    public Lsp.Action resolve(Path file, Lsp.Action action) throws Exception {
        var held = kept(action);
        var server = existing(file);
        if (held.isLeft() || server.isEmpty() || !resolves(server.get().capabilities())) {
            return action;
        }
        var resolved = server.get().remote().getTextDocumentService().resolveCodeAction(held.getRight())
                .get(TIMEOUT_S, TimeUnit.SECONDS);
        if (resolved == null) {
            return action;
        }
        synchronized (this) {
            actions.put(action.ref(), Either.forRight(resolved));
        }
        return action(Either.forRight(resolved), action.ref(), this::fileOf);
    }

    @Override
    public void execute(Path file, Lsp.Action action) throws Exception {
        var held = kept(action);
        var command = held.isLeft() ? held.getLeft() : held.getRight().getCommand();
        var server = existing(file);
        if (command == null || server.isEmpty() || !lists(server.get().capabilities(), command.getCommand())) {
            return; // a command the server never listed is for the editor itself
        }
        server.get().remote().getWorkspaceService().executeCommand(new ExecuteCommandParams(command.getCommand(),
                command.getArguments() == null ? List.of() : command.getArguments())).get(TIMEOUT_S, TimeUnit.SECONDS);
    }

    /** What the server gave for {@code action}, as kept when it was listed. */
    private synchronized Either<Command, CodeAction> kept(Lsp.Action action) {
        var held = actions.get(action.ref());
        if (held == null) {
            throw new IllegalStateException("the server's list of actions is gone: ask for the actions again");
        }
        return held;
    }

    /** Whether the server lists {@code command} among those it runs. */
    static boolean lists(ServerCapabilities caps, String command) {
        var provider = caps.getExecuteCommandProvider();
        return provider != null && provider.getCommands() != null && provider.getCommands().contains(command);
    }

    /** Whether the server checks a place before renaming there. */
    static boolean prepares(ServerCapabilities caps) {
        var rename = caps.getRenameProvider();
        return rename != null && rename.isRight() && Boolean.TRUE.equals(rename.getRight().getPrepareProvider());
    }

    /** Whether the server renames symbols at all. */
    static boolean renames(ServerCapabilities caps) {
        var rename = caps.getRenameProvider();
        return rename != null && (rename.isRight() || Boolean.TRUE.equals(rename.getLeft()));
    }

    /** Whether the server fills in an action's edit when asked. */
    static boolean resolves(ServerCapabilities caps) {
        var provider = caps.getCodeActionProvider();
        return provider != null && provider.isRight() && Boolean.TRUE.equals(provider.getRight().getResolveProvider());
    }

    /** What a server answered to a rename check: nothing, a span, a span with its name, or "as the client likes". */
    static Lsp.Preparation preparation(Either3<Range, PrepareRenameResult, PrepareRenameDefaultBehavior> found) {
        if (found == null) {
            return new Lsp.Unrenamable();
        }
        if (found.isFirst()) {
            return new Lsp.Renamable(span(found.getFirst()), "");
        }
        if (found.isSecond()) {
            return new Lsp.Renamable(span(found.getSecond().getRange()), found.getSecond().getPlaceholder() == null ? ""
                    : found.getSecond().getPlaceholder());
        }
        return found.getThird().isDefaultBehavior() ? new Lsp.Unprepared() : new Lsp.Unrenamable();
    }

    /**
     * A server's workspace edit as a value: {@code documentChanges} when it has any, else {@code changes}. File
     * operations and documents that are not files go to {@code unsupported}, which makes the edit refused whole.
     */
    static Lsp.WorkspaceEdit workspaceEdit(org.eclipse.lsp4j.WorkspaceEdit edit) {
        return workspaceEdit(edit, LspClients::pathOf);
    }

    /** {@link #workspaceEdit(org.eclipse.lsp4j.WorkspaceEdit)} with {@code fileOf} turning each URI into a path. */
    static Lsp.WorkspaceEdit workspaceEdit(org.eclipse.lsp4j.WorkspaceEdit edit, java.util.function.Function<String, Path> fileOf) {
        if (edit == null) {
            return Lsp.WorkspaceEdit.EMPTY;
        }
        var files = new java.util.LinkedHashMap<Path, List<Lsp.Edit>>();
        var versions = new java.util.LinkedHashMap<Path, Integer>();
        var unsupported = new ArrayList<String>();
        if (edit.getDocumentChanges() != null && !edit.getDocumentChanges().isEmpty()) {
            for (var change : edit.getDocumentChanges()) {
                if (change.isLeft()) {
                    TextDocumentEdit text = change.getLeft();
                    collect(files, versions, unsupported, fileOf, text.getTextDocument().getUri(),
                            text.getTextDocument().getVersion(), text.getEdits());
                } else {
                    unsupported.add(describe(change.getRight()));
                }
            }
        } else if (edit.getChanges() != null) {
            edit.getChanges().forEach((uri, edits) -> collect(files, versions, unsupported, fileOf, uri, null, edits));
        }
        return new Lsp.WorkspaceEdit(files, unsupported, versions);
    }

    /** The file a {@code file:} URI names, as an absolute normalised path. */
    private static Path pathOf(String uri) {
        return Path.of(URI.create(uri)).toAbsolutePath().normalize();
    }

    /**
     * {@code file} as the client knows it: the path of the open document that is the same file (another spelling:
     * a link, another case, another Unicode form), else {@code file}.
     */
    private Path fileOf(String uri) {
        var path = pathOf(uri);
        List<Path> open = new ArrayList<>();
        synchronized (this) {
            if (docs.containsKey(path)) {
                return path;
            }
            docs.forEach((p, d) -> {
                if (d.open) {
                    open.add(p);
                }
            });
        }
        for (var p : open) {
            try {
                if (Files.isSameFile(p, path)) {
                    return p;
                }
            } catch (IOException e) {
                // one of them is not on disk: not the same file
            }
        }
        return path;
    }

    private static void collect(Map<Path, List<Lsp.Edit>> files, Map<Path, Integer> versions, List<String> unsupported,
                                java.util.function.Function<String, Path> fileOf, String uri, Integer version,
                                List<org.eclipse.lsp4j.TextEdit> edits) {
        Path file;
        try {
            file = fileOf.apply(uri);
        } catch (IllegalArgumentException | java.nio.file.FileSystemNotFoundException e) {
            unsupported.add("change " + uri + ", which is not a file");
            return;
        }
        var list = files.computeIfAbsent(file, f -> new ArrayList<>());
        for (var e : edits) {
            list.add(new Lsp.Edit(span(e.getRange()), e.getNewText()));
        }
        if (version != null && !edits.isEmpty()) {
            var before = versions.putIfAbsent(file, version);
            if (before != null && !before.equals(version)) {
                unsupported.add("change " + file.getFileName() + " as it was at two different versions");
            }
        }
    }

    private static String describe(org.eclipse.lsp4j.ResourceOperation op) {
        return switch (op) {
            case org.eclipse.lsp4j.CreateFile c -> "create " + name(c.getUri());
            case org.eclipse.lsp4j.RenameFile r -> "rename " + name(r.getOldUri()) + " to " + name(r.getNewUri());
            case org.eclipse.lsp4j.DeleteFile d -> "delete " + name(d.getUri());
            default -> "change files";
        };
    }

    /** The last part of a URI, for a message. */
    private static String name(String uri) {
        int slash = uri.lastIndexOf('/');
        return slash >= 0 && slash < uri.length() - 1 ? uri.substring(slash + 1) : uri;
    }

    /** A listed code action, or a bare command, as a value; {@code ref} names it for later. */
    static Lsp.Action action(Either<Command, CodeAction> item, long ref) {
        return action(item, ref, LspClients::pathOf);
    }

    private static Lsp.Action action(Either<Command, CodeAction> item, long ref, java.util.function.Function<String, Path> fileOf) {
        if (item.isLeft()) {
            return new Lsp.Action(item.getLeft().getTitle() == null ? "" : item.getLeft().getTitle(), "", Optional.empty(),
                    true, ref);
        }
        var a = item.getRight();
        return new Lsp.Action(a.getTitle() == null ? "" : a.getTitle(), a.getKind() == null ? "" : a.getKind(),
                a.getEdit() == null ? Optional.empty() : Optional.of(workspaceEdit(a.getEdit(), fileOf)), a.getCommand() != null,
                ref);
    }

    private static org.eclipse.lsp4j.Diagnostic diagnostic(Lsp.Diagnostic d) {
        return new org.eclipse.lsp4j.Diagnostic(range(d.span()), d.message(), switch (d.severity()) {
            case ERROR -> org.eclipse.lsp4j.DiagnosticSeverity.Error;
            case WARNING -> org.eclipse.lsp4j.DiagnosticSeverity.Warning;
            case INFO -> org.eclipse.lsp4j.DiagnosticSeverity.Information;
            case HINT -> org.eclipse.lsp4j.DiagnosticSeverity.Hint;
        }, d.source().isEmpty() ? null : d.source());
    }

    private static Range range(Lsp.Span s) {
        return new Range(position(s.start()), position(s.end()));
    }

    @Override
    public void events(Consumer<Lsp.Event> emit) throws InterruptedException {
        while (true) {
            emit.accept(events.take());
        }
    }

    // ---- servers ---------------------------------------------------------------------------------

    /** The server for {@code file}'s language, if it was started. */
    private Optional<Server> existing(Path file) throws Exception {
        CompletableFuture<Server> f;
        synchronized (this) {
            var d = docs.get(file);
            if (d == null || d.language == null) {
                return Optional.empty();
            }
            f = servers.entrySet().stream().filter(e -> e.getKey().startsWith(d.language + "@"))
                    .map(Map.Entry::getValue).findFirst().orElse(null);
        }
        return f == null ? Optional.empty() : Optional.ofNullable(f.get(TIMEOUT_S * 6, TimeUnit.SECONDS));
    }

    /** The server for {@code spec} in {@code root}, started if it is not yet; empty when none is installed. */
    private Optional<Server> server(Path root, Spec spec) throws Exception {
        CompletableFuture<Server> f;
        boolean start = false;
        var key = spec.id() + "@" + root;
        synchronized (this) {
            f = servers.get(key);
            if (f == null) {
                var command = command(spec, config(root).of(spec.id()));
                if (command.isEmpty()) {
                    if (missing.add(spec.id())) {
                        events.add(Lsp.Status.missing(spec.id(), spec.install(Platform.current()).orElse("see its website")));
                    }
                    return Optional.empty();
                }
                f = new CompletableFuture<>();
                servers.put(key, f);
                start = true;
            }
        }
        if (start) {
            try {
                var config = config(root);
                f.complete(launch(root, spec, command(spec, config.of(spec.id())).orElseThrow(), config));
            } catch (Exception e) {
                events.add(Lsp.Status.failed(spec.id(), String.valueOf(e.getMessage())));
                f.complete(null);
            }
        }
        return Optional.ofNullable(f.get(TIMEOUT_S * 6, TimeUnit.SECONDS));
    }

    @SuppressWarnings("deprecation") // rootUri: older servers read it, newer ones the workspace folders
    private Server launch(Path root, Spec spec, List<String> command, ServerConfig config) throws Exception {
        var name = Path.of(command.getFirst()).getFileName().toString();
        events.add(Lsp.Status.starting(spec.id(), name));
        var args = new ArrayList<>(command);
        if (spec.id().equals("java")) { // jdtls keeps its index in a data folder, one per project
            var data = home.resolve(".lotuspad").resolve("jdtls").resolve(Integer.toHexString(root.toString().hashCode()));
            Files.createDirectories(data);
            args.add("-data");
            args.add(data.toString());
        }
        var builder = new ProcessBuilder(args).directory(root.toFile());
        builder.environment().put("PATH", String.join(File.pathSeparator, path.stream().map(Path::toString).toList()));
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        var process = builder.start();
        var launcher = new LSPLauncher.Builder<JdtServer>().setLocalService(new Client(spec.id(), config))
                .setRemoteInterface(JdtServer.class).setInput(process.getInputStream())
                .setOutput(process.getOutputStream()).create();
        launcher.startListening();
        var remote = launcher.getRemoteProxy();
        boolean jdt = spec.id().equals("java");
        var init = new InitializeParams();
        init.setProcessId((int) ProcessHandle.current().pid());
        init.setRootUri(uri(root));
        init.setWorkspaceFolders(List.of(new WorkspaceFolder(uri(root), root.getFileName() == null ? "root"
                : root.getFileName().toString())));
        init.setClientInfo(new org.eclipse.lsp4j.ClientInfo("Lotuspad"));
        init.setCapabilities(capabilities());
        var options = jdt ? Optional.of(withClassFileContents(config.of(spec.id()).init())) : config.of(spec.id()).init();
        options.ifPresent(o -> init.setInitializationOptions(com.google.gson.JsonParser.parseString(o)));
        var offered = remote.initialize(init).get(TIMEOUT_S * 6, TimeUnit.SECONDS);
        remote.initialized(new InitializedParams());
        config.section(spec.id(), "").ifPresent(settings -> remote.getWorkspaceService().didChangeConfiguration(
                new org.eclipse.lsp4j.DidChangeConfigurationParams(settings)));
        events.add(Lsp.Status.ready(spec.id(), name));
        ClassFiles classFiles = jdt ? uri -> remote.classFileContents(new TextDocumentIdentifier(uri))
                .get(TIMEOUT_S, TimeUnit.SECONDS) : ClassFiles.NONE;
        return new Server(spec.id(), root, process, remote, false,
                offered == null || offered.getCapabilities() == null ? new ServerCapabilities() : offered.getCapabilities(),
                classFiles);
    }

    /**
     * jdtls's initialization options ({@code user}'s, when the user set any) with {@code
     * extendedClientCapabilities.classFileContentsSupport} on: the client can ask for the text of a class in the JDK or in
     * a jar ({@code java/classFileContents}), so jdtls names such places with {@code jdt://} addresses.
     *
     * @throws IllegalArgumentException when {@code user} is not a JSON object
     */
    static String withClassFileContents(Optional<String> user) {
        var root = user.map(u -> com.google.gson.JsonParser.parseString(u)).orElseGet(com.google.gson.JsonObject::new);
        if (!root.isJsonObject()) {
            throw new IllegalArgumentException("the initialization options of the java server must be a JSON object");
        }
        var options = root.getAsJsonObject();
        var extended = options.has("extendedClientCapabilities") && options.get("extendedClientCapabilities").isJsonObject()
                ? options.getAsJsonObject("extendedClientCapabilities") : new com.google.gson.JsonObject();
        extended.addProperty("classFileContentsSupport", true);
        options.add("extendedClientCapabilities", extended);
        return options.toString();
    }

    static ClientCapabilities capabilities() {
        var text = new TextDocumentClientCapabilities();
        text.setSynchronization(new SynchronizationCapabilities(false, false, true));
        var completion = new CompletionCapabilities(new CompletionItemCapabilities(true));
        text.setCompletion(completion);
        text.setHover(new HoverCapabilities(List.of(MarkupKind.MARKDOWN, MarkupKind.PLAINTEXT), false));
        text.setPublishDiagnostics(new PublishDiagnosticsCapabilities(true));
        text.setDefinition(new org.eclipse.lsp4j.DefinitionCapabilities(false));
        text.setFormatting(new org.eclipse.lsp4j.FormattingCapabilities(false));
        text.setRangeFormatting(new org.eclipse.lsp4j.RangeFormattingCapabilities(false));
        text.setReferences(new org.eclipse.lsp4j.ReferencesCapabilities(false));
        text.setImplementation(new ImplementationCapabilities(false));
        text.setDeclaration(new org.eclipse.lsp4j.DeclarationCapabilities(false));
        text.setCallHierarchy(new org.eclipse.lsp4j.CallHierarchyCapabilities(false));
        text.setDocumentHighlight(new DocumentHighlightCapabilities(false));
        text.setSignatureHelp(new SignatureHelpCapabilities(
                new SignatureInformationCapabilities(List.of(MarkupKind.MARKDOWN, MarkupKind.PLAINTEXT)), false));
        text.setTypeDefinition(new TypeDefinitionCapabilities(false));
        var rename = new RenameCapabilities();
        rename.setPrepareSupport(true);
        text.setRename(rename);
        var literal = new CodeActionLiteralSupportCapabilities(new CodeActionKindCapabilities(List.of("quickfix",
                "refactor", "refactor.extract", "refactor.inline", "refactor.rewrite", "source",
                "source.organizeImports", "source.fixAll")));
        var codeAction = new CodeActionCapabilities(literal, false);
        codeAction.setResolveSupport(new CodeActionResolveSupportCapabilities(List.of("edit")));
        codeAction.setDataSupport(true); // the action goes back to the server whole, data included, to resolve it
        text.setCodeAction(codeAction);
        var kinds = new org.eclipse.lsp4j.SymbolKindCapabilities(List.of(org.eclipse.lsp4j.SymbolKind.values()));
        var documentSymbol = new org.eclipse.lsp4j.DocumentSymbolCapabilities(kinds);
        documentSymbol.setHierarchicalDocumentSymbolSupport(true);
        text.setDocumentSymbol(documentSymbol);
        var caps = new ClientCapabilities();
        caps.setTextDocument(text);
        var workspace = new org.eclipse.lsp4j.WorkspaceClientCapabilities();
        workspace.setWorkspaceFolders(true);
        workspace.setConfiguration(true);
        workspace.setApplyEdit(true);
        workspace.setDidChangeWatchedFiles(new org.eclipse.lsp4j.DidChangeWatchedFilesCapabilities(false)); // sent for what the editor writes, nothing is registered
        var edits = new WorkspaceEditCapabilities();
        edits.setDocumentChanges(true); // converted; resource operations are not declared: no file operations
        workspace.setWorkspaceEdit(edits);
        workspace.setSymbol(new org.eclipse.lsp4j.SymbolCapabilities(kinds)); // no resolve support: ranges only
        caps.setWorkspace(workspace);
        return caps;
    }

    /** Why {@code edit} is for text the server no longer has: a version it names is not the one last sent. */
    private synchronized Optional<String> stale(Lsp.WorkspaceEdit edit) {
        for (var entry : edit.versions().entrySet()) {
            var d = docs.get(entry.getKey());
            if (d != null && d.open && d.version != entry.getValue()) {
                return Optional.of(entry.getKey().getFileName() + " is at version " + d.version
                        + " but the edit is for version " + entry.getValue());
            }
        }
        return Optional.empty();
    }

    /** The text of each open document as the servers last had it. */
    private synchronized Map<Path, String> sentTexts() {
        var out = new HashMap<Path, String>();
        docs.forEach((p, d) -> {
            if (d.open) {
                out.put(p, d.text.toString());
            }
        });
        return out;
    }

    /** What the servers say to the editor. */
    private final class Client implements LanguageClient {

        /** The language of the server this client answers, and the settings it is given. */
        private final String language;
        private final ServerConfig config;

        Client(String language, ServerConfig config) {
            this.language = language;
            this.config = config;
        }

        @Override
        public void telemetryEvent(Object object) {
        }

        @Override
        public void publishDiagnostics(PublishDiagnosticsParams params) {
            var out = new ArrayList<Lsp.Diagnostic>();
            var named = file(params.getUri());
            if (named.isEmpty()) {
                return; // a place that is not a file (a class in a jar) has no tab to underline
            }
            var file = named.get();
            synchronized (LspClients.this) {
                published.put(file, List.copyOf(params.getDiagnostics()));
                publishes.merge(file, 1L, Long::sum);
                LspClients.this.notifyAll();
            }
            for (var d : params.getDiagnostics()) {
                var severity = d.getSeverity() == null ? Lsp.Severity.ERROR : switch (d.getSeverity()) {
                    case Error -> Lsp.Severity.ERROR;
                    case Warning -> Lsp.Severity.WARNING;
                    case Information -> Lsp.Severity.INFO;
                    case Hint -> Lsp.Severity.HINT;
                };
                if (severity == Lsp.Severity.HINT) {
                    continue; // hints (unused, deprecated) are for fading text, not for underlines
                }
                out.add(new Lsp.Diagnostic(span(d.getRange()), severity, d.getMessage(),
                        d.getSource() == null ? "" : d.getSource()));
            }
            events.add(new Lsp.Diagnostics(file, out));
        }

        @Override
        public void showMessage(MessageParams params) {
        }

        @Override
        public CompletableFuture<MessageActionItem> showMessageRequest(ShowMessageRequestParams params) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void logMessage(MessageParams params) {
        }

        @Override
        public CompletableFuture<Void> registerCapability(org.eclipse.lsp4j.RegistrationParams params) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Void> unregisterCapability(org.eclipse.lsp4j.UnregistrationParams params) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<List<Object>> configuration(org.eclipse.lsp4j.ConfigurationParams params) {
            var out = new ArrayList<Object>();
            for (var item : params.getItems()) { // null: the server's own default
                out.add(config.section(language, item.getSection()).orElse(null));
            }
            return CompletableFuture.completedFuture(out);
        }

        @Override
        public CompletableFuture<List<WorkspaceFolder>> workspaceFolders() {
            return CompletableFuture.completedFuture(List.of());
        }

        @Override
        public CompletableFuture<Void> createProgress(org.eclipse.lsp4j.WorkDoneProgressCreateParams params) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void notifyProgress(org.eclipse.lsp4j.ProgressParams params) {
        }

        @Override
        public CompletableFuture<ApplyWorkspaceEditResponse> applyEdit(ApplyWorkspaceEditParams params) {
            var edit = workspaceEdit(params.getEdit(), LspClients.this::fileOf);
            var stale = stale(edit);
            if (stale.isPresent()) {
                var refused = new ApplyWorkspaceEditResponse(false);
                refused.setFailureReason(stale.get());
                return CompletableFuture.completedFuture(refused);
            }
            events.add(new Lsp.ApplyEdit(params.getLabel() == null ? "Edit from the server" : params.getLabel(), edit,
                    sentTexts()));
            // The answer does not wait for the app: the edit is handed over, and the server hears "applied" unless
            // it asks for what is refused at sight (file operations, overlapping edits, a version that is not the
            // one last sent). The app may still drop it later (text changed, a file unwritable) and says so to the
            // user, not to the server.
            var refusal = Lsp.refusal(edit);
            var answer = new ApplyWorkspaceEditResponse(refusal.isEmpty());
            refusal.ifPresent(answer::setFailureReason);
            return CompletableFuture.completedFuture(answer);
        }

        @Override
        public CompletableFuture<Void> refreshSemanticTokens() {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Void> refreshCodeLenses() {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Void> refreshInlayHints() {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Void> refreshInlineValues() {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Void> refreshDiagnostics() {
            return CompletableFuture.completedFuture(null);
        }
    }

    @Override
    public void restart() {
        close();
        synchronized (this) {
            docs.clear();
            missing.clear();
            published.clear();
        }
        configs.clear();
    }

    @Override
    public void close() {
        List<CompletableFuture<Server>> all;
        synchronized (this) {
            all = new ArrayList<>(servers.values());
            servers.clear();
        }
        for (var f : all) {
            var s = f.getNow(null);
            if (s == null) {
                continue;
            }
            try {
                s.remote().shutdown().get(2, TimeUnit.SECONDS);
                s.remote().exit();
            } catch (Exception e) {
                // it is going anyway
            }
            if (s.process() != null) {
                s.process().destroy();
            }
        }
    }

    // ---- installing servers ------------------------------------------------------------------------

    @Override
    public ServerManager servers() {
        return this;
    }

    /** The user's {@code servers.json}. */
    private Path userFile() {
        return home.resolve(".lotuspad").resolve(ServerConfig.FILE);
    }

    @Override
    public Inventory scan() {
        var config = read(userFile());
        var order = new java.util.LinkedHashSet<String>(ServerSources.BUILT_IN);
        ServerSources.ALL.forEach(x -> order.add(x.id()));
        SPECS.forEach(x -> order.add(x.id()));
        var out = new java.util.LinkedHashMap<String, Entry>();
        for (var id : order) {
            var spec = SPECS.stream().filter(x -> x.id().equals(id)).findFirst();
            if (spec.isEmpty()) {
                continue;
            }
            var entry = config.of(id);
            Optional<Path> onPath = Optional.empty();
            for (var c : entry.command().map(List::of).orElse(spec.get().commands())) {
                onPath = find(c.getFirst());
                if (onPath.isPresent()) {
                    break;
                }
            }
            boolean can = ServerSources.of(id).isPresent();
            out.put(id, new Entry(onPath, can ? managed.installed(id) : Optional.empty(), entry.origin(), can,
                    ServerSources.BUILT_IN.contains(id)));
        }
        return new Inventory(out, config.installsByItself());
    }

    @Override
    public String latest(String language) throws IOException {
        return managed.latest(language);
    }

    @Override
    public String install(String language, Consumer<Managed.Progress> progress) throws IOException {
        var version = managed.install(language, progress);
        synchronized (this) {
            missing.remove(language);
        }
        return version;
    }

    @Override
    public void remove(String language) throws IOException {
        managed.remove(language);
    }

    @Override
    public void choose(String language, ServerConfig.Source source) throws IOException {
        rewrite(c -> c.withSource(language, source));
    }

    @Override
    public void autoInstall(boolean on) throws IOException {
        rewrite(c -> c.withAutoInstall(on));
    }

    /**
     * Writes the user's {@code servers.json} as {@code change} makes it from what is there; refuses a file it cannot read
     * whole, so the user's own edits are never replaced by a guess. The file is written beside itself and moved in.
     */
    private synchronized void rewrite(java.util.function.UnaryOperator<ServerConfig> change) throws IOException {
        var file = userFile();
        var config = ServerConfig.EMPTY;
        if (Files.isRegularFile(file)) {
            var text = Files.readString(file);
            var read = ServerConfig.parse(text);
            if (!text.isBlank() && !read.problems().isEmpty()) {
                throw new IOException(file + " has problems, fix them first: " + String.join("; ", read.problems()));
            }
            config = read.config();
        }
        Files.createDirectories(file.getParent());
        var temp = Files.createTempFile(file.getParent(), "servers", ".tmp");
        try {
            Files.writeString(temp, change.apply(config).render() + "\n");
            try {
                Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
        configs.remove(file);
    }

    // ---- conversions -------------------------------------------------------------------------------

    /** What the servers call {@code p}: the place a library copy was made from, else its {@code file:} URI. */
    private String uri(Path p) {
        return library.originalOf(p).orElseGet(() -> fileUri(p));
    }

    private static String fileUri(Path p) {
        return p.toAbsolutePath().normalize().toUri().toString();
    }

    private static Position position(Lsp.Pos p) {
        return new Position(p.line(), p.character());
    }

    private static Lsp.Span span(Range r) {
        return new Lsp.Span(new Lsp.Pos(Math.max(0, r.getStart().getLine()), Math.max(0, r.getStart().getCharacter())),
                new Lsp.Pos(Math.max(0, r.getEnd().getLine()), Math.max(0, r.getEnd().getCharacter())));
    }

    private static String languageId(Path file, Spec spec) {
        var name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (spec.id().equals("typescript")) {
            return name.endsWith(".tsx") ? "typescriptreact" : name.endsWith(".jsx") ? "javascriptreact"
                    : name.endsWith(".ts") ? "typescript" : "javascript";
        }
        if (spec.id().equals("c")) {
            return name.matches(".*\\.(cc|cpp|cxx|hpp|hh)$") ? "cpp" : name.endsWith(".m") ? "objective-c"
                    : name.endsWith(".mm") ? "objective-cpp" : "c";
        }
        return spec.id();
    }

    /** Where to look for servers: {@link SearchPath#ofLoginShell()}. */
    static List<Path> searchPath() {
        return SearchPath.ofLoginShell();
    }
}
