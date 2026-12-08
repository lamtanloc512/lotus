package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.api.Anchor;
import lotus.api.Platform;
import lotus.api.Rope;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.lsp.LanguagePort;
import lotus.pad.lsp.Lsp;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Import paths with the command key held: the whole path underlined at once, a click following its
 * definition, and the server's document link when there is none (ADR 0098).
 */
class ImportLinksTest {

  private static final String MAIN =
      """
      package main

      import (
      \t"fmt"
      \t"github.com/micro-editor/micro/v2/internal/util"
      )

      func main() { fmt.Println(util.Version) }
      """;

  private Path root;
  private Path lib;

  @BeforeTry
  void folders() throws IOException {
    root = Files.createTempDirectory("imports-root").toRealPath();
    lib = Files.createTempDirectory("imports-lib").toRealPath();
    Files.writeString(root.resolve("main.go"), MAIN);
    Files.writeString(lib.resolve("util.go"), "package util\n\nconst Version = \"2\"\n");
  }

  @AfterTry
  void clean() throws IOException {
    for (var dir : List.of(root, lib)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /** A Go server that defines {@code util}'s path in the library and links {@code fmt} only. */
  final class Port implements LanguagePort {
    final List<String> log = Collections.synchronizedList(new ArrayList<>());

    @Override
    public Optional<String> language(Path file) {
      return file.toString().endsWith(".go") ? Optional.of("go") : Optional.empty();
    }

    @Override
    public void open(Path r, Path file, String text, long seq) {}

    @Override
    public void change(Path r, Path file, Rope text, long seq) {}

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
      log.add("definition " + at.line());
      var start = new Lsp.Pos(0, 8);
      return at.line() == 4
          ? List.of(new Lsp.Location(lib.resolve("util.go"), new Lsp.Span(start, start)))
          : List.of();
    }

    @Override
    public List<Lsp.DocLink> links(Path file) {
      log.add("links");
      return List.of(
          new Lsp.DocLink(
              new Lsp.Span(new Lsp.Pos(3, 2), new Lsp.Pos(3, 5)), "https://pkg.go.dev/fmt"));
    }

    @Override
    public List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) {
      return List.of();
    }

    @Override
    public void events(Consumer<Lsp.Event> emit) {}
  }

  private final List<String> browsed = Collections.synchronizedList(new ArrayList<>());

  private Headless<Pad.Model, Pad.Msg> pad(Port port) {
    Pad.Shell shell =
        new Pad.Shell() {
          @Override
          public void reveal(Path file) {}

          @Override
          public void trash(Path file) {}

          @Override
          public void copy(String text) {}

          @Override
          public void browse(String uri) {
            browsed.add(uri);
          }
        };
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            shell,
            List::of,
            port);
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1200, 800),
                TextMeasurer.monospace(),
                Platform.MAC)
            .send(new Harness.ShowView(Harness.View.EDITOR))
            .settle();
    return app.send(new Pad.Open(root.resolve("main.go"), true)).settle();
  }

  private static final String UTIL = "github.com/micro-editor/micro/v2/internal/util";

  @Example
  void holdingTheKeyOverAnImportUnderlinesTheWholePathWithoutAsking() {
    var port = new Port();
    var app = pad(port);
    app.send(new Code.LinkOver(MAIN.indexOf("micro/v2"), new Anchor(0, 0, 0, 0))).settle();
    var shown = app.state().code().links().shown().orElseThrow();
    assertThat(MAIN.substring(shown.range().start(), shown.range().end())).isEqualTo(UTIL);
    assertThat(port.log).isEmpty();
  }

  @Example
  void aClickOnAnImportGoesToItsDefinition() {
    var port = new Port();
    var app = pad(port);
    app.send(new Code.CommandClicked(MAIN.indexOf("internal"), new Anchor(0, 0, 0, 0))).settle();
    assertThat(port.log).containsExactly("definition 4");
    assertThat(app.state().doc().flatMap(Pad.Doc::path)).contains(lib.resolve("util.go"));
    assertThat(browsed).isEmpty();
  }

  @Example
  void withoutADefinitionTheServersLinkIsFollowed() {
    var port = new Port();
    var app = pad(port);
    app.send(new Code.CommandClicked(MAIN.indexOf("fmt\""), new Anchor(0, 0, 0, 0))).settle();
    assertThat(port.log).containsExactly("definition 3", "links");
    assertThat(browsed).containsExactly("https://pkg.go.dev/fmt");
  }

  @Example
  void aStringThatIsNoImportIsNoLink() {
    var port = new Port();
    var app = pad(port);
    app.send(new Code.LinkOver(MAIN.indexOf("Println"), new Anchor(0, 0, 0, 0))).settle();
    assertThat(app.state().code().links().shown()).isEmpty();
  }
}
