package lotus.studio.infrastructure.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lotus.api.Rope;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.Snippet;
import net.jqwik.api.Example;
import org.assertj.core.api.Assertions;
import org.eclipse.lsp4j.CodeAction;
import org.eclipse.lsp4j.CodeActionOptions;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CreateFile;
import org.eclipse.lsp4j.DeleteFile;
import org.eclipse.lsp4j.DocumentSymbol;
import org.eclipse.lsp4j.InsertTextFormat;
import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.PrepareRenameDefaultBehavior;
import org.eclipse.lsp4j.PrepareRenameResult;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.RenameFile;
import org.eclipse.lsp4j.RenameOptions;
import org.eclipse.lsp4j.ServerCapabilities;
import org.eclipse.lsp4j.SymbolInformation;
import org.eclipse.lsp4j.SymbolKind;
import org.eclipse.lsp4j.TextDocumentEdit;
import org.eclipse.lsp4j.TextEdit;
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier;
import org.eclipse.lsp4j.WorkspaceEdit;
import org.eclipse.lsp4j.WorkspaceSymbol;
import org.eclipse.lsp4j.WorkspaceSymbolLocation;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.jsonrpc.messages.Either3;

/**
 * The real client against pyright, when it is installed (skipped otherwise): problems arrive,
 * completion, hover and definition answer, and a late update is dropped.
 */
class LspClientsTest {

  @Example
  void pyrightFindsProblemsAndCompletes() throws Exception {
    var clients = new LspClients(LspClients.searchPath());
    var py = Path.of("x.py");
    if (clients.language(py).isEmpty()) {
      System.out.println("LspClientsTest: no Python server on this machine, skipped");
      return;
    }
    var root = Files.createTempDirectory("lsp").toRealPath();
    var file = root.resolve("main.py");
    var text =
        "import os\n\n"
            + "def greet(name: str) -> str:\n"
            + "    return 'hi ' + name\n\n"
            + "print(greet(1))\n"
            + "os.pa\n";
    Files.writeString(file, text);
    var events = new LinkedBlockingQueue<Lsp.Event>();
    var listener =
        Thread.ofVirtual()
            .start(() -> {
              try {
                clients.events(events::add);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
            });
    try {
      clients.open(root, file, text, 1);
      Lsp.Diagnostics found = null;
      long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
      while (found == null && System.nanoTime() < until) {
        var e = events.poll(1, TimeUnit.SECONDS);
        if (e instanceof Lsp.Diagnostics d && d.file().equals(file) && !d.diagnostics().isEmpty()) {
          found = d;
        }
      }
      assertThat(found).as("pyright reported problems").isNotNull();
      assertThat(found.diagnostics())
          .anyMatch(d -> d.span().start().line() == 5); // greet(1): not a str

      var items = clients.complete(file, new Lsp.Pos(6, 5)); // after "os.pa"
      assertThat(items).extracting(Lsp.Completion::label).contains("path");

      var hover = clients.hover(file, new Lsp.Pos(5, 7)); // on greet
      assertThat(hover).isPresent();
      assertThat(hover.get()).contains("greet");

      var defs = clients.definition(file, new Lsp.Pos(5, 7));
      assertThat(defs).extracting(Lsp.Location::file).contains(file);
      assertThat(defs.getFirst().span().start().line()).isEqualTo(2);

      // a late, older update changes nothing: completion still sees "os.pa"
      clients.change(root, file, Rope.of(text.replace("os.pa", "os.pa")), 3);
      clients.change(root, file, Rope.of("import os\nos.\n"), 2);
      assertThat(clients.complete(file, new Lsp.Pos(6, 5)))
          .extracting(Lsp.Completion::label)
          .contains("path");

      // incremental sync (5.5): pyright takes edits as ranges, and its text stays the editor's
      var r1 = Rope.of(text).replace(0, 0, Rope.of("import sys\n"));
      clients.change(root, file, r1, 4);
      var r2 = r1.replace(r1.length(), r1.length(), Rope.of("sys.pa"));
      clients.change(root, file, r2, 5);
      assertThat(clients.complete(file, new Lsp.Pos(8, 6)))
          .extracting(Lsp.Completion::label)
          .contains("path");
    } finally {
      listener.interrupt();
      clients.close();
      try (var walk = Files.walk(root)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
    assertThat(List.of(1)).isNotEmpty();
  }

  // ---- conversions, with LSP4J values built here
  // -------------------------------------------------

  private static Range range(int l1, int c1, int l2, int c2) {
    return new Range(new Position(l1, c1), new Position(l2, c2));
  }

  private static TextEdit textEdit(int l1, int c1, int l2, int c2, String text) {
    return new TextEdit(range(l1, c1, l2, c2), text);
  }

  @Example
  void changesByUriBecomeEditsByFile() {
    var a = Path.of("/project/a.py");
    var b = Path.of("/project/b.py");
    var in =
        new WorkspaceEdit(
            Map.of(
                a.toUri().toString(),
                List.of(textEdit(0, 0, 0, 3, "x")),
                b.toUri().toString(),
                List.of(textEdit(1, 0, 1, 0, "y"), textEdit(2, 1, 2, 2, "z"))));
    var out = LspClients.workspaceEdit(in);
    assertThat(out.files()).containsOnlyKeys(a, b);
    assertThat(out.files().get(b)).hasSize(2);
    assertThat(out.files().get(a))
        .containsExactly(new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 3)), "x"));
    assertThat(out.unsupported()).isEmpty();
    assertThat(out.places()).isEqualTo(3);
  }

