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
import lotus.api.FoldRanges;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.core.Headless;
import lotus.core.Interaction;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.MenuEntry;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.commands.Command;
import lotus.pad.lsp.LanguagePort;
import lotus.pad.lsp.Lsp;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Folding ranges and Expand Selection from a language server in Lotuspad's editor, headless, with a
 * scripted server (ADR 0120).
 */
class StructureTest {

  private static final String MAIN =
      "def greet(name):\n    if name:\n        return name\n    return \"x\"\n\ngreet(\"x\")\n";

  private static final String EXPAND = "mod-ctrl-shift-right";
  private static final String SHRINK = "mod-ctrl-shift-left";

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("structure").toRealPath();
    Files.writeString(root.resolve("main.py"), MAIN);
    Files.writeString(root.resolve("notes.txt"), "plain words\n");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  /** Serves Python: folding ranges and selection ranges, logging each question. */
  static final class Scripted implements LanguagePort {
    final List<String> log = Collections.synchronizedList(new ArrayList<>());
    volatile List<Lsp.Folding> folds = List.of(new Lsp.Folding(0, 3), new Lsp.Folding(4, 5));

    @Override
    public Optional<String> language(Path file) {
      return file.toString().endsWith(".py") ? Optional.of("python") : Optional.empty();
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
    public List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) {
      return List.of();
    }

    @Override
    public List<Lsp.Folding> foldingRanges(Path file) {
      log.add("folds " + file.getFileName());
      return folds;
    }

    @Override
    public List<List<Lsp.Span>> selectionRanges(Path file, List<Lsp.Pos> at) {
      var b = new StringBuilder("selection " + file.getFileName());
      for (var p : at) {
        b.append(' ').append(p.line()).append(':').append(p.character());
      }
      log.add(b.toString());
      return List.of(
          List.of(span(0, 10, 0, 14), span(0, 9, 0, 15), span(0, 0, 0, 16), span(0, 0, 3, 14)));
    }

    private static Lsp.Span span(int l1, int c1, int l2, int c2) {
      return new Lsp.Span(new Lsp.Pos(l1, c1), new Lsp.Pos(l2, c2));
    }

    @Override
    public boolean running() {
      return true;
    }

    @Override
    public void events(Consumer<Lsp.Event> emit) {}
  }

