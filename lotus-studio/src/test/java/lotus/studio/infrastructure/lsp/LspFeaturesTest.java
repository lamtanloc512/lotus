package lotus.studio.infrastructure.lsp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import lotus.studio.domain.lsp.Lsp;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import org.eclipse.lsp4j.CallHierarchyIncomingCall;
import org.eclipse.lsp4j.CallHierarchyIncomingCallsParams;
import org.eclipse.lsp4j.CallHierarchyItem;
import org.eclipse.lsp4j.CallHierarchyOutgoingCall;
import org.eclipse.lsp4j.CallHierarchyOutgoingCallsParams;
import org.eclipse.lsp4j.CallHierarchyPrepareParams;
import org.eclipse.lsp4j.DeclarationParams;
import org.eclipse.lsp4j.DocumentRangeFormattingParams;
import org.eclipse.lsp4j.FoldingRange;
import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.SelectionRange;
import org.eclipse.lsp4j.SelectionRangeParams;
import org.eclipse.lsp4j.ServerCapabilities;
import org.eclipse.lsp4j.SymbolKind;
import org.eclipse.lsp4j.TextEdit;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.services.LanguageServer;
import org.eclipse.lsp4j.services.TextDocumentService;

/**
 * The client's declaration, call hierarchy and range formatting against a scripted server: what
 * goes out, how the answer is read, that a server which does not offer a feature is not asked, and
 * what the client declares.
 */
class LspFeaturesTest {

  private Path root;
  private LspClients clients;
  private final List<String> asked = Collections.synchronizedList(new ArrayList<>());

  @BeforeTry
  void start() throws IOException {
    root = Files.createTempDirectory("features").toRealPath();
    clients = new LspClients(List.of());
    asked.clear();
  }

