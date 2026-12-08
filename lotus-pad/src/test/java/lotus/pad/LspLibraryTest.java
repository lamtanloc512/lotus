package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import lotus.api.Anchor;
import lotus.api.Cmd;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Rope;
import lotus.api.TextRange;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.lsp.Library;
import lotus.pad.lsp.Lsp;
import lotus.pad.lsp.LspClients;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import org.eclipse.lsp4j.DefinitionParams;
import org.eclipse.lsp4j.DidCloseTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.HoverParams;
import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.MarkupContent;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.ServerCapabilities;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.services.LanguageServer;
import org.eclipse.lsp4j.services.TextDocumentService;

/**
 * Places a server names that are not files of the project: a class in the JDK or in a jar ({@code
 * jdt://}), a file outside the folder. They become read-only copies, and the server is asked about
 * the original address from then on.
 */
class LspLibraryTest {

  private static final String STRING =
      "jdt://contents/java.base/java.lang/String.class?=app/%5C/jdk%5C/jrt-fs.jar%60java.base=/";
  private static final String SOURCE = "package java.lang;\npublic final class String {\n}\n";

  private Path home;
  private Path root;
  private LspClients clients;
  private final List<String> asked = Collections.synchronizedList(new ArrayList<>());
  private final List<String> shown = Collections.synchronizedList(new ArrayList<>());
  private String answer;
  private String hoverText;

  @BeforeTry
  void start() throws IOException {
    home = Files.createTempDirectory("library-home").toRealPath();
    root = Files.createTempDirectory("library-root").toRealPath();
    clients = new LspClients(List.of(), home);
    asked.clear();
    shown.clear();
    hoverText = "a String";
  }

