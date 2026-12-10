package lotus.studio.infrastructure.lsp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import lotus.api.Rope;
import lotus.studio.domain.lsp.Lsp;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import org.eclipse.lsp4j.ApplyWorkspaceEditParams;
import org.eclipse.lsp4j.CodeAction;
import org.eclipse.lsp4j.Command;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidChangeWatchedFilesParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.ExecuteCommandOptions;
import org.eclipse.lsp4j.ExecuteCommandParams;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.ServerCapabilities;
import org.eclipse.lsp4j.TextDocumentEdit;
import org.eclipse.lsp4j.TextEdit;
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier;
import org.eclipse.lsp4j.WorkspaceEdit;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.services.LanguageServer;
import org.eclipse.lsp4j.services.TextDocumentService;
import org.eclipse.lsp4j.services.WorkspaceService;

/**
 * What the client does with the edits servers send and with the files it writes, against a scripted
 * server: the version an edit names, the spelling of a path, commands the server never listed, and
 * telling it about files changed on disk.
 */
class LspEditsTest {

  private Path root;
  private LspClients clients;
  private final List<String> sent = Collections.synchronizedList(new ArrayList<>());
  private final LinkedBlockingQueue<Lsp.Event> events = new LinkedBlockingQueue<>();
  private Thread listener;

  /** What code actions the scripted server lists. */
  private List<Either<Command, CodeAction>> listed = List.of();

  /** What the scripted server answers a rename with. */
  private WorkspaceEdit renamed;

