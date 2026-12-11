package lotus.studio.infrastructure.lsp;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import lotus.api.Rope;
import lotus.studio.domain.lsp.Lsp;

/**
 * Language servers as the editor sees them: documents to follow, questions to ask, and what they
 * report on their own. The real one runs the servers installed on the machine through LSP4J ({@code
 * LspClients}); tests use a scripted one. Every method may block, so they run inside commands, off
 * the UI thread.
 */
public interface LanguagePort {

  /** The language a file is in for the servers ({@code "python"}), or empty when none serves it. */
  Optional<String> language(Path file);

  /**
   * Starts following {@code file} in the folder {@code root}, with its text now. Updates of one
   * file carry a rising {@code seq}: they run in commands, on their own threads, so one can arrive
   * late; an update older than one already sent is dropped, and a change to a file not open yet
   * opens it.
   */
  void open(Path root, Path file, String text, long seq) throws Exception;

  /**
   * What the server says of {@code file} with {@code text}, for the agent: when the editor has the
   * file open, the answer to the editor's own update (it reloads what the agent wrote), else the
   * file is shown to the server for the question only. Waits up to {@code wait} for the answer;
   * starts the server only when {@code launch}. Blocks: call it off the UI thread.
   */
  default List<Lsp.Diagnostic> check(
      Path root, Path file, String text, Duration wait, boolean launch) throws Exception {
    return List.of();
  }

  /**
   * {@code file}'s text changed (not saved yet). A port that knows the text it sent last sends the
   * server only what changed (task 5.5), so this is cheap for a rope that shares most of its tree
   * with the last one.
   */
  void change(Path root, Path file, Rope text, long seq) throws Exception;

  /** {@code file} was saved. */
  void save(Path file, long seq) throws Exception;

  /** {@code file}'s tab closed. */
  void close(Path file, long seq) throws Exception;

  /** What could be typed at {@code at}. */
  List<Lsp.Completion> complete(Path file, Lsp.Pos at) throws Exception;

  /** What the thing at {@code at} is (Markdown), if the server says. */
  Optional<String> hover(Path file, Lsp.Pos at) throws Exception;

  /** Opens a library source URI from documentation supplied by the server for {@code from}. */
  default Path librarySource(Path from, String uri) throws Exception {
    throw new IOException("No language server can open this library source");
  }

  /** Where the thing at {@code at} is defined. */
  List<Lsp.Location> definition(Path file, Lsp.Pos at) throws Exception;

  /**
   * The spans of {@code file} the server links to addresses ({@code textDocument/documentLink}):
   * what an import path follows when the server gives it no definition.
   */
  default List<Lsp.DocLink> links(Path file) throws Exception {
    return List.of();
  }

  /**
   * Whether the thing at {@code at} has a definition, asked by the pointer with the command key
   * held: a passive question, superseded by the next one and quiet when it fails, and nothing is
   * copied out of a library to say so.
   */
  default boolean defines(Path file, Lsp.Pos at) throws Exception {
    return !definition(file, at).isEmpty();
  }

  /**
   * Cancels the questions the user asked for that are still waiting (Escape): each one's command
   * ends with {@link LspPolicy#CANCELLED}. Does not block.
   */
  default void cancel() {}

  /**
   * Where the thing at {@code at} is declared (a header's declaration, where definition is the
   * body).
   */
  default List<Lsp.Location> declaration(Path file, Lsp.Pos at) throws Exception {
    return List.of();
  }

  /**
   * Where the thing at {@code at} is implemented: the code of an interface's method, a subclass.
   */
  default List<Lsp.Location> implementation(Path file, Lsp.Pos at) throws Exception {
    return List.of();
  }

  /** Where the type of the thing at {@code at} is defined. */
  default List<Lsp.Location> typeDefinition(Path file, Lsp.Pos at) throws Exception {
    return List.of();
  }

  /** The signature of the call {@code at} is inside, the active one; empty when there is none. */
  default Optional<Lsp.Signature> signature(Path file, Lsp.Pos at) throws Exception {
    return Optional.empty();
  }

  /**
   * The places in {@code file} where the symbol at {@code at} is used, as the server marks them.
   */
  default List<Lsp.Span> highlights(Path file, Lsp.Pos at) throws Exception {
    return List.of();
  }

