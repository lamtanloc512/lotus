package lotus.studio.infrastructure.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import lotus.api.Rope;
import lotus.studio.domain.lsp.Lsp;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.ServerCapabilities;
import org.eclipse.lsp4j.services.LanguageServer;
import org.eclipse.lsp4j.services.TextDocumentService;

/**
 * What the server says of a file the agent wrote: shown to it for the question, or as the editor
 * updates it.
 */
class LspCheckTest {

  private Path root;
  private LspClients clients;
  private final List<String> heard = new CopyOnWriteArrayList<>();
  private final AtomicInteger answered = new AtomicInteger();

  @BeforeTry
  void start() throws Exception {
    root = Files.createTempDirectory("check");
    clients = new LspClients(List.of());
    var client = clients.client();
    var text =
        Proxy.newProxyInstance(
            getClass().getClassLoader(),
            new Class<?>[] {TextDocumentService.class},
            (proxy, method, args) -> {
              String uri = null;
              String body = null;
              switch (method.getName()) {
                case "didOpen" -> {
                  var p = (DidOpenTextDocumentParams) args[0];
                  uri = p.getTextDocument().getUri();
                  body = p.getTextDocument().getText();
                  heard.add("open");
                }
                case "didChange" -> {
                  var p = (DidChangeTextDocumentParams) args[0];
                  uri = p.getTextDocument().getUri();
                  body = p.getContentChanges().getFirst().getText();
                  heard.add("change");
                }
                case "didClose" -> heard.add("close");
                default -> {}
              }
              if (uri != null) { // answers a moment later, as a server does
                var u = uri;
                var problems =
                    body.contains("bad")
                        ? List.of(
                            new Diagnostic(
                                new Range(new Position(1, 4), new Position(1, 7)),
                                "bad is not defined",
                                DiagnosticSeverity.Error,
                                "pyright"))
                        : List.<Diagnostic>of();
                Thread.ofVirtual()
                    .start(() -> {
                      try {
                        Thread.sleep(50);
                      } catch (InterruptedException e) {
                        return;
                      }
                      client.publishDiagnostics(new PublishDiagnosticsParams(u, problems));
                      answered.incrementAndGet();
                    });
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
                      default ->
                          method.getReturnType() == CompletableFuture.class
                              ? CompletableFuture.completedFuture(null)
                              : null;
                    });
    clients.attach(root, "python", remote, new ServerCapabilities());
  }

  @AfterTry
  void stop() throws Exception {
    clients.close();
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  /** A file the editor does not have is shown to the server for the question, then closed again. */
  @Example
  void aFileNotOpenIsShownForTheQuestion() throws Exception {
    var file = root.resolve("a.py");
    var found = clients.check(root, file, "x = 1\ny = bad\n", Duration.ofSeconds(5), false);
    assertThat(found).extracting(Lsp.Diagnostic::message).containsExactly("bad is not defined");
    assertThat(found.getFirst().span().start()).isEqualTo(new Lsp.Pos(1, 4));
    assertThat(heard).containsExactly("open", "close");
    assertThat(clients.check(root, file, "x = 1\n", Duration.ofSeconds(5), false)).isEmpty();
  }

  /**
   * A file the editor has open is not sent again: the answer to the editor's own update comes back.
   */
  @Example
  void aFileTheEditorHasWaitsForTheEditorsUpdate() throws Exception {
    var file = root.resolve("b.py");
    clients.open(root, file, "x = 1\n", 1);
    for (int i = 0; i < 100 && answered.get() == 0; i++) {
      Thread.sleep(50);
    }
    assertThat(answered).as("the answer to the open").hasValue(1);
    heard.clear();
    Thread.ofVirtual()
        .start(() -> {
          try {
            Thread.sleep(100); // the editor reloads what the agent wrote
            clients.change(root, file, Rope.of("x = 1\ny = bad\n"), 2);
          } catch (Exception e) {
            throw new IllegalStateException(e);
          }
        });
    var found = clients.check(root, file, "x = 1\ny = bad\n", Duration.ofSeconds(5), false);
    assertThat(found).hasSize(1);
    assertThat(heard).containsExactly("change"); // no open or close of its own
  }

  /** A file no server serves says nothing, at once. */
  @Example
  void noServerNoProblems() throws Exception {
    assertThat(clients.check(root, root.resolve("notes.txt"), "bad", Duration.ofSeconds(5), false))
        .isEmpty();
    assertThat(heard).isEmpty();
  }
}
