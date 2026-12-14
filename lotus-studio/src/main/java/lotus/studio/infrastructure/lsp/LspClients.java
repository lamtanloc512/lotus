package lotus.studio.infrastructure.lsp;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.StandardProtocolFamily;
import java.net.URI;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.ServerSocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import lotus.api.Platform;
import lotus.api.Rope;
import lotus.core.Report;
import lotus.process.Programs;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.Managed;
import lotus.studio.domain.lsp.ServerConfig;
import lotus.studio.domain.lsp.Snippet;
import lotus.studio.domain.lsp.Trust;
import lotus.studio.domain.settings.SettingsJson;
import org.eclipse.lsp4j.ApplyWorkspaceEditParams;
import org.eclipse.lsp4j.ApplyWorkspaceEditResponse;
import org.eclipse.lsp4j.CallHierarchyCapabilities;
import org.eclipse.lsp4j.CallHierarchyIncomingCall;
import org.eclipse.lsp4j.CallHierarchyIncomingCallsParams;
import org.eclipse.lsp4j.CallHierarchyItem;
import org.eclipse.lsp4j.CallHierarchyOutgoingCall;
import org.eclipse.lsp4j.CallHierarchyOutgoingCallsParams;
import org.eclipse.lsp4j.CallHierarchyPrepareParams;
import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.ClientInfo;
import org.eclipse.lsp4j.CodeAction;
import org.eclipse.lsp4j.CodeActionCapabilities;
import org.eclipse.lsp4j.CodeActionContext;
import org.eclipse.lsp4j.CodeActionKindCapabilities;
import org.eclipse.lsp4j.CodeActionLiteralSupportCapabilities;
import org.eclipse.lsp4j.CodeActionParams;
import org.eclipse.lsp4j.CodeActionResolveSupportCapabilities;
import org.eclipse.lsp4j.Command;
import org.eclipse.lsp4j.CompletionCapabilities;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionItemCapabilities;
import org.eclipse.lsp4j.CompletionItemKind;
import org.eclipse.lsp4j.CompletionItemResolveSupportCapabilities;
import org.eclipse.lsp4j.CompletionParams;
import org.eclipse.lsp4j.ConfigurationParams;
import org.eclipse.lsp4j.CreateFile;
import org.eclipse.lsp4j.DeclarationCapabilities;
import org.eclipse.lsp4j.DeclarationParams;
import org.eclipse.lsp4j.DefinitionCapabilities;
import org.eclipse.lsp4j.DefinitionParams;
import org.eclipse.lsp4j.DeleteFile;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.DidChangeConfigurationParams;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidChangeWatchedFilesCapabilities;
import org.eclipse.lsp4j.DidChangeWatchedFilesParams;
import org.eclipse.lsp4j.DidCloseTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DidSaveTextDocumentParams;
import org.eclipse.lsp4j.DocumentFormattingParams;
import org.eclipse.lsp4j.DocumentHighlightCapabilities;
import org.eclipse.lsp4j.DocumentHighlightParams;
import org.eclipse.lsp4j.DocumentLinkCapabilities;
import org.eclipse.lsp4j.DocumentLinkParams;
import org.eclipse.lsp4j.DocumentRangeFormattingParams;
import org.eclipse.lsp4j.DocumentSymbol;
import org.eclipse.lsp4j.DocumentSymbolCapabilities;
import org.eclipse.lsp4j.DocumentSymbolParams;
import org.eclipse.lsp4j.ExecuteCommandParams;
import org.eclipse.lsp4j.FileChangeType;
import org.eclipse.lsp4j.FileEvent;
import org.eclipse.lsp4j.FoldingRangeCapabilities;
import org.eclipse.lsp4j.FoldingRangeRequestParams;
import org.eclipse.lsp4j.FormattingCapabilities;
import org.eclipse.lsp4j.FormattingOptions;
import org.eclipse.lsp4j.HoverCapabilities;
import org.eclipse.lsp4j.HoverParams;
import org.eclipse.lsp4j.ImplementationCapabilities;
import org.eclipse.lsp4j.ImplementationParams;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializedParams;
import org.eclipse.lsp4j.InlayHint;
import org.eclipse.lsp4j.InlayHintCapabilities;
import org.eclipse.lsp4j.InlayHintParams;
import org.eclipse.lsp4j.InlayHintWorkspaceCapabilities;
import org.eclipse.lsp4j.InsertTextFormat;
import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.LocationLink;
import org.eclipse.lsp4j.MarkupKind;
import org.eclipse.lsp4j.MessageActionItem;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.PrepareRenameDefaultBehavior;
import org.eclipse.lsp4j.PrepareRenameParams;
import org.eclipse.lsp4j.PrepareRenameResult;
import org.eclipse.lsp4j.ProgressParams;
import org.eclipse.lsp4j.PublishDiagnosticsCapabilities;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.RangeFormattingCapabilities;
import org.eclipse.lsp4j.ReferenceContext;
import org.eclipse.lsp4j.ReferenceParams;
import org.eclipse.lsp4j.ReferencesCapabilities;
import org.eclipse.lsp4j.RegistrationParams;
import org.eclipse.lsp4j.RenameCapabilities;
import org.eclipse.lsp4j.RenameFile;
import org.eclipse.lsp4j.RenameParams;
import org.eclipse.lsp4j.ResourceOperation;
import org.eclipse.lsp4j.SelectionRange;
import org.eclipse.lsp4j.SelectionRangeCapabilities;
import org.eclipse.lsp4j.SelectionRangeParams;
import org.eclipse.lsp4j.SemanticTokensCapabilities;
import org.eclipse.lsp4j.SemanticTokensClientCapabilitiesRequests;
import org.eclipse.lsp4j.SemanticTokensParams;
import org.eclipse.lsp4j.SemanticTokensWorkspaceCapabilities;
import org.eclipse.lsp4j.ServerCapabilities;
import org.eclipse.lsp4j.ShowMessageRequestParams;
import org.eclipse.lsp4j.SignatureHelpCapabilities;
import org.eclipse.lsp4j.SignatureHelpParams;
import org.eclipse.lsp4j.SignatureInformation;
import org.eclipse.lsp4j.SignatureInformationCapabilities;
import org.eclipse.lsp4j.SymbolCapabilities;
import org.eclipse.lsp4j.SymbolInformation;
import org.eclipse.lsp4j.SymbolKind;
import org.eclipse.lsp4j.SymbolKindCapabilities;
import org.eclipse.lsp4j.SynchronizationCapabilities;
import org.eclipse.lsp4j.TextDocumentClientCapabilities;
import org.eclipse.lsp4j.TextDocumentContentChangeEvent;
import org.eclipse.lsp4j.TextDocumentEdit;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.TextDocumentSyncKind;
import org.eclipse.lsp4j.TextEdit;
import org.eclipse.lsp4j.TypeDefinitionCapabilities;
import org.eclipse.lsp4j.TypeDefinitionParams;
import org.eclipse.lsp4j.UnregistrationParams;
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier;
import org.eclipse.lsp4j.WindowClientCapabilities;
import org.eclipse.lsp4j.WorkDoneProgressBegin;
import org.eclipse.lsp4j.WorkDoneProgressCreateParams;
import org.eclipse.lsp4j.WorkDoneProgressEnd;
import org.eclipse.lsp4j.WorkDoneProgressReport;
import org.eclipse.lsp4j.WorkspaceClientCapabilities;
import org.eclipse.lsp4j.WorkspaceEdit;
import org.eclipse.lsp4j.WorkspaceEditCapabilities;
import org.eclipse.lsp4j.WorkspaceFolder;
import org.eclipse.lsp4j.WorkspaceSymbol;
import org.eclipse.lsp4j.WorkspaceSymbolParams;
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.jsonrpc.messages.Either3;
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode;
import org.eclipse.lsp4j.jsonrpc.services.JsonNotification;
import org.eclipse.lsp4j.jsonrpc.services.JsonRequest;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.LanguageServer;

/**
 * The language servers installed on this machine, spoken to through LSP4J: one server per language
 * and folder, started when the first file of its language opens, found on the login shell's {@code
 * PATH} (an app started from the Dock gets a short one). Documents are sent whole on each change.
 *
 * <p>A place a server names that is not in the project (a class in the JDK or in a jar, a crate in
 * {@code ~/.cargo}) becomes a read-only copy on disk, so tabs, history and the model stay on paths
 * ({@link Library}); the servers are always asked about the original URI.
 *
 * <p>An engine (OOP): thread-safe; every method may block; {@link #close} stops the servers.
 */
public final class LspClients implements LanguagePort, ServerManager, AutoCloseable {

  /**
   * A language and the servers that can serve it, in order of preference.
   *
   * @param id the protocol's language id
   * @param extensions file extensions, lower case, without the dot
   * @param commands commands that start a server speaking on its standard streams
   * @param install a shell command that installs the first server, for each platform it works on
   */
  public record Spec(
      String id,
      List<String> extensions,
      List<List<String>> commands,
      Map<Platform, String> install) {
    public Spec {
      extensions = List.copyOf(extensions);
      commands = commands.stream().map(List::copyOf).toList();
      install = Map.copyOf(install);
    }

    /**
     * {@code line} installs the server on every platform, npm called as {@code npm.cmd} on Windows.
     */
    Spec(String id, List<String> extensions, List<List<String>> commands, String line) {
      this(
          id,
          extensions,
          commands,
          Map.of(Platform.MAC, line, Platform.LINUX, line, Platform.WINDOWS, onWindows(line)));
    }

    /**
     * {@code line} as Windows runs it in Command Prompt and in PowerShell: {@code npm} as {@code
     * npm.cmd}, since PowerShell would pick {@code npm.ps1}, which its default execution policy
     * blocks. Pure.
     */
    static String onWindows(String line) {
      return line.startsWith("npm ") ? "npm.cmd " + line.substring("npm ".length()) : line;
    }

    /** How to install the server on {@code p}, if there is a command for it. */
    public Optional<String> install(Platform p) {
      return Optional.ofNullable(install.get(p));
    }
  }

  /** The servers Lotuspad knows how to start. */
  public static final List<Spec> SPECS =
      List.of(
          new Spec(
              "java",
              List.of("java"),
              List.of(List.of("jdtls")),
              Map.of(Platform.MAC, "brew install jdtls")),
          new Spec(
              "python",
              List.of("py", "pyi"),
              List.of(
                  List.of("pyright-langserver", "--stdio"),
                  List.of("basedpyright-langserver", "--stdio"),
                  List.of("pylsp")),
              "npm i -g pyright"),
          new Spec(
              "typescript",
              List.of("ts", "tsx", "js", "jsx", "mjs", "cjs"),
              List.of(List.of("typescript-language-server", "--stdio"), TypeScripts.NATIVE),
              "npm i -g typescript typescript-language-server"),
          new Spec(
              "rust",
              List.of("rs"),
              List.of(List.of("rust-analyzer")),
              "rustup component add rust-analyzer"),
          new Spec(
              "go",
              List.of("go"),
              List.of(List.of("gopls")),
              "go install golang.org/x/tools/gopls@latest"),
          new Spec(
              "c",
              List.of("c", "h", "cc", "cpp", "cxx", "hpp", "hh", "m", "mm"),
              List.of(List.of("clangd")),
              Map.of(Platform.MAC, "xcode-select --install")),
          new Spec(
              "kotlin",
              List.of("kt", "kts"),
              List.of(List.of("kotlin-language-server")),
              Map.of(Platform.MAC, "brew install kotlin-language-server")),
          new Spec(
              "swift",
              List.of("swift"),
              List.of(List.of("sourcekit-lsp"), List.of("xcrun", "sourcekit-lsp")),
              Map.of(Platform.MAC, "xcode-select --install")),
          new Spec(
              "scala",
              List.of("scala", "sc", "sbt"),
              List.of(List.of("metals")),
              "cs install metals"),
          new Spec(
              "shellscript",
              List.of("sh", "bash", "zsh"),
              List.of(List.of("bash-language-server", "start")),
              "npm i -g bash-language-server"),
          new Spec(
              "css",
              List.of("css", "scss", "less"),
              List.of(List.of("vscode-css-language-server", "--stdio")),
              "npm i -g vscode-langservers-extracted"),
          new Spec(
              "html",
              List.of("html", "htm"),
              List.of(List.of("vscode-html-language-server", "--stdio")),
              "npm i -g vscode-langservers-extracted"),
          new Spec(
              "json",
              List.of("json", "jsonc"),
              List.of(List.of("vscode-json-language-server", "--stdio")),
              "npm i -g vscode-langservers-extracted"),
          new Spec(
              "yaml",
              List.of("yaml", "yml"),
              List.of(List.of("yaml-language-server", "--stdio")),
              "npm i -g yaml-language-server"),
          new Spec(
              "lua",
              List.of("lua"),
              List.of(List.of("lua-language-server")),
              Map.of(
                  Platform.MAC,
                  "brew install lua-language-server",
                  Platform.LINUX,
                  "brew install lua-language-server")),
          new Spec(
              "php",
              List.of("php"),
              List.of(List.of("intelephense", "--stdio")),
              "npm i -g intelephense"),
          new Spec(
              "ruby",
              List.of("rb", "rake", "gemspec"),
              List.of(List.of("ruby-lsp"), List.of("solargraph", "stdio")),
              "gem install ruby-lsp"),
          new Spec(
              "zig",
              List.of("zig", "zon"),
              List.of(List.of("zls")),
              Map.of(Platform.MAC, "brew install zls", Platform.LINUX, "brew install zls")),
          new Spec(
              "toml",
              List.of("toml"),
              List.of(List.of("taplo", "lsp", "stdio")),
              "cargo install taplo-cli --locked --features lsp"),
          new Spec(
              "markdown",
              List.of("md", "markdown"),
              List.of(List.of("marksman", "server")),
              Map.of(
                  Platform.MAC, "brew install marksman", Platform.LINUX, "brew install marksman")),
          new Spec(
              "sql",
              List.of("sql"),
              List.of(List.of("sqls")),
              "go install github.com/sqls-server/sqls@latest"),
          new Spec(
              "dart",
              List.of("dart"),
              List.of(List.of("dart", "language-server", "--protocol=lsp")),
              Map.of(
                  Platform.MAC, "brew install dart-sdk", Platform.LINUX, "brew install dart-sdk")),
          new Spec(
              "elixir",
              List.of("ex", "exs"),
              List.of(List.of("elixir-ls"), List.of("language_server.sh")),
              Map.of(
                  Platform.MAC,
                  "brew install elixir-ls",
                  Platform.LINUX,
                  "brew install elixir-ls")),
          new Spec(
              "csharp",
              List.of("cs"),
              List.of(List.of("csharp-ls")),
              "dotnet tool install --global csharp-ls"),
          new Spec(
              "haskell",
              List.of("hs", "lhs"),
              List.of(List.of("haskell-language-server-wrapper", "--lsp")),
              "ghcup install hls"),
          new Spec(
              "terraform",
              List.of("tf", "tfvars"),
              List.of(List.of("terraform-ls", "serve")),
              Map.of(
                  Platform.MAC,
                  "brew install hashicorp/tap/terraform-ls",
                  Platform.LINUX,
                  "brew install hashicorp/tap/terraform-ls")),
          new Spec(
              "vue",
              List.of("vue"),
              List.of(List.of("vue-language-server", "--stdio")),
              "npm i -g @vue/language-server"),
          new Spec(
              "svelte",
              List.of("svelte"),
              List.of(List.of("svelteserver", "--stdio")),
              "npm i -g svelte-language-server"),
          new Spec(
              "ocaml",
              List.of("ml", "mli"),
              List.of(List.of("ocamllsp")),
              "opam install ocaml-lsp-server"),
          // fetched by Lotuspad (ServerSources); it speaks over a socket it is given (launch)
          new Spec(
              "gradle", List.of("gradle"), List.of(List.of("gradle-language-server")), Map.of()));

