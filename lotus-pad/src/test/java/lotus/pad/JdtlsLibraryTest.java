package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeoutException;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.lsp.HttpTransport;
import lotus.pad.lsp.LanguagePort;
import lotus.pad.lsp.Library;
import lotus.pad.lsp.Lsp;
import lotus.pad.lsp.LspClients;
import lotus.pad.lsp.ManagedServers;
import lotus.pad.lsp.ServerSources;
import lotus.pad.markdown.Markdown;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The real jdtls, when it is installed: Go to Definition on {@code String} and on a method of it
 * opens the JDK's own source as a read-only copy, and a name inside that copy leads on to another
 * class. Slow (it starts a Java server and waits for it to index); skipped without jdtls, or with
 * {@code -Dlotus.skipRealServers=true}.
 */
@Tag("real-server")
class JdtlsLibraryTest {

  private static final String MAIN =
      """
      public class Main {
          String name = "lotus";
          int size() {
              return name.toString().length();
          }
      }
      """;

  /**
   * The position of the {@code n}th ({@code 0}-based) {@code word} in {@code text}, at its first
   * letter.
   */
  private static Lsp.Pos at(String text, String word, int n) {
    int from = -1;
    for (int i = 0; i <= n; i++) {
      from = text.indexOf(word, from + 1);
    }
    return Lsp.pos(text, from);
  }

  @Test
  void definitionOfStringAndItsMethodsOpensTheJdksSource() throws Exception {
    assumeTrue(!Boolean.getBoolean("lotus.skipRealServers"), "real servers are skipped");
    var spec = LspClients.spec(Path.of("Main.java")).orElseThrow();
    var home = Files.createTempDirectory("jdtls-home").toRealPath();
    var clients = new LspClients(LspClients.searchPath(), home, usersManagedServers());
    assumeTrue(clients.command(spec).isPresent(), "jdtls is not installed");
    var folder = Files.createTempDirectory("jdtls-project").toRealPath();
    var root = folder;
    var main = root.resolve("Main.java");
    Files.writeString(main, MAIN);
    try {
      clients.open(root, main, MAIN, 1);
      var string = awaitDefinition(clients, main, at(MAIN, "String", 0));
      var copy = string.file();
      assertThat(Library.holds(copy)).as(string.toString()).isTrue();
      assertThat(Library.label(copy)).isEqualTo("String.java \u2014 java.base");
      var source = Files.readString(copy);
      assertThat(source).contains("class String");
      assertThat(lineOf(source, string.span())).contains("String");

      var method = awaitDefinition(clients, main, at(MAIN, "toString", 0));
      assertThat(method.file()).as("the same class, the same copy").isEqualTo(copy);
      assertThat(lineOf(source, method.span())).contains("toString");

      var docs = clients.hover(main, at(MAIN, "String", 0)).orElseThrow();
      var address =
          Markdown.read(docs).stream()
              .filter(Markdown.Item.class::isInstance)
              .map(Markdown.Item.class::cast)
              .flatMap(item -> item.spans().stream())
              .filter(span ->
                  span instanceof Markdown.Text text
                      && text.text().contains("java.lang.Object.toString"))
              .map(Markdown.Text.class::cast)
              .flatMap(text -> text.link().stream())
              .findFirst()
              .orElseThrow(() -> new AssertionError("Missing Object.toString link in " + docs));
      var target = URI.create(address);
      assertThat(target.getScheme()).isEqualTo("jdt");
      var object =
          clients.librarySource(main, target.getScheme() + ":" + target.getRawSchemeSpecificPart());
      assertThat(Library.label(object)).isEqualTo("Object.java \u2014 java.base");
      int line = Integer.parseInt(target.getFragment());
      assertThat(Files.readString(object).lines().skip(line - 1L).findFirst())
          .hasValueSatisfying(text -> assertThat(text).contains("toString"));

      clients.open(root, copy, source, 2);
      var inside = clients.definition(copy, at(source, "CharSequence", 0));
      assertThat(inside).isNotEmpty();
      var next = inside.getFirst().file();
      assertThat(Library.label(next)).isEqualTo("CharSequence.java \u2014 java.base");
      assertThat(Files.readString(next)).contains("interface CharSequence");
      assertThat(clients.hover(copy, at(source, "CharSequence", 0))).isPresent();
      clients.close(copy, 3);
    } finally {
      clients.close();
      scrub(home, folder);
    }
  }