  @BeforeTry
  void start() throws IOException {
    root = Files.createTempDirectory("edits").toRealPath();
    clients = new LspClients(List.of());
    sent.clear();
    events.clear();
    listener =
        Thread.ofVirtual()
            .start(() -> {
              try {
                clients.events(events::add);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
            });
  }

  @AfterTry
  void stop() throws IOException {
    listener.interrupt();
    clients.close();
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  /** A server that logs what it is sent and answers what the fields say. */
  private void server(ServerCapabilities caps) {
    var text =
        Proxy.newProxyInstance(
            getClass().getClassLoader(),
            new Class<?>[] {TextDocumentService.class},
            (proxy, method, args) -> {
              switch (method.getName()) {
                case "didOpen" -> {
                  var item = ((DidOpenTextDocumentParams) args[0]).getTextDocument();
                  sent.add(
                      "open v"
                          + item.getVersion()
                          + " "
                          + item.getText().replace("\uFEFF", "<BOM>"));
                }
                case "didChange" -> {
                  var p = (DidChangeTextDocumentParams) args[0];
                  sent.add(
                      "change v"
                          + p.getTextDocument().getVersion()
                          + " "
                          + p.getContentChanges().getFirst().getText().replace("\uFEFF", "<BOM>"));
                }
                case "codeAction" -> {
                  return CompletableFuture.completedFuture(listed);
                }
                case "rename" -> {
                  return CompletableFuture.completedFuture(renamed);
                }
                default -> {}
              }
              return method.getReturnType() == CompletableFuture.class
                  ? CompletableFuture.completedFuture(null)
                  : null;
            });
    var workspace =
        Proxy.newProxyInstance(
            getClass().getClassLoader(),
            new Class<?>[] {WorkspaceService.class},
            (proxy, method, args) -> {
              if (method.getName().equals("executeCommand")) {
                sent.add("execute " + ((ExecuteCommandParams) args[0]).getCommand());
              } else if (method.getName().equals("didChangeWatchedFiles")) {
                for (var e : ((DidChangeWatchedFilesParams) args[0]).getChanges()) {
                  sent.add("watched " + e.getType() + " " + Path.of(URI.create(e.getUri())));
                }
              }
              return method.getReturnType() == CompletableFuture.class
                  ? CompletableFuture.completedFuture(null)
                  : null;
            });
    var remote =
        (LanguageServer)
            Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {LanguageServer.class},
                (proxy, method, args) ->
                    switch (method.getName()) {
                      case "getTextDocumentService" -> text;
                      case "getWorkspaceService" -> workspace;
                      default ->
                          method.getReturnType() == CompletableFuture.class
                              ? CompletableFuture.completedFuture(null)
                              : null;
                    });
    clients.attach(root, "python", remote, caps);
  }

  private static Range range(int l1, int c1, int l2, int c2) {
    return new Range(new Position(l1, c1), new Position(l2, c2));
  }

  /** An edit for {@code file} (named by {@code uri}) of version {@code version} (or none). */
  private static WorkspaceEdit edit(String uri, Integer version, String text) {
    var id = new VersionedTextDocumentIdentifier(uri, version);
    return new WorkspaceEdit(
        List.of(
            Either.forLeft(
                new TextDocumentEdit(id, List.of(new TextEdit(range(0, 0, 0, 0), text))))));
  }

  private boolean applied(WorkspaceEdit edit) throws Exception {
    return clients
        .client()
        .applyEdit(new ApplyWorkspaceEditParams(edit, "Organize imports"))
        .get()
        .isApplied();
  }

  private Lsp.Event event() throws InterruptedException {
    return events.poll(2, TimeUnit.SECONDS);
  }

  private Path open(String name, String text) throws Exception {
    var file = root.resolve(name);
    Files.writeString(file, text);
    clients.open(root, file, text, 1);
    return file;
  }

  // ---- 2: the byte order mark -------------------------------------------------------------------

  /**
   * A server that reads a file drops the mark; an open document is sent without it too, so both
   * count alike.
   */
  @Example
  void anOpenDocumentIsSentWithoutItsByteOrderMark() throws Exception {
    server(new ServerCapabilities());
    var file = open("a.py", "\uFEFFimport os\n");
    clients.change(root, file, Rope.of("\uFEFFimport re\n"), 2);
    assertThat(sent).containsExactly("open v1 import os\n", "change v2 import re\n");
  }

  // ---- 3: versions
  // -------------------------------------------------------------------------------

  @Example
  void anEditCarriesTheVersionEachDocumentIsNumberedWith() {
    var a = Path.of("/project/a.py");
    var out = LspClients.workspaceEdit(edit(a.toUri().toString(), 3, "x"));
    assertThat(out.versions()).containsExactly(Map.entry(a, 3));
    assertThat(LspClients.workspaceEdit(edit(a.toUri().toString(), null, "x")).versions())
        .isEmpty();
  }

  @Example
  void twoEditsForOneFileAtDifferentVersionsAreRefused() {
    var a = Path.of("/project/a.py");
    var in =
        new WorkspaceEdit(
            List.of(
                Either.forLeft(
                    new TextDocumentEdit(
                        new VersionedTextDocumentIdentifier(a.toUri().toString(), 3),
                        List.of(new TextEdit(range(0, 0, 0, 0), "x")))),
                Either.forLeft(
                    new TextDocumentEdit(
                        new VersionedTextDocumentIdentifier(a.toUri().toString(), 4),
                        List.of(new TextEdit(range(1, 0, 1, 0), "y"))))));
    var out = LspClients.workspaceEdit(in);
    assertThat(Lsp.refusal(out)).hasValueSatisfying(why -> assertThat(why).contains("a.py"));
    var same =
        new WorkspaceEdit(
            List.of(
                Either.forLeft(
                    new TextDocumentEdit(
                        new VersionedTextDocumentIdentifier(a.toUri().toString(), 3),
                        List.of(new TextEdit(range(0, 0, 0, 0), "x")))),
                Either.forLeft(
                    new TextDocumentEdit(
                        new VersionedTextDocumentIdentifier(a.toUri().toString(), 3),
                        List.of(new TextEdit(range(1, 0, 1, 0), "y"))))));
    assertThat(Lsp.refusal(LspClients.workspaceEdit(same))).isEmpty();
  }

  /**
   * The server's edit names the version it read; if the client sent a newer text since, the edit is
   * for old text.
   */
  @Example
  void anEditForAnOlderVersionThanTheLastSentIsRefusedAndNotHandedOver() throws Exception {
    server(new ServerCapabilities());
    var file = open("a.py", "x = 1\n");
    clients.change(root, file, Rope.of("x = 2\n"), 2); // the server's version is now 2
    assertThat(applied(edit(file.toUri().toString(), 1, "import os\n"))).isFalse();
    assertThat(event()).isNull();
    assertThat(applied(edit(file.toUri().toString(), 3, "import os\n")))
        .isFalse(); // from the future: no
    assertThat(event()).isNull();
    assertThat(applied(edit(file.toUri().toString(), 2, "import os\n"))).isTrue();
    assertThat(event())
        .isInstanceOfSatisfying(
            Lsp.ApplyEdit.class, e -> assertThat(e.edit().files()).containsOnlyKeys(file));
  }

  /**
   * An edit with no version, or for a file that is not open, cannot be checked here: it goes to the
   * app.
   */
  @Example
  void anEditWithNoVersionOrForAFileThatIsNotOpenIsHandedOver() throws Exception {
    server(new ServerCapabilities());
    var file = open("a.py", "x = 1\n");
    var other = root.resolve("b.py");
    assertThat(applied(edit(file.toUri().toString(), null, "i\n"))).isTrue();
    assertThat(applied(edit(other.toUri().toString(), 7, "i\n"))).isTrue();
    // the events reach the app on another thread: wait for each rather than counting at once
    assertThat(event()).isInstanceOf(Lsp.ApplyEdit.class);
    assertThat(event()).isInstanceOf(Lsp.ApplyEdit.class);
    assertThat(events).isEmpty();
  }

  @Example
  void anEditWithTwoVersionsOfOneFileIsRefusedToTheServer() throws Exception {
    server(new ServerCapabilities());
    var file = open("a.py", "x = 1\n");
    var uri = file.toUri().toString();
    var in =
        new WorkspaceEdit(
            List.of(
                Either.forLeft(
                    new TextDocumentEdit(
                        new VersionedTextDocumentIdentifier(uri, 1),
                        List.of(new TextEdit(range(0, 0, 0, 0), "x")))),
                Either.forLeft(
                    new TextDocumentEdit(
                        new VersionedTextDocumentIdentifier(uri, 2),
                        List.of(new TextEdit(range(0, 1, 0, 1), "y"))))));
    assertThat(applied(in)).isFalse();
  }

  /**
   * The event says which text the server had of each open document, so typing before the sync is
   * caught too.
   */
  @Example
  void aHandedOverEditNamesTheTextsTheServerHad() throws Exception {
    server(new ServerCapabilities());
    var file = open("a.py", "x = 1\n");
    applied(edit(file.toUri().toString(), 1, "i\n"));
    assertThat(event())
        .isInstanceOfSatisfying(
            Lsp.ApplyEdit.class,
            e -> assertThat(e.sent()).containsExactly(Map.entry(file, "x = 1\n")));
  }

  // ---- 4: files written on disk
  // --------------------------------------------------------------------

  @Example
  void everyRunningServerIsToldOfTheFilesWrittenOnDisk() throws Exception {
    server(new ServerCapabilities());
    var a = root.resolve("a.py");
    var b = root.resolve("sub/b.py");
    clients.changedOnDisk(List.of(a, b));
    assertThat(sent).containsExactly("watched Changed " + a, "watched Changed " + b);
  }

  @Example
  void theClientDeclaresThatItSendsWatchedFileChanges() {
    assertThat(LspClients.capabilities().getWorkspace().getDidChangeWatchedFiles()).isNotNull();
  }

  // ---- 5: another spelling of an open document's path
  // ---------------------------------------------

  @Example
  void aPathThatIsTheSameFileAsAnOpenDocumentIsReturnedAsTheDocumentsPath() throws Exception {
    var real = Files.createDirectory(root.resolve("real"));
    var link = root.resolve("link");
    try {
      Files.createSymbolicLink(link, real);
    } catch (UnsupportedOperationException | IOException | SecurityException e) {
      assumeThat(false).as("links cannot be made here").isTrue();
    }
    var caps = new ServerCapabilities();
    caps.setRenameProvider(true);
    server(caps);
    var file = real.resolve("a.py");
    Files.writeString(file, "x = 1\n");
    clients.open(root, file, "x = 1\n", 1);
    var spelled = link.resolve("a.py");
    renamed = edit(spelled.toUri().toString(), null, "y");
    var out = clients.rename(file, new Lsp.Pos(0, 0), "y");
    assertThat(out.files()).containsOnlyKeys(file);
    assertThat(applied(edit(spelled.toUri().toString(), 2, "y")))
        .isFalse(); // and its version is checked
    assertThat(applied(edit(spelled.toUri().toString(), 1, "y"))).isTrue();
    assertThat(event())
        .isInstanceOfSatisfying(
            Lsp.ApplyEdit.class, e -> assertThat(e.edit().files()).containsOnlyKeys(file));
    var closed = real.resolve("c.py"); // a file that is not open keeps the spelling it came with
    Files.writeString(closed, "z\n");
    renamed = edit(link.resolve("c.py").toUri().toString(), null, "y");
    assertThat(clients.rename(file, new Lsp.Pos(0, 0), "y").files())
        .containsOnlyKeys(link.resolve("c.py"));
  }

  // ---- 7: commands the server never listed ------------------------------------------------------

  private Lsp.Action listedCommand(String command) throws Exception {
    var file = open("a.py", "x = 1\n");
    listed = List.of(Either.forLeft(new Command("Organize", command)));
    var action =
        clients
            .codeActions(file, new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0)), List.of())
            .getFirst();
    return action;
  }

  @Example
  void aCommandTheServerNeverListedIsNotSentAndIsNotAFailure() throws Exception {
    var caps = new ServerCapabilities();
    caps.setExecuteCommandProvider(new ExecuteCommandOptions(List.of("other.command")));
    server(caps);
    var action = listedCommand("editor.only");
    clients.execute(root.resolve("a.py"), action);
    assertThat(sent).noneMatch(s -> s.startsWith("execute"));
  }

  @Example
  void aServerWithNoCommandsGetsNoCommand() throws Exception {
    server(new ServerCapabilities());
    var action = listedCommand("editor.only");
    clients.execute(root.resolve("a.py"), action);
    assertThat(sent).noneMatch(s -> s.startsWith("execute"));
  }

  @Example
  void aCommandTheServerListedIsSent() throws Exception {
    var caps = new ServerCapabilities();
    caps.setExecuteCommandProvider(new ExecuteCommandOptions(List.of("ts.organize")));
    server(caps);
    var action = listedCommand("ts.organize");
    clients.execute(root.resolve("a.py"), action);
    assertThat(sent).contains("execute ts.organize");
  }
}