  @Example
  void documentChangesBecomeEditsByFileAndAFileMentionedTwiceKeepsAllItsEdits() {
    var a = Path.of("/project/a.py");
    var id = new VersionedTextDocumentIdentifier(a.toUri().toString(), 3);
    var in =
        new WorkspaceEdit(
            List.of(
                Either.forLeft(new TextDocumentEdit(id, List.of(textEdit(0, 0, 0, 1, "x")))),
                Either.forLeft(new TextDocumentEdit(id, List.of(textEdit(2, 0, 2, 1, "y"))))));
    var out = LspClients.workspaceEdit(in);
    assertThat(out.files()).containsOnlyKeys(a);
    assertThat(out.files().get(a)).hasSize(2);
    assertThat(Lsp.refusal(out)).isEmpty();
  }

  @Example
  void documentChangesWinOverChangesWhenBothAreThere() {
    var a = Path.of("/project/a.py");
    var b = Path.of("/project/b.py");
    var in = new WorkspaceEdit(Map.of(b.toUri().toString(), List.of(textEdit(0, 0, 0, 1, "no"))));
    in.setDocumentChanges(
        List.of(
            Either.forLeft(
                new TextDocumentEdit(
                    new VersionedTextDocumentIdentifier(a.toUri().toString(), null),
                    List.of(textEdit(0, 0, 0, 1, "yes"))))));
    assertThat(LspClients.workspaceEdit(in).files()).containsOnlyKeys(a);
  }

  @Example
  void fileOperationsAndDocumentsThatAreNotFilesRefuseTheWholeEdit() {
    var a = Path.of("/project/a.py");
    var in =
        new WorkspaceEdit(
            List.of(
                Either.forLeft(
                    new TextDocumentEdit(
                        new VersionedTextDocumentIdentifier(a.toUri().toString(), null),
                        List.of(textEdit(0, 0, 0, 1, "x")))),
                Either.forRight(new CreateFile("file:///project/new.py")),
                Either.forRight(
                    new RenameFile("file:///project/old.py", "file:///project/newer.py")),
                Either.forRight(new DeleteFile("file:///project/gone.py")),
                Either.forLeft(
                    new TextDocumentEdit(
                        new VersionedTextDocumentIdentifier("jdt://contents/Foo.class", null),
                        List.of(textEdit(0, 0, 0, 1, "x"))))));
    var out = LspClients.workspaceEdit(in);
    assertThat(out.unsupported())
        .containsExactly(
            "create new.py",
            "rename old.py to newer.py",
            "delete gone.py",
            "change jdt://contents/Foo.class, which is not a file");
    assertThat(Lsp.refusal(out))
        .hasValueSatisfying(
            why -> assertThat(why).contains("create new.py").contains("nothing was changed"));
  }

