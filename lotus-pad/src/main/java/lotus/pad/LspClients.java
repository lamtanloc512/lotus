package lotus.pad;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.LanguageServer;

/**
 * The language servers installed on this machine, spoken to through LSP4J: one server per language and
 * folder, started when the first file of its language opens, found on the login shell's {@code PATH} (an
 * app started from the Dock gets a short one). Documents are sent whole on each change.
 *
 * <p>An engine (OOP): thread-safe; every method may block; {@link #close} stops the servers.
 */
final class LspClients implements LanguagePort, AutoCloseable {

    /**
     * A language and the servers that can serve it, in order of preference.
     *
     * @param id         the protocol's language id
     * @param extensions file extensions, lower case, without the dot
     * @param commands   commands that start a server speaking on its standard streams
     * @param install    how to get one, for the status bar
     */
    record Spec(String id, List<String> extensions, List<List<String>> commands, String install) {
    }

    /** The servers Lotuspad knows how to start. */
    static final List<Spec> SPECS = List.of(
            new Spec("java", List.of("java"), List.of(List.of("jdtls")), "brew install jdtls"),
            new Spec("python", List.of("py", "pyi"), List.of(List.of("pyright-langserver", "--stdio"),
                    List.of("basedpyright-langserver", "--stdio"), List.of("pylsp")), "npm i -g pyright"),
            new Spec("typescript", List.of("ts", "tsx", "js", "jsx", "mjs", "cjs"),
                    List.of(List.of("typescript-language-server", "--stdio")),
                    "npm i -g typescript typescript-language-server"),
            new Spec("rust", List.of("rs"), List.of(List.of("rust-analyzer")), "rustup component add rust-analyzer"),
            new Spec("go", List.of("go"), List.of(List.of("gopls")), "go install golang.org/x/tools/gopls@latest"),
            new Spec("c", List.of("c", "h", "cc", "cpp", "cxx", "hpp", "hh", "m", "mm"), List.of(List.of("clangd")),
                    "xcode-select --install"),
            new Spec("kotlin", List.of("kt", "kts"), List.of(List.of("kotlin-language-server")),
                    "brew install kotlin-language-server"),
            new Spec("swift", List.of("swift"), List.of(List.of("sourcekit-lsp"), List.of("xcrun", "sourcekit-lsp")),
                    "install Xcode"),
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
    private final BlockingQueue<Lsp.Event> events = new LinkedBlockingQueue<>();
    private final Map<String, CompletableFuture<Server>> servers = new HashMap<>(); // guarded by this
    private final Map<Path, Doc> docs = new HashMap<>(); // guarded by this
    private final java.util.Set<String> missing = new java.util.HashSet<>(); // guarded by this

    /** A running server. */
    private record Server(String language, Process process, LanguageServer remote, boolean incrementalOnly) {
    }

    /** What a server knows of a document: the last update sent, and its version. */
    private static final class Doc {
        long seq;
        int version;
        boolean open;
        String language;
    }

    /** Servers found on {@code path}: the directories searched, in order. */
    LspClients(List<Path> path) {
        this.path = List.copyOf(path);
    }

    /** Servers found where the user's login shell looks, and where package managers put them. */
    static LspClients ofLoginShell() {
        return new LspClients(searchPath());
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
        return command(spec.get()).isPresent() ? Optional.of(spec.get().id()) : Optional.empty();
    }

    /** The first of {@code spec}'s commands whose program is installed, with the program's full path. */
    Optional<List<String>> command(Spec spec) {
        for (var c : spec.commands()) {
            var found = find(c.getFirst());
            if (found.isPresent()) {
                var full = new ArrayList<>(c);
                full.set(0, found.get().toString());
                return Optional.of(full);
            }
        }
        return Optional.empty();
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
        update(root, file, text, seq, false);
    }

    @Override
    public void change(Path root, Path file, String text, long seq) throws Exception {
        update(root, file, text, seq, false);
    }

    private void update(Path root, Path file, String text, long seq, boolean closing) throws Exception {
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
            var uri = uri(file);
            var remote = server.get().remote().getTextDocumentService();
            if (!d.open) {
                d.open = true;
                d.version = 1;
                d.language = spec.get().id();
                remote.didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(uri, languageId(file, spec.get()), 1, text)));
            } else {
                d.version++;
                remote.didChange(new DidChangeTextDocumentParams(new VersionedTextDocumentIdentifier(uri, d.version),
                        List.of(new TextDocumentContentChangeEvent(text))));
            }
        }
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
            server.get().remote().getTextDocumentService().didClose(new DidCloseTextDocumentParams(
                    new TextDocumentIdentifier(uri(file))));
        }
        events.add(new Lsp.Diagnostics(file, List.of()));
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
        return locations(server.get().remote().getTextDocumentService()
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
    public List<Lsp.Location> implementation(Path file, Lsp.Pos at) throws Exception {
        var server = existing(file);
        if (server.isEmpty()) {
            return List.of();
        }
        return locations(server.get().remote().getTextDocumentService()
                .implementation(new ImplementationParams(new TextDocumentIdentifier(uri(file)), position(at)))
                .get(TIMEOUT_S, TimeUnit.SECONDS));
    }

    @Override
    public List<Lsp.Location> typeDefinition(Path file, Lsp.Pos at) throws Exception {
        var server = existing(file);
        if (server.isEmpty()) {
            return List.of();
        }
        return locations(server.get().remote().getTextDocumentService()
                .typeDefinition(new TypeDefinitionParams(new TextDocumentIdentifier(uri(file)), position(at)))
                .get(TIMEOUT_S, TimeUnit.SECONDS));
    }

    /** The places a server answered with, as locations or as links (their selection). */
    private static List<Lsp.Location> locations(Either<List<? extends Location>, List<? extends LocationLink>> result) {
        var out = new ArrayList<Lsp.Location>();
        if (result == null) {
            return out;
        }
        if (result.isLeft()) {
            for (var l : result.getLeft()) {
                out.add(new Lsp.Location(Path.of(URI.create(l.getUri())), span(l.getRange())));
            }
        } else {
            for (var l : result.getRight()) {
                out.add(new Lsp.Location(Path.of(URI.create(l.getTargetUri())), span(l.getTargetSelectionRange())));
            }
        }
        return out;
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
        var out = new ArrayList<Lsp.Location>();
        if (found != null) {
            for (var l : found) {
                out.add(new Lsp.Location(Path.of(URI.create(l.getUri())), span(l.getRange())));
            }
        }
        return out;
    }

    // ---- symbols -----------------------------------------------------------------------------------

    @Override
    public List<Lsp.Symbol> documentSymbols(Path file) throws Exception {
        var server = existing(file);
        if (server.isEmpty()) {
            return List.of();
        }
        try {
            return documentAnswer(file, server.get().remote().getTextDocumentService()
                    .documentSymbol(new org.eclipse.lsp4j.DocumentSymbolParams(new TextDocumentIdentifier(uri(file))))
                    .get(TIMEOUT_S, TimeUnit.SECONDS));
        } catch (java.util.concurrent.ExecutionException e) {
            if (unsupported(e)) {
                return List.of();
            }
            throw e;
        }
    }

    @Override
    public List<Lsp.Symbol> workspaceSymbols(String query) throws Exception {
        List<CompletableFuture<Server>> starts;
        synchronized (this) {
            starts = new ArrayList<>(servers.values());
        }
        var asked = new ArrayList<CompletableFuture<Either<List<? extends org.eclipse.lsp4j.SymbolInformation>,
                List<? extends org.eclipse.lsp4j.WorkspaceSymbol>>>>();
        for (var start : starts) {
            var server = start.getNow(null); // one still starting has no index to ask yet
            if (server != null) {
                asked.add(server.remote().getWorkspaceService().symbol(new org.eclipse.lsp4j.WorkspaceSymbolParams(query)));
            }
        }
        var out = new ArrayList<Lsp.Symbol>();
        Exception failure = null;
        boolean answered = false;
        for (var request : asked) {
            try {
                out.addAll(workspaceAnswer(request.get(TIMEOUT_S, TimeUnit.SECONDS)));
                answered = true;
            } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
                if (!(e instanceof java.util.concurrent.ExecutionException x && unsupported(x))) {
                    failure = e;
                }
            }
        }
        if (!answered && failure != null) {
            throw failure;
        }
        return out;
    }

    @Override
    public synchronized boolean running() {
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
            return "file".equals(u.getScheme()) ? Optional.of(Path.of(u)) : Optional.empty();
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
                var command = command(spec);
                if (command.isEmpty()) {
                    if (missing.add(spec.id())) {
                        events.add(new Lsp.Status(spec.id(), "No " + spec.id() + " server (" + spec.install() + ")"));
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
                f.complete(launch(root, spec, command(spec).orElseThrow()));
            } catch (Exception e) {
                events.add(new Lsp.Status(spec.id(), spec.id() + " server failed: " + e.getMessage()));
                f.complete(null);
            }
        }
        return Optional.ofNullable(f.get(TIMEOUT_S * 6, TimeUnit.SECONDS));
    }

    @SuppressWarnings("deprecation") // rootUri: older servers read it, newer ones the workspace folders
    private Server launch(Path root, Spec spec, List<String> command) throws Exception {
        var name = Path.of(command.getFirst()).getFileName().toString();
        events.add(new Lsp.Status(spec.id(), "Starting " + name + "…"));
        var args = new ArrayList<>(command);
        if (spec.id().equals("java")) { // jdtls keeps its index in a data folder, one per project
            var data = Path.of(System.getProperty("user.home"), ".lotuspad", "jdtls",
                    Integer.toHexString(root.toString().hashCode()));
            Files.createDirectories(data);
            args.add("-data");
            args.add(data.toString());
        }
        var builder = new ProcessBuilder(args).directory(root.toFile());
        builder.environment().put("PATH", String.join(File.pathSeparator, path.stream().map(Path::toString).toList()));
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        var process = builder.start();
        var launcher = LSPLauncher.createClientLauncher(new Client(), process.getInputStream(), process.getOutputStream());
        launcher.startListening();
        var remote = launcher.getRemoteProxy();
        var init = new InitializeParams();
        init.setProcessId((int) ProcessHandle.current().pid());
        init.setRootUri(uri(root));
        init.setWorkspaceFolders(List.of(new WorkspaceFolder(uri(root), root.getFileName() == null ? "root"
                : root.getFileName().toString())));
        init.setClientInfo(new org.eclipse.lsp4j.ClientInfo("Lotuspad"));
        init.setCapabilities(capabilities());
        remote.initialize(init).get(TIMEOUT_S * 6, TimeUnit.SECONDS);
        remote.initialized(new InitializedParams());
        events.add(new Lsp.Status(spec.id(), name + " ready"));
        return new Server(spec.id(), process, remote, false);
    }

    private static ClientCapabilities capabilities() {
        var text = new TextDocumentClientCapabilities();
        text.setSynchronization(new SynchronizationCapabilities(false, false, true));
        var completion = new CompletionCapabilities(new CompletionItemCapabilities(true));
        text.setCompletion(completion);
        text.setHover(new HoverCapabilities(List.of(MarkupKind.MARKDOWN, MarkupKind.PLAINTEXT), false));
        text.setPublishDiagnostics(new PublishDiagnosticsCapabilities(true));
        text.setDefinition(new org.eclipse.lsp4j.DefinitionCapabilities(false));
        text.setFormatting(new org.eclipse.lsp4j.FormattingCapabilities(false));
        text.setReferences(new org.eclipse.lsp4j.ReferencesCapabilities(false));
        text.setImplementation(new ImplementationCapabilities(false));
        text.setDocumentHighlight(new DocumentHighlightCapabilities(false));
        text.setSignatureHelp(new SignatureHelpCapabilities(
                new SignatureInformationCapabilities(List.of(MarkupKind.MARKDOWN, MarkupKind.PLAINTEXT)), false));
        text.setTypeDefinition(new TypeDefinitionCapabilities(false));
        var kinds = new org.eclipse.lsp4j.SymbolKindCapabilities(List.of(org.eclipse.lsp4j.SymbolKind.values()));
        var documentSymbol = new org.eclipse.lsp4j.DocumentSymbolCapabilities(kinds);
        documentSymbol.setHierarchicalDocumentSymbolSupport(true);
        text.setDocumentSymbol(documentSymbol);
        var caps = new ClientCapabilities();
        caps.setTextDocument(text);
        var workspace = new org.eclipse.lsp4j.WorkspaceClientCapabilities();
        workspace.setWorkspaceFolders(true);
        workspace.setConfiguration(true);
        workspace.setSymbol(new org.eclipse.lsp4j.SymbolCapabilities(kinds)); // no resolve support: ranges only
        caps.setWorkspace(workspace);
        return caps;
    }

    /** What the servers say to the editor. */
    private final class Client implements LanguageClient {

        @Override
        public void telemetryEvent(Object object) {
        }

        @Override
        public void publishDiagnostics(PublishDiagnosticsParams params) {
            var out = new ArrayList<Lsp.Diagnostic>();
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
            events.add(new Lsp.Diagnostics(Path.of(URI.create(params.getUri())), out));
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
            for (int i = 0; i < params.getItems().size(); i++) {
                out.add(null); // no settings: each server's defaults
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
        public CompletableFuture<org.eclipse.lsp4j.ApplyWorkspaceEditResponse> applyEdit(
                org.eclipse.lsp4j.ApplyWorkspaceEditParams params) {
            return CompletableFuture.completedFuture(new org.eclipse.lsp4j.ApplyWorkspaceEditResponse(false));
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
            s.process().destroy();
        }
    }

    // ---- conversions -------------------------------------------------------------------------------

    private static String uri(Path p) {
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

    /**
     * Where to look for servers: the login shell's {@code PATH} (read once, as editors do, since an app
     * started from the Dock does not get it), this process's, and where package managers put programs.
     */
    static List<Path> searchPath() {
        var dirs = new LinkedHashSet<String>();
        var shell = Optional.ofNullable(System.getenv("SHELL")).orElse("/bin/zsh");
        try {
            var p = new ProcessBuilder(shell, "-l", "-c", "printf %s \"$PATH\"").redirectErrorStream(false).start();
            if (p.waitFor(3, TimeUnit.SECONDS) && p.exitValue() == 0) {
                var out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
                dirs.addAll(List.of(out.split(File.pathSeparator)));
            } else {
                p.destroy();
            }
        } catch (IOException | InterruptedException e) {
            // no login shell: what this process has, and the usual places
        }
        dirs.addAll(List.of(Optional.ofNullable(System.getenv("PATH")).orElse("").split(File.pathSeparator)));
        var home = System.getProperty("user.home");
        dirs.addAll(List.of("/opt/homebrew/bin", "/usr/local/bin", home + "/.local/bin", home + "/.cargo/bin",
                home + "/go/bin", home + "/.npm-global/bin", home + "/.bun/bin", "/usr/bin", "/bin"));
        var out = new ArrayList<Path>();
        for (var d : dirs) {
            if (!d.isBlank()) {
                out.add(Path.of(d));
            }
        }
        return out;
    }
}