  /** How long starting a server and reading a class file's text may take. */
  private static final long TIMEOUT_S = 10;

  /**
   * How long passive questions and those the user asked for wait (see {@link LspPolicy}); tests
   * make them short.
   */
  private volatile Duration passiveBudget = LspPolicy.PASSIVE_BUDGET;

  private volatile Duration explicitBudget = LspPolicy.EXPLICIT_BUDGET;

  /** When a server that stopped by itself is started again; tests make the waits short. */
  private volatile LspPolicy.Restarts restarts = LspPolicy.Restarts.DEFAULT;

  /** Numbers the questions, so a newer one of a kind supersedes an older one. */
  private final AtomicLong asks = new AtomicLong();

  /**
   * How many times in a row each server (by key) stopped by itself; forgotten on a restart by hand.
   */
  private final Map<String, Integer> stops = new ConcurrentHashMap<>();

  /** Servers that stopped by themselves, by key: waiting to be started again, or left stopped. */
  private final Map<String, Down> down = new ConcurrentHashMap<>();

  /** How many folders' nearest {@code servers.json} are kept before the memo starts again. */
  private static final int NEAREST_KEPT = 4096;

  /**
   * How long where a folder's nearest {@code servers.json} is is believed without walking the
   * folders above again: a file made where the folder watcher does not look (a folder not shown) is
   * found within this time.
   */
  private static final long NEAREST_FOR = TimeUnit.SECONDS.toNanos(2);

  /** How often a server's progress may change the status bar. */
  private static final long PROGRESS_EVERY_NS = TimeUnit.MILLISECONDS.toNanos(250);

  private volatile List<Path> path;
  private final Path home;
  private final Path app;

  /**
   * The servers Lotuspad downloaded itself: used when none is on the search path, or when the user
   * chose them.
   */
  private final ManagedServers managed;

  /** Each {@code servers.json} read, with its time of change: read again when it changes. */
  private final Map<Path, Kept> configs = new ConcurrentHashMap<>();

  /**
   * The folder each program was found in: read from the disk once, and again after {@link
   * #restart}. A message asks about the servers of every open file, so a search path walked on each
   * of them would put the disk in the fold of every keypress. A miss is believed only for {@link
   * #MISS_FOR}: a server installed while Lotuspad runs (in any terminal) is a miss at first, and
   * must not stay invisible for the whole session.
   */
  private final Map<String, Optional<Path>> programs = new ConcurrentHashMap<>();

  /** When each program was not found, for {@link #MISS_FOR}. */
  private final Map<String, Long> missed = new ConcurrentHashMap<>();

  /** How long a program not found is believed absent before the search path is walked again. */
  private static final long MISS_FOR = TimeUnit.SECONDS.toNanos(10);

  /** Whether a miss (or a failed start) at {@code at} is old enough to try again at {@code now}. */
  static boolean expired(long at, long now, long spanNanos) {
    return now - at >= spanNanos;
  }

  /** When each server last failed to start, for {@link #FAILED_FOR}. */
  private final Map<String, Long> failed = new ConcurrentHashMap<>();

  /**
   * How long a server that failed its first start is left alone before it is started again: a
   * failed start completes its future with nothing, and without another try a transient failure (a
   * just-installed server still being scanned, a slow first import) would silence the server until
   * the next restart.
   */
  private static final long FAILED_FOR = TimeUnit.SECONDS.toNanos(30);

  /** What a folder's own TypeScript (<em>tsc --lsp</em>) offers, and when it was asked. */
  private record TsSeen(Optional<List<String>> command, long at) {}

  /** Per folder: the command a folder's own TypeScript offers, believed for {@link #TS_FOR}. */
  private final Map<Path, TsSeen> tsLocal = new ConcurrentHashMap<>();

  /** How long a folder with no usable TypeScript of its own is believed before asking again. */
  private static final long TS_FOR = TimeUnit.SECONDS.toNanos(30);

  /** Where rustup keeps its toolchains, which tell a working proxy from an empty one. */
  private final Path rustup = Rustup.home();

  /**
   * The nearest {@code .lotuspad/servers.json} at or above each folder asked about, or none, with
   * when it was looked for: walked again after {@link #NEAREST_FOR}, after {@link #restart} or
   * {@link #rescan}, and at once when the folder watcher reports a change at or above the folder
   * ({@link #foldersChanged}). The file found is still read again when its time changes, so an edit
   * applies at once.
   */
  private final Map<Path, Near> nearest = new ConcurrentHashMap<>();

  /** The user's {@link Trust} record as last read, with its time of change; empty until read. */
  private volatile Optional<Map.Entry<FileTime, Trust>> trusted = Optional.empty();

  /**
   * The project files the user was asked about while these servers run: each is asked about once
   * per text.
   */
  private final Set<Trust.Source> asked = ConcurrentHashMap.newKeySet();

  private final LibraryStore library;
  private final BlockingQueue<Lsp.Event> events = new LinkedBlockingQueue<>();

  /**
   * Compound changes are guarded by this; the map is concurrent so {@link #running} reads it
   * without the lock.
   */
  private final Map<String, CompletableFuture<Server>> servers = new ConcurrentHashMap<>();

  private final Map<Path, Doc> docs = new HashMap<>(); // guarded by this
  private final Set<String> missing = new HashSet<>(); // guarded by this

  /** How many code actions are kept for resolving and running: those of the last few listings. */
  private static final int KEPT_ACTIONS = 200;

