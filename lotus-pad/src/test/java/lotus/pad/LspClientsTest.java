package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import net.jqwik.api.Example;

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
      clients.change(root, file, lotus.api.Rope.of(text.replace("os.pa", "os.pa")), 3);
      clients.change(root, file, lotus.api.Rope.of("import os\nos.\n"), 2);
      assertThat(clients.complete(file, new Lsp.Pos(6, 5)))
          .extracting(Lsp.Completion::label)
          .contains("path");

      // incremental sync (5.5): pyright takes edits as ranges, and its text stays the editor's
      var r1 = lotus.api.Rope.of(text).replace(0, 0, lotus.api.Rope.of("import sys\n"));
      clients.change(root, file, r1, 4);
      var r2 = r1.replace(r1.length(), r1.length(), lotus.api.Rope.of("sys.pa"));
      clients.change(root, file, r2, 5);
      assertThat(clients.complete(file, new Lsp.Pos(8, 6)))
          .extracting(Lsp.Completion::label)
          .contains("path");
    } finally {
      listener.interrupt();
      clients.close();
      try (var walk = Files.walk(root)) {
        walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
    assertThat(List.of(1)).isNotEmpty();
  }

  // ---- conversions, with LSP4J values built here
  // -------------------------------------------------

  private static org.eclipse.lsp4j.Range range(int l1, int c1, int l2, int c2) {
    return new org.eclipse.lsp4j.Range(
        new org.eclipse.lsp4j.Position(l1, c1), new org.eclipse.lsp4j.Position(l2, c2));
  }

  private static org.eclipse.lsp4j.TextEdit textEdit(int l1, int c1, int l2, int c2, String text) {
    return new org.eclipse.lsp4j.TextEdit(range(l1, c1, l2, c2), text);
  }

  @Example
  void changesByUriBecomeEditsByFile() {
    var a = Path.of("/project/a.py");
    var b = Path.of("/project/b.py");
    var in =
        new org.eclipse.lsp4j.WorkspaceEdit(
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
    var id = new org.eclipse.lsp4j.VersionedTextDocumentIdentifier(a.toUri().toString(), 3);
    var in =
        new org.eclipse.lsp4j.WorkspaceEdit(
            List.of(
                org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(
                    new org.eclipse.lsp4j.TextDocumentEdit(id, List.of(textEdit(0, 0, 0, 1, "x")))),
                org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(
                    new org.eclipse.lsp4j.TextDocumentEdit(
                        id, List.of(textEdit(2, 0, 2, 1, "y"))))));
    var out = LspClients.workspaceEdit(in);
    assertThat(out.files()).containsOnlyKeys(a);
    assertThat(out.files().get(a)).hasSize(2);
    assertThat(Lsp.refusal(out)).isEmpty();
  }

  @Example
  void documentChangesWinOverChangesWhenBothAreThere() {
    var a = Path.of("/project/a.py");
    var b = Path.of("/project/b.py");
    var in =
        new org.eclipse.lsp4j.WorkspaceEdit(
            Map.of(b.toUri().toString(), List.of(textEdit(0, 0, 0, 1, "no"))));
    in.setDocumentChanges(
        List.of(
            org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(
                new org.eclipse.lsp4j.TextDocumentEdit(
                    new org.eclipse.lsp4j.VersionedTextDocumentIdentifier(
                        a.toUri().toString(), null),
                    List.of(textEdit(0, 0, 0, 1, "yes"))))));
    assertThat(LspClients.workspaceEdit(in).files()).containsOnlyKeys(a);
  }

  @Example
  void fileOperationsAndDocumentsThatAreNotFilesRefuseTheWholeEdit() {
    var a = Path.of("/project/a.py");
    var in =
        new org.eclipse.lsp4j.WorkspaceEdit(
            List.of(
                org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(
                    new org.eclipse.lsp4j.TextDocumentEdit(
                        new org.eclipse.lsp4j.VersionedTextDocumentIdentifier(
                            a.toUri().toString(), null),
                        List.of(textEdit(0, 0, 0, 1, "x")))),
                org.eclipse.lsp4j.jsonrpc.messages.Either.forRight(
                    new org.eclipse.lsp4j.CreateFile("file:///project/new.py")),
                org.eclipse.lsp4j.jsonrpc.messages.Either.forRight(
                    new org.eclipse.lsp4j.RenameFile(
                        "file:///project/old.py", "file:///project/newer.py")),
                org.eclipse.lsp4j.jsonrpc.messages.Either.forRight(
                    new org.eclipse.lsp4j.DeleteFile("file:///project/gone.py")),
                org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(
                    new org.eclipse.lsp4j.TextDocumentEdit(
                        new org.eclipse.lsp4j.VersionedTextDocumentIdentifier(
                            "jdt://contents/Foo.class", null),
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
    assertThat(LspClients.workspaceEdit(new org.eclipse.lsp4j.WorkspaceEdit()))
        .isEqualTo(Lsp.WorkspaceEdit.EMPTY);
  }

  @Example
  void aRenameCheckIsASpanWithOrWithoutItsName() {
    var none = LspClients.preparation(null);
    assertThat(none).isInstanceOf(Lsp.Unrenamable.class);
    var span = new Lsp.Span(new Lsp.Pos(1, 2), new Lsp.Pos(1, 5));
    assertThat(
            LspClients.preparation(
                org.eclipse.lsp4j.jsonrpc.messages.Either3.forFirst(range(1, 2, 1, 5))))
        .isEqualTo(new Lsp.Renamable(span, ""));
    assertThat(
            LspClients.preparation(
                org.eclipse.lsp4j.jsonrpc.messages.Either3.forSecond(
                    new org.eclipse.lsp4j.PrepareRenameResult(range(1, 2, 1, 5), "foo"))))
        .isEqualTo(new Lsp.Renamable(span, "foo"));
    assertThat(
            LspClients.preparation(
                org.eclipse.lsp4j.jsonrpc.messages.Either3.forThird(
                    new org.eclipse.lsp4j.PrepareRenameDefaultBehavior(true))))
        .isInstanceOf(Lsp.Unprepared.class);
    assertThat(
            LspClients.preparation(
                org.eclipse.lsp4j.jsonrpc.messages.Either3.forThird(
                    new org.eclipse.lsp4j.PrepareRenameDefaultBehavior(false))))
        .isInstanceOf(Lsp.Unrenamable.class);
  }

  @Example
  void codeActionsAreEditsCommandsOrNeither() {
    var literal = new org.eclipse.lsp4j.CodeAction("Import os");
    literal.setKind("quickfix");
    literal.setEdit(
        new org.eclipse.lsp4j.WorkspaceEdit(
            Map.of(
                Path.of("/p/a.py").toUri().toString(),
                List.of(textEdit(0, 0, 0, 0, "import os\n")))));
    literal.setCommand(new org.eclipse.lsp4j.Command("Log", "log.it"));
    var a = LspClients.action(org.eclipse.lsp4j.jsonrpc.messages.Either.forRight(literal), 7);
    assertThat(a.title()).isEqualTo("Import os");
    assertThat(a.quickFix()).isTrue();
    assertThat(a.command()).isTrue();
    assertThat(a.edit()).isPresent();
    assertThat(a.ref()).isEqualTo(7);
    var bare =
        LspClients.action(
            org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(
                new org.eclipse.lsp4j.Command("Organize imports", "organize")),
            8);
    assertThat(bare).isEqualTo(new Lsp.Action("Organize imports", "", Optional.empty(), true, 8));
    var lazy =
        LspClients.action(
            org.eclipse.lsp4j.jsonrpc.messages.Either.forRight(
                new org.eclipse.lsp4j.CodeAction("Lazy")),
            9);
    assertThat(lazy.edit()).isEmpty();
    assertThat(lazy.command()).isFalse();
  }

  @Example
  void serverCapabilitiesTellWhatTheServerOffers() {
    var caps = new org.eclipse.lsp4j.ServerCapabilities();
    assertThat(LspClients.renames(caps)).isFalse();
    assertThat(LspClients.prepares(caps)).isFalse();
    assertThat(LspClients.resolves(caps)).isFalse();
    caps.setRenameProvider(true);
    assertThat(LspClients.renames(caps)).isTrue();
    assertThat(LspClients.prepares(caps)).isFalse();
    caps.setRenameProvider(new org.eclipse.lsp4j.RenameOptions(true));
    assertThat(LspClients.prepares(caps)).isTrue();
    caps.setCodeActionProvider(true);
    assertThat(LspClients.resolves(caps)).isFalse();
    var options = new org.eclipse.lsp4j.CodeActionOptions();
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
        new org.eclipse.lsp4j.DocumentSymbol(
            "run", org.eclipse.lsp4j.SymbolKind.Method, range(3, 4, 5, 0), range(3, 8, 3, 11));
    var field =
        new org.eclipse.lsp4j.DocumentSymbol(
            "size", org.eclipse.lsp4j.SymbolKind.Field, range(1, 4, 1, 12), range(1, 4, 1, 8));
    var type =
        new org.eclipse.lsp4j.DocumentSymbol(
            "Box", org.eclipse.lsp4j.SymbolKind.Class, range(0, 0, 6, 0), range(0, 6, 0, 9));
    type.setChildren(List.of(field, method));
    var top =
        new org.eclipse.lsp4j.DocumentSymbol(
            "main", org.eclipse.lsp4j.SymbolKind.Function, range(7, 0, 8, 0), range(7, 4, 7, 8));
    var got =
        LspClients.documentAnswer(
            file,
            List.of(
                org.eclipse.lsp4j.jsonrpc.messages.Either.forRight(type),
                org.eclipse.lsp4j.jsonrpc.messages.Either.forRight(top)));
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
        new org.eclipse.lsp4j.SymbolInformation(
            "run",
            org.eclipse.lsp4j.SymbolKind.Method,
            new org.eclipse.lsp4j.Location(file.toUri().toString(), range(3, 8, 3, 11)),
            "Box");
    var body =
        new org.eclipse.lsp4j.SymbolInformation(
            "Box",
            org.eclipse.lsp4j.SymbolKind.Interface,
            new org.eclipse.lsp4j.Location(file.toUri().toString(), range(0, 0, 6, 0)));
    var got =
        LspClients.documentAnswer(
            file,
            List.of(
                org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(info),
                org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(body)));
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
    var at = new org.eclipse.lsp4j.Location(file.toUri().toString(), range(2, 4, 2, 9));
    var info =
        new org.eclipse.lsp4j.SymbolInformation("greet", org.eclipse.lsp4j.SymbolKind.Function, at);
    var inJar =
        new org.eclipse.lsp4j.SymbolInformation(
            "Map",
            org.eclipse.lsp4j.SymbolKind.Class,
            new org.eclipse.lsp4j.Location(
                "jdt://contents/rt.jar/java.util/Map.class", range(0, 0, 0, 3)));
    var flat =
        LspClients.workspaceAnswer(
            org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(List.of(info, inJar)));
    assertThat(flat).extracting(Lsp.Symbol::name).containsExactly("greet");
    var located =
        new org.eclipse.lsp4j.WorkspaceSymbol(
            "Box",
            org.eclipse.lsp4j.SymbolKind.Struct,
            org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(at),
            "pkg");
    var unlocated =
        new org.eclipse.lsp4j.WorkspaceSymbol(
            "Lazy",
            org.eclipse.lsp4j.SymbolKind.Constant,
            org.eclipse.lsp4j.jsonrpc.messages.Either.forRight(
                new org.eclipse.lsp4j.WorkspaceSymbolLocation(file.toUri().toString())));
    var rich =
        LspClients.workspaceAnswer(
            org.eclipse.lsp4j.jsonrpc.messages.Either.forRight(List.of(located, unlocated)));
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
  private static final Map<org.eclipse.lsp4j.SymbolKind, Lsp.SymbolKind> KINDS =
      Map.ofEntries(
          Map.entry(org.eclipse.lsp4j.SymbolKind.File, Lsp.SymbolKind.MODULE),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Module, Lsp.SymbolKind.MODULE),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Namespace, Lsp.SymbolKind.MODULE),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Package, Lsp.SymbolKind.MODULE),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Class, Lsp.SymbolKind.CLASS),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Struct, Lsp.SymbolKind.CLASS),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Interface, Lsp.SymbolKind.INTERFACE),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Enum, Lsp.SymbolKind.ENUM),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Method, Lsp.SymbolKind.FUNCTION),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Function, Lsp.SymbolKind.FUNCTION),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Constructor, Lsp.SymbolKind.CONSTRUCTOR),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Property, Lsp.SymbolKind.FIELD),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Field, Lsp.SymbolKind.FIELD),
          Map.entry(org.eclipse.lsp4j.SymbolKind.EnumMember, Lsp.SymbolKind.FIELD),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Variable, Lsp.SymbolKind.VARIABLE),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Constant, Lsp.SymbolKind.CONSTANT),
          Map.entry(org.eclipse.lsp4j.SymbolKind.String, Lsp.SymbolKind.OTHER),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Number, Lsp.SymbolKind.OTHER),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Boolean, Lsp.SymbolKind.OTHER),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Array, Lsp.SymbolKind.OTHER),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Object, Lsp.SymbolKind.OTHER),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Key, Lsp.SymbolKind.OTHER),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Null, Lsp.SymbolKind.OTHER),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Event, Lsp.SymbolKind.OTHER),
          Map.entry(org.eclipse.lsp4j.SymbolKind.Operator, Lsp.SymbolKind.OTHER),
          Map.entry(org.eclipse.lsp4j.SymbolKind.TypeParameter, Lsp.SymbolKind.OTHER));

  @Example
  void everyProtocolKindIsDrawnAsTheKindTheTableSays() {
    assertThat(KINDS.keySet()).containsExactlyInAnyOrder(org.eclipse.lsp4j.SymbolKind.values());
    for (var entry : KINDS.entrySet()) {
      assertThat(LspClients.symbolKind(entry.getKey()))
          .as(entry.getKey().toString())
          .isEqualTo(entry.getValue());
    }
    assertThat(LspClients.symbolKind(null)).isEqualTo(Lsp.SymbolKind.OTHER);
  }

  // ---- running() never waits for the lock that guards the documents ----------------------------

  @Example
  void runningDoesNotWaitForTheLockHeldWhileADocumentIsWrittenToAServer() throws Exception {
    var clients = new LspClients(List.of());
    var asked = new java.util.concurrent.CountDownLatch(1);
    var release = new java.util.concurrent.CountDownLatch(1);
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
      var answer = java.util.concurrent.CompletableFuture.supplyAsync(clients::running);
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
  private static final class Request<T> extends java.util.concurrent.CompletableFuture<T> {
    final java.util.concurrent.atomic.AtomicBoolean cancelled =
        new java.util.concurrent.atomic.AtomicBoolean();

    @Override
    public boolean cancel(boolean mayInterrupt) {
      cancelled.set(true);
      return super.cancel(mayInterrupt);
    }
  }

  private static List<Lsp.Symbol> collect(List<Request<List<Lsp.Symbol>>> asked, long millis)
      throws Exception {
    return LspClients.gather(List.copyOf(asked), l -> l, java.time.Duration.ofMillis(millis));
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
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> collect(List.of(a, b, c), 400))
        .isInstanceOf(java.io.IOException.class)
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
    bad.completeExceptionally(new java.io.IOException("broken pipe"));
    assertThat(collect(List.of(bad, ok), 500)).extracting(Lsp.Symbol::name).containsExactly("A");
    var bad2 = new Request<List<Lsp.Symbol>>();
    bad2.completeExceptionally(new java.io.IOException("server gone"));
    var hung = new Request<List<Lsp.Symbol>>();
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> collect(List.of(bad2, hung), 200))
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
    var item = new org.eclipse.lsp4j.CompletionItem("List");
    item.setAdditionalTextEdits(
        List.of(
            new org.eclipse.lsp4j.TextEdit(
                new org.eclipse.lsp4j.Range(
                    new org.eclipse.lsp4j.Position(0, 0), new org.eclipse.lsp4j.Position(0, 0)),
                "import java.util.List;\n")));
    var c = LspClients.completion(item);
    assertThat(c.also())
        .containsExactly(
            new Lsp.Edit(
                new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0)), "import java.util.List;\n"));
    assertThat(LspClients.completion(new org.eclipse.lsp4j.CompletionItem("x")).also()).isEmpty();
  }

  @Example
  void aSnippetIsTypedAsItsTextAndKeepsItsStops() {
    var item = new org.eclipse.lsp4j.CompletionItem("substring");
    item.setInsertText("substring(${1:beginIndex}, ${2:endIndex})$0");
    item.setInsertTextFormat(org.eclipse.lsp4j.InsertTextFormat.Snippet);
    var c = LspClients.completion(item);
    assertThat(c.insert()).isEqualTo("substring(beginIndex, endIndex)");
    assertThat(c.stops()).extracting(Snippet.Stop::number).containsExactly(1, 2, 0);
    assertThat(c.asksSignature()).isFalse();
    item.setCommand(
        new org.eclipse.lsp4j.Command(
            "Trigger parameter hints", "editor.action.triggerParameterHints"));
    assertThat(LspClients.completion(item).asksSignature()).isTrue();
    var plain = new org.eclipse.lsp4j.CompletionItem("trim");
    plain.setInsertText("trim()$0");
    plain.setInsertTextFormat(org.eclipse.lsp4j.InsertTextFormat.Snippet);
    assertThat(LspClients.completion(plain).stops()).as("nowhere to go but the end").isEmpty();
  }
}
