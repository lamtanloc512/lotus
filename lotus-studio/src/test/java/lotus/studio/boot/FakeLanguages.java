package lotus.studio.boot;

import jakarta.annotation.Priority;
import jakarta.enterprise.inject.Alternative;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Consumer;
import lotus.api.Rope;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.Managed;
import lotus.studio.domain.lsp.ServerConfig;
import lotus.studio.infrastructure.lsp.LanguagePort;
import lotus.studio.infrastructure.lsp.ManagedServers;
import lotus.studio.infrastructure.lsp.ServerManager;

/**
 * A language server for the end-to-end tests, in place of the real ones: it serves {@code .java}
 * files, keeps each document's text as it was told, answers what the test set, and reports what the
 * test pushes. Says {@code kotlin} files have a server missing.
 *
 * <p>Engine (OOP shell): thread-safe.
 */
@Alternative
@Priority(1)
@Singleton
class FakeLanguages implements LanguagePort {

  private final Map<Path, CharSequence> texts = new HashMap<>();
  private final List<String> told = new ArrayList<>();
  private final LinkedBlockingQueue<Lsp.Event> reports = new LinkedBlockingQueue<>();
  private volatile List<Lsp.Completion> completions = List.of();
  private volatile Optional<String> hover = Optional.empty();
  private volatile List<Lsp.Location> definitions = List.of();
  private volatile List<Lsp.Location> references = List.of();
  private volatile List<Lsp.Call> calls = List.of();
  private volatile List<Lsp.DocLink> links = List.of();
  private volatile Optional<Lsp.Signature> signature = Optional.empty();
  private volatile List<Lsp.Span> highlights = List.of();
  private volatile List<String> asked = List.of();
  private volatile List<Lsp.Edit> formats = List.of();
  private volatile Lsp.WorkspaceEdit renames = Lsp.WorkspaceEdit.EMPTY;
  private volatile List<Lsp.Action> actions = List.of();
  private volatile List<Lsp.Symbol> symbols = List.of();
  private volatile ManagedServers managed;
  private volatile List<String> classpath = List.of();
  private volatile Map<String, Path> types = Map.of();
  private volatile Path kept;
  private volatile List<Lsp.Folding> folds = List.of();
  private volatile List<List<Lsp.Span>> selections = List.of();
  private final List<String> structure = new ArrayList<>();
  private volatile List<Lsp.Hint> hints = List.of();
  private volatile List<Lsp.Token> tokens = List.of();

  /** Forgets what the last test set and was told. */
  public synchronized void reset() {
    managed = null;
    texts.clear();
    told.clear();
    completions = List.of();
    hover = Optional.empty();
    definitions = List.of();
    references = List.of();
    calls = List.of();
    links = List.of();
    signature = Optional.empty();
    highlights = List.of();
    asked = List.of();
    formats = List.of();
    renames = Lsp.WorkspaceEdit.EMPTY;
    actions = List.of();
    symbols = List.of();
    classpath = List.of();
    types = Map.of();
    kept = null;
    folds = List.of();
    selections = List.of();
    structure.clear();
    hints = List.of();
    tokens = List.of();
  }

  /** The folding ranges it gives from now on. */
  public void folds(List<Lsp.Folding> f) {
    folds = List.copyOf(f);
  }

  /** The inlay hints and semantic tokens it gives from now on. */
  public void decor(List<Lsp.Hint> h, List<Lsp.Token> t) {
    hints = List.copyOf(h);
    tokens = List.copyOf(t);
  }

  /** The selection ranges it gives for the first place asked, from now on. */
  public void selections(List<List<Lsp.Span>> chains) {
    selections = List.copyOf(chains);
  }

  /**
   * The folding ranges, selection ranges, inlay hints and semantic tokens asked, in order: {@code
   * folds a.java}, {@code selection a.java 0:11}, {@code hints a.java}, {@code tokens a.java}.
   */
  public synchronized List<String> structure() {
    return List.copyOf(structure);
  }