  /** Every place the thing at {@code at} is used, its definition included. */
  default List<Lsp.Location> references(Path file, Lsp.Pos at) throws Exception {
    return List.of();
  }

  /**
   * The functions that call the thing at {@code at}, one level up ({@code
   * callHierarchy/incomingCalls}); none when the server has no call hierarchy.
   */
  default List<Lsp.Call> incomingCalls(Path file, Lsp.Pos at) throws Exception {
    return List.of();
  }

  /**
   * The functions the thing at {@code at} calls, one level down ({@code
   * callHierarchy/outgoingCalls}).
   */
  default List<Lsp.Call> outgoingCalls(Path file, Lsp.Pos at) throws Exception {
    return List.of();
  }

  /** The symbols {@code file} declares, in document order, the tree flattened with depths. */
  default List<Lsp.Symbol> documentSymbols(Path file) throws Exception {
    return List.of();
  }

  /** The inlay hints a server has for {@code span} of {@code file}, in no set order. */
  default List<Lsp.Hint> inlayHints(Path file, Lsp.Span span) throws Exception {
    return List.of();
  }

  /** What a server says the names of {@code file} are, in document order. */
  default List<Lsp.Token> semanticTokens(Path file) throws Exception {
    return List.of();
  }

  /**
   * The lines of {@code file} that fold together, as the server sees them ({@code
   * textDocument/foldingRange}), in no set order; none when the server has no folding.
   */
  default List<Lsp.Folding> foldingRanges(Path file) throws Exception {
    return List.of();
  }

  /**
   * For each place of {@code at}, in its order, the ranges around it from the innermost out ({@code
   * textDocument/selectionRange}); none when the server has no such ranges.
   */
  default List<List<Lsp.Span>> selectionRanges(Path file, List<Lsp.Pos> at) throws Exception {
    return List.of();
  }

  /**
   * The symbols whose names match {@code query} in every running server's project, the servers'
   * answers one after the other. The servers do the matching.
   */
  default List<Lsp.Symbol> workspaceSymbols(String query) throws Exception {
    return List.of();
  }

  /**
   * The source of the type {@code qualified} ({@code java.lang.String}) as the Java server of the
   * project at {@code root} knows it: a copy of a library's source, its address kept beside it, or
   * a file of the project. Empty when no Java server runs for the project or it knows no such type.
   */
  default Optional<Path> typeSource(Path root, String qualified) throws Exception {
    return Optional.empty();
  }

  /**
   * The resolved class path of the Java projects inside {@code folder}, as the Java server running
   * for it lists them ({@link Classpaths}): jars and module folders, each once. Empty when no Java
   * server runs for it or the server cannot say; never starts one.
   */
  default List<String> classpath(Path folder) throws Exception {
    return List.of();
  }

  /**
   * A read-only copy of {@code entry}, a file of a library's archive read as a folder (its file
   * system open), kept with the servers' copies of library sources ({@link Library}), so its tab is
   * on the disk like any other.
   */
  default Path keepEntry(Path entry) throws Exception {
    throw new IOException("No copy of " + entry.getFileName() + " can be kept");
  }

  /** Whether any server is running or starting. Does not block. */
  default boolean running() {
    return false;
  }