  @AfterTry
  void stop() throws IOException {
    clients.close();
    for (var dir : List.of(home, root)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private static Range range(int l1, int c1, int l2, int c2) {
    return new Range(new Position(l1, c1), new Position(l2, c2));
  }

  /**
   * A java server whose definition is {@code answer}, which logs what it is asked and shows classes
   * as {@link #SOURCE}.
   */
  private Path server() throws Exception {
    return server(uri -> {
      shown.add(uri);
      if (uri.contains("broken")) {
        throw new IOException("no source for " + uri);
      }
      return SOURCE;
    });
  }

  /** As {@link #server()}, showing places that are not files as {@code classFiles} does. */
  private Path server(LspClients.ClassFiles classFiles) throws Exception {
    var text =
        Proxy.newProxyInstance(
            getClass().getClassLoader(),
            new Class<?>[] {TextDocumentService.class},
            (proxy, method, args) -> {
              switch (method.getName()) {
                case "didOpen" ->
                    asked.add(
                        "didOpen "
                            + ((DidOpenTextDocumentParams) args[0]).getTextDocument().getUri());
                case "didChange" -> asked.add("didChange");
                case "didSave" -> asked.add("didSave");
                case "didClose" ->
                    asked.add(
                        "didClose "
                            + ((DidCloseTextDocumentParams) args[0]).getTextDocument().getUri());
                case "definition" -> {
                  asked.add(
                      "definition " + ((DefinitionParams) args[0]).getTextDocument().getUri());
                  return CompletableFuture.completedFuture(
                      Either.forLeft(List.of(new Location(answer, range(1, 20, 1, 26)))));
                }
                case "hover" -> {
                  asked.add("hover " + ((HoverParams) args[0]).getTextDocument().getUri());
                  return CompletableFuture.completedFuture(
                      new Hover(new MarkupContent("markdown", hoverText)));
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
    var caps = new ServerCapabilities();
    caps.setDefinitionProvider(true);
    clients.attach(root, "java", remote, caps, classFiles);
    var file = root.resolve("Main.java");
    Files.writeString(file, "class Main { String s; }\n");
    clients.open(root, file, "class Main { String s; }\n", 1);
    asked.clear();
    return file;
  }

  @Example
  void commandClickOnJavadocOpensTheLibrarySourceAtItsLine() throws Exception {
    var file = server();
    hoverText = "See Also:\n\n- [`java.lang.String`](" + STRING + "#2)";
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            clients);
    var base = Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN);
    var app =
        Headless.start(
                new Program<>(base.init(), Cmd.none(), base.view(), base.update()),
                Size.of(1200, 800),
                TextMeasurer.monospace(),
                Platform.MAC)
            .send(new Harness.ShowView(Harness.View.EDITOR))
            .send(new Pad.Open(file, true))
            .settle();
    app.send(new Code.Hovered(14, new Anchor(400, 100, 1200, 800))).settle();
    assertThat(shown).as("just showing the hover does not load a class").isEmpty();

    app.holdCommand().press("java.").release().settle(); // a fragment of the link
    var doc = app.state().doc().orElseThrow();
    assertThat(doc.name()).isEqualTo("String.java");
    assertThat(doc.readOnly()).isTrue();
    int start = SOURCE.indexOf("public");
    assertThat(app.state().found()).contains(new TextRange(start, start));
    assertThat(shown).containsExactly(STRING);

    app.key("ctrl-minus").settle();
    assertThat(app.state().doc().orElseThrow().name()).isEqualTo("Main.java");
  }

  @Example
  void aJdkClassBecomesAReadOnlyCopyWithItsSource() throws Exception {
    var main = server();
    answer = STRING;
    var places = clients.definition(main, new Lsp.Pos(0, 14));
    assertThat(places).hasSize(1);
    var at = places.getFirst();
    assertThat(Library.holds(at.file())).isTrue();
    assertThat(at.file().startsWith(home)).isTrue();
    assertThat(at.file().getFileName().toString()).isEqualTo("String.java");
    assertThat(Library.label(at.file())).isEqualTo("String.java \u2014 java.base");
    assertThat(Files.readString(at.file())).isEqualTo(SOURCE);
    assertThat(at.span().start()).isEqualTo(new Lsp.Pos(1, 20));
    assertThat(shown).containsExactly(STRING);
    clients.definition(main, new Lsp.Pos(0, 14));
    assertThat(shown).as("a copy that is there is not asked for again").hasSize(1);
  }

  @Example
  void laterQuestionsFromInsideTheCopyGoToTheServerWithTheOriginalAddress() throws Exception {
    var main = server();
    answer = STRING;
    var copy = clients.definition(main, new Lsp.Pos(0, 14)).getFirst().file();
    asked.clear();
    clients.open(root, copy, SOURCE, 2);
    assertThat(clients.hover(copy, new Lsp.Pos(1, 21))).contains("a String");
    clients.definition(copy, new Lsp.Pos(1, 21));
    clients.change(root, copy, Rope.of(SOURCE + " "), 3);
    clients.save(copy, 4);
    clients.close(copy, 5);
    assertThat(asked)
        .as("no didOpen, no didChange, no didClose for a place the server holds itself")
        .containsExactly("hover " + STRING, "definition " + STRING);
  }

  @Example
  void aServerThatCannotReadThePlaceIsAskedAboutTheCopyAsAFile() throws Exception {
    var main = server();
    answer = STRING;
    var copy = clients.definition(main, new Lsp.Pos(0, 14)).getFirst().file();
    clients.close();
    clients = new LspClients(List.of(), home); // another java server now, one that knows only files
    server(LspClients.ClassFiles.NONE);
    var asFile = copy.toUri().toString();
    answer = asFile;
    clients.open(root, copy, SOURCE, 2);
    var places = clients.definition(copy, new Lsp.Pos(1, 21));
    clients.close(copy, 3);
    assertThat(asked)
        .containsExactly("didOpen " + asFile, "definition " + asFile, "didClose " + asFile);
    assertThat(places)
        .as("a place in a copy is that copy, not a copy of it")
        .extracting(Lsp.Location::file)
        .containsExactly(copy);
  }

  @Example
  void aFileOfTheProjectStaysItself() throws Exception {
    var main = server();
    var other = root.resolve("Other.java");
    Files.writeString(other, "class Other {}\n");
    answer = other.toUri().toString();
    assertThat(clients.definition(main, new Lsp.Pos(0, 14)).getFirst().file()).isEqualTo(other);
    assertThat(shown).isEmpty();
  }

  @Example
  void aFileOutsideTheProjectBecomesACopyOfIt() throws Exception {
    var main = server();
    var outside =
        Files.createTempDirectory("registry").toRealPath().resolve("serde-1.0").resolve("Lib.java");
    Files.createDirectories(outside.getParent());
    Files.writeString(outside, "pub trait Serialize {}\n");
    answer = outside.toUri().toString();
    var at = clients.definition(main, new Lsp.Pos(0, 14)).getFirst();
    assertThat(Library.holds(at.file())).isTrue();
    assertThat(Files.readString(at.file())).isEqualTo("pub trait Serialize {}\n");
    assertThat(Library.label(at.file())).isEqualTo("Lib.java \u2014 serde-1.0");
    asked.clear();
    clients.open(root, at.file(), "pub trait Serialize {}\n", 2);
    clients.hover(at.file(), new Lsp.Pos(0, 12));
    assertThat(asked).containsExactly("hover " + outside.toUri());
  }

  @Example
  void aFileOfTheProjectSpelledThroughALinkStaysItself() throws Exception {
    var main = server();
    var link = Files.createTempDirectory("link").resolve("project");
    Files.createSymbolicLink(link, root);
    var other = root.resolve("Linked.java");
    Files.writeString(other, "class Linked {}\n");
    answer = link.resolve("Linked.java").toUri().toString();
    assertThat(clients.definition(main, new Lsp.Pos(0, 14)).getFirst().file().toString())
        .doesNotContain(".lotuspad");
  }

  @Example
  void aPlaceTheServerCannotShowIsAnErrorTheCallerCanSay() throws Exception {
    var main = server();
    answer = "jdt://contents/broken/p/Gone.class?=x";
    assertThatThrownBy(() -> clients.definition(main, new Lsp.Pos(0, 14)))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("no source for");
  }

  @Example
  void anAddressThatIsNotEvenAUriIsAnErrorNotACrash() throws Exception {
    var main = server();
    answer = "file://%zz bad";
    assertThatThrownBy(() -> clients.definition(main, new Lsp.Pos(0, 14)))
        .isInstanceOf(IOException.class);
  }

  @Example
  void problemsReportedForAPlaceThatIsNotAFileAreIgnored() throws Exception {
    server();
    var params = new PublishDiagnosticsParams(STRING, List.of());
    clients.client().publishDiagnostics(params); // must not throw
  }

  @Property(tries = 60)
  void classFileContentsSupportIsAlwaysOnAndTheUsersOptionsStay(
      @ForAll("settings") Optional<String> user) {
    var merged = JsonParser.parseString(LspClients.withClassFileContents(user)).getAsJsonObject();
    assertThat(
            merged
                .getAsJsonObject("extendedClientCapabilities")
                .get("classFileContentsSupport")
                .getAsBoolean())
        .isTrue();
    user.ifPresent(u ->
        JsonParser.parseString(u)
            .getAsJsonObject()
            .entrySet()
            .forEach(e -> {
              if (!e.getKey().equals("extendedClientCapabilities")) {
                assertThat(merged.get(e.getKey())).isEqualTo(e.getValue());
              }
            }));
  }

  @Provide
  Arbitrary<Optional<String>> settings() {
    return Arbitraries.of(
        Optional.<String>empty(),
        Optional.of("{}"),
        Optional.of("{\"bundles\":[\"a.jar\"]}"),
        Optional.of(
            "{\"extendedClientCapabilities\":{\"progressReportProvider\":true},\"settings\":{\"java\":{}}}"),
        Optional.of("{\"extendedClientCapabilities\":{\"classFileContentsSupport\":false}}"),
        Optional.of("{\"extendedClientCapabilities\":7}"));
  }

  @Example
  void theUsersOtherCapabilitiesAreKept() {
    var merged =
        JsonParser.parseString(
                LspClients.withClassFileContents(
                    Optional.of(
                        "{\"extendedClientCapabilities\":{\"progressReportProvider\":true}}")))
            .getAsJsonObject();
    assertThat(
            merged
                .getAsJsonObject("extendedClientCapabilities")
                .get("progressReportProvider")
                .getAsBoolean())
        .isTrue();
  }

  @Example
  void optionsThatAreNotAnObjectAreRefused() {
    assertThatThrownBy(() -> LspClients.withClassFileContents(Optional.of("[1]")))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