  private final Map<Long, Either<Command, CodeAction>> actions =
      new LinkedHashMap<>() { // guarded by this
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Either<Command, CodeAction>> eldest) {
          return size() > KEPT_ACTIONS;
        }
      };
  private long lastAction; // guarded by this

  /**
   * The items of the last completion list, by {@link Lsp.Completion#ref}: only the list shown is
   * ever resolved.
   */
  private final Map<Long, CompletionItem> listed = new HashMap<>(); // guarded by this

  private long lastListed; // guarded by this
  private final Map<Path, List<Diagnostic>> published = new HashMap<>(); // guarded by this

  /** A running server. */
  private record Server(
      String language,
      Path root,
      Process process,
      LanguageServer remote,
      boolean incrementalOnly,
      ServerCapabilities capabilities,
      ClassFiles classFiles,
      Live live) {}

  /**
   * What changes while a server runs: its questions in flight, whether it is still loading its
   * project, what it said of its progress. Compound changes are guarded by the object itself.
   */
  private static final class Live {
    /** The server's program, as the user reads it ({@code jdtls}). */
    final String name;

    final long started = System.nanoTime();
    LspPolicy.Flights flights = LspPolicy.Flights.NONE;
    final Map<Long, CompletableFuture<?>> open = new HashMap<>();

    /**
     * Until it answered {@code initialize} and, for a server that reports it ({@code
     * language/status}), until its service is ready.
     */
    volatile boolean loading = true;

    /** Whether it ever sent {@code language/status}. */
    volatile boolean reports;

    /** Stopped by itself; questions to it fail at once. */
    volatile boolean stopped;

    /** Being stopped on purpose: its end is no crash. */
    volatile boolean closing;

    /**
     * The work it reports through {@code $/progress}, by token, in the order begun, and each one's
     * title.
     */
    final Map<String, String> progress = new LinkedHashMap<>();

    final Map<String, String> titles = new HashMap<>();

    /** What the status bar was last told, and when. */
    String shown = "";

    long shownAt;

    Live(String name) {
      this.name = name;
    }
  }

  /**
   * A server that stopped by itself: where it ran and how often in a row, and whether it is left
   * stopped.
   */
  private record Down(Path root, Spec spec, String name, int stops, boolean givenUp) {}

  /**
   * A piece of work a server reports, as the status bar shows it: what its message says first, else
   * its title, and how far it is ({@code Importing Maven project(s) 45%}). jdtls writes {@code
   * Importing Maven project(s) - Importing project core 24%}: the part after {@code " - "} names a
   * file or a count, too long for the bar.
   */
  static String work(String title, String message, Integer percentage) {
    var head = message == null ? "" : message.strip();
    int dash = head.indexOf(" - ");
    head = (dash >= 0 ? head.substring(0, dash) : head).strip();
    if (head.isEmpty()) {
      head = title == null ? "" : title.strip();
    }
    if (head.isEmpty()) {
      head = "Working";
    }
    return percentage == null ? head : head + " " + percentage + "%";
  }

  /** The server's program, as the user reads it: the command's file name. */
  private static String nameOf(List<String> command) {
    return Path.of(command.getFirst()).getFileName().toString();
  }

  /**
   * What a server shows of a place that is not a file: its text (jdtls: attached source, else its
   * decompiled view).
   */
  @FunctionalInterface
  public interface ClassFiles {

    /** A server that cannot. */
    ClassFiles NONE =
        uri -> {
          throw new IOException("the language server cannot show " + uri);
        };

    /** The text of the place {@code uri}. Blocks. */
    String read(String uri) throws Exception;
  }

  /**
   * jdtls: the standard server and the request it adds for a class file's text ({@code jdt://}
   * places).
   */
  interface JdtServer extends LanguageServer {

    /** The source of a class, as attached to its jar or as jdtls decompiles it. */
    @JsonRequest("java/classFileContents")
    CompletableFuture<String> classFileContents(TextDocumentIdentifier uri);
  }

  /** What a server knows of a document: the last update sent, and its version. */
  private static final class Doc {
    long seq;
    int version;
    boolean open;
    String language;

    /** The folder of the server it was first given to, which is asked about it from then on. */
    Path root;

    /** The text as the editor gave it, which is what the server has (less a byte order mark). */
    Rope text = Rope.empty();

    /** Opened for the agent, not by the editor: closed again once the server answered. */
    boolean agent;

    /**
     * The URI the server knows a library copy by, never sent as a document; null for a file it is
     * sent.
     */
    String place;
  }

  /**
   * The server a document belongs to: its language in the folder it was first given in ({@code
   * java@/repo}).
   */
  private static String key(Doc d) {
    return d.language + "@" + d.root;
  }

  /** How many times each file's problems were published: what {@link #check} waits on. */
  private final Map<Path, Long> publishes = new HashMap<>(); // guarded by this

  /**
   * Servers found on {@code path}, set up by {@code app/servers.json} ({@code app} the app's
   * folder, {@code ~/.lotus-studio}) and by each project's {@code .lotuspad/servers.json}, looked
   * for up to the user's {@code home}.
   */
  public LspClients(List<Path> path, Path home, Path app) {
    this(
        path,
        home,
        app,
        new ManagedServers(
            app,
            new HttpTransport(),
            ManagedServers.Runner.system(),
            ServerSources.Target.current(),
            ManagedServers.ownJava()));
  }

  /** Servers found on {@code path}, the app's folder in the user's home: for tests. */
  LspClients(List<Path> path) {
    this(path, Path.of(System.getProperty("user.home")));
  }

  /** Servers found on {@code path}, the app's folder {@code home/.lotus-studio}: for tests. */
  LspClients(List<Path> path, Path home) {
    this(path, home, home.resolve(".lotus-studio"));
  }

  /**
   * As above, with the servers kept by the app itself through {@code managed}: for tests, which
   * fake the network.
   */
  public LspClients(List<Path> path, Path home, Path app, ManagedServers managed) {
    this.path = List.copyOf(path);
    this.home = home.toAbsolutePath().normalize();
    this.app = app.toAbsolutePath().normalize();
    this.library = new LibraryStore(this.app);
    this.managed = managed;
  }

  /**
   * Registers a server that is already running for {@code language} in {@code root}, as {@link
   * #launch} would have made it: for tests, which speak to a scripted one.
   */
  public void attach(
      Path root, String language, LanguageServer remote, ServerCapabilities capabilities) {
    attach(root, language, remote, capabilities, ClassFiles.NONE);
  }

  /** As above, with the server able to show the text of places that are not files. */
  public void attach(
      Path root,
      String language,
      LanguageServer remote,
      ServerCapabilities capabilities,
      ClassFiles classFiles) {
    var live = new Live(language);
    live.loading = false;
    synchronized (this) {
      servers.put(
          language + "@" + root,
          CompletableFuture.completedFuture(
              new Server(language, root, null, remote, false, capabilities, classFiles, live)));
    }
  }

  /** What the servers say to the editor, for tests to say it. */
  public LanguageClient client() {
    return new Client("", ServerConfig.EMPTY, new Live(""));
  }

  /** Questions wait {@code passive} and {@code explicit}: for tests, which make them short. */
  LspClients budgets(Duration passive, Duration explicit) {
    this.passiveBudget = passive;
    this.explicitBudget = explicit;
    return this;
  }

  /**
   * Servers that stop by themselves are started again as {@code r} says: for tests, which make the
   * waits short.
   */
  LspClients restarts(LspPolicy.Restarts r) {
    this.restarts = r;
    return this;
  }

  /**
   * How many questions are in flight to the servers now, passive ones and those the user asked for.
   */
  int inFlight() {
    int n = 0;
    for (var f : servers.values()) {
      var s = f.getNow(null);
      if (s != null) {
        synchronized (s.live()) {
          n += s.live().open.size();
        }
      }
    }
    return n;
  }

  private Duration budget(LspPolicy.Kind kind) {
    return kind.passive() ? passiveBudget : explicitBudget;
  }

  /**
   * Asks {@code server} a question of {@code kind}, sent by {@code send}, and waits for the answer
   * as {@link LspPolicy} says: the question of the same kind still waiting is cancelled (LSP4J
   * sends {@code $/cancelRequest}); one that runs out of time is cancelled too, and fails with a
   * message the user can read. No lock is held while it waits.
   *
   * @throws CancellationException with {@link LspPolicy#CANCELLED} when a newer question or Escape
   *     cancelled it
   */
  private <T> T ask(Server server, LspPolicy.Kind kind, Supplier<CompletableFuture<T>> send)
      throws Exception {
    var live = server.live();
    if (live.stopped) {
      throw new IOException(
          LspPolicy.failure(live.name, false, LspPolicy.Failure.STOPPED, Duration.ZERO));
    }
    long id = asks.incrementAndGet();
    CompletableFuture<?> superseded;
    synchronized (live) {
      var admitted = live.flights.admit(kind, id);
      live.flights = admitted.flights();
      superseded = admitted.superseded().map(live.open::remove).orElse(null);
    }
    if (superseded != null) {
      superseded.cancel(true);
    }
    var budget = budget(kind);
    CompletableFuture<T> request;
    try {
      request = send.get();
    } catch (RuntimeException e) { // the stream to a server that stopped
      synchronized (live) {
        live.flights = live.flights.done(kind, id);
      }
      throw live.stopped
          ? new IOException(
              LspPolicy.failure(live.name, false, LspPolicy.Failure.STOPPED, Duration.ZERO), e)
          : e;
    }
    boolean current;
    synchronized (live) {
      current = live.flights.holds(kind, id);
      if (current) {
        live.open.put(id, request);
      }
    }
    try {
      if (!current) { // superseded while it was being sent
        request.cancel(true);
        throw new CancellationException(LspPolicy.CANCELLED);
      }
      return request.get(budget.toNanos(), TimeUnit.NANOSECONDS);
    } catch (TimeoutException e) {
      request.cancel(true);
      throw new IOException(
          LspPolicy.failure(live.name, live.loading, LspPolicy.Failure.TIMEOUT, budget));
    } catch (CancellationException e) {
      throw new CancellationException(LspPolicy.CANCELLED);
    } catch (ExecutionException e) {
      if (e.getCause() instanceof ResponseErrorException r
          && r.getResponseError().getCode() == ResponseErrorCode.RequestCancelled.getValue()) {
        throw new CancellationException(LspPolicy.CANCELLED);
      }
      throw e.getCause() instanceof Exception cause ? cause : e;
    } finally {
      synchronized (live) {
        live.flights = live.flights.done(kind, id);
        live.open.remove(id);
      }
    }
  }

  @Override
  public void cancel() {
    var cancelled = new ArrayList<CompletableFuture<?>>();
    for (var f : servers.values()) {
      var s = f.getNow(null);
      if (s == null) {
        continue;
      }
      synchronized (s.live()) {
        for (var id : s.live().flights.explicit()) {
          var request = s.live().open.get(id);
          if (request != null) {
            cancelled.add(request);
          }
        }
      }
    }
    cancelled.forEach(r -> r.cancel(true));
  }

  @Override
  public void changedOnDisk(List<Path> files) {
    if (files.isEmpty()) {
      return;
    }
    var changes = files.stream().map(f -> new FileEvent(uri(f), FileChangeType.Changed)).toList();
    List<CompletableFuture<Server>> all;
    synchronized (this) {
      all = new ArrayList<>(servers.values());
    }
    for (var f : all) {
      var server = f.getNow(null);
      if (server != null) {
        server
            .remote()
            .getWorkspaceService()
            .didChangeWatchedFiles(new DidChangeWatchedFilesParams(changes));
      }
    }
  }

  // ---- the language of a file ------------------------------------------------------------------

  public static Optional<Spec> spec(Path file) {
    var name = file.getFileName().toString().toLowerCase(Locale.ROOT);
    int dot = name.lastIndexOf('.');
    if (dot < 0) {
      return Optional.empty();
    }
    var ext = name.substring(dot + 1);
    return SPECS.stream()
        .filter(s -> s.extensions().contains(ext))
        .filter(s -> !s.id().equals("gradle") || Platform.current() != Platform.WINDOWS)
        .findFirst();
  }

  @Override
  public Optional<String> language(Path file) {
    if (file.getFileSystem() != FileSystems.getDefault()) {
      return Optional.empty();
    }
    var spec = spec(file);
    if (spec.isEmpty()) {
      return Optional.empty();
    }
    var entry = config(folderOf(file)).of(spec.get().id());
    if (command(spec.get(), entry).isPresent()) {
      return Optional.of(spec.get().id());
    }
    return localTypeScript(spec.get(), entry, folderOf(file)).isPresent()
        ? Optional.of(spec.get().id())
        : Optional.empty();
  }

  /**
   * The command {@code folder}'s own TypeScript offers ({@link TypeScripts}), asked only when no
   * server is on the search path and believed for {@link #TS_FOR}: a project whose only server is
   * its own TypeScript 7 ({@code tsc --lsp}) is served, though the bridge on the search path is not
   * there. Empty for every other language.
   */
  private Optional<List<String>> localTypeScript(Spec spec, ServerConfig.Entry entry, Path folder) {
    if (!spec.id().equals("typescript") || entry.off()) {
      return Optional.empty();
    }
    var seen = tsLocal.get(folder);
    if (seen != null && !expired(seen.at(), System.nanoTime(), TS_FOR)) {
      return seen.command();
    }
    var command = command(spec, entry, folder);
    tsLocal.put(folder, new TsSeen(command, System.nanoTime()));
    return command;
  }

  @Override
  public void rescan() {
    programs.clear();
    missed.clear();
    tsLocal.clear();
    nearest.clear();
  }

  @Override
  public void foldersChanged(Set<Path> folders) {
    for (var changed : folders) {
      var at = changed.toAbsolutePath().normalize();
      var name = at.getFileName();
      var reach =
          name != null && name.toString().equals(".lotuspad") && at.getParent() != null
              ? at.getParent()
              : at;
      nearest.keySet().removeIf(folder -> folder.startsWith(reach));
      tsLocal.keySet().removeIf(folder -> folder.startsWith(reach));
    }
  }

  @Override
  public Optional<Missing> missing(Path file) {
    var spec = spec(file);
    if (spec.isEmpty()) {
      return Optional.empty();
    }
    var config = config(folderOf(file));
    var entry = config.of(spec.get().id());
    if (entry.off()
        || command(spec.get(), entry).isPresent()
        || localTypeScript(spec.get(), entry, folderOf(file)).isPresent()) {
      return Optional.empty();
    }
    var server = entry.command().orElse(spec.get().commands().getFirst()).getFirst();
    var source = ServerSources.of(spec.get().id());
    boolean builtIn = source.isPresent() && ServerSources.BUILT_IN.contains(spec.get().id());
    return Optional.of(
        new Missing(
            spec.get().id(),
            Path.of(server).getFileName().toString(),
            entry.command().isPresent() ? Optional.empty() : spec.get().install(Platform.current()),
            source.isPresent() && entry.command().isEmpty(),
            builtIn
                && entry.command().isEmpty()
                && entry.origin() != ServerConfig.Source.PATH
                && config.installsByItself()));
  }

  private static Path folderOf(Path file) {
    var parent = file.toAbsolutePath().normalize().getParent();
    return parent == null ? file : parent;
  }

  /**
   * The first of {@code spec}'s commands whose program is installed, with the program's full path.
   */
  public Optional<List<String>> command(Spec spec) {
    return command(spec, ServerConfig.Entry.NONE);
  }

  /**
   * The command {@code entry} names when its program is there (a path, or a name on the search
   * path), else the first of {@code spec}'s whose program is installed; none when the entry turns
   * the server off.
   */
  public Optional<List<String>> command(Spec spec, ServerConfig.Entry entry) {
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
   * The command that serves a project in {@code folder}: as {@link #command(Spec,
   * ServerConfig.Entry)}, with TypeScript's server chosen by the project's TypeScript version
   * ({@link TypeScripts}).
   */
  public Optional<List<String>> command(Spec spec, ServerConfig.Entry entry, Path folder) {
    if (!spec.id().equals("typescript")) {
      return command(spec, entry);
    }
    var installed = TypeScripts.installed(folder, find(TypeScripts.NATIVE.getFirst()));
    var commands =
        TypeScripts.commands(
            spec.commands(),
            installed.flatMap(TypeScripts::version),
            installed.flatMap(TypeScripts::ownTsc));
    return command(new Spec(spec.id(), spec.extensions(), commands, spec.install()), entry);
  }

  /**
   * How the servers are set up for a project in {@code folder}: the user's {@code servers.json},
   * then the one in the nearest {@code .lotuspad} folder at or above it (the home's own is the
   * user's), whose commands count only while the user trusts it as it is ({@link Trust#servers});
   * an untrusted one with commands is said once ({@link Lsp.Untrusted}).
   */
  public ServerConfig config(Path folder) {
    var user = read(app.resolve(ServerConfig.FILE)).config();
    var found = projectFile(folder.toAbsolutePath().normalize());
    if (found.isEmpty()) {
      return user;
    }
    var file = found.get();
    if (!Files.isRegularFile(file)) {
      nearest.values().removeIf(n -> n.file().equals(found));
      return config(folder);
    }
    var project = read(file);
    var source = new Trust.Source(file, project.hash());
    var trust = trust();
    var programs = project.config().programs();
    if (!programs.isEmpty() && !trust.trusts(source) && asked.add(source)) {
      events.add(new Lsp.Untrusted(new Trust.Question(source, programs)));
    }
    return trust.servers(user, project.config(), source);
  }

  /**
   * The JDKs jdtls is given for the project at {@code root}: those found, the one its {@code
   * .lotuspad/settings.json} names as {@code java.home} the default (ADR 0132), else Lotus Studio's
   * {@code JAVA_HOME}'s environment's newest.
   */
  private JsonArray javaRuntimes(Path root) {
    var chosen = projectJavaHome(root);
    var found = Jdks.find(home, chosen.or(() -> Optional.ofNullable(System.getenv("JAVA_HOME"))));
    return Jdks.runtimes(
        found,
        chosen.flatMap(h -> {
          try {
            return Optional.of(Path.of(h).toRealPath());
          } catch (IOException | RuntimeException e) {
            return Optional.empty();
          }
        }));
  }

  /** The {@code java.home} the project at {@code root} sets in its {@code .lotuspad} settings. */
  private static Optional<String> projectJavaHome(Path root) {
    var file = root.resolve(".lotuspad").resolve(SettingsJson.NAME);
    try {
      return Files.isRegularFile(file)
          ? Optional.ofNullable(SettingsJson.read(Files.readString(file)).values().get("java.home"))
              .filter(h -> !h.isBlank())
          : Optional.empty();
    } catch (IOException | RuntimeException e) {
      return Optional.empty();
    }
  }

  /**
   * Where a folder's nearest project {@code servers.json} was found, if anywhere, and when it was
   * looked for.
   */
  private record Near(Optional<Path> file, long at) {}

  /**
   * The nearest project {@code servers.json} at or above {@code folder}, below the home: from
   * {@link #nearest}.
   */
  private Optional<Path> projectFile(Path folder) {
    long now = System.nanoTime();
    var kept = nearest.get(folder);
    if (kept != null && now - kept.at() < NEAREST_FOR) {
      return kept.file();
    }
    Optional<Path> found = Optional.empty();
    for (var dir = folder; dir != null; dir = dir.getParent()) {
      if (dir.equals(home)) {
        break;
      }
      var file = dir.resolve(".lotuspad").resolve(ServerConfig.FILE);
      if (Files.isRegularFile(file)) {
        found = Optional.of(file);
        break;
      }
    }
    if (nearest.size() >= NEAREST_KEPT) {
      nearest.clear();
    }
    nearest.put(folder, new Near(found, now));
    return found;
  }

  /** A {@code servers.json} as read: its time of change, what it sets, and the hash of its text. */
  private record Kept(FileTime time, ServerConfig config, String hash) {}

  /** The user's {@link Trust} record, read again only when it changed. */
  private Trust trust() {
    var file = TrustFile.of(app);
    FileTime time;
    try {
      time = Files.getLastModifiedTime(file);
    } catch (IOException none) {
      trusted = Optional.empty();
      return Trust.NONE;
    }
    var kept = trusted;
    if (kept.isPresent() && kept.get().getKey().equals(time)) {
      return kept.get().getValue();
    }
    var read = TrustFile.read(app);
    trusted = Optional.of(Map.entry(time, read));
    return read;
  }

  /**
   * {@code file}'s configuration, read again only when it changed; a file that cannot be read sets
   * nothing.
   */
  private Kept read(Path file) {
    FileTime time;
    try {
      time = Files.getLastModifiedTime(file);
    } catch (IOException e) {
      configs.remove(file);
      return new Kept(FileTime.fromMillis(0), ServerConfig.EMPTY, Trust.hash(""));
    }
    var kept = configs.get(file);
    if (kept != null && kept.time().equals(time)) {
      return kept;
    }
    ServerConfig config;
    String hash;
    try {
      var text = Files.readString(file);
      hash = Trust.hash(text);
      var read = ServerConfig.parse(text);
      config = read.config();
      if (!read.problems().isEmpty()) {
        events.add(
            new Lsp.Notice(
                "Language server settings", file + ": " + String.join("; ", read.problems())));
      }
    } catch (IOException | RuntimeException e) {
      config = ServerConfig.EMPTY;
      hash = Trust.hash("");
    }
    var out = new Kept(time, config, hash);
    configs.put(file, out);
    return out;
  }

  /**
   * Where {@code program} is on the search path, unless it is a rustup proxy without its program
   * ({@link Rustup}): a find is kept until {@link #restart} or {@link #rescan}, a miss only for
   * {@link #MISS_FOR} (a server installed while Lotuspad runs is found without a restart).
   */
  private Optional<Path> find(String program) {
    var hit = programs.get(program);
    if (hit != null && hit.isPresent()) {
      return hit;
    }
    var at = missed.get(program);
    if (hit != null && at != null && !expired(at, System.nanoTime(), MISS_FOR)) {
      return hit;
    }
    var found = Programs.find(path, program).filter(f -> Rustup.runs(f, rustup));
    programs.put(program, found);
    if (found.isPresent()) {
      missed.remove(program);
    } else {
      missed.put(program, System.nanoTime());
    }
    return found;
  }

  // ---- documents
  // ---------------------------------------------------------------------------------

  @Override
  public void open(Path root, Path file, String text, long seq) throws Exception {
    update(root, file, Rope.of(text), seq, false);
  }

  @Override
  public void change(Path root, Path file, Rope text, long seq) throws Exception {
    update(root, file, text, seq, false);
  }

  /**
   * Whether {@code server} takes changes as edits ({@code TextDocumentSyncKind.Incremental}), not
   * the whole text each time.
   */
  private static boolean incremental(Server server) {
    var sync = server.capabilities().getTextDocumentSync();
    if (sync == null) {
      return false;
    }
    var kind = sync.isLeft() ? sync.getLeft() : sync.getRight().getChange();
    return kind == TextDocumentSyncKind.Incremental;
  }

  private void update(Path folder, Path file, Rope text, long seq, boolean closing)
      throws Exception {
    var spec = spec(file);
    if (spec.isEmpty()) {
      return;
    }
    Path root;
    synchronized (
        this) { // a document stays with the server it was given to, though the window shows another
      // folder
      var known = docs.get(file);
      root = known != null && known.root != null && known.open ? known.root : folder;
    }
    if (down.containsKey(spec.get().id() + "@" + root)) {
      synchronized (
          this) { // the server stopped by itself: it is sent the newest text when it starts again
        var d = docs.computeIfAbsent(file, f -> new Doc());
        if (seq > d.seq && library.originalOf(file).isEmpty()) {
          d.seq = seq;
          d.text = text;
          d.agent = false;
          d.open = false;
          d.language = spec.get().id();
          d.root = root;
        }
      }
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
      boolean reads = server.get().classFiles() != ClassFiles.NONE;
      var place = library.originalOf(file).flatMap(o -> Library.askedAs(o, reads)).orElse(null);
      if (d.place != null && place == null) {
        d.open = false; // known by a place before, by a server that now asks for the file
      }
      d.place = place;
      if (place != null) {
        // a library copy: the server has the place under its own URI and nothing of ours to follow
        d.open = true;
        d.language = spec.get().id();
        d.root = root;
        return;
      }
      var uri = fileUri(file);
      var remote = server.get().remote().getTextDocumentService();
      if (!d.open) {
        d.open = true;
        d.version = 1;
        d.language = spec.get().id();
        d.root = root;
        remote.didOpen(
            new DidOpenTextDocumentParams(
                new TextDocumentItem(
                    uri, languageId(file, spec.get()), 1, withoutMark(text.toString()))));
      } else {
        d.version++;
        var edit = incremental(server.get()) ? Lsp.sync(before, text) : Optional.<Lsp.Edit>empty();
        var event =
            edit.map(e -> new TextDocumentContentChangeEvent(range(e.span()), e.text()))
                .orElseGet(() -> new TextDocumentContentChangeEvent(withoutMark(text.toString())));
        remote.didChange(
            new DidChangeTextDocumentParams(
                new VersionedTextDocumentIdentifier(uri, d.version), List.of(event)));
      }
    }
  }

  /**
   * What a server is sent of {@code text}: servers drop a leading byte order mark when they read a
   * file, so an open document is sent without it, and a closed file's columns agree with an open
   * one's ({@link Lsp#index} does not count the mark either).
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
      if (d.place != null) {
        return;
      }
      server
          .get()
          .remote()
          .getTextDocumentService()
          .didSave(new DidSaveTextDocumentParams(new TextDocumentIdentifier(fileUri(file))));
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
      if (d.place != null) {
        return; // never opened with the server
      }
      server
          .get()
          .remote()
          .getTextDocumentService()
          .didClose(new DidCloseTextDocumentParams(new TextDocumentIdentifier(fileUri(file))));
    }
    events.add(new Lsp.Diagnostics(file, List.of()));
  }

  @Override
  public List<Lsp.Diagnostic> check(
      Path root, Path file, String text, Duration wait, boolean launch) throws Exception {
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
      if (d == null
          || !d.open) { // the editor does not have it: tell the server, for as long as it takes
        var mine = new Doc();
        mine.open = true;
        mine.agent = true;
        mine.version = 1;
        mine.language = spec.get().id();
        mine.root = root;
        mine.text = Rope.of(text);
        docs.put(file, mine);
        remote.didOpen(
            new DidOpenTextDocumentParams(
                new TextDocumentItem(uri, languageId(file, spec.get()), 1, withoutMark(text))));
        opened = true;
      } else if (d.text.equals(Rope.of(text)) && published.containsKey(file)) {
        seen = -1; // the server has this text and answered already
      }
      // else the editor has the file and will send the new text when it reloads it: wait for the
      // answer
      while (seen >= 0 && publishes.getOrDefault(file, 0L) <= seen) {
        long left = until - System.nanoTime();
        if (left <= 0) {
          break;
        }
        TimeUnit.NANOSECONDS.timedWait(this, left);
      }
      var found = published.getOrDefault(file, List.of());
      if (opened && docs.get(file) != null && docs.get(file).agent) {
        docs.remove(file);
        published.remove(file);
        remote.didClose(new DidCloseTextDocumentParams(new TextDocumentIdentifier(uri)));
      }
      var out = new ArrayList<Lsp.Diagnostic>();
      for (var p : found) {
        if (p.getSeverity() == DiagnosticSeverity.Hint) {
          continue;
        }
        var severity =
            p.getSeverity() == null
                ? Lsp.Severity.ERROR
                : switch (p.getSeverity()) {
                  case Error -> Lsp.Severity.ERROR;
                  case Warning -> Lsp.Severity.WARNING;
                  case Information, Hint -> Lsp.Severity.INFO;
                };
        out.add(
            new Lsp.Diagnostic(
                span(p.getRange()),
                severity,
                p.getMessage(),
                p.getSource() == null ? "" : p.getSource()));
      }
      return out;
    }
  }

  // ---- questions -------------------------------------------------------------------------------

  @Override
  public List<Lsp.Completion> complete(Path file, Lsp.Pos at) throws Exception {
    var server = existing(file, LspPolicy.Kind.COMPLETION);
    if (server.isEmpty()) {
      return List.of();
    }
    var result =
        ask(
            server.get(),
            LspPolicy.Kind.COMPLETION,
            () ->
                server
                    .get()
                    .remote()
                    .getTextDocumentService()
                    .completion(
                        new CompletionParams(new TextDocumentIdentifier(uri(file)), position(at))));
    if (result == null) {
      return List.of();
    }
    List<CompletionItem> items = result.isLeft() ? result.getLeft() : result.getRight().getItems();
    var provider = server.get().capabilities().getCompletionProvider();
    boolean resolves = provider != null && Boolean.TRUE.equals(provider.getResolveProvider());
    var out = new ArrayList<Lsp.Completion>();
    synchronized (this) {
      listed.clear();
      for (var item : items) {
        long ref = 0;
        if (resolves) {
          ref = ++lastListed;
          listed.put(ref, item);
        }
        out.add(completion(item, ref));
      }
    }
    return out;
  }

  @Override
  public Lsp.Completion resolve(Path file, Lsp.Completion c) throws Exception {
    CompletionItem item;
    synchronized (this) {
      item = c.unresolved() ? listed.get(c.ref()) : null;
    }
    if (item == null) {
      return c;
    }
    var server = existing(file, LspPolicy.Kind.RESOLVE);
    if (server.isEmpty()) {
      return c;
    }
    var answer =
        ask(
            server.get(),
            LspPolicy.Kind.RESOLVE,
            () -> server.get().remote().getTextDocumentService().resolveCompletionItem(item));
    return answer == null ? c : Lsp.resolved(c, completion(answer, 0));
  }

  static Lsp.Completion completion(CompletionItem item) {
    return completion(item, 0);
  }

  static Lsp.Completion completion(CompletionItem item, long ref) {
    boolean snippet = item.getInsertTextFormat() == InsertTextFormat.Snippet;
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
    List<Snippet.Stop> stops = List.of();
    if (snippet) {
      var read = Snippet.parse(insert);
      insert = read.text();
      stops = read.hasStops() ? read.stops() : List.of();
      var finalInsert = insert;
      edit = edit.map(x -> new Lsp.Edit(x.span(), finalInsert));
    }
    var detail = item.getDetail() != null ? item.getDetail().strip() : "";
    if (detail.isEmpty()
        && item.getLabelDetails() != null
        && item.getLabelDetails().getDescription() != null) {
      detail = item.getLabelDetails().getDescription();
    }
    var also = new ArrayList<Lsp.Edit>();
    if (item.getAdditionalTextEdits() != null) {
      for (var e : item.getAdditionalTextEdits()) {
        also.add(new Lsp.Edit(span(e.getRange()), e.getNewText() == null ? "" : e.getNewText()));
      }
    }
    var doc =
        item.getDocumentation() == null
            ? null
            : item.getDocumentation().isLeft()
                ? item.getDocumentation().getLeft()
                : item.getDocumentation().getRight().getValue();
    return new Lsp.Completion(
        item.getLabel(),
        detail.lines().findFirst().orElse(""),
        insert,
        kind(item.getKind()),
        edit,
        item.getSortText() != null ? item.getSortText() : item.getLabel(),
        also,
        doc == null ? "" : doc.strip(),
        ref,
        stops,
        item.getCommand() == null || item.getCommand().getCommand() == null
            ? ""
            : item.getCommand().getCommand());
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
    var server = existing(file, LspPolicy.Kind.HOVER);
    if (server.isEmpty()) {
      return Optional.empty();
    }
    var hover =
        ask(
            server.get(),
            LspPolicy.Kind.HOVER,
            () ->
                server
                    .get()
                    .remote()
                    .getTextDocumentService()
                    .hover(new HoverParams(new TextDocumentIdentifier(uri(file)), position(at))));
    if (hover == null || hover.getContents() == null) {
      return Optional.empty();
    }
    var c = hover.getContents();
    if (c.isRight()) {
      return Optional.of(c.getRight().getValue())
          .filter(s -> !s.isBlank())
          .map(s -> mended(server.get(), s));
    }
    var parts = new ArrayList<String>();
    for (var part : c.getLeft()) {
      if (part.isLeft()) {
        parts.add(part.getLeft());
      } else {
        parts.add(
            "```" + part.getRight().getLanguage() + "\n" + part.getRight().getValue() + "\n```");
      }
    }
    return Optional.of(String.join("\n\n", parts))
        .filter(s -> !s.isBlank())
        .map(s -> mended(server.get(), s));
  }

  /**
   * jdtls's hover {@code text}, its dropped {@code {@return}} written again from the declaration's
   * comment ({@link Javadocs#mend}); as it came when it is whole, or the comment cannot be read.
   */
  private String mended(Server server, String text) {
    if (!server.language().equals("java") || !Javadocs.garbled(text)) {
      return text;
    }
    var source = Javadocs.source(text);
    if (source.isEmpty()) {
      return text;
    }
    try {
      var file = place(server, source.get().uri());
      return Javadocs.mend(text, sourceOf(file, sentText(file)), source.get().line()).orElse(text);
    } catch (IOException | RuntimeException e) {
      return text;
    }
  }

  @Override
  public Path librarySource(Path from, String uri) throws Exception {
    var server =
        existing(from, LspPolicy.Kind.DEFINITION)
            .orElseThrow(() -> new IOException("No language server can open this library source"));
    return place(server, uri);
  }

  @Override
  public List<Lsp.Location> definition(Path file, Lsp.Pos at) throws Exception {
    var server = existing(file, LspPolicy.Kind.DEFINITION);
    if (server.isEmpty()) {
      return List.of();
    }
    return locations(
        server.get(),
        ask(
            server.get(),
            LspPolicy.Kind.DEFINITION,
            () ->
                server
                    .get()
                    .remote()
                    .getTextDocumentService()
                    .definition(
                        new DefinitionParams(
                            new TextDocumentIdentifier(uri(file)), position(at)))));
  }

  @Override
  public boolean defines(Path file, Lsp.Pos at) throws Exception {
    var server = existing(file, LspPolicy.Kind.LINK);
    if (server.isEmpty()) {
      return false;
    }
    var found =
        ask(
            server.get(),
            LspPolicy.Kind.LINK,
            () ->
                server
                    .get()
                    .remote()
                    .getTextDocumentService()
                    .definition(
                        new DefinitionParams(new TextDocumentIdentifier(uri(file)), position(at))));
    return found != null
        && (found.isLeft() ? !found.getLeft().isEmpty() : !found.getRight().isEmpty());
  }

  @Override
  public List<Lsp.DocLink> links(Path file) throws Exception {
    var server = existing(file, LspPolicy.Kind.LINK);
    if (server.isEmpty() || server.get().capabilities().getDocumentLinkProvider() == null) {
      return List.of();
    }
    var found =
        ask(
            server.get(),
            LspPolicy.Kind.LINK,
            () ->
                server
                    .get()
                    .remote()
                    .getTextDocumentService()
                    .documentLink(new DocumentLinkParams(new TextDocumentIdentifier(uri(file)))));
    var out = new ArrayList<Lsp.DocLink>();
    if (found != null) {
      for (var l : found) {
        if (l.getTarget() != null && l.getRange() != null) {
          out.add(new Lsp.DocLink(span(l.getRange()), l.getTarget()));
        }
      }
    }
    return out;
  }

  @Override
  public Optional<Lsp.Signature> signature(Path file, Lsp.Pos at) throws Exception {
    var server = existing(file, LspPolicy.Kind.SIGNATURE);
    if (server.isEmpty()) {
      return Optional.empty();
    }
    var help =
        ask(
            server.get(),
            LspPolicy.Kind.SIGNATURE,
            () ->
                server
                    .get()
                    .remote()
                    .getTextDocumentService()
                    .signatureHelp(
                        new SignatureHelpParams(
                            new TextDocumentIdentifier(uri(file)), position(at))));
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
    return new Lsp.Signature(
        s.getLabel() == null ? "" : s.getLabel(), text == null ? "" : text.strip());
  }

  @Override
  public List<Lsp.Span> highlights(Path file, Lsp.Pos at) throws Exception {
    var server = existing(file, LspPolicy.Kind.HIGHLIGHTS);
    if (server.isEmpty()) {
      return List.of();
    }
    var found =
        ask(
            server.get(),
            LspPolicy.Kind.HIGHLIGHTS,
            () ->
                server
                    .get()
                    .remote()
                    .getTextDocumentService()
                    .documentHighlight(
                        new DocumentHighlightParams(
                            new TextDocumentIdentifier(uri(file)), position(at))));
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
    var server = existing(file, LspPolicy.Kind.DECLARATION);
    if (server.isEmpty() || !provides(server.get().capabilities().getDeclarationProvider())) {
      return List.of();
    }
    return locations(
        server.get(),
        ask(
            server.get(),
            LspPolicy.Kind.DECLARATION,
            () ->
                server
                    .get()
                    .remote()
                    .getTextDocumentService()
                    .declaration(
                        new DeclarationParams(
                            new TextDocumentIdentifier(uri(file)), position(at)))));
  }

  /**
   * Whether a server's provider option ({@code true}, or its options) says it offers the feature.
   */
  static boolean provides(Either<Boolean, ? extends Object> provider) {
    return provider != null && (provider.isRight() || Boolean.TRUE.equals(provider.getLeft()));
  }

  @Override
  public List<Lsp.Location> implementation(Path file, Lsp.Pos at) throws Exception {
    var server = existing(file, LspPolicy.Kind.IMPLEMENTATION);
    if (server.isEmpty()) {
      return List.of();
    }
    return locations(
        server.get(),
        ask(
            server.get(),
            LspPolicy.Kind.IMPLEMENTATION,
            () ->
                server
                    .get()
                    .remote()
                    .getTextDocumentService()
                    .implementation(
                        new ImplementationParams(
                            new TextDocumentIdentifier(uri(file)), position(at)))));
  }

  @Override
  public List<Lsp.Location> typeDefinition(Path file, Lsp.Pos at) throws Exception {
    var server = existing(file, LspPolicy.Kind.TYPE_DEFINITION);
    if (server.isEmpty()) {
      return List.of();
    }
    return locations(
        server.get(),
        ask(
            server.get(),
            LspPolicy.Kind.TYPE_DEFINITION,
            () ->
                server
                    .get()
                    .remote()
                    .getTextDocumentService()
                    .typeDefinition(
                        new TypeDefinitionParams(
                            new TextDocumentIdentifier(uri(file)), position(at)))));
  }

  /**
   * The places a server answered with, as locations or as links (their selection). A place outside
   * the project is a copy on disk ({@link #place}).
   */
  private List<Lsp.Location> locations(
      Server server, Either<List<? extends Location>, List<? extends LocationLink>> result)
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

  /**
   * {@code found} (a URI and a range each) as locations; a place that cannot be shown is left out
   * unless none can.
   */
  private List<Lsp.Location> places(Server server, List<Map.Entry<String, Range>> found)
      throws IOException {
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
   * The file that shows the place {@code uri}, which {@code server} named: the file itself when it
   * is in a project or a library copy; else, for a class in the JDK or a jar ({@code jdt://}) and
   * for a file outside the projects (a crate in {@code ~/.cargo}, the standard library, {@code
   * node_modules} outside the folder), a read-only copy kept by {@link LibraryStore}.
   *
   * @throws IOException when the place cannot be turned into a file: the server cannot show it, or
   *     the copy cannot be written
   */
  private Path place(Server server, String uri) throws IOException {
    var file = file(uri);
    if (file.isPresent()
        && (inProject(file.get(), server)
            || Library.holds(file.get())
            || !Files.isRegularFile(file.get()))) {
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
      return library.keep(
          language,
          uri,
          file.isPresent()
              ? new String(Files.readAllBytes(file.get()), StandardCharsets.UTF_8)
              : server.classFiles().read(uri));
    } catch (IOException e) {
      throw e;
    } catch (Exception e) {
      throw new IOException(
          "cannot show " + uri + ": " + (e.getMessage() == null ? e : e.getMessage()), e);
    }
  }

  /**
   * Whether {@code file} is in the folder of one of the projects the servers run in, spelled any
   * way (links).
   */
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
    var server = existing(file, LspPolicy.Kind.REFERENCES);
    if (server.isEmpty()) {
      return List.of();
    }
    var params =
        new ReferenceParams(
            new TextDocumentIdentifier(uri(file)), position(at), new ReferenceContext(true));
    var found =
        ask(
            server.get(),
            LspPolicy.Kind.REFERENCES,
            () -> server.get().remote().getTextDocumentService().references(params));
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
    var server = existing(file, LspPolicy.Kind.CALLS);
    if (server.isEmpty() || !provides(server.get().capabilities().getCallHierarchyProvider())) {
      return List.of();
    }
    var text = server.get().remote().getTextDocumentService();
    var items =
        ask(
            server.get(),
            LspPolicy.Kind.CALLS,
            () ->
                text.prepareCallHierarchy(
                    new CallHierarchyPrepareParams(
                        new TextDocumentIdentifier(uri(file)), position(at))));
    var out = new ArrayList<Lsp.Call>();
    for (var item : items == null ? List.<CallHierarchyItem>of() : items) {
      if (incoming) {
        var found =
            ask(
                server.get(),
                LspPolicy.Kind.CALLS,
                () -> text.callHierarchyIncomingCalls(new CallHierarchyIncomingCallsParams(item)));
        for (var call : found == null ? List.<CallHierarchyIncomingCall>of() : found) {
          out.addAll(call(server.get(), call.getFrom()));
        }
      } else {
        var found =
            ask(
                server.get(),
                LspPolicy.Kind.CALLS,
                () -> text.callHierarchyOutgoingCalls(new CallHierarchyOutgoingCallsParams(item)));
        for (var call : found == null ? List.<CallHierarchyOutgoingCall>of() : found) {
          out.addAll(call(server.get(), call.getTo()));
        }
      }
    }
    return out;
  }

  /**
   * The call a hierarchy item is, if its place can be shown; a library's items are copies like any
   * place.
   */
  private List<Lsp.Call> call(Server server, CallHierarchyItem item) {
    try {
      return List.of(
          new Lsp.Call(
              item.getName(),
              new Lsp.Location(place(server, item.getUri()), span(item.getSelectionRange()))));
    } catch (IOException e) {
      return List.of();
    }
  }

  // ---- symbols
  // -----------------------------------------------------------------------------------

  @Override
  public List<Lsp.Symbol> documentSymbols(Path file) throws Exception {
    var server = existing(file, LspPolicy.Kind.SYMBOLS);
    if (server.isEmpty()) {
      return List.of();
    }
    try {
      return documentAnswer(
          file,
          ask(
              server.get(),
              LspPolicy.Kind.SYMBOLS,
              () ->
                  server
                      .get()
                      .remote()
                      .getTextDocumentService()
                      .documentSymbol(
                          new DocumentSymbolParams(new TextDocumentIdentifier(uri(file))))));
    } catch (ResponseErrorException e) {
      if (unsupported(e)) {
        return List.of();
      }
      throw e;
    }
  }

  // ---- hints and tokens
  // -----------------------------------------------------------------------------

  @Override
  public List<Lsp.Hint> inlayHints(Path file, Lsp.Span span) throws Exception {
    var server = existing(file, LspPolicy.Kind.HINTS);
    if (server.isEmpty() || !provides(server.get().capabilities().getInlayHintProvider())) {
      return List.of();
    }
    try {
      var hints =
          ask(
              server.get(),
              LspPolicy.Kind.HINTS,
              () ->
                  server
                      .get()
                      .remote()
                      .getTextDocumentService()
                      .inlayHint(
                          new InlayHintParams(new TextDocumentIdentifier(uri(file)), range(span))));
      if (hints == null) {
        return List.of();
      }
      var out = new ArrayList<Lsp.Hint>(hints.size());
      for (var h : hints) {
        if (h != null && h.getPosition() != null) {
          out.add(hint(h));
        }
      }
      return out;
    } catch (ResponseErrorException e) {
      if (unsupported(e)) {
        return List.of();
      }
      throw e;
    }
  }

  public static Lsp.Hint hint(InlayHint h) {
    var label = h.getLabel();
    var text = new StringBuilder();
    if (label != null && label.isLeft()) {
      text.append(label.getLeft() == null ? "" : label.getLeft());
    } else if (label != null && label.getRight() != null) {
      for (var part : label.getRight()) {
        if (part != null && part.getValue() != null) {
          text.append(part.getValue());
        }
      }
    }
    var kind =
        h.getKind() == null
            ? Lsp.HintKind.OTHER
            : switch (h.getKind()) {
              case Type -> Lsp.HintKind.TYPE;
              case Parameter -> Lsp.HintKind.PARAMETER;
            };
    var at = h.getPosition();
    return new Lsp.Hint(
        new Lsp.Pos(Math.max(0, at.getLine()), Math.max(0, at.getCharacter())),
        text.toString(),
        kind,
        Boolean.TRUE.equals(h.getPaddingLeft()),
        Boolean.TRUE.equals(h.getPaddingRight()));
  }

  @Override
  public List<Lsp.Token> semanticTokens(Path file) throws Exception {
    var server = existing(file, LspPolicy.Kind.TOKENS);
    if (server.isEmpty()) {
      return List.of();
    }
    var provider = server.get().capabilities().getSemanticTokensProvider();
    if (provider == null
        || provider.getLegend() == null
        || provider.getFull() == null
        || !provides(provider.getFull())) {
      return List.of();
    }
    try {
      var answer =
          ask(
              server.get(),
              LspPolicy.Kind.TOKENS,
              () ->
                  server
                      .get()
                      .remote()
                      .getTextDocumentService()
                      .semanticTokensFull(
                          new SemanticTokensParams(new TextDocumentIdentifier(uri(file)))));
      if (answer == null || answer.getData() == null) {
        return List.of();
      }
      var data = new int[answer.getData().size()];
      for (int i = 0; i < data.length; i++) {
        var n = answer.getData().get(i);
        data[i] = n == null ? 0 : n;
      }
      var legend = provider.getLegend();
      return Lsp.tokens(
          data,
          legend.getTokenTypes() == null ? List.of() : legend.getTokenTypes(),
          legend.getTokenModifiers() == null ? List.of() : legend.getTokenModifiers());
    } catch (ResponseErrorException e) {
      if (unsupported(e)) {
        return List.of();
      }
      throw e;
    }
  }

  @Override
  public List<Lsp.Folding> foldingRanges(Path file) throws Exception {
    var server = existing(file, LspPolicy.Kind.FOLDING);
    if (server.isEmpty() || !provides(server.get().capabilities().getFoldingRangeProvider())) {
      return List.of();
    }
    try {
      var found =
          ask(
              server.get(),
              LspPolicy.Kind.FOLDING,
              () ->
                  server
                      .get()
                      .remote()
                      .getTextDocumentService()
                      .foldingRange(
                          new FoldingRangeRequestParams(new TextDocumentIdentifier(uri(file)))));
      var out = new ArrayList<Lsp.Folding>();
      if (found != null) {
        for (var f : found) {
          if (f != null && f.getEndLine() > f.getStartLine() && f.getStartLine() >= 0) {
            out.add(new Lsp.Folding(f.getStartLine(), f.getEndLine()));
          }
        }
      }
      return out;
    } catch (ResponseErrorException e) {
      if (unsupported(e)) {
        return List.of();
      }
      throw e;
    }
  }

  @Override
  public List<List<Lsp.Span>> selectionRanges(Path file, List<Lsp.Pos> at) throws Exception {
    var server = existing(file, LspPolicy.Kind.SELECTION);
    if (server.isEmpty()
        || at.isEmpty()
        || !provides(server.get().capabilities().getSelectionRangeProvider())) {
      return List.of();
    }
    var positions = new ArrayList<Position>(at.size());
    for (var p : at) {
      positions.add(position(p));
    }
    try {
      var found =
          ask(
              server.get(),
              LspPolicy.Kind.SELECTION,
              () ->
                  server
                      .get()
                      .remote()
                      .getTextDocumentService()
                      .selectionRange(
                          new SelectionRangeParams(
                              new TextDocumentIdentifier(uri(file)), positions)));
      var out = new ArrayList<List<Lsp.Span>>();
      if (found != null) {
        for (var r : found) {
          out.add(chain(r));
        }
      }
      return out;
    } catch (ResponseErrorException e) {
      if (unsupported(e)) {
        return List.of();
      }
      throw e;
    }
  }

  /** The ranges of {@code r} and its parents, the innermost first; at most 256 of them. */
  static List<Lsp.Span> chain(SelectionRange r) {
    var out = new ArrayList<Lsp.Span>();
    for (var at = r; at != null && at.getRange() != null && out.size() < 256; at = at.getParent()) {
      out.add(span(at.getRange()));
    }
    return out;
  }

  /**
   * How long a project symbol search waits for all the servers together before it shows what has
   * answered.
   */
  static final Duration WORKSPACE_SYMBOLS_DEADLINE = Duration.ofSeconds(4);

  /** The requests of the last project symbol search, which a newer one cancels. */
  private final AtomicReference<List<? extends CompletableFuture<?>>> searching =
      new AtomicReference<>(List.of());

  @Override
  public List<Lsp.Symbol> workspaceSymbols(String query) throws Exception {
    var asked =
        new ArrayList<
            CompletableFuture<
                Either<List<? extends SymbolInformation>, List<? extends WorkspaceSymbol>>>>();
    for (var start : new ArrayList<>(servers.values())) {
      var server = start.getNow(null); // one still starting has no index to ask yet
      if (server != null) {
        asked.add(server.remote().getWorkspaceService().symbol(new WorkspaceSymbolParams(query)));
      }
    }
    supersede(asked);
    return gather(asked, LspClients::workspaceAnswer, WORKSPACE_SYMBOLS_DEADLINE);
  }

  /**
   * How long a type's source is waited for: jdtls answers late while it indexes a large project.
   */
  static final Duration TYPE_SOURCE_DEADLINE = Duration.ofSeconds(30);

  @Override
  @SuppressWarnings("deprecation") // the flat shape is deprecated, and jdtls still answers with it
  public Optional<Path> typeSource(Path root, String qualified) throws Exception {
    Server server = null;
    for (var start : new ArrayList<>(servers.values())) {
      var s = start.getNow(null);
      if (s != null
          && s.language().equals("java")
          && (server == null || root.startsWith(s.root()))) {
        server = s;
      }
    }
    if (server == null) {
      return Optional.empty();
    }
    int dot = qualified.lastIndexOf('.');
    var name = qualified.substring(dot + 1);
    var container = dot < 0 ? "" : qualified.substring(0, dot);
    var answer =
        server
            .remote()
            .getWorkspaceService()
            .symbol(new WorkspaceSymbolParams(qualified))
            .get(TYPE_SOURCE_DEADLINE.toMillis(), TimeUnit.MILLISECONDS);
    if (answer == null) {
      return Optional.empty();
    }
    var uris = new ArrayList<String>();
    if (answer.isLeft()) {
      for (var s : answer.getLeft()) {
        if (name.equals(s.getName()) && container.equals(s.getContainerName())) {
          uris.add(s.getLocation().getUri());
        }
      }
    } else {
      for (var s : answer.getRight()) {
        if (name.equals(s.getName()) && container.equals(s.getContainerName())) {
          uris.add(
              s.getLocation().isLeft()
                  ? s.getLocation().getLeft().getUri()
                  : s.getLocation().getRight().getUri());
        }
      }
    }
    return uris.isEmpty() ? Optional.empty() : Optional.of(place(server, uris.getFirst()));
  }

  @Override
  public List<String> classpath(Path folder) throws Exception {
    Server server = null;
    for (var start : new ArrayList<>(servers.values())) {
      var s = start.getNow(null);
      if (s != null
          && s.language().equals("java")
          && folder.startsWith(s.root())
          && (server == null || s.root().startsWith(server.root()))) {
        server = s;
      }
    }
    if (server == null
        || !lists(server.capabilities(), Classpaths.ALL)
        || !lists(server.capabilities(), Classpaths.CLASSPATHS)) {
      return List.of();
    }
    var real = folder.toRealPath();
    var projects = Classpaths.projects(command(server, Classpaths.ALL, List.of()), real);
    var each = new ArrayList<List<String>>();
    for (var project : projects) {
      try {
        each.add(
            Classpaths.entries(
                command(server, Classpaths.CLASSPATHS, List.of(project, Classpaths.SCOPE))));
      } catch (ExecutionException unanswered) {
      }
    }
    return Classpaths.union(each);
  }

  /** The most of an archive's entry {@link #keepEntry} copies. */
  static final int ENTRY_LIMIT = 16 << 20;

  @Override
  public Path keepEntry(Path entry) throws IOException {
    if (Files.size(entry) > ENTRY_LIMIT) {
      throw new IOException(entry.getFileName() + " is larger than " + (ENTRY_LIMIT >> 20) + " MB");
    }
    return library.keep("jar", entry.toUri().toString(), Files.readAllBytes(entry));
  }

  /** What {@code server} answers to {@code command} with {@code args}, as JSON. */
  private static String command(Server server, String command, List<Object> args) throws Exception {
    var answer =
        server
            .remote()
            .getWorkspaceService()
            .executeCommand(new ExecuteCommandParams(command, args))
            .get(TYPE_SOURCE_DEADLINE.toMillis(), TimeUnit.MILLISECONDS);
    return answer instanceof JsonElement j ? j.toString() : new Gson().toJson(answer);
  }

  /** Records {@code requests} as the current search and cancels those of the one before it. */
  void supersede(List<? extends CompletableFuture<?>> requests) {
    cancelOpen(searching.getAndSet(List.copyOf(requests)));
  }

  /**
   * Cancels the requests still open; LSP4J sends {@code $/cancelRequest} for each cancel, so a
   * finished one is left alone.
   */
  private static void cancelOpen(List<? extends CompletableFuture<?>> requests) {
    for (var request : requests) {
      if (!request.isDone()) {
        request.cancel(true);
      }
    }
  }

  /**
   * The symbols the {@code asked} requests answer, all waited for under one deadline of {@code
   * within}. A request that failed or did not answer in time is left out when another answered, and
   * is an error when none did; one that was cancelled by a newer search counts for nothing. Every
   * request still open at the end is cancelled (which LSP4J sends as {@code $/cancelRequest}).
   */
  static <T> List<Lsp.Symbol> gather(
      List<? extends CompletableFuture<T>> asked,
      Function<T, List<Lsp.Symbol>> read,
      Duration within)
      throws Exception {
    long deadline = System.nanoTime() + within.toNanos();
    var out = new ArrayList<Lsp.Symbol>();
    Exception failure = null;
    boolean answered = false;
    try {
      for (var request : asked) {
        try {
          out.addAll(
              read.apply(
                  request.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)));
          answered = true;
        } catch (ExecutionException e) {
          if (!unsupported(e) && failure == null) {
            failure = e.getCause() instanceof Exception cause ? cause : e;
          }
        } catch (TimeoutException e) {
          if (failure == null) {
            failure = new IOException("a language server did not answer in time");
          }
        } catch (CancellationException e) {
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

  /**
   * Whether the server said it does not know the request: it has no such feature, which is no
   * failure.
   */
  private static boolean unsupported(Exception e) {
    var cause = e instanceof ExecutionException ? e.getCause() : e;
    return cause instanceof ResponseErrorException r
        && r.getResponseError().getCode() == ResponseErrorCode.MethodNotFound.getValue();
  }

  /**
   * {@code file}'s symbols from a server's answer, in either shape: a tree of document symbols, or
   * a flat list.
   */
  static List<Lsp.Symbol> documentAnswer(
      Path file, List<Either<SymbolInformation, DocumentSymbol>> answer) {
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

  private static Lsp.Outline outline(DocumentSymbol d) {
    var children = new ArrayList<Lsp.Outline>();
    if (d.getChildren() != null) {
      for (var c : d.getChildren()) {
        children.add(outline(c));
      }
    }
    var name = d.getSelectionRange() != null ? d.getSelectionRange() : d.getRange();
    var whole = d.getRange() != null ? d.getRange() : name;
    return new Lsp.Outline(
        d.getName() == null ? "" : d.getName(),
        symbolKind(d.getKind()),
        span(name),
        children,
        span(whole));
  }

  /**
   * The symbols a workspace answer holds, in either shape; those not in a file on disk are left
   * out.
   */
  static List<Lsp.Symbol> workspaceAnswer(
      Either<List<? extends SymbolInformation>, List<? extends WorkspaceSymbol>> answer) {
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
        } else { // no range: the server wants the symbol resolved, which is not asked for; the
          // file's start
          file(at.getRight().getUri())
              .ifPresent(f ->
                  out.add(
                      new Lsp.Symbol(
                          s.getName(),
                          symbolKind(s.getKind()),
                          s.getContainerName() == null ? "" : s.getContainerName(),
                          new Lsp.Location(f, new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0))),
                          0)));
        }
      }
    }
    return out;
  }

  @SuppressWarnings("deprecation") // the flat shape is deprecated, and servers still answer with it
  private static Optional<Lsp.Symbol> info(SymbolInformation s) {
    return symbol(s.getName(), s.getKind(), s.getContainerName(), s.getLocation());
  }

  private static Optional<Lsp.Symbol> symbol(
      String name, SymbolKind kind, String container, Location at) {
    return file(at.getUri())
        .map(f ->
            new Lsp.Symbol(
                name == null ? "" : name,
                symbolKind(kind),
                container == null ? "" : container,
                new Lsp.Location(f, Lsp.nameSpan(span(at.getRange()))),
                0,
                span(at.getRange())));
  }

  /** The file a URI names, if it is one on disk (a server may also name a class inside a jar). */
  private static Optional<Path> file(String uri) {
    try {
      var u = URI.create(uri);
      return "file".equalsIgnoreCase(u.getScheme())
          ? Optional.of(Path.of(u).toAbsolutePath().normalize())
          : Optional.empty();
    } catch (IllegalArgumentException | FileSystemNotFoundException e) {
      return Optional.empty();
    }
  }

  static Lsp.SymbolKind symbolKind(SymbolKind k) {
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
      case String, Number, Boolean, Array, Object, Key, Null, Event, Operator, TypeParameter ->
          Lsp.SymbolKind.OTHER;
    };
  }

  @Override
  public List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) throws Exception {
    var server = existing(file, LspPolicy.Kind.FORMAT);
    if (server.isEmpty()) {
      return List.of();
    }
    var edits =
        ask(
            server.get(),
            LspPolicy.Kind.FORMAT,
            () ->
                server
                    .get()
                    .remote()
                    .getTextDocumentService()
                    .formatting(
                        new DocumentFormattingParams(
                            new TextDocumentIdentifier(uri(file)),
                            new FormattingOptions(tabSize, spaces))));
    var out = new ArrayList<Lsp.Edit>();
    if (edits != null) {
      for (var e : edits) {
        out.add(new Lsp.Edit(span(e.getRange()), e.getNewText()));
      }
    }
    return out;
  }

  @Override
  public List<Lsp.Edit> formatRange(Path file, Lsp.Span range, int tabSize, boolean spaces)
      throws Exception {
    var server = existing(file, LspPolicy.Kind.FORMAT);
    if (server.isEmpty()) {
      return List.of();
    }
    if (!provides(server.get().capabilities().getDocumentRangeFormattingProvider())) {
      throw new IOException("the language server cannot format a selection");
    }
    var edits =
        ask(
            server.get(),
            LspPolicy.Kind.FORMAT,
            () ->
                server
                    .get()
                    .remote()
                    .getTextDocumentService()
                    .rangeFormatting(
                        new DocumentRangeFormattingParams(
                            new TextDocumentIdentifier(uri(file)),
                            new FormattingOptions(tabSize, spaces),
                            new Range(position(range.start()), position(range.end())))));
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
    var server = existing(file, LspPolicy.Kind.RENAME);
    if (server.isEmpty() || !prepares(server.get().capabilities())) {
      return new Lsp.Unprepared();
    }
    return preparation(
        ask(
            server.get(),
            LspPolicy.Kind.RENAME,
            () ->
                server
                    .get()
                    .remote()
                    .getTextDocumentService()
                    .prepareRename(
                        new PrepareRenameParams(
                            new TextDocumentIdentifier(uri(file)), position(at)))));
  }

  @Override
  public Lsp.WorkspaceEdit rename(Path file, Lsp.Pos at, String newName) throws Exception {
    var server = existing(file, LspPolicy.Kind.RENAME);
    if (server.isEmpty() || !renames(server.get().capabilities())) {
      throw new IllegalStateException(
          "the language server for " + file.getFileName() + " does not rename symbols");
    }
    return workspaceEdit(
        ask(
            server.get(),
            LspPolicy.Kind.RENAME,
            () ->
                server
                    .get()
                    .remote()
                    .getTextDocumentService()
                    .rename(
                        new RenameParams(
                            new TextDocumentIdentifier(uri(file)), position(at), newName))),
        this::fileOf);
  }

  @Override
  public List<Lsp.Action> codeActions(Path file, Lsp.Span range, List<Lsp.Diagnostic> problems)
      throws Exception {
    var server = existing(file, LspPolicy.Kind.ACTIONS);
    if (server.isEmpty()) {
      return List.of();
    }
    List<Diagnostic> context = new ArrayList<>();
    synchronized (this) {
      var sent = published.getOrDefault(file, List.of());
      for (var p : problems) {
        context.add(
            sent.stream()
                .filter(
                    d -> span(d.getRange()).equals(p.span()) && p.message().equals(d.getMessage()))
                .findFirst()
                .orElseGet(() -> diagnostic(p)));
      }
    }
    var found =
        ask(
            server.get(),
            LspPolicy.Kind.ACTIONS,
            () ->
                server
                    .get()
                    .remote()
                    .getTextDocumentService()
                    .codeAction(
                        new CodeActionParams(
                            new TextDocumentIdentifier(uri(file)),
                            range(range),
                            new CodeActionContext(context))));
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
    var server = existing(file, LspPolicy.Kind.ACTIONS);
    if (held.isLeft() || server.isEmpty() || !resolves(server.get().capabilities())) {
      return action;
    }
    var resolved =
        ask(
            server.get(),
            LspPolicy.Kind.ACTIONS,
            () ->
                server.get().remote().getTextDocumentService().resolveCodeAction(held.getRight()));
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
    var server = existing(file, LspPolicy.Kind.COMMAND);
    if (command == null
        || server.isEmpty()
        || !lists(server.get().capabilities(), command.getCommand())) {
      return; // a command the server never listed is for the editor itself
    }
    ask(
        server.get(),
        LspPolicy.Kind.COMMAND,
        () ->
            server
                .get()
                .remote()
                .getWorkspaceService()
                .executeCommand(
                    new ExecuteCommandParams(
                        command.getCommand(),
                        command.getArguments() == null ? List.of() : command.getArguments())));
  }

  /** What the server gave for {@code action}, as kept when it was listed. */
  private synchronized Either<Command, CodeAction> kept(Lsp.Action action) {
    var held = actions.get(action.ref());
    if (held == null) {
      throw new IllegalStateException(
          "the server's list of actions is gone: ask for the actions again");
    }
    return held;
  }

  /** Whether the server lists {@code command} among those it runs. */
  static boolean lists(ServerCapabilities caps, String command) {
    var provider = caps.getExecuteCommandProvider();
    return provider != null
        && provider.getCommands() != null
        && provider.getCommands().contains(command);
  }

  /** Whether the server checks a place before renaming there. */
  static boolean prepares(ServerCapabilities caps) {
    var rename = caps.getRenameProvider();
    return rename != null
        && rename.isRight()
        && Boolean.TRUE.equals(rename.getRight().getPrepareProvider());
  }

  /** Whether the server renames symbols at all. */
  static boolean renames(ServerCapabilities caps) {
    var rename = caps.getRenameProvider();
    return rename != null && (rename.isRight() || Boolean.TRUE.equals(rename.getLeft()));
  }

  /** Whether the server fills in an action's edit when asked. */
  static boolean resolves(ServerCapabilities caps) {
    var provider = caps.getCodeActionProvider();
    return provider != null
        && provider.isRight()
        && Boolean.TRUE.equals(provider.getRight().getResolveProvider());
  }

  /**
   * What a server answered to a rename check: nothing, a span, a span with its name, or "as the
   * client likes".
   */
  static Lsp.Preparation preparation(
      Either3<Range, PrepareRenameResult, PrepareRenameDefaultBehavior> found) {
    if (found == null) {
      return new Lsp.Unrenamable();
    }
    if (found.isFirst()) {
      return new Lsp.Renamable(span(found.getFirst()), "");
    }
    if (found.isSecond()) {
      return new Lsp.Renamable(
          span(found.getSecond().getRange()),
          found.getSecond().getPlaceholder() == null ? "" : found.getSecond().getPlaceholder());
    }
    return found.getThird().isDefaultBehavior() ? new Lsp.Unprepared() : new Lsp.Unrenamable();
  }

  /**
   * A server's workspace edit as a value: {@code documentChanges} when it has any, else {@code
   * changes}. File operations and documents that are not files go to {@code unsupported}, which
   * makes the edit refused whole.
   */
  static Lsp.WorkspaceEdit workspaceEdit(WorkspaceEdit edit) {
    return workspaceEdit(edit, LspClients::pathOf);
  }

  /**
   * {@link #workspaceEdit(org.eclipse.lsp4j.WorkspaceEdit)} with {@code fileOf} turning each URI
   * into a path.
   */
  static Lsp.WorkspaceEdit workspaceEdit(WorkspaceEdit edit, Function<String, Path> fileOf) {
    if (edit == null) {
      return Lsp.WorkspaceEdit.EMPTY;
    }
    var files = new LinkedHashMap<Path, List<Lsp.Edit>>();
    var versions = new LinkedHashMap<Path, Integer>();
    var unsupported = new ArrayList<String>();
    if (edit.getDocumentChanges() != null && !edit.getDocumentChanges().isEmpty()) {
      for (var change : edit.getDocumentChanges()) {
        if (change.isLeft()) {
          TextDocumentEdit text = change.getLeft();
          collect(
              files,
              versions,
              unsupported,
              fileOf,
              text.getTextDocument().getUri(),
              text.getTextDocument().getVersion(),
              text.getEdits());
        } else {
          unsupported.add(describe(change.getRight()));
        }
      }
    } else if (edit.getChanges() != null) {
      edit.getChanges()
          .forEach((uri, edits) -> collect(files, versions, unsupported, fileOf, uri, null, edits));
    }
    return new Lsp.WorkspaceEdit(files, unsupported, versions);
  }

  /** The file a {@code file:} URI names, as an absolute normalised path. */
  private static Path pathOf(String uri) {
    return Path.of(URI.create(uri)).toAbsolutePath().normalize();
  }

  /**
   * {@code file} as the client knows it: the path of the open document that is the same file
   * (another spelling: a link, another case, another Unicode form), else {@code file}.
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

  private static void collect(
      Map<Path, List<Lsp.Edit>> files,
      Map<Path, Integer> versions,
      List<String> unsupported,
      Function<String, Path> fileOf,
      String uri,
      Integer version,
      List<TextEdit> edits) {
    Path file;
    try {
      file = fileOf.apply(uri);
    } catch (IllegalArgumentException | FileSystemNotFoundException e) {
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

  private static String describe(ResourceOperation op) {
    return switch (op) {
      case CreateFile c -> "create " + name(c.getUri());
      case RenameFile r -> "rename " + name(r.getOldUri()) + " to " + name(r.getNewUri());
      case DeleteFile d -> "delete " + name(d.getUri());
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

  private static Lsp.Action action(
      Either<Command, CodeAction> item, long ref, Function<String, Path> fileOf) {
    if (item.isLeft()) {
      return new Lsp.Action(
          item.getLeft().getTitle() == null ? "" : item.getLeft().getTitle(),
          "",
          Optional.empty(),
          true,
          ref);
    }
    var a = item.getRight();
    return new Lsp.Action(
        a.getTitle() == null ? "" : a.getTitle(),
        a.getKind() == null ? "" : a.getKind(),
        a.getEdit() == null ? Optional.empty() : Optional.of(workspaceEdit(a.getEdit(), fileOf)),
        a.getCommand() != null,
        ref);
  }

  private static Diagnostic diagnostic(Lsp.Diagnostic d) {
    return new Diagnostic(
        range(d.span()),
        d.message(),
        switch (d.severity()) {
          case ERROR -> DiagnosticSeverity.Error;
          case WARNING -> DiagnosticSeverity.Warning;
          case INFO -> DiagnosticSeverity.Information;
          case HINT -> DiagnosticSeverity.Hint;
        },
        d.source().isEmpty() ? null : d.source());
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
      f = servers.get(key(d));
    }
    return f == null
        ? Optional.empty()
        : Optional.ofNullable(f.get(TIMEOUT_S * 6, TimeUnit.SECONDS));
  }

  /**
   * The server to ask a question of {@code kind} about {@code file}. A passive question never waits
   * for a server that is starting (none: no answer); one the user asked for waits for it as long as
   * its budget, and is told why when there is none: still loading, or stopped.
   */
  private Optional<Server> existing(Path file, LspPolicy.Kind kind) throws Exception {
    CompletableFuture<Server> f;
    String language;
    String key;
    synchronized (this) {
      var d = docs.get(file);
      if (d == null || d.language == null) {
        return Optional.empty();
      }
      language = d.language;
      key = key(d);
      f = servers.get(key);
    }
    if (f == null) {
      var gone = Optional.ofNullable(down.get(key));
      if (gone.isPresent() && !kind.passive()) {
        throw new IOException(
            gone.get().givenUp()
                ? Lsp.Status.stopped(language, gone.get().name(), gone.get().stops()).text()
                : gone.get().name() + " stopped and is starting again");
      }
      return Optional.empty();
    }
    if (!f.isDone() && kind.passive()) {
      return Optional.empty();
    }
    var budget = budget(kind);
    try {
      return Optional.ofNullable(f.get(budget.toNanos(), TimeUnit.NANOSECONDS));
    } catch (TimeoutException e) {
      var spec = SPECS.stream().filter(x -> x.id().equals(language)).findFirst();
      var name =
          spec.map(x -> nameOf(x.commands().getFirst())).orElse("the " + language + " server");
      throw new IOException(LspPolicy.failure(name, true, LspPolicy.Failure.NOT_STARTED, budget));
    }
  }

  /**
   * The server for {@code spec} in {@code root}, started if it is not yet; empty when none is
   * installed.
   */
  private Optional<Server> server(Path root, Spec spec) throws Exception {
    CompletableFuture<Server> f;
    boolean start = false;
    var key = spec.id() + "@" + root;
    synchronized (this) {
      f = servers.get(key);
      if (f != null && f.isDone() && f.getNow(null) == null) {
        // a start that failed: believed for FAILED_FOR, then started again, so a transient
        // failure does not silence the server for the rest of the session
        var at = failed.get(key);
        if (at == null || expired(at, System.nanoTime(), FAILED_FOR)) {
          servers.remove(key);
          failed.remove(key);
          f = null;
        } else {
          return Optional.empty();
        }
      }
      if (f == null) {
        var command = command(spec, config(root).of(spec.id()), root);
        if (command.isEmpty()) {
          if (missing.add(spec.id())) {
            events.add(
                Lsp.Status.missing(
                    spec.id(), spec.install(Platform.current()).orElse("see its website")));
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
        var launched =
            launch(root, spec, command(spec, config.of(spec.id()), root).orElseThrow(), config);
        f.complete(launched);
        failed.remove(key);
        launched.process().onExit().thenRun(() -> stoppedByItself(key, launched));
      } catch (Exception e) {
        events.add(Lsp.Status.failed(spec.id(), String.valueOf(e.getMessage())));
        failed.put(key, System.nanoTime());
        f.complete(null);
      }
    }
    return Optional.ofNullable(f.get(TIMEOUT_S * 6, TimeUnit.SECONDS));
  }

  /**
   * Starts the server {@code command} for {@code spec} in {@code root}. A process that does not
   * answer {@code initialize} is stopped, its children with it, and the failure thrown.
   */
  private Server launch(Path root, Spec spec, List<String> command, ServerConfig config)
      throws Exception {
    var name = nameOf(command);
    events.add(Lsp.Status.starting(spec.id(), name));
    var live = new Live(name);
    Process[] started = new Process[1];
    try {
      return launch(root, spec, command, config, live, started);
    } catch (Exception e) {
      if (started[0] != null) {
        live.closing = true;
        destroy(started[0]);
      }
      throw e;
    }
  }

  @SuppressWarnings(
      "deprecation") // rootUri: older servers read it, newer ones the workspace folders
  private Server launch(
      Path root, Spec spec, List<String> command, ServerConfig config, Live live, Process[] started)
      throws Exception {
    var name = live.name;
    var args = new ArrayList<>(command);
    if (spec.id()
        .equals("java")) { // Lombok's getters and builders exist for jdtls only with its agent
      var lombok = managed.lombok();
      if (lombok.isPresent()) {
        args = new ArrayList<>(withLombok(args, lombok.get()));
      }
    }
    if (spec.id().equals("java")) { // jdtls keeps its index in a data folder, one per project
      var data = app.resolve("jdtls").resolve(Integer.toHexString(root.toString().hashCode()));
      var half = Files.isDirectory(data) ? JdtlsData.halfImported(root) : List.<Path>of();
      if (!half.isEmpty()) {
        Report.line(
            "LSP: "
                + name
                + " left "
                + half.size()
                + " module(s) of "
                + root
                + " half configured ("
                + half.getFirst().getFileName()
                + "…); importing the project anew");
        ManagedServers.delete(data);
      }
      Files.createDirectories(data);
      args.add("-data");
      args.add(data.toString());
    }
    ServerSocketChannel listening = null;
    Path socketDir = null;
    if (spec.id()
        .equals("gradle")) { // the Gradle server connects to a Unix domain socket named after it
      socketDir = Files.createTempDirectory("lotuspad-gradle");
      var socket = socketDir.resolve("ls.sock");
      listening = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
      listening.bind(UnixDomainSocketAddress.of(socket));
      args.add(socket.toString());
    }
    var builder = new ProcessBuilder(Programs.launch(args)).directory(root.toFile());
    builder
        .environment()
        .put("PATH", String.join(File.pathSeparator, path.stream().map(Path::toString).toList()));
    builder.redirectError(ProcessBuilder.Redirect.DISCARD);
    if (listening != null) {
      builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
    }
    var process = builder.start();
    started[0] = process;
    InputStream input = process.getInputStream();
    OutputStream output = process.getOutputStream();
    if (listening != null) {
      try (var server = listening) {
        var accepting =
            CompletableFuture.supplyAsync(() -> {
              try {
                return server.accept();
              } catch (IOException e) {
                throw new UncheckedIOException(e);
              }
            });
        CompletableFuture.anyOf(accepting, process.onExit()).get(TIMEOUT_S * 3, TimeUnit.SECONDS);
        if (!accepting.isDone()) {
          throw new IOException(name + " did not connect to its socket");
        }
        var channel = accepting.get();
        input = Channels.newInputStream(channel);
        output = Channels.newOutputStream(channel);
      } finally {
        ManagedServers.delete(socketDir);
      }
    }
    var launcher =
        new LSPLauncher.Builder<JdtServer>()
            .setLocalService(new Client(spec.id(), config, live))
            .setRemoteInterface(JdtServer.class)
            .setInput(input)
            .setOutput(output)
            .create();
    launcher.startListening();
    var remote = launcher.getRemoteProxy();
    boolean jdt = spec.id().equals("java");
    var init = new InitializeParams();
    init.setProcessId((int) ProcessHandle.current().pid());
    init.setRootUri(uri(root));
    init.setWorkspaceFolders(
        List.of(
            new WorkspaceFolder(
                uri(root), root.getFileName() == null ? "root" : root.getFileName().toString())));
    init.setClientInfo(new ClientInfo("Lotuspad"));
    init.setCapabilities(capabilities());
    var options =
        jdt
            ? Optional.of(
                Jdks.with(withClassFileContents(config.of(spec.id()).init()), javaRuntimes(root)))
            : spec.id().equals("gradle")
                ? Optional.of(config.of(spec.id()).init().orElse("{\"settings\":{}}"))
                : config.of(spec.id()).init();
    options.ifPresent(o -> init.setInitializationOptions(JsonParser.parseString(o)));
    var initializing = remote.initialize(init);
    CompletableFuture.anyOf(initializing, process.onExit()).get(TIMEOUT_S * 6, TimeUnit.SECONDS);
    if (!initializing.isDone()) {
      throw new IOException(
          name + " stopped as it started (exit code " + process.exitValue() + ")");
    }
    var offered = initializing.get();
    remote.initialized(new InitializedParams());
    config
        .section(spec.id(), "")
        .ifPresent(settings ->
            remote
                .getWorkspaceService()
                .didChangeConfiguration(new DidChangeConfigurationParams(settings)));
    if (!live.reports) { // a server that says nothing of loading is ready once it answered
      // initialize
      live.loading = false;
    }
    progressed(spec.id(), live, true);
    ClassFiles classFiles =
        jdt
            ? uri ->
                remote
                    .classFileContents(new TextDocumentIdentifier(uri))
                    .get(explicitBudget.toSeconds(), TimeUnit.SECONDS)
            : ClassFiles.NONE;
    var server =
        new Server(
            spec.id(),
            root,
            process,
            remote,
            false,
            offered == null || offered.getCapabilities() == null
                ? new ServerCapabilities()
                : offered.getCapabilities(),
            classFiles,
            live);
    return server;
  }

  /**
   * {@code command}, which starts jdtls, with Lombok's jar {@code jar} as its Java agent: before
   * {@code -jar} when the command runs Java itself (the managed jdtls), as {@code --jvm-arg} when
   * it is the {@code jdtls} script (on the {@code PATH}, Homebrew's; a Windows {@code .exe}, {@code
   * .cmd} or {@code .bat} of that name counts too), else as it was. A command that already names an
   * agent is left as it is. Pure.
   */
  public static List<String> withLombok(List<String> command, Path jar) {
    if (command.stream()
        .anyMatch(a -> a.startsWith("-javaagent:") || a.startsWith("--jvm-arg=-javaagent:"))) {
      return command;
    }
    var agent = "-javaagent:" + jar;
    int at = command.indexOf("-jar");
    if (at > 0) {
      var out = new ArrayList<>(command);
      out.add(at, agent);
      return List.copyOf(out);
    }
    var program = Path.of(command.getFirst()).getFileName().toString().toLowerCase(Locale.ROOT);
    for (var suffix : List.of(".exe", ".cmd", ".bat", ".ps1")) {
      if (program.endsWith(suffix)) {
        program = program.substring(0, program.length() - suffix.length());
        break;
      }
    }
    if (program.equals("jdtls") || program.equals("jdtls.py")) {
      var out = new ArrayList<>(command);
      out.add(1, "--jvm-arg=" + agent);
      return List.copyOf(out);
    }
    return command;
  }

  /**
   * jdtls's initialization options ({@code user}'s, when the user set any) with {@code
   * extendedClientCapabilities.classFileContentsSupport} on: the client can ask for the text of a
   * class in the JDK or in a jar ({@code java/classFileContents}), so jdtls names such places with
   * {@code jdt://} addresses.
   *
   * @throws IllegalArgumentException when {@code user} is not a JSON object
   */
  public static String withClassFileContents(Optional<String> user) {
    var root = user.map(u -> JsonParser.parseString(u)).orElseGet(JsonObject::new);
    if (!root.isJsonObject()) {
      throw new IllegalArgumentException(
          "the initialization options of the java server must be a JSON object");
    }
    var options = root.getAsJsonObject();
    var extended =
        options.has("extendedClientCapabilities")
                && options.get("extendedClientCapabilities").isJsonObject()
            ? options.getAsJsonObject("extendedClientCapabilities")
            : new JsonObject();
    extended.addProperty("classFileContentsSupport", true);
    options.add("extendedClientCapabilities", extended);
    return options.toString();
  }

  public static ClientCapabilities capabilities() {
    var text = new TextDocumentClientCapabilities();
    text.setSynchronization(new SynchronizationCapabilities(false, false, true));
    var item = new CompletionItemCapabilities(true);
    item.setDocumentationFormat(List.of(MarkupKind.MARKDOWN, MarkupKind.PLAINTEXT));
    item.setResolveSupport(
        new CompletionItemResolveSupportCapabilities(
            List.of("documentation", "detail", "additionalTextEdits")));
    item.setLabelDetailsSupport(true);
    var completion = new CompletionCapabilities(item);
    text.setCompletion(completion);
    text.setHover(new HoverCapabilities(List.of(MarkupKind.MARKDOWN, MarkupKind.PLAINTEXT), false));
    text.setPublishDiagnostics(new PublishDiagnosticsCapabilities(true));
    text.setDefinition(new DefinitionCapabilities(false));
    text.setFormatting(new FormattingCapabilities(false));
    text.setRangeFormatting(new RangeFormattingCapabilities(false));
    text.setReferences(new ReferencesCapabilities(false));
    text.setImplementation(new ImplementationCapabilities(false));
    text.setDeclaration(new DeclarationCapabilities(false));
    text.setCallHierarchy(new CallHierarchyCapabilities(false));
    text.setDocumentHighlight(new DocumentHighlightCapabilities(false));
    text.setDocumentLink(new DocumentLinkCapabilities(false, false));
    text.setSignatureHelp(
        new SignatureHelpCapabilities(
            new SignatureInformationCapabilities(
                List.of(MarkupKind.MARKDOWN, MarkupKind.PLAINTEXT)),
            false));
    text.setTypeDefinition(new TypeDefinitionCapabilities(false));
    var rename = new RenameCapabilities();
    rename.setPrepareSupport(true);
    text.setRename(rename);
    var literal =
        new CodeActionLiteralSupportCapabilities(
            new CodeActionKindCapabilities(
                List.of(
                    "quickfix",
                    "refactor",
                    "refactor.extract",
                    "refactor.inline",
                    "refactor.rewrite",
                    "source",
                    "source.organizeImports",
                    "source.fixAll")));
    var codeAction = new CodeActionCapabilities(literal, false);
    codeAction.setResolveSupport(new CodeActionResolveSupportCapabilities(List.of("edit")));
    codeAction.setDataSupport(
        true); // the action goes back to the server whole, data included, to resolve it
    text.setCodeAction(codeAction);
    var kinds = new SymbolKindCapabilities(List.of(SymbolKind.values()));
    var documentSymbol = new DocumentSymbolCapabilities(kinds);
    documentSymbol.setHierarchicalDocumentSymbolSupport(true);
    text.setDocumentSymbol(documentSymbol);
    text.setInlayHint(new InlayHintCapabilities(false));
    var requests = new SemanticTokensClientCapabilitiesRequests();
    requests.setFull(true);
    requests.setRange(false);
    var tokens =
        new SemanticTokensCapabilities(
            false, requests, Lsp.TOKEN_TYPES, Lsp.TOKEN_MODIFIERS, List.of("relative"));
    tokens.setOverlappingTokenSupport(false);
    tokens.setMultilineTokenSupport(false);
    text.setSemanticTokens(tokens);
    var folding = new FoldingRangeCapabilities();
    folding.setLineFoldingOnly(true);
    text.setFoldingRange(folding);
    text.setSelectionRange(new SelectionRangeCapabilities(false));
    var caps = new ClientCapabilities();
    caps.setTextDocument(text);
    var workspace = new WorkspaceClientCapabilities();
    workspace.setWorkspaceFolders(true);
    workspace.setConfiguration(true);
    workspace.setApplyEdit(true);
    workspace.setDidChangeWatchedFiles(
        new DidChangeWatchedFilesCapabilities(
            false)); // sent for what the editor writes, nothing is registered
    var edits = new WorkspaceEditCapabilities();
    edits.setDocumentChanges(
        true); // converted; resource operations are not declared: no file operations
    workspace.setWorkspaceEdit(edits);
    workspace.setSymbol(new SymbolCapabilities(kinds)); // no resolve support: ranges only
    workspace.setInlayHint(new InlayHintWorkspaceCapabilities(true));
    workspace.setSemanticTokens(new SemanticTokensWorkspaceCapabilities(true));
    caps.setWorkspace(workspace);
    var window = new WindowClientCapabilities();
    window.setWorkDoneProgress(
        true); // servers report what they load and build, which the status bar shows
    caps.setWindow(window);
    return caps;
  }

  /**
   * Why {@code edit} is for text the server no longer has: a version it names is not the one last
   * sent.
   */
  private synchronized Optional<String> stale(Lsp.WorkspaceEdit edit) {
    for (var entry : edit.versions().entrySet()) {
      var d = docs.get(entry.getKey());
      if (d != null && d.open && d.version != entry.getValue()) {
        return Optional.of(
            entry.getKey().getFileName()
                + " is at version "
                + d.version
                + " but the edit is for version "
                + entry.getValue());
      }
    }
    return Optional.empty();
  }

  /** The text of document {@code file} as the servers last had it, while it is open. */
  private synchronized Optional<String> sentText(Path file) {
    var d = docs.get(file);
    return d != null && d.open ? Optional.of(d.text.toString()) : Optional.empty();
  }

  /**
   * The text a server's line numbers in {@code file} count in: what it was {@code sent} while the
   * file is open (the editor's buffer, perhaps unsaved), else what the disk holds.
   */
  static String sourceOf(Path file, Optional<String> sent) throws IOException {
    return sent.isPresent() ? sent.get() : Files.readString(file);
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

  /**
   * What jdtls says beyond the protocol: its state as it loads a project ({@code language/status}),
   * and notices Lotuspad has no use for, taken so they are not logged as unknown.
   */
  interface JdtClient extends LanguageClient {

    @JsonNotification("language/status")
    void languageStatus(JdtStatus status);

    @JsonNotification("language/eventNotification")
    void languageEvent(Object event);

    @JsonNotification("language/actionableNotification")
    void actionable(Object notification);

    @JsonNotification("language/progressReport")
    void progressReport(Object report);
  }

  /**
   * jdtls's {@code language/status}: {@code Starting}, {@code Started}, {@code ServiceReady},
   * {@code Error}, {@code ProjectStatus}, {@code Message}.
   */
  static final class JdtStatus {
    String type;
    String message;

    JdtStatus() {}

    JdtStatus(String type, String message) {
      this.type = type;
      this.message = message;
    }
  }

  /**
   * Tells the status bar what the server of {@code language} is doing now: the work it reports,
   * else that it loads, else that it is ready. A change that comes sooner than {@link
   * #PROGRESS_EVERY_NS} after the last one is left out unless {@code force} (a beginning, an end,
   * ready), so a server that counts files does not redraw the window for each one.
   */
  private void progressed(String language, Live live, boolean force) {
    Lsp.Status status;
    synchronized (live) {
      var work =
          live.progress.isEmpty()
              ? null
              : live.progress.values().stream().reduce((a, b) -> b).orElse(null);
      status =
          work != null
              ? Lsp.Status.loading(language, live.name, work)
              : live.loading ? null : Lsp.Status.ready(language, live.name);
      if (status == null || status.text().equals(live.shown)) {
        return;
      }
      long now = System.nanoTime();
      if (!force && now - live.shownAt < PROGRESS_EVERY_NS) {
        return;
      }
      live.shown = status.text();
      live.shownAt = now;
    }
    events.add(status);
  }

  /** What the servers say to the editor. */
  private final class Client implements JdtClient {

    /** The language of the server this client answers, the settings it is given, and its state. */
    private final String language;

    private final ServerConfig config;
    private final Live live;

    Client(String language, ServerConfig config, Live live) {
      this.language = language;
      this.config = config;
      this.live = live;
    }

    @Override
    public void languageStatus(JdtStatus status) {
      if (status == null || status.type == null) {
        return;
      }
      var message = status.message == null ? "" : status.message.strip();
      live.reports = true;
      switch (status.type) {
        case "Starting" -> {
          live.loading = true;
          synchronized (live) {
            live.progress.put("language/status", work("Starting", message, null));
          }
          progressed(language, live, false);
        }
        case "Started", "ServiceReady" -> {
          live.loading = false;
          synchronized (live) {
            live.progress.remove("language/status");
          }
          progressed(language, live, true);
        }
        case "Error" -> {
          Report.line("LSP: " + live.name + " reports an error: " + message);
          events.add(Lsp.Status.failed(language, live.name + ": " + message));
        }
        default -> { // ProjectStatus (OK, WARNING) and Message: nothing to show
        }
      }
    }

    @Override
    public void languageEvent(Object event) {}

    @Override
    public void actionable(Object notification) {}

    @Override
    public void progressReport(Object report) {}

    @Override
    public void telemetryEvent(Object object) {}

    @Override
    public void publishDiagnostics(PublishDiagnosticsParams params) {
      var out = new ArrayList<Lsp.Diagnostic>();
      var named = file(params.getUri());
      if (named.isEmpty() || Library.holds(named.get())) {
        return; // a place in a library (a class in a jar, or its copy sent as a file) is not the
        // project's
      }
      var file = named.get();
      synchronized (LspClients.this) {
        published.put(file, List.copyOf(params.getDiagnostics()));
        publishes.merge(file, 1L, Long::sum);
        LspClients.this.notifyAll();
      }
      for (var d : params.getDiagnostics()) {
        var severity =
            d.getSeverity() == null
                ? Lsp.Severity.ERROR
                : switch (d.getSeverity()) {
                  case Error -> Lsp.Severity.ERROR;
                  case Warning -> Lsp.Severity.WARNING;
                  case Information -> Lsp.Severity.INFO;
                  case Hint -> Lsp.Severity.HINT;
                };
        if (severity == Lsp.Severity.HINT) {
          continue; // hints (unused, deprecated) are for fading text, not for underlines
        }
        out.add(
            new Lsp.Diagnostic(
                span(d.getRange()),
                severity,
                d.getMessage(),
                d.getSource() == null ? "" : d.getSource()));
      }
      events.add(new Lsp.Diagnostics(file, out));
    }

    @Override
    public void showMessage(MessageParams params) {}

    @Override
    public CompletableFuture<MessageActionItem> showMessageRequest(
        ShowMessageRequestParams params) {
      return CompletableFuture.completedFuture(null);
    }

    @Override
    public void logMessage(MessageParams params) {}

    @Override
    public CompletableFuture<Void> registerCapability(RegistrationParams params) {
      return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<Void> unregisterCapability(UnregistrationParams params) {
      return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<List<Object>> configuration(ConfigurationParams params) {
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
    public CompletableFuture<Void> createProgress(WorkDoneProgressCreateParams params) {
      return CompletableFuture.completedFuture(null);
    }

    @Override
    public void notifyProgress(ProgressParams params) {
      if (params.getToken() == null || params.getValue() == null || !params.getValue().isLeft()) {
        return;
      }
      var token =
          params.getToken().isLeft()
              ? params.getToken().getLeft()
              : String.valueOf(params.getToken().getRight());
      boolean force;
      synchronized (live) {
        switch (params.getValue().getLeft()) {
          case WorkDoneProgressBegin b -> {
            live.progress.put(token, work(b.getTitle(), b.getMessage(), b.getPercentage()));
            force = true;
          }
          case WorkDoneProgressReport r -> {
            var before = live.progress.get(token);
            if (before == null) {
              return;
            }
            var title = live.titles.getOrDefault(token, "");
            live.progress.put(token, work(title, r.getMessage(), r.getPercentage()));
            force = false;
          }
          case WorkDoneProgressEnd e -> {
            live.progress.remove(token);
            live.titles.remove(token);
            force = true;
          }
          default -> {
            return;
          }
        }
        if (params.getValue().getLeft() instanceof WorkDoneProgressBegin b) {
          live.titles.put(token, b.getTitle() == null ? "" : b.getTitle());
        }
      }
      progressed(language, live, force);
    }

    @Override
    public CompletableFuture<ApplyWorkspaceEditResponse> applyEdit(
        ApplyWorkspaceEditParams params) {
      var edit = workspaceEdit(params.getEdit(), LspClients.this::fileOf);
      var stale = stale(edit);
      if (stale.isPresent()) {
        var refused = new ApplyWorkspaceEditResponse(false);
        refused.setFailureReason(stale.get());
        return CompletableFuture.completedFuture(refused);
      }
      events.add(
          new Lsp.ApplyEdit(
              params.getLabel() == null ? "Edit from the server" : params.getLabel(),
              edit,
              sentTexts()));
      // The answer does not wait for the app: the edit is handed over, and the server hears
      // "applied" unless
      // it asks for what is refused at sight (file operations, overlapping edits, a version that is
      // not the
      // one last sent). The app may still drop it later (text changed, a file unwritable) and says
      // so to the
      // user, not to the server.
      var refusal = Lsp.refusal(edit);
      var answer = new ApplyWorkspaceEditResponse(refusal.isEmpty());
      refusal.ifPresent(answer::setFailureReason);
      return CompletableFuture.completedFuture(answer);
    }

    @Override
    public CompletableFuture<Void> refreshSemanticTokens() {
      events.add(new Lsp.Refresh(language));
      return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<Void> refreshCodeLenses() {
      return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<Void> refreshInlayHints() {
      events.add(new Lsp.Refresh(language));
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
    programs.clear();
    missed.clear();
    failed.clear();
    tsLocal.clear();
    nearest.clear();
    managed.forget();
    // the folders themselves, again: a server installed since launch may live in a folder this
    // launch's environment did not name (on Windows: one an installer saved in the registry
    // PATH since; here the saved PATH is read anew). The old folders stay, so nothing a running
    // server's children resolved stops resolving.
    var dirs =
        new LinkedHashSet<Path>(
            Platform.current() == Platform.WINDOWS
                ? SearchPath.ofLoginShell()
                : SearchPath.immediate());
    dirs.addAll(path);
    path = List.copyOf(dirs);
    trusted = Optional.empty();
    asked.clear();
    stops.clear();
  }

  /**
   * Stops every server, each asked to shut down and then ended with the processes it started, all
   * at once and in a few seconds at most. Run at quit by a shutdown hook, so no server outlives the
   * app.
   */
  @Override
  public void close() {
    List<CompletableFuture<Server>> all;
    synchronized (this) {
      all = new ArrayList<>(servers.values());
      servers.clear();
      failed.clear();
      down.clear(); // and no stopped server is started again later
    }
    var stopping = new ArrayList<CompletableFuture<Void>>();
    for (var f : all) {
      var s = f.getNow(null);
      if (s == null) {
        continue;
      }
      s.live().closing = true;
      stopping.add(
          CompletableFuture.runAsync(
              () -> {
                try {
                  s.remote().shutdown().get(2, TimeUnit.SECONDS);
                  s.remote().exit();
                } catch (Exception e) {
                  // it is going anyway
                }
                if (s.process() != null) {
                  destroy(s.process());
                }
              },
              Thread::startVirtualThread));
    }
    try {
      CompletableFuture.allOf(stopping.toArray(CompletableFuture[]::new)).get(6, TimeUnit.SECONDS);
    } catch (Exception e) {
      Report.line("LSP: language servers still stopping at close: " + e);
    }
  }

  /**
   * Ends {@code process} and every process it started: politely, then by force after two seconds.
   */
  private static void destroy(Process process) {
    var tree = process.descendants().toList();
    process.destroy();
    tree.forEach(ProcessHandle::destroy);
    try {
      process.onExit().get(2, TimeUnit.SECONDS);
    } catch (Exception e) {
      process.destroyForcibly();
    }
    tree.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
  }

  /**
   * {@code server}'s process ended. Unless it was stopped on purpose (or replaced), its questions
   * fail at once, the documents it had are to be opened again, and it is started again after the
   * wait {@link #restarts} says, or left stopped. Told once: a log line each time, and the first
   * stop of a series as a failure (a notification), the others in the status bar only.
   */
  private void stoppedByItself(String key, Server server) {
    var live = server.live();
    if (live.closing) {
      return;
    }
    live.stopped = true;
    List<CompletableFuture<?>> waiting;
    synchronized (live) {
      waiting = new ArrayList<>(live.open.values());
    }
    var gone =
        new IOException(
            LspPolicy.failure(live.name, false, LspPolicy.Failure.STOPPED, Duration.ZERO));
    waiting.forEach(r -> r.completeExceptionally(gone));
    var spec = SPECS.stream().filter(x -> x.id().equals(server.language())).findFirst();
    synchronized (this) {
      var f = servers.get(key);
      if (f == null || f.getNow(null) != server || spec.isEmpty()) {
        return; // restarted or closed meanwhile
      }
      servers.remove(key);
      docs.entrySet().removeIf(e -> e.getValue().agent && key.equals(key(e.getValue())));
      docs.forEach((file, d) -> {
        if (key.equals(key(d)) && d.place == null) {
          d.open = false;
        }
      });
      var uptime = Duration.ofNanos(System.nanoTime() - live.started);
      int exit = server.process() == null ? -1 : server.process().exitValue();
      afterStop(key, server.root(), spec.get(), live.name, uptime, "exit code " + exit);
    }
  }

  /**
   * Counts a stop of the server {@code key} after {@code uptime}, says so, and starts it again
   * later or leaves it stopped.
   */
  private synchronized void afterStop(
      String key, Path root, Spec spec, String name, Duration uptime, String why) {
    int n = restarts.count(stops.getOrDefault(key, 0), uptime);
    stops.put(key, n);
    var delay = restarts.delay(n);
    var was = new Down(root, spec, name, n, delay.isEmpty());
    down.put(key, was);
    Report.line(
        "LSP: "
            + name
            + " ("
            + key
            + ") stopped by itself ("
            + why
            + ") after "
            + uptime.toSeconds()
            + " s, "
            + n
            + " in a row; "
            + delay
                .map(d -> "starting it again in " + d.toMillis() + " ms")
                .orElse("left stopped"));
    if (delay.isEmpty()) {
      events.add(Lsp.Status.stopped(spec.id(), name, n));
      return;
    }
    events.add(
        n == 1
            ? Lsp.Status.failed(spec.id(), name + " stopped (" + why + "); starting it again")
            : Lsp.Status.restarting(spec.id(), name, n));
    CompletableFuture.runAsync(
        () -> revive(key, was),
        CompletableFuture.delayedExecutor(
            delay.get().toNanos(), TimeUnit.NANOSECONDS, Thread::startVirtualThread));
  }

  /**
   * Starts again the server that stopped as {@code was} says, unless it was restarted or closed
   * meanwhile, and opens its documents with their newest text.
   */
  private void revive(String key, Down was) {
    if (down.get(key) != was) {
      return;
    }
    Optional<Server> server;
    try {
      down.remove(key, was);
      server = server(was.root(), was.spec());
    } catch (Exception e) {
      server = Optional.empty();
    }
    if (server.isEmpty()) { // it did not start: another stop
      synchronized (this) {
        var f = servers.get(key);
        if (f != null && f.isDone() && f.getNow(null) == null) {
          servers.remove(key);
        }
      }
      afterStop(key, was.root(), was.spec(), was.name(), Duration.ZERO, "it did not start");
      return;
    }
    var remote = server.get().remote().getTextDocumentService();
    synchronized (this) {
      docs.forEach((file, d) -> {
        if (key.equals(key(d)) && !d.open && d.place == null) {
          d.open = true;
          d.version = 1;
          remote.didOpen(
              new DidOpenTextDocumentParams(
                  new TextDocumentItem(
                      uri(file), languageId(file, was.spec()), 1, withoutMark(d.text.toString()))));
        }
      });
    }
  }

  // ---- installing servers
  // ------------------------------------------------------------------------

  @Override
  public ServerManager servers() {
    return this;
  }

  /** The user's {@code servers.json}. */
  private Path userFile() {
    return app.resolve(ServerConfig.FILE);
  }

  @Override
  public Inventory scan() {
    var config = read(userFile()).config();
    var order = new LinkedHashSet<String>(ServerSources.BUILT_IN);
    ServerSources.ALL.forEach(x -> order.add(x.id()));
    SPECS.forEach(x -> order.add(x.id()));
    var out = new LinkedHashMap<String, Entry>();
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
      out.put(
          id,
          new Entry(
              onPath,
              can ? managed.installed(id) : Optional.empty(),
              entry.origin(),
              can,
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
   * Writes the user's {@code servers.json} as {@code change} makes it from what is there; refuses a
   * file it cannot read whole, so the user's own edits are never replaced by a guess. The file is
   * written beside itself and moved in.
   */
  private synchronized void rewrite(UnaryOperator<ServerConfig> change) throws IOException {
    var file = userFile();
    var config = ServerConfig.EMPTY;
    if (Files.isRegularFile(file)) {
      var text = Files.readString(file);
      var read = ServerConfig.parse(text);
      if (!text.isBlank() && !read.problems().isEmpty()) {
        throw new IOException(
            file + " has problems, fix them first: " + String.join("; ", read.problems()));
      }
      config = read.config();
    }
    Files.createDirectories(file.getParent());
    var temp = Files.createTempFile(file.getParent(), "servers", ".tmp");
    try {
      Files.writeString(temp, change.apply(config).render() + "\n");
      try {
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (AtomicMoveNotSupportedException e) {
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
      }
    } finally {
      Files.deleteIfExists(temp);
    }
    configs.remove(file);
  }

  // ---- conversions
  // -------------------------------------------------------------------------------

  /**
   * What the servers call {@code p}: the place a library copy was made from when its server reads
   * that place, else its {@code file:} URI.
   */
  private String uri(Path p) {
    synchronized (this) {
      var d = docs.get(p);
      if (d != null && d.language != null) {
        return d.place != null ? d.place : fileUri(p);
      }
    }
    return library.originalOf(p).orElseGet(() -> fileUri(p));
  }

  private static String fileUri(Path p) {
    return p.toAbsolutePath().normalize().toUri().toString();
  }

  private static Position position(Lsp.Pos p) {
    return new Position(p.line(), p.character());
  }

  private static Lsp.Span span(Range r) {
    return new Lsp.Span(
        new Lsp.Pos(Math.max(0, r.getStart().getLine()), Math.max(0, r.getStart().getCharacter())),
        new Lsp.Pos(Math.max(0, r.getEnd().getLine()), Math.max(0, r.getEnd().getCharacter())));
  }

  private static String languageId(Path file, Spec spec) {
    var name = file.getFileName().toString().toLowerCase(Locale.ROOT);
    if (spec.id().equals("typescript")) {
      return name.endsWith(".tsx")
          ? "typescriptreact"
          : name.endsWith(".jsx")
              ? "javascriptreact"
              : name.endsWith(".ts") ? "typescript" : "javascript";
    }
    if (spec.id().equals("c")) {
      return name.matches(".*\\.(cc|cpp|cxx|hpp|hh)$")
          ? "cpp"
          : name.endsWith(".m") ? "objective-c" : name.endsWith(".mm") ? "objective-cpp" : "c";
    }
    return spec.id();
  }

  /** Where to look for servers: {@link SearchPath#ofLoginShell()}. */
  public static List<Path> searchPath() {
    return SearchPath.ofLoginShell();
  }
}