  /** The edits that format the whole file, indenting with {@code tabSize} spaces or tabs. */
  List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) throws Exception;

  /**
   * The edits that format {@code range} of the file ({@code textDocument/rangeFormatting}),
   * indenting with {@code tabSize} spaces or tabs.
   *
   * @throws IOException when the server cannot format a range
   */
  default List<Lsp.Edit> formatRange(Path file, Lsp.Span range, int tabSize, boolean spaces)
      throws Exception {
    throw new IOException("the language server cannot format a selection");
  }

  /**
   * Whether the thing at {@code at} can be renamed, and what its name is. {@link Lsp.Unprepared}
   * when the server has no such check: the caller takes the word at the caret.
   */
  default Lsp.Preparation prepareRename(Path file, Lsp.Pos at) throws Exception {
    return new Lsp.Unprepared();
  }

  /**
   * The edits that rename the thing at {@code at} to {@code newName}, in any files; none when the
   * server has none.
   */
  default Lsp.WorkspaceEdit rename(Path file, Lsp.Pos at, String newName) throws Exception {
    return Lsp.WorkspaceEdit.EMPTY;
  }

  /**
   * What the server offers to do at {@code range} of {@code file}, told of {@code problems} there;
   * the quick fixes first.
   */
  default List<Lsp.Action> codeActions(Path file, Lsp.Span range, List<Lsp.Diagnostic> problems)
      throws Exception {
    return List.of();
  }

  /**
   * {@code c}, from the last list {@link #complete} gave for {@code file}, with what the server
   * leaves out of a listing filled in (documentation, detail, the edits that go with it, {@link
   * Lsp#resolved}); as it was when there is nothing to ask or the server cannot.
   */
  default Lsp.Completion resolve(Path file, Lsp.Completion c) throws Exception {
    return c;
  }

  /**
   * {@code action} with the parts the server left out of a listing (its edit) filled in; as it was
   * when it cannot.
   */
  default Lsp.Action resolve(Path file, Lsp.Action action) throws Exception {
    return action;
  }

  /** Asks the server of {@code file} to run the command of {@code action}. */
  default void execute(Path file, Lsp.Action action) throws Exception {}

  /**
   * {@code files} were written on disk by the editor (not through a document): tells every running
   * server, as {@code workspace/didChangeWatchedFiles}, so none keeps its old copy of them.
   */
  default void changedOnDisk(List<Path> files) throws Exception {}

  /**
   * A language Lotuspad has a server for but finds none installed, when {@code file} is in it and
   * the user has not turned its server off.
   *
   * @param language the protocol's language id
   * @param server the server Lotuspad would start first ({@code "pyright-langserver"})
   * @param install a command line for the user's shell that installs it, where there is one for
   *     this platform
   * @param managed whether Lotuspad can fetch and keep the server itself (see {@link
   *     ServerManager})
   * @param auto whether it should do so now, without asking: a built-in server, not turned off, and
   *     automatic installs not turned off
   */
  record Missing(
      String language, String server, Optional<String> install, boolean managed, boolean auto) {
    public Missing {
      Objects.requireNonNull(language, "language");
      Objects.requireNonNull(server, "server");
      Objects.requireNonNull(install, "install");
    }

    /** A server Lotuspad cannot install itself. */
    public Missing(String language, String server, Optional<String> install) {
      this(language, server, install, false, false);
    }
  }

  /**
   * What is missing to serve {@code file}, if a server could but none is installed. Quick: no
   * process runs.
   */
  default Optional<Missing> missing(Path file) {
    return Optional.empty();
  }

  /**
   * Forgets where the servers' programs were found, so the next question looks on the disk again: a
   * command that ended well (an install) may have put one there. Quick; nothing stops. Nothing by
   * default.
   */
  default void rescan() {}

  /**
   * Something changed on disk in {@code folders} (the folder watcher's news): a {@code
   * .lotuspad/servers.json} may have appeared or gone there, so where each folder's nearest one is
   * is looked for again below them (without this news, within two seconds). Quick; nothing stops.
   * Nothing by default.
   */
  default void foldersChanged(Set<Path> folders) {}

  /**
   * What installs and chooses the servers: what is installed, fetching, removing. Nothing by
   * default.
   */
  default ServerManager servers() {
    return ServerManager.NONE;
  }

  /**
   * Stops every server and forgets what was found, so the next {@link #open} starts them again,
   * with the configuration ({@code servers.json}) read anew. Blocks.
   */
  default void restart() throws Exception {}

  /** Blocks, sending what the servers report on their own (problems, their state) as it comes. */
  void events(Consumer<Lsp.Event> emit) throws Exception;

  /** No servers: no file has a language. */
  LanguagePort NONE =
      new LanguagePort() {
        @Override
        public Optional<String> language(Path file) {
          return Optional.empty();
        }

        @Override
        public void open(Path root, Path file, String text, long seq) {}

        @Override
        public void change(Path root, Path file, Rope text, long seq) {}

        @Override
        public void save(Path file, long seq) {}

        @Override
        public void close(Path file, long seq) {}

        @Override
        public List<Lsp.Completion> complete(Path file, Lsp.Pos at) {
          return List.of();
        }

        @Override
        public Optional<String> hover(Path file, Lsp.Pos at) {
          return Optional.empty();
        }

        @Override
        public List<Lsp.Location> definition(Path file, Lsp.Pos at) {
          return List.of();
        }

        @Override
        public List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) {
          return List.of();
        }

        @Override
        public void events(Consumer<Lsp.Event> emit) {}
      };
}
