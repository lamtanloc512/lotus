package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Pictures to look at: the outline page beside a file, the bar above the editor with its two menus,
 * and a tab dragged over the right edge of the editor (drag to split). {@code main(dir)} writes
 * them as PNG.
 */
final class OutlineShots {

  private OutlineShots() {}

  private static final String MAIN =
      """
      package app;

      class Greeter {
          private final String name;

          Greeter(String name) {
              this.name = name;
          }

          String hello() {
              return "Hello, " + name;
          }

          static void main(String[] args) {
              System.out.println(new Greeter("you").hello());
          }
      }
      """;

  /** A server that answers the outline of Greeter.java. */
  private record Port(Path file) implements LanguagePort {
    private Lsp.Symbol symbol(
        String name, Lsp.SymbolKind kind, int line, int from, int depth, int last) {
      return new Lsp.Symbol(
          name,
          kind,
          "",
          new Lsp.Location(
              file, new Lsp.Span(new Lsp.Pos(line, from), new Lsp.Pos(line, from + name.length()))),
          depth,
          new Lsp.Span(new Lsp.Pos(line, 0), new Lsp.Pos(last, 5)));
    }

    @Override
    public Optional<String> language(Path f) {
      return f.toString().endsWith(".java") ? Optional.of("java") : Optional.empty();
    }

    @Override
    public void open(Path root, Path f, String text, long seq) {}

    @Override
    public void change(Path root, Path f, lotus.api.Rope text, long seq) {}

    @Override
    public void save(Path f, long seq) {}

    @Override
    public void close(Path f, long seq) {}

    @Override
    public List<Lsp.Completion> complete(Path f, Lsp.Pos at) {
      return List.of();
    }

    @Override
    public Optional<String> hover(Path f, Lsp.Pos at) {
      return Optional.empty();
    }

    @Override
    public List<Lsp.Location> definition(Path f, Lsp.Pos at) {
      return List.of();
    }

    @Override
    public List<Lsp.Edit> format(Path f, int tabSize, boolean spaces) {
      return List.of();
    }

    @Override
    public List<Lsp.Symbol> documentSymbols(Path f) {
      return List.of(
          symbol("Greeter", Lsp.SymbolKind.CLASS, 2, 6, 0, 16),
          symbol("name", Lsp.SymbolKind.FIELD, 3, 25, 1, 3),
          symbol("Greeter(String)", Lsp.SymbolKind.CONSTRUCTOR, 5, 4, 1, 7),
          symbol("hello()", Lsp.SymbolKind.FUNCTION, 9, 11, 1, 11),
          symbol("main(String[])", Lsp.SymbolKind.FUNCTION, 13, 16, 1, 15));
    }

    @Override
    public boolean running() {
      return true;
    }

    @Override
    public void events(Consumer<Lsp.Event> emit) {}
  }

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/outline-shots");
    Files.createDirectories(out);
    var root = Files.createTempDirectory("outline-shots").toRealPath();
    var file = root.resolve("Greeter.java");
    Files.writeString(file, MAIN);
    Files.writeString(root.resolve("notes.txt"), "alpha\nbeta\n");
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
                new Port(file));
        var app =
            Headless.start(
                    Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
                    Size.of(1200, 760),
                    text,
                    Platform.MAC,
                    true)
                .send(new Harness.ShowView(Harness.View.EDITOR))
                .settle();
        app.send(new Pad.Open(file, true))
            .send(new Pad.Open(root.resolve("notes.txt"), true))
            .settle();
        app.send(new Pad.Show(0)).settle();
        app.send(new Outline.Show()).settle().advance(Outline.REST).settle();
        app.send(new Code.GoTo(file, new Lsp.Span(new Lsp.Pos(10, 8), new Lsp.Pos(10, 8))))
            .settle();
        write(out, "outline" + suffix, app, text, theme);
        app.send(new Outline.Show()).send(new Pad.ToggleSidebar()).settle();
        write(out, "toolbar" + suffix, app, text, theme);
        click(app, "Selection Menu");
        write(out, "toolbar-selection" + suffix, app, text, theme);
        app.key("escape").settle();
        click(app, "Editor Controls");
        write(out, "toolbar-controls" + suffix, app, text, theme);
        app.key("escape").send(new Pad.ToggleSidebar()).settle();
        int leaf = app.state().panes().focusedLeaf().id();
        int notes = app.state().docs().get(1).id();
        app.send(
                new Panes.DragTab(
                    leaf,
                    notes,
                    new lotus.api.Drag(
                        lotus.api.Drag.Phase.MOVE,
                        0,
                        0,
                        980,
                        420,
                        lotus.api.Drag.Room.NONE,
                        List.of(Panes.zoneKey(leaf, Panes.Zone.RIGHT)))))
            .settle();
        write(out, "drag-to-split" + suffix, app, text, theme);
        app.send(
                new Panes.DragTab(
                    leaf,
                    notes,
                    new lotus.api.Drag(
                        lotus.api.Drag.Phase.END,
                        0,
                        0,
                        980,
                        420,
                        lotus.api.Drag.Room.NONE,
                        List.of(Panes.zoneKey(leaf, Panes.Zone.RIGHT)))))
            .settle();
        write(out, "split" + suffix, app, text, theme);
        // Greeter.java dragged from the left pane onto the right pane's tab strip, after notes.txt
        int greeter = app.state().docs().get(0).id();
        int left = app.state().panes().leaves().get(0).id();
        int right = app.state().panes().leaves().get(1).id();
        app.send(
                new Panes.DragTab(
                    left,
                    greeter,
                    new lotus.api.Drag(
                        lotus.api.Drag.Phase.MOVE,
                        0,
                        0,
                        760,
                        50,
                        lotus.api.Drag.Room.NONE,
                        List.of("pane-" + right))))
            .settle();
        write(out, "drag-to-strip" + suffix, app, text, theme);
      }
    }
  }

  private static void click(Headless<Pad.Model, Pad.Msg> app, String tip) {
    var button = tipped(lotus.core.Scrolling.copy(app.overlay().placed()).root(), tip);
    var at = button.bounds().center();
    app.click(at.x(), at.y()).settle();
  }

  private static lotus.core.LayoutBox<?> tipped(lotus.core.LayoutBox<?> box, String tip) {
    if (box.content() instanceof lotus.api.Node.Box<?> node
        && node.style().tooltip().filter(tip::equals).isPresent()) {
      return box;
    }
    for (var child : box.children()) {
      var found = tipped(child, tip);
      if (found != null) {
        return found;
      }
    }
    return null;
  }

  private static void write(
      Path dir, String name, Headless<Pad.Model, Pad.Msg> app, SkiaText text, Theme theme)
      throws IOException {
    var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
    Files.write(dir.resolve(name + ".png"), Snapshot.png(app.overlay(), text, options));
    System.out.println("wrote " + dir.resolve(name + ".png"));
  }
}