  /**
   * The whole path through Lotuspad, headless: Go to Definition on {@code String} shows a locked
   * tab with the JDK's source.
   */
  @Test
  void goToDefinitionInLotuspadShowsAReadOnlyTabAndGoBackReturns() throws Exception {
    assumeTrue(!Boolean.getBoolean("lotus.skipRealServers"), "real servers are skipped");
    var spec = LspClients.spec(Path.of("Main.java")).orElseThrow();
    var home = Files.createTempDirectory("jdtls-home").toRealPath();
    var clients = new LspClients(LspClients.searchPath(), home, usersManagedServers());
    assumeTrue(clients.command(spec).isPresent(), "jdtls is not installed");
    var folder = Files.createTempDirectory("jdtls-project").toRealPath();
    var root = folder;
    Files.writeString(root.resolve("Main.java"), MAIN);
    var quiet =
        (LanguagePort)
            Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {LanguagePort.class},
                (proxy, method, args) -> {
                  if (method.getName().equals("events")) {
                    return null; // headless commands run inline: a stream that never ends would
                    // never return
                  }
                  try {
                    return method.invoke(clients, args);
                  } catch (InvocationTargetException e) {
                    throw e.getCause();
                  }
                });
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
            quiet);
    try {
      var app =
          Headless.start(
                  Lotuspad.program(
                      root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                  Size.of(1200, 800),
                  TextMeasurer.monospace(),
                  Platform.MAC)
              .send(new Harness.ShowView(Harness.View.EDITOR))
              .settle()
              .doubleClick("Main.java")
              .settle();
      var index = MAIN.indexOf("String");
      app.send(new Pad.Caret(new Position(2, 5, index, 0, index))).settle();
      long until = System.nanoTime() + Duration.ofMinutes(2).toNanos();
      while (!app.state().doc().orElseThrow().name().equals("String.java")
          && System.nanoTime() < until) {
        app.send(new Code.Define()).settle();
        Thread.sleep(1500);
      }
      var d = app.state().doc().orElseThrow();
      assertThat(d.name()).isEqualTo("String.java");
      assertThat(d.readOnly()).isTrue();
      assertThat(d.title()).isEqualTo("String.java \u2014 java.base");
      assertThat(d.text().toString()).contains("class String");
      app.key("cmd-down").type("x").frame().settle();
      assertThat(d.text().toString()).doesNotEndWith("x");
      assertThat(app.state().doc().orElseThrow().text()).isEqualTo(d.text());
      app.key("ctrl-minus").settle();
      assertThat(app.state().doc().orElseThrow().name()).isEqualTo("Main.java");
    } finally {
      clients.close();
      scrub(home, folder);
    }
  }

  /**
   * Deletes what the test made; jdtls may still be writing its index as it exits, so a file that
   * resists is left.
   */
  private static void scrub(Path... dirs) {
    for (var dir : dirs) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      } catch (IOException | UncheckedIOException e) {
        // a temporary folder: the system cleans it up
      }
    }
  }

  /**
   * The servers Lotuspad fetched into the user's own home: the run keeps its settings and the
   * library's copies in a temporary home, but starts the jdtls the user has.
   */
  private static ManagedServers usersManagedServers() {
    return new ManagedServers(
        Path.of(System.getProperty("user.home")),
        new HttpTransport(),
        ManagedServers.Runner.system(),
        ServerSources.Target.current(),
        ManagedServers.ownJava());
  }

  private static String lineOf(String source, Lsp.Span span) {
    return source.lines().skip(span.start().line()).findFirst().orElse("");
  }

  /**
   * jdtls answers {@code definition} only once its project is built: asks again for up to two
   * minutes.
   */
  private static Lsp.Location awaitDefinition(LspClients clients, Path file, Lsp.Pos at)
      throws Exception {
    long until = System.nanoTime() + Duration.ofMinutes(2).toNanos();
    List<Lsp.Location> found = List.of();
    while (System.nanoTime() < until) {
      try {
        found = clients.definition(file, at);
      } catch (TimeoutException e) {
        found = List.of();
      }
      if (!found.isEmpty()) {
        return found.getFirst();
      }
      Thread.sleep(1500);
    }
    throw new AssertionError("jdtls gave no definition in two minutes");
  }
}
