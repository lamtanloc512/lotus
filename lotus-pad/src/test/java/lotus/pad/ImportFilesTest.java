package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
 * A command-click on a relative module path a server links to a path without its ending: the file
 * it means is opened, and a path with nothing on the disk (built output not built yet) is said so,
 * not shown as a failure.
 */
class ImportFilesTest {

  private static final String INDEX =
      """
      import useWatermark from '../../lib/_hooks/useWatermark';
      import util from './util';
      import parts from './parts';

      export default useWatermark;
      """;

  private Path root;
  private Path hooks;

  @BeforeTry
  void folders() throws IOException {
    root = Files.createTempDirectory("import-files").toRealPath();
    hooks = Files.createDirectories(root.resolve("hooks/useWatermark"));
    Files.writeString(hooks.resolve("index.ts"), INDEX);
    Files.writeString(hooks.resolve("util.ts"), "export default 1;\n");
    Files.createDirectories(hooks.resolve("parts"));
    Files.writeString(hooks.resolve("parts/index.tsx"), "export default 2;\n");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  /** A TypeScript server that defines nothing and links each path as it is written. */
  final class Port implements LanguagePort {
    @Override
    public Optional<String> language(Path file) {
      return file.toString().endsWith(".ts") ? Optional.of("typescript") : Optional.empty();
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
      return List.of();
    }

    @Override
    public List<Lsp.DocLink> links(Path file) {
      return List.of(
          link(0, "../../lib/_hooks/useWatermark"), link(1, "./util"), link(2, "./parts"));
    }

    private Lsp.DocLink link(int line, String path) {
      var text = INDEX.lines().toList().get(line);
      int start = text.indexOf(path);
      return new Lsp.DocLink(
          new Lsp.Span(new Lsp.Pos(line, start), new Lsp.Pos(line, start + path.length())),
          hooks.resolve(path).normalize().toUri().toString());
    }

    @Override
    public List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) {
      return List.of();
    }

    @Override
    public void events(Consumer<Lsp.Event> emit) {}
  }

  private Headless<Pad.Model, Pad.Msg> pad() {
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
            new Port());
    return Headless.start(
            Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1200, 800),
            TextMeasurer.monospace(),
            Platform.MAC)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .settle()
        .send(new Pad.Open(hooks.resolve("index.ts"), true))
        .settle();
  }

  private static Path shownFile(Headless<Pad.Model, Pad.Msg> app) {
    return app.state().doc().flatMap(Pad.Doc::path).orElseThrow();
  }

  @Example
  void aPathWithoutItsEndingOpensTheFileItMeans() {
    var app = pad();
    app.send(new Code.CommandClicked(INDEX.indexOf("/util") + 1, new Anchor(0, 0, 0, 0))).settle();
    assertThat(shownFile(app)).isEqualTo(hooks.resolve("util.ts"));
  }

  @Example
  void aFolderOpensItsIndexFile() {
    var app = pad();
    app.send(new Code.CommandClicked(INDEX.indexOf("parts'"), new Anchor(0, 0, 0, 0))).settle();
    assertThat(shownFile(app)).isEqualTo(hooks.resolve("parts/index.tsx"));
  }

  @Example
  void aPathWithNothingOnTheDiskIsSaidSoAndNoFailure() {
    var app = pad();
    app.send(new Code.CommandClicked(INDEX.indexOf("_hooks"), new Anchor(0, 0, 0, 0))).settle();
    assertThat(shownFile(app)).isEqualTo(hooks.resolve("index.ts"));
    assertThat(app.dump())
        .contains("Nothing at lib/_hooks/useWatermark")
        .doesNotContain("Could not open");
  }
}