  @Example
  void noEditIsTheEmptyEdit() {
    assertThat(LspClients.workspaceEdit(null)).isEqualTo(Lsp.WorkspaceEdit.EMPTY);
    assertThat(LspClients.workspaceEdit(new WorkspaceEdit())).isEqualTo(Lsp.WorkspaceEdit.EMPTY);
  }

  @Example
  void aRenameCheckIsASpanWithOrWithoutItsName() {
    var none = LspClients.preparation(null);
    assertThat(none).isInstanceOf(Lsp.Unrenamable.class);
    var span = new Lsp.Span(new Lsp.Pos(1, 2), new Lsp.Pos(1, 5));
    assertThat(LspClients.preparation(Either3.forFirst(range(1, 2, 1, 5))))
        .isEqualTo(new Lsp.Renamable(span, ""));
    assertThat(
            LspClients.preparation(
                Either3.forSecond(new PrepareRenameResult(range(1, 2, 1, 5), "foo"))))
        .isEqualTo(new Lsp.Renamable(span, "foo"));
    assertThat(LspClients.preparation(Either3.forThird(new PrepareRenameDefaultBehavior(true))))
        .isInstanceOf(Lsp.Unprepared.class);
    assertThat(LspClients.preparation(Either3.forThird(new PrepareRenameDefaultBehavior(false))))
        .isInstanceOf(Lsp.Unrenamable.class);
  }

  @Example
  void codeActionsAreEditsCommandsOrNeither() {
    var literal = new CodeAction("Import os");
    literal.setKind("quickfix");
    literal.setEdit(
        new WorkspaceEdit(
            Map.of(
                Path.of("/p/a.py").toUri().toString(),
                List.of(textEdit(0, 0, 0, 0, "import os\n")))));
    literal.setCommand(new org.eclipse.lsp4j.Command("Log", "log.it"));
    var a = LspClients.action(Either.forRight(literal), 7);
    assertThat(a.title()).isEqualTo("Import os");
    assertThat(a.quickFix()).isTrue();
    assertThat(a.command()).isTrue();
    assertThat(a.edit()).isPresent();
    assertThat(a.ref()).isEqualTo(7);
    var bare =
        LspClients.action(
            Either.forLeft(new org.eclipse.lsp4j.Command("Organize imports", "organize")), 8);
    assertThat(bare).isEqualTo(new Lsp.Action("Organize imports", "", Optional.empty(), true, 8));
    var lazy = LspClients.action(Either.forRight(new CodeAction("Lazy")), 9);
    assertThat(lazy.edit()).isEmpty();
    assertThat(lazy.command()).isFalse();
  }

  @Example
  void serverCapabilitiesTellWhatTheServerOffers() {
    var caps = new ServerCapabilities();
    assertThat(LspClients.renames(caps)).isFalse();
    assertThat(LspClients.prepares(caps)).isFalse();
    assertThat(LspClients.resolves(caps)).isFalse();
    caps.setRenameProvider(true);
    assertThat(LspClients.renames(caps)).isTrue();
    assertThat(LspClients.prepares(caps)).isFalse();
    caps.setRenameProvider(new RenameOptions(true));
    assertThat(LspClients.prepares(caps)).isTrue();
    caps.setCodeActionProvider(true);
    assertThat(LspClients.resolves(caps)).isFalse();
    var options = new CodeActionOptions();
    options.setResolveProvider(true);
    caps.setCodeActionProvider(options);
    assertThat(LspClients.resolves(caps)).isTrue();
  }