  private Headless<Pad.Model, Pad.Msg> pad(Scripted port) {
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
            port);
    return Headless.start(
            Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1200, 800),
            TextMeasurer.monospace(),
            Platform.MAC)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .settle();
  }

  private static Headless<Pad.Model, Pad.Msg> rest(Headless<Pad.Model, Pad.Msg> app) {
    return app.settle().advance(Decor.REST).settle();
  }

  private static List<Interaction.FoldMark> marks(Headless<Pad.Model, Pad.Msg> app) {
    var out = new ArrayList<Interaction.FoldMark>();
    for (var row : app.overlay().editors().values().iterator().next().rows()) {
      out.add(row.fold());
    }
    return out;
  }

  private static Decor.Entry entry(Headless<Pad.Model, Pad.Msg> app) {
    return Decor.state(app.state()).of(app.state().doc().orElseThrow().id()).orElseThrow();
  }

  private static String selected(Headless<Pad.Model, Pad.Msg> app) {
    var d = app.state().doc().orElseThrow();
    return d.text().toString().substring(d.caret().start(), d.caret().end());
  }

  @Example
  void theServersFoldingRangesReplaceIndentationOnceItAnswers() {
    var port = new Scripted();
    var app = pad(port).doubleClick("main.py").settle().frame();
    assertThat(marks(app).get(1)).as("by indentation").isEqualTo(Interaction.FoldMark.OPEN);
    rest(app).frame();
    assertThat(port.log).contains("folds main.py");
    assertThat(app.dump()).contains("foldRanges=2");
    var marks = marks(app);
    assertThat(marks.get(0)).isEqualTo(Interaction.FoldMark.OPEN);
    assertThat(marks.get(1)).isEqualTo(Interaction.FoldMark.NONE);
    assertThat(marks.get(4)).isEqualTo(Interaction.FoldMark.OPEN);
  }

  @Example
  void aServerWithNoRangesLeavesIndentationFolds() {
    var port = new Scripted();
    port.folds = List.of();
    var app = rest(pad(port).doubleClick("main.py").settle()).frame();
    assertThat(port.log).contains("folds main.py");
    assertThat(app.dump()).doesNotContain("foldRanges=");
    assertThat(marks(app).get(1)).isEqualTo(Interaction.FoldMark.OPEN);
  }

  @Example
  void anEditMovesTheRangesUntilTheNextAnswerAndAStaleAnswerIsDropped() {
    var port = new Scripted();
    var app = rest(pad(port).doubleClick("main.py").settle());
    var asked = entry(app).text();
    app.key("enter").settle(); // a line above everything
    var moved = entry(app);
    assertThat(moved.fresh()).isFalse();
    assertThat(moved.folds().all())
        .containsExactly(new FoldRanges.Range(1, 4), new FoldRanges.Range(5, 6));
    var doc = app.state().doc().orElseThrow().id();
    app.send(
            new Decor.Answered(
                doc,
                asked,
                Result.ok(new Decor.Answer(List.of(), List.of(), List.of(new Lsp.Folding(0, 1))))))
        .settle();
    assertThat(entry(app).folds()).isEqualTo(moved.folds());
    port.folds = List.of(new Lsp.Folding(1, 4));
    rest(app);
    assertThat(entry(app).fresh()).isTrue();
    assertThat(entry(app).folds().all()).containsExactly(new FoldRanges.Range(1, 4));
  }

  @Example
  void expandAsksTheServerOnceThenClimbsItsRangesAndShrinkWalksBack() {
    var port = new Scripted();
    var app = rest(pad(port).doubleClick("main.py").settle());
    for (int i = 0; i < 11; i++) {
      app.key("right");
    }
    app.settle();
    app.key(EXPAND).settle().frame();
    assertThat(port.log).containsOnlyOnce("selection main.py 0:11");
    assertThat(selected(app)).isEqualTo("name");
    app.key(EXPAND).settle().frame();
    assertThat(selected(app)).isEqualTo("(name)");
    app.key(EXPAND).settle().frame();
    assertThat(selected(app)).isEqualTo("def greet(name):");
    assertThat(port.log.stream().filter(l -> l.startsWith("selection"))).hasSize(1);
    app.key(SHRINK).key(SHRINK).key(SHRINK).settle().frame();
    assertThat(app.state().doc().orElseThrow().caret().index()).isEqualTo(11);
    assertThat(selected(app)).isEmpty();
  }

  @Example
  void aFileNoServerServesGrowsByItsShapeWithoutAsking() {
    var port = new Scripted();
    var app = pad(port).doubleClick("notes.txt").settle();
    app.key("right").key("right").settle();
    app.key(EXPAND).settle().frame();
    assertThat(selected(app)).isEqualTo("plain");
    app.key(EXPAND).settle().frame();
    assertThat(selected(app)).isEqualTo("plain words");
    assertThat(port.log).isEmpty();
  }

  @Example
  void theCommandsAreInThePaletteAndTheSelectionMenuWithTheirKeys() {
    var app = pad(new Scripted());
    assertThat(PadCommands.REGISTRY.find(Command.Id.of("edit.expand-selection"))).isPresent();
    assertThat(PadCommands.REGISTRY.find(Command.Id.of("edit.shrink-selection"))).isPresent();
    var shortcuts = new ArrayList<String>();
    for (var e : Toolbar.selection(app.state())) {
      if (e instanceof MenuEntry.Item<Pad.Msg> item && item.label().endsWith("Selection")) {
        shortcuts.add(item.label() + " " + item.shortcut());
      }
    }
    assertThat(shortcuts).contains("Expand Selection ⌃⇧⌘→", "Shrink Selection ⌃⇧⌘←");
  }
}
