package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lotus.api.FoldRanges;
import lotus.api.Highlighter;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.syntax.Languages;
import lotus.syntax.Grammar;
import lotus.syntax.TreeSitter;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Tree-sitter in Lotuspad's editor, headless (ADR 0122): off by default; on, a Java file is read in
 * a command, coloured from its tree, read again after each edit, folded and selected by it when it
 * rests and no server serves it; with no libraries the lexer stays. The examples that read run
 * where {@code LOTUS_TREE_SITTER} names the libraries.
 */
class TreesTest {

  private static final String MAIN =
      "class Main {\n"
          + "  static final int MAX = 3;\n"
          + "  void run(String name) {\n"
          + "    if (name != null) {\n"
          + "      System.out.println(\"hi \" + name);\n"
          + "    }\n"
          + "  }\n"
          + "}\n";

  private static final String EXPAND = "mod-ctrl-shift-right";

  private static final boolean LIBRARIES =
      TreeSitter.configured()
          .flatMap(TreeSitter::at)
          .flatMap(t -> t.reader(Grammar.JAVA))
          .isPresent();

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("trees").toRealPath();
    Files.writeString(root.resolve("Main.java"), MAIN);
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Pad.Model, Pad.Msg> pad(boolean on) {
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
            new StructureTest.Scripted());
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1200, 800),
                TextMeasurer.monospace(),
                Platform.MAC)
            .send(new Harness.ShowView(Harness.View.EDITOR))
            .settle();
    if (on) {
      app.send(new Settings.Set(Trees.SETTING, "true")).settle();
    }
    return app.doubleClick("Main.java").settle();
  }

  private static Trees.Entry entry(Headless<Pad.Model, Pad.Msg> app) {
    return Trees.state(app.state()).of(app.state().doc().orElseThrow().id());
  }

  private static Optional<Highlighter> colours(Headless<Pad.Model, Pad.Msg> app) {
    var m = app.state();
    var d = m.doc().orElseThrow();
    var syntax = m.colours(Theme.light());
    return Trees.colours(m, d, Languages.highlighter(Languages.of(d.name()), syntax), syntax);
  }

  @Example
  void offByDefaultNothingIsRead() {
    var app = pad(false);
    assertThat(Trees.state(app.state())).isEqualTo(Trees.State.EMPTY);
    assertThat(colours(app)).isEmpty();
  }

  @Example
  void withNoLibrariesTheLexerStaysAndNothingIsAskedAgain() throws IOException {
    var empty = Files.createDirectory(root.resolve("no-libraries"));
    var was = System.getProperty("lotus.syntax.natives");
    System.setProperty("lotus.syntax.natives", empty.toString());
    try {
      var app = pad(true);
      assertThat(Trees.state(app.state()).missing()).isTrue();
      assertThat(colours(app)).isEmpty();
      app.key("x").settle();
      assertThat(Trees.state(app.state()).docs()).isEmpty();
    } finally {
      if (was == null) {
        System.clearProperty("lotus.syntax.natives");
      } else {
        System.setProperty("lotus.syntax.natives", was);
      }
    }
  }

  @Example
  void aJavaFileIsColouredFromItsTreeAndReadAgainAfterAnEdit() {
    if (!LIBRARIES) {
      return;
    }
    var app = pad(true);
    var tree = entry(app).tree().orElseThrow();
    assertThat(tree.text()).isSameAs(app.state().doc().orElseThrow().text());
    var h = colours(app).orElseThrow();
    assertThat(h).isInstanceOf(Highlighter.Parsed.class).isSameAs(colours(app).orElseThrow());
    var first = ((Highlighter.Parsed) h).lines(0, 1);
    assertThat(first.get(0).tokens()).isNotEmpty(); // class, Main
    assertThat(first.get(1).tokens()).hasSizeGreaterThanOrEqualTo(4); // static final int MAX 3

    app.key("enter").settle();
    var after = entry(app).tree().orElseThrow();
    assertThat(after).isNotSameAs(tree);
    assertThat(after.text()).isSameAs(app.state().doc().orElseThrow().text());
  }

  @Example
  void onceTheTextRestsItFoldsByItsTreeWhenNoServerGivesFolds() {
    if (!LIBRARIES) {
      return;
    }
    var app = pad(true).advance(Decor.REST).settle().frame();
    assertThat(entry(app).folds().all())
        .contains(new FoldRanges.Range(0, 6), new FoldRanges.Range(2, 5));
    assertThat(app.dump()).contains("foldRanges=");
  }

  @Example
  void expandSelectionGrowsByTheTreeWhenNoServerServesTheFile() {
    if (!LIBRARIES) {
      return;
    }
    var app = pad(true);
    app.key("down").key("down").settle(); // line 2, column 0
    for (int i = 0; i < 12; i++) {
      app.key("right");
    }
    app.settle();
    app.key(EXPAND).settle().frame();
    assertThat(selected(app)).isEqualTo("String");
    app.key(EXPAND).settle().frame();
    assertThat(selected(app)).isEqualTo("String name");
    app.key(EXPAND).settle().frame();
    assertThat(selected(app)).isEqualTo("(String name)");
  }

  private static String selected(Headless<Pad.Model, Pad.Msg> app) {
    var d = app.state().doc().orElseThrow();
    return d.text().toString().substring(d.caret().start(), d.caret().end());
  }
}