  /**
   * The client says exactly what it handles: rename with prepare, code action literals, resolving
   * an edit, applyEdit.
   */
  @Example
  void theClientDeclaresWhatItHandles() {
    var caps = LspClients.capabilities();
    var text = caps.getTextDocument();
    assertThat(text.getRename().getPrepareSupport()).isTrue();
    assertThat(text.getCodeAction().getCodeActionLiteralSupport().getCodeActionKind().getValueSet())
        .contains("quickfix", "refactor");
    assertThat(text.getCodeAction().getResolveSupport().getProperties()).containsExactly("edit");
    assertThat(text.getCodeAction().getDisabledSupport()).isNotEqualTo(true);
    assertThat(caps.getWorkspace().getApplyEdit()).isTrue();
    assertThat(caps.getWorkspace().getWorkspaceEdit().getDocumentChanges()).isTrue();
    assertThat(caps.getWorkspace().getWorkspaceEdit().getResourceOperations()).isNullOrEmpty();
  }

  @Example
  void aTreeOfDocumentSymbolsFlattensWithDepthsAndTheNameSpan() {
    var file = Path.of("/project/a.py");
    var method =
        new DocumentSymbol("run", SymbolKind.Method, range(3, 4, 5, 0), range(3, 8, 3, 11));
    var field = new DocumentSymbol("size", SymbolKind.Field, range(1, 4, 1, 12), range(1, 4, 1, 8));
    var type = new DocumentSymbol("Box", SymbolKind.Class, range(0, 0, 6, 0), range(0, 6, 0, 9));
    type.setChildren(List.of(field, method));
    var top = new DocumentSymbol("main", SymbolKind.Function, range(7, 0, 8, 0), range(7, 4, 7, 8));
    var got = LspClients.documentAnswer(file, List.of(Either.forRight(type), Either.forRight(top)));
    assertThat(got).extracting(Lsp.Symbol::name).containsExactly("Box", "size", "run", "main");
    assertThat(got).extracting(Lsp.Symbol::depth).containsExactly(0, 1, 1, 0);
    assertThat(got).extracting(Lsp.Symbol::container).containsExactly("", "Box", "Box", "");
    assertThat(got)
        .extracting(Lsp.Symbol::kind)
        .containsExactly(
            Lsp.SymbolKind.CLASS,
            Lsp.SymbolKind.FIELD,
            Lsp.SymbolKind.FUNCTION,
            Lsp.SymbolKind.FUNCTION);
    assertThat(got.get(2).at())
        .isEqualTo(new Lsp.Location(file, new Lsp.Span(new Lsp.Pos(3, 8), new Lsp.Pos(3, 11))));
  }

