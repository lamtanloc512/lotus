package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.lsp.LanguagePort;
import lotus.pad.lsp.Lsp;
import lotus.pad.lsp.Snippet;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Pictures to look at: the completion list of a Java file with the chosen item's documentation
 * beside it, as a server gives it when the item is resolved. {@code main(dir)} writes them as PNG.
 */
final class CompletionShots {

  private CompletionShots() {}

  private static final String MAIN =
      """
      package app;

      class Names {
          static void main(String[] args) {
              var names = new Arr
          }
      }
      """;

  /**
   * A server that lists three classes and resolves them with a detail and Javadoc, as jdtls does.
   */
  static final class Port implements LanguagePort {
    @Override
    public Optional<String> language(Path file) {
      return Optional.of("java");
    }

    @Override
    public void open(Path root, Path file, String text, long seq) {}

    @Override
    public void change(Path root, Path file, Rope text, long seq) {}

    @Override
    public void save(Path file, long seq) {}

    @Override
    public void close(Path file, long seq) {}

    @Override
    public List<Lsp.Completion> complete(Path file, Lsp.Pos at) {
      return List.of(
          item("ArrayList", "java.util", 1),
          item("ArrayDeque", "java.util", 2),
          item("Arrays", "java.util", 3),
          item("ArrayIndexOutOfBoundsException", "java.lang", 4));
    }

    private static Lsp.Completion item(String name, String pkg, long ref) {
      return new Lsp.Completion(
          name, pkg, name, Lsp.Kind.CLASS, Optional.empty(), "" + ref, List.of(), "", ref);
    }

    @Override
    public Lsp.Completion resolve(Path file, Lsp.Completion c) {
      var doc =
          "Resizable-array implementation of the `List` interface. Implements all optional list "
              + "operations, and permits all elements, including `null`.\n\n"
              + "* **Type Parameters:**\n  * `<E>` the type of elements in this list\n\n"
              + "* **Since:** 1.2";
      var importing =
          new Lsp.Edit(
              new Lsp.Span(new Lsp.Pos(1, 0), new Lsp.Pos(1, 0)),
              "\nimport " + c.detail() + "." + c.label() + ";\n");
      return Lsp.resolved(
          c,
          new Lsp.Completion(
              c.label(),
              c.detail() + "." + c.label() + "<E>",
              c.insert(),
              c.kind(),
              Optional.empty(),
              c.sort(),
              List.of(importing),
              doc,
              0));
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
    public List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) {
      return List.of();
    }

    @Override
    public void events(Consumer<Lsp.Event> emit) {}
  }

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/completion-shots");
    Files.createDirectories(out);
    var root = Files.createTempDirectory("completion-shots").toRealPath();
    var file = root.resolve("Names.java");
    Files.writeString(file, MAIN);
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      var suffix = theme.darkMode() ? "-dark" : "";
      try (var text = SkiaText.of(theme.fonts().sans())) {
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
        var app =
            Headless.start(
                    Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
                    Size.of(1100, 640),
                    text,
                    Platform.MAC,
                    true)
                .send(new Harness.ShowView(Harness.View.EDITOR))
                .settle();
        app.send(new Pad.Open(file, true)).settle();
        app.send(new Code.GoTo(file, new Lsp.Span(new Lsp.Pos(4, 27), new Lsp.Pos(4, 27))))
            .settle();
        app.send(new Code.Complete()).settle();
        write(out, "completion-doc" + suffix, app, text, theme);
        app.send(new Code.Accept()).settle();
        write(out, "completion-accepted" + suffix, app, text, theme);
        var doc = app.state().doc().orElseThrow();
        int end = doc.text().toString().indexOf("ArrayList\n") + "ArrayList".length();
        var read = Snippet.parse("(${1:initialCapacity})$0;");
        var call =
            new Lsp.Completion(
                "ArrayList(int initialCapacity)",
                "",
                read.text(),
                Lsp.Kind.METHOD,
                Optional.empty(),
                "a",
                List.of(),
                "",
                0,
                read.stops());
        app.send(new Code.Completed(doc.id(), end, Result.ok(List.of(call)))).settle();
        app.send(new Code.Accept()).settle();
        write(out, "snippet-first-place" + suffix, app, text, theme);
      }
    }
  }

  private static void write(
      Path dir, String name, Headless<Pad.Model, Pad.Msg> app, SkiaText text, Theme theme)
      throws IOException {
    var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
    Files.write(dir.resolve(name + ".png"), Snapshot.png(app.overlay(), text, options));
    System.out.println("wrote " + dir.resolve(name + ".png"));
  }
}