  @AfterTry
  void stop() throws IOException {
    clients.close();
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private static Range range(int l1, int c1, int l2, int c2) {
    return new Range(new Position(l1, c1), new Position(l2, c2));
  }

  private CallHierarchyItem item(String name, String file, int line) {
    return new CallHierarchyItem(
        name,
        SymbolKind.Function,
        root.resolve(file).toUri().toString(),
        range(line, 0, line + 1, 0),
        range(line, 4, line, 4 + name.length()));
  }

  /** A server that logs requests and answers the way the fields say. */
  private Path server(ServerCapabilities caps) throws Exception {
    var text =
        Proxy.newProxyInstance(
            getClass().getClassLoader(),
            new Class<?>[] {TextDocumentService.class},
            (proxy, method, args) -> {
              switch (method.getName()) {
                case "declaration" -> {
                  var p = (DeclarationParams) args[0];
                  asked.add(
                      "declaration "
                          + p.getPosition().getLine()
                          + ":"
                          + p.getPosition().getCharacter());
                  return CompletableFuture.completedFuture(
                      Either.forLeft(
                          List.of(
                              new Location(
                                  root.resolve("lib.py").toUri().toString(), range(0, 4, 0, 9)))));
                }
                case "prepareCallHierarchy" -> {
                  var p = (CallHierarchyPrepareParams) args[0];
                  asked.add(
                      "prepare "
                          + p.getPosition().getLine()
                          + ":"
                          + p.getPosition().getCharacter());
                  return CompletableFuture.completedFuture(List.of(item("greet", "lib.py", 0)));
                }
                case "callHierarchyIncomingCalls" -> {
                  asked.add(
                      "incoming "
                          + ((CallHierarchyIncomingCallsParams) args[0]).getItem().getName());
                  return CompletableFuture.completedFuture(
                      List.of(
                          new CallHierarchyIncomingCall(
                              item("main", "main.py", 4), List.of(range(5, 0, 5, 5)))));
                }
                case "callHierarchyOutgoingCalls" -> {
                  asked.add(
                      "outgoing "
                          + ((CallHierarchyOutgoingCallsParams) args[0]).getItem().getName());
                  return CompletableFuture.completedFuture(
                      List.of(
                          new CallHierarchyOutgoingCall(
                              item("helper", "lib.py", 7), List.of(range(1, 4, 1, 10)))));
                }
                case "rangeFormatting" -> {
                  var p = (DocumentRangeFormattingParams) args[0];
                  var r = p.getRange();
                  asked.add(
                      "range "
                          + r.getStart().getLine()
                          + ":"
                          + r.getStart().getCharacter()
                          + "-"
                          + r.getEnd().getLine()
                          + ":"
                          + r.getEnd().getCharacter()
                          + " tab="
                          + p.getOptions().getTabSize()
                          + " spaces="
                          + p.getOptions().isInsertSpaces());
                  return CompletableFuture.completedFuture(
                      List.of(new TextEdit(range(1, 0, 1, 3), "x")));
                }
                case "selectionRange" -> {
                  var p = (SelectionRangeParams) args[0];
                  var at = new StringBuilder("selection");
                  for (var pos : p.getPositions()) {
                    at.append(' ').append(pos.getLine()).append(':').append(pos.getCharacter());
                  }
                  asked.add(at.toString());
                  var outer = new SelectionRange(range(0, 0, 2, 0), null);
                  var inner = new SelectionRange(range(1, 2, 1, 5), outer);
                  return CompletableFuture.completedFuture(List.of(inner, outer));
                }
                case "foldingRange" -> {
                  asked.add("folding");
                  var block = new FoldingRange(1, 4);
                  var empty = new FoldingRange(6, 6);
                  return CompletableFuture.completedFuture(List.of(block, empty));
                }
                default -> {}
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
    clients.attach(root, "python", remote, caps);
    var file = root.resolve("main.py");
    Files.writeString(file, "x = 1\n");
    clients.open(root, file, "x = 1\n", 1);
    return file;
  }

  private static ServerCapabilities offering() {
    var caps = new ServerCapabilities();
    caps.setDeclarationProvider(true);
    caps.setCallHierarchyProvider(true);
    caps.setDocumentRangeFormattingProvider(true);
    caps.setSelectionRangeProvider(true);
    caps.setFoldingRangeProvider(true);
    return caps;
  }

  @Example
  void selectionRangesAreAskedForEveryPlaceAndReadInnermostFirst() throws Exception {
    var file = server(offering());
    var chains = clients.selectionRanges(file, List.of(new Lsp.Pos(1, 3), new Lsp.Pos(0, 0)));
    assertThat(asked).containsExactly("selection 1:3 0:0");
    var inner = new Lsp.Span(new Lsp.Pos(1, 2), new Lsp.Pos(1, 5));
    var outer = new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(2, 0));
    assertThat(chains).containsExactly(List.of(inner, outer), List.of(outer));
  }

  @Example
  void foldingRangesAreReadAsLinesAndOneThatHidesNothingIsLeftOut() throws Exception {
    var file = server(offering());
    assertThat(clients.foldingRanges(file)).containsExactly(new Lsp.Folding(1, 4));
    assertThat(asked).containsExactly("folding");
  }

  @Example
  void declarationIsAskedAtThePositionAndReadAsLocations() throws Exception {
    var file = server(offering());
    var places = clients.declaration(file, new Lsp.Pos(3, 7));
    assertThat(asked).containsExactly("declaration 3:7");
    assertThat(places)
        .containsExactly(
            new Lsp.Location(
                root.resolve("lib.py"), new Lsp.Span(new Lsp.Pos(0, 4), new Lsp.Pos(0, 9))));
  }

  @Example
  void callsAreOneLevelOfTheHierarchyOfThePreparedItem() throws Exception {
    var file = server(offering());
    assertThat(clients.incomingCalls(file, new Lsp.Pos(2, 5)))
        .containsExactly(
            new Lsp.Call(
                "main",
                new Lsp.Location(
                    root.resolve("main.py"), new Lsp.Span(new Lsp.Pos(4, 4), new Lsp.Pos(4, 8)))));
    assertThat(clients.outgoingCalls(file, new Lsp.Pos(2, 5)))
        .containsExactly(
            new Lsp.Call(
                "helper",
                new Lsp.Location(
                    root.resolve("lib.py"), new Lsp.Span(new Lsp.Pos(7, 4), new Lsp.Pos(7, 10)))));
    assertThat(asked)
        .containsExactly("prepare 2:5", "incoming greet", "prepare 2:5", "outgoing greet");
  }

  @Example
  void aRangeGoesToTheServerWithTheIndentAndComesBackAsEdits() throws Exception {
    var file = server(offering());
    var edits =
        clients.formatRange(file, new Lsp.Span(new Lsp.Pos(1, 0), new Lsp.Pos(2, 9)), 2, false);
    assertThat(asked).containsExactly("range 1:0-2:9 tab=2 spaces=false");
    assertThat(edits)
        .containsExactly(new Lsp.Edit(new Lsp.Span(new Lsp.Pos(1, 0), new Lsp.Pos(1, 3)), "x"));
  }

  /**
   * A server that does not offer a feature is not asked for it: no answer, or for a range, a clear
   * failure.
   */
  @Example
  void aServerWithoutTheFeatureIsNotAsked() throws Exception {
    var file = server(new ServerCapabilities());
    assertThat(clients.declaration(file, new Lsp.Pos(0, 0))).isEmpty();
    assertThat(clients.incomingCalls(file, new Lsp.Pos(0, 0))).isEmpty();
    assertThat(clients.outgoingCalls(file, new Lsp.Pos(0, 0))).isEmpty();
    assertThat(clients.selectionRanges(file, List.of(new Lsp.Pos(0, 0)))).isEmpty();
    assertThat(clients.foldingRanges(file)).isEmpty();
    assertThatThrownBy(() ->
            clients.formatRange(file, new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 1)), 4, true))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("cannot format a selection");
    assertThat(asked).isEmpty();
  }

  /** The client declares exactly the features it handles. */
  @Example
  void theClientDeclaresDeclarationCallHierarchyAndRangeFormatting() {
    var text = LspClients.capabilities().getTextDocument();
    assertThat(text.getDeclaration()).isNotNull();
    assertThat(text.getCallHierarchy()).isNotNull();
    assertThat(text.getRangeFormatting()).isNotNull();
    assertThat(text.getDeclaration().getLinkSupport()).isNotEqualTo(true);
    assertThat(text.getSelectionRange()).isNotNull();
    assertThat(text.getFoldingRange().getLineFoldingOnly()).isTrue();
  }
}