  @SuppressWarnings("deprecation")
  @Example
  void aFlatListOfSymbolInformationKeepsItsContainerAndSelectsAName() {
    var file = Path.of("/project/a.py");
    var info =
        new SymbolInformation(
            "run",
            SymbolKind.Method,
            new Location(file.toUri().toString(), range(3, 8, 3, 11)),
            "Box");
    var body =
        new SymbolInformation(
            "Box", SymbolKind.Interface, new Location(file.toUri().toString(), range(0, 0, 6, 0)));
    var got = LspClients.documentAnswer(file, List.of(Either.forLeft(info), Either.forLeft(body)));
    assertThat(got).extracting(Lsp.Symbol::name).containsExactly("run", "Box");
    assertThat(got).extracting(Lsp.Symbol::container).containsExactly("Box", "");
    assertThat(got).extracting(Lsp.Symbol::depth).containsExactly(0, 0);
    assertThat(got.get(0).at().span())
        .isEqualTo(new Lsp.Span(new Lsp.Pos(3, 8), new Lsp.Pos(3, 11)));
    assertThat(got.get(1).at().span())
        .isEqualTo(new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0))); // a body: its start
    assertThat(got.get(1).kind()).isEqualTo(Lsp.SymbolKind.INTERFACE);
  }

  @SuppressWarnings("deprecation")
  @Example
  void workspaceSymbolsComeInBothShapesAndThoseOutsideTheDiskAreLeftOut() {
    var file = Path.of("/project/a.py");
    var at = new Location(file.toUri().toString(), range(2, 4, 2, 9));
    var info = new SymbolInformation("greet", SymbolKind.Function, at);
    var inJar =
        new SymbolInformation(
            "Map",
            SymbolKind.Class,
            new Location("jdt://contents/rt.jar/java.util/Map.class", range(0, 0, 0, 3)));
    var flat = LspClients.workspaceAnswer(Either.forLeft(List.of(info, inJar)));
    assertThat(flat).extracting(Lsp.Symbol::name).containsExactly("greet");
    var located = new WorkspaceSymbol("Box", SymbolKind.Struct, Either.forLeft(at), "pkg");
    var unlocated =
        new WorkspaceSymbol(
            "Lazy",
            SymbolKind.Constant,
            Either.forRight(new WorkspaceSymbolLocation(file.toUri().toString())));
    var rich = LspClients.workspaceAnswer(Either.forRight(List.of(located, unlocated)));
    assertThat(rich).extracting(Lsp.Symbol::name).containsExactly("Box", "Lazy");
    assertThat(rich).extracting(Lsp.Symbol::container).containsExactly("pkg", "");
    assertThat(rich)
        .extracting(Lsp.Symbol::kind)
        .containsExactly(Lsp.SymbolKind.CLASS, Lsp.SymbolKind.CONSTANT);
    assertThat(rich.get(1).at().span())
        .isEqualTo(new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0)));
    assertThat(LspClients.workspaceAnswer(null)).isEmpty();
    assertThat(LspClients.documentAnswer(file, null)).isEmpty();
  }

  /**
   * What each protocol kind is drawn as: the whole table, so a kind added to the protocol fails
   * here until it is placed.
   */
  private static final Map<SymbolKind, Lsp.SymbolKind> KINDS =
      Map.ofEntries(
          Map.entry(SymbolKind.File, Lsp.SymbolKind.MODULE),
          Map.entry(SymbolKind.Module, Lsp.SymbolKind.MODULE),
          Map.entry(SymbolKind.Namespace, Lsp.SymbolKind.MODULE),
          Map.entry(SymbolKind.Package, Lsp.SymbolKind.MODULE),
          Map.entry(SymbolKind.Class, Lsp.SymbolKind.CLASS),
          Map.entry(SymbolKind.Struct, Lsp.SymbolKind.CLASS),
          Map.entry(SymbolKind.Interface, Lsp.SymbolKind.INTERFACE),
          Map.entry(SymbolKind.Enum, Lsp.SymbolKind.ENUM),
          Map.entry(SymbolKind.Method, Lsp.SymbolKind.FUNCTION),
          Map.entry(SymbolKind.Function, Lsp.SymbolKind.FUNCTION),
          Map.entry(SymbolKind.Constructor, Lsp.SymbolKind.CONSTRUCTOR),
          Map.entry(SymbolKind.Property, Lsp.SymbolKind.FIELD),
          Map.entry(SymbolKind.Field, Lsp.SymbolKind.FIELD),
          Map.entry(SymbolKind.EnumMember, Lsp.SymbolKind.FIELD),
          Map.entry(SymbolKind.Variable, Lsp.SymbolKind.VARIABLE),
          Map.entry(SymbolKind.Constant, Lsp.SymbolKind.CONSTANT),
          Map.entry(SymbolKind.String, Lsp.SymbolKind.OTHER),
          Map.entry(SymbolKind.Number, Lsp.SymbolKind.OTHER),
          Map.entry(SymbolKind.Boolean, Lsp.SymbolKind.OTHER),
          Map.entry(SymbolKind.Array, Lsp.SymbolKind.OTHER),
          Map.entry(SymbolKind.Object, Lsp.SymbolKind.OTHER),
          Map.entry(SymbolKind.Key, Lsp.SymbolKind.OTHER),
          Map.entry(SymbolKind.Null, Lsp.SymbolKind.OTHER),
          Map.entry(SymbolKind.Event, Lsp.SymbolKind.OTHER),
          Map.entry(SymbolKind.Operator, Lsp.SymbolKind.OTHER),
          Map.entry(SymbolKind.TypeParameter, Lsp.SymbolKind.OTHER));

  @Example
  void everyProtocolKindIsDrawnAsTheKindTheTableSays() {
    assertThat(KINDS.keySet()).containsExactlyInAnyOrder(SymbolKind.values());
    for (var entry : KINDS.entrySet()) {
      assertThat(LspClients.symbolKind(entry.getKey()))
          .as(entry.getKey().toString())
          .isEqualTo(entry.getValue());
    }
    assertThat(LspClients.symbolKind(null)).isEqualTo(Lsp.SymbolKind.OTHER);
  }

  @Example
  void aHoverIsMendedFromTheTextTheServerHasNotTheDisk() throws IOException {
    var file = Files.createTempFile("Open", ".java");
    try {
      Files.writeString(file, "class Open {}\n");
      assertThat(LspClients.sourceOf(file, Optional.of("class Open { int unsaved; }\n")))
          .isEqualTo("class Open { int unsaved; }\n");
      assertThat(LspClients.sourceOf(file, Optional.empty())).isEqualTo("class Open {}\n");
    } finally {
      Files.delete(file);
    }
  }

  // ---- running() never waits for the lock that guards the documents ----------------------------

  @Example
  void runningDoesNotWaitForTheLockHeldWhileADocumentIsWrittenToAServer() throws Exception {
    var clients = new LspClients(List.of());
    var asked = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var holder =
        Thread.ofPlatform()
            .start(() -> {
              synchronized (
                  clients) { // a worker writing a whole document to a server that has stopped
                // reading
                asked.countDown();
                try {
                  release.await();
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
              }
            });
    try {
      asked.await();
      var answer = CompletableFuture.supplyAsync(clients::running);
      assertThat(answer.get(2, TimeUnit.SECONDS)).isFalse();
    } finally {
      release.countDown();
      holder.join();
    }
  }

  // ---- collecting the project's symbols ---------------------------------------------------------

  private static Lsp.Symbol sym(String name) {
    return new Lsp.Symbol(
        name,
        Lsp.SymbolKind.CLASS,
        "",
        new Lsp.Location(Path.of("f.py"), new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0))),
        0);
  }

  /**
   * A request that records being cancelled, as LSP4J's futures send {@code $/cancelRequest} then.
   */
  private static final class Request<T> extends CompletableFuture<T> {
    final AtomicBoolean cancelled = new AtomicBoolean();

    @Override
    public boolean cancel(boolean mayInterrupt) {
      cancelled.set(true);
      return super.cancel(mayInterrupt);
    }
  }

  private static List<Lsp.Symbol> collect(List<Request<List<Lsp.Symbol>>> asked, long millis)
      throws Exception {
    return LspClients.gather(List.copyOf(asked), l -> l, Duration.ofMillis(millis));
  }

  @Example
  void oneHungServerDoesNotSpoilTheOthersAndItsRequestIsCancelled() throws Exception {
    var fast = new Request<List<Lsp.Symbol>>();
    var hung = new Request<List<Lsp.Symbol>>();
    var late = new Request<List<Lsp.Symbol>>();
    fast.complete(List.of(sym("A"), sym("B")));
    late.complete(List.of(sym("C")));
    long start = System.nanoTime();
    var got = collect(List.of(hung, fast, late), 300);
    assertThat(got).extracting(Lsp.Symbol::name).containsExactly("A", "B", "C");
    assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).isLessThan(1500);
    assertThat(hung.cancelled).isTrue();
    assertThat(fast.cancelled).isFalse();
  }

  @Example
  void theServersShareOneDeadlineAndEveryUnansweredRequestIsCancelled() throws Exception {
    var a = new Request<List<Lsp.Symbol>>();
    var b = new Request<List<Lsp.Symbol>>();
    var c = new Request<List<Lsp.Symbol>>();
    long start = System.nanoTime();
    Assertions.assertThatThrownBy(() -> collect(List.of(a, b, c), 400))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("in time");
    long took = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    assertThat(took).isBetween(300L, 900L); // one deadline, not three
    assertThat(List.of(a.cancelled.get(), b.cancelled.get(), c.cancelled.get())).containsOnly(true);
  }

  @Example
  void aFailedServerIsIgnoredWhenAnotherAnsweredAndRaisedWhenNoneDid() throws Exception {
    var ok = new Request<List<Lsp.Symbol>>();
    var bad = new Request<List<Lsp.Symbol>>();
    ok.complete(List.of(sym("A")));
    bad.completeExceptionally(new IOException("broken pipe"));
    assertThat(collect(List.of(bad, ok), 500)).extracting(Lsp.Symbol::name).containsExactly("A");
    var bad2 = new Request<List<Lsp.Symbol>>();
    bad2.completeExceptionally(new IOException("server gone"));
    var hung = new Request<List<Lsp.Symbol>>();
    Assertions.assertThatThrownBy(() -> collect(List.of(bad2, hung), 200))
        .hasMessageContaining("server gone");
    assertThat(hung.cancelled).isTrue();
    assertThat(collect(List.of(), 100)).isEmpty();
  }

  @Example
  void aNewQueryCancelsTheRequestsOfTheOneBeforeIt() {
    var clients = new LspClients(List.of());
    var first = new Request<Object>();
    var second = new Request<Object>();
    clients.supersede(List.of(first));
    assertThat(first.cancelled).isFalse();
    clients.supersede(List.of(second));
    assertThat(first.cancelled).isTrue();
    assertThat(second.cancelled).isFalse();
  }

  @Example
  void aCompletionKeepsTheEditsThatGoWithIt() {
    var item = new CompletionItem("List");
    item.setAdditionalTextEdits(
        List.of(
            new TextEdit(
                new Range(new Position(0, 0), new Position(0, 0)), "import java.util.List;\n")));
    var c = LspClients.completion(item);
    assertThat(c.also())
        .containsExactly(
            new Lsp.Edit(
                new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0)), "import java.util.List;\n"));
    assertThat(LspClients.completion(new CompletionItem("x")).also()).isEmpty();
  }

  @Example
  void aSnippetIsTypedAsItsTextAndKeepsItsStops() {
    var item = new CompletionItem("substring");
    item.setInsertText("substring(${1:beginIndex}, ${2:endIndex})$0");
    item.setInsertTextFormat(InsertTextFormat.Snippet);
    var c = LspClients.completion(item);
    assertThat(c.insert()).isEqualTo("substring(beginIndex, endIndex)");
    assertThat(c.stops()).extracting(Snippet.Stop::number).containsExactly(1, 2, 0);
    assertThat(c.asksSignature()).isFalse();
    item.setCommand(
        new org.eclipse.lsp4j.Command(
            "Trigger parameter hints", "editor.action.triggerParameterHints"));
    assertThat(LspClients.completion(item).asksSignature()).isTrue();
    var plain = new CompletionItem("trim");
    plain.setInsertText("trim()$0");
    plain.setInsertTextFormat(InsertTextFormat.Snippet);
    assertThat(LspClients.completion(plain).stops()).as("nowhere to go but the end").isEmpty();
  }
}