  /**
   * The Java server's class path is {@code entries}, the source it gives of each type is in {@code
   * sources}, and the entries of archives it is asked to keep are copied into {@code keptIn}.
   */
  public void java(List<String> entries, Map<String, Path> sources, Path keptIn) {
    classpath = List.copyOf(entries);
    types = Map.copyOf(sources);
    kept = keptIn;
  }

  @Override
  public List<String> classpath(Path folder) {
    return classpath;
  }

  @Override
  public Optional<Path> typeSource(Path root, String qualified) {
    return Optional.ofNullable(types.get(qualified));
  }

  @Override
  public Path keepEntry(Path entry) throws IOException {
    if (kept == null) {
      throw new IOException("No copy of " + entry.getFileName() + " can be kept");
    }
    var copy = Files.createDirectories(kept).resolve(entry.getFileName().toString());
    Files.write(copy, Files.readAllBytes(entry));
    return copy;
  }

  public void symbols(List<Lsp.Symbol> s) {
    symbols = List.copyOf(s);
  }

  public void renames(Lsp.WorkspaceEdit e) {
    renames = e;
  }

  public void actions(List<Lsp.Action> a) {
    actions = List.copyOf(a);
  }

  /** Sends {@code e} as the server's own report. */
  public void report(Lsp.Event e) {
    reports.add(e);
  }

  public void completions(List<Lsp.Completion> c) {
    completions = List.copyOf(c);
  }

  public void hover(String text) {
    hover = Optional.of(text);
  }

  public void definitions(List<Lsp.Location> d) {
    definitions = List.copyOf(d);
  }

  public void references(List<Lsp.Location> r) {
    references = List.copyOf(r);
  }

  public void signature(Lsp.Signature s) {
    signature = Optional.of(s);
  }

  public void highlights(List<Lsp.Span> h) {
    highlights = List.copyOf(h);
  }

  /** The range formattings asked, as {@code line:character-line:character}. */
  public List<String> rangesFormatted() {
    return asked;
  }

  public void links(List<Lsp.DocLink> l) {
    links = List.copyOf(l);
  }

  public void calls(List<Lsp.Call> c) {
    calls = List.copyOf(c);
  }

  public void formats(List<Lsp.Edit> f) {
    formats = List.copyOf(f);
  }

  /** The text the server holds for {@code file}, if open. */
  public synchronized Optional<String> text(Path file) {
    return Optional.ofNullable(texts.get(file)).map(CharSequence::toString);
  }

  /** What it was told, in order: {@code open a.java}, {@code save a.java}, … */
  public synchronized List<String> told() {
    return List.copyOf(told);
  }

  /**
   * From now on Java has no server until one is fetched through {@code managed}, which then serves
   * {@code .java} files again.
   */
  public void javaFetchedThrough(ManagedServers managed) {
    this.managed = managed;
  }

  @Override
  public Optional<String> language(Path file) {
    if (!file.toString().endsWith(".java")) {
      return Optional.empty();
    }
    var m = managed;
    return m == null || m.installed("java").isPresent() ? Optional.of("java") : Optional.empty();
  }

  @Override
  public Optional<Missing> missing(Path file) {
    if (file.toString().endsWith(".java") && language(file).isEmpty()) {
      return Optional.of(new Missing("java", "jdtls", Optional.empty(), true, true));
    }
    return file.toString().endsWith(".kt")
        ? Optional.of(new Missing("kotlin", "kotlin-lsp", Optional.of("brew install kotlin-lsp")))
        : Optional.empty();
  }

  @Override
  public ServerManager servers() {
    var m = managed;
    if (m == null) {
      return ServerManager.NONE;
    }
    return new ServerManager() {
      @Override
      public Inventory scan() {
        return new Inventory(
            Map.of(
                "java",
                new Entry(
                    Optional.empty(), m.installed("java"), ServerConfig.Source.AUTO, true, true)),
            true);
      }

      @Override
      public String latest(String language) throws IOException {
        return m.latest(language);
      }

      @Override
      public String install(String language, Consumer<Managed.Progress> progress)
          throws IOException {
        return m.install(language, progress);
      }

      @Override
      public void remove(String language) throws IOException {
        m.remove(language);
      }

      @Override
      public void choose(String language, ServerConfig.Source source) {}

      @Override
      public void autoInstall(boolean on) {}
    };
  }

  @Override
  public synchronized void open(Path root, Path file, String text, long seq) {
    texts.put(file, text);
    told.add("open " + file.getFileName());
  }

  @Override
  public synchronized void change(Path root, Path file, Rope text, long seq) {
    texts.put(file, text);
    told.add("change " + file.getFileName());
  }

  @Override
  public synchronized void save(Path file, long seq) {
    told.add("save " + file.getFileName());
  }

  @Override
  public synchronized void close(Path file, long seq) {
    texts.remove(file);
    told.add("close " + file.getFileName());
  }

  @Override
  public List<Lsp.Completion> complete(Path file, Lsp.Pos at) {
    return completions;
  }

  @Override
  public Optional<String> hover(Path file, Lsp.Pos at) {
    return hover;
  }

  @Override
  public List<Lsp.Location> definition(Path file, Lsp.Pos at) {
    return definitions;
  }

  @Override
  public List<Lsp.Location> references(Path file, Lsp.Pos at) {
    return references;
  }

  @Override
  public Optional<Lsp.Signature> signature(Path file, Lsp.Pos at) {
    return signature;
  }

  @Override
  public List<Lsp.Span> highlights(Path file, Lsp.Pos at) {
    return highlights;
  }

  @Override
  public synchronized List<Lsp.Folding> foldingRanges(Path file) {
    structure.add("folds " + file.getFileName());
    return folds;
  }

  @Override
  public synchronized List<Lsp.Hint> inlayHints(Path file, Lsp.Span span) {
    structure.add("hints " + file.getFileName());
    return hints;
  }

  @Override
  public synchronized List<Lsp.Token> semanticTokens(Path file) {
    structure.add("tokens " + file.getFileName());
    return tokens;
  }

  @Override
  public synchronized List<List<Lsp.Span>> selectionRanges(Path file, List<Lsp.Pos> at) {
    var b = new StringBuilder("selection " + file.getFileName());
    for (var p : at) {
      b.append(' ').append(p.line()).append(':').append(p.character());
    }
    structure.add(b.toString());
    return selections;
  }

  @Override
  public synchronized List<Lsp.Edit> formatRange(
      Path file, Lsp.Span range, int tabSize, boolean spaces) {
    var all = new ArrayList<>(asked);
    all.add(
        range.start().line()
            + ":"
            + range.start().character()
            + "-"
            + range.end().line()
            + ":"
            + range.end().character());
    asked = List.copyOf(all);
    return formats;
  }

  @Override
  public List<Lsp.DocLink> links(Path file) {
    return links;
  }

  @Override
  public List<Lsp.Call> incomingCalls(Path file, Lsp.Pos at) {
    return calls;
  }

  @Override
  public List<Lsp.Call> outgoingCalls(Path file, Lsp.Pos at) {
    return calls;
  }

  @Override
  public List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) {
    return formats;
  }

  @Override
  public Lsp.WorkspaceEdit rename(Path file, Lsp.Pos at, String newName) {
    return renames;
  }

  @Override
  public List<Lsp.Action> codeActions(Path file, Lsp.Span range, List<Lsp.Diagnostic> problems) {
    return actions;
  }

  @Override
  public List<Lsp.Symbol> documentSymbols(Path file) {
    return symbols.stream().filter(x -> x.at().file().equals(file)).toList();
  }

  @Override
  public List<Lsp.Symbol> workspaceSymbols(String query) {
    return symbols.stream()
        .filter(x -> x.name().toLowerCase().contains(query.toLowerCase()))
        .toList();
  }

  @Override
  public void events(Consumer<Lsp.Event> emit) throws InterruptedException {
    while (true) {
      emit.accept(reports.take());
    }
  }
}
