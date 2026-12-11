package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.api.FoldRanges;
import lotus.api.Highlighter;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.syntax.Trees;
import lotus.studio.infrastructure.StudioHome;
import lotus.syntax.Grammar;
import lotus.syntax.TreeSitter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tree-sitter in Studio's editor, headless (ADR 0122): off by default; on, a Java file is read in a
 * request, coloured from its tree, read again after each edit, folded and selected by it when it
 * rests and no server serves it; with no libraries the lexer stays. The tests that read run where
 * {@code LOTUS_TREE_SITTER} or {@code -Dlotus.syntax.natives} names the libraries.
 */
@QuarkusTest
class StudioTreesTest {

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

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject Inbox inbox;
  @Inject FakeLanguages servers;

  private Path project;
  private Path main;

  @BeforeEach
  void make() throws IOException {
    StudioLspTest.delete(folder.root());
    servers.reset();
    project = Files.createTempDirectory("studio-trees").toRealPath();
    main = project.resolve("Main.java");
    Files.writeString(main, MAIN);
    inbox.drain();
  }

  @AfterEach
  void clean() throws IOException {
    StudioLspTest.delete(project);
  }

  private Headless<Studio, Message> opened(boolean on) {
    var app =
        Headless.start(programs.get(), Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
            .settle()
            .send(new FilesMessage.Open(project))
            .settle();
    if (on) {
      app.send(new SettingsMessage.Set(Trees.SETTING, "true")).settle();
    }
    return app.send(new FilesMessage.Select(main)).settle();
  }

  private static Trees trees(Headless<Studio, Message> app) {
    return app.state().lsp().structure().trees();
  }

  private Trees.Entry entry(Headless<Studio, Message> app) {
    return trees(app).of(main);
  }

  private static Tab.Doc doc(Headless<Studio, Message> app) {
    return (Tab.Doc) app.state().editors().current().orElseThrow();
  }

  private static Highlighter colours(Headless<Studio, Message> app) {
    return app.frame().overlay().editors().values().stream()
        .map(v -> v.box().content())
        .filter(n -> n instanceof Node.Editor<?>)
        .map(n -> ((Node.Editor<?>) n).highlighter())
        .findFirst()
        .orElseThrow();
  }

  private static String selected(Headless<Studio, Message> app) {
    var d = doc(app);
    return d.text().toString().substring(d.caret().start(), d.caret().end());
  }

  @Test
  void offByDefaultNothingIsRead() {
    var app = opened(false);
    assertThat(trees(app)).isEqualTo(Trees.NONE);
    assertThat(colours(app)).isNotInstanceOf(Highlighter.Parsed.class);
  }

  @Test
  void withNoLibrariesTheLexerStaysAndNothingIsAskedAgain() throws IOException {
    var empty = Files.createDirectory(project.resolve("no-libraries"));
    var was = System.getProperty("lotus.syntax.natives");
    System.setProperty("lotus.syntax.natives", empty.toString());
    try {
      var app = opened(true);
      assertThat(trees(app).missing()).isTrue();
      assertThat(colours(app)).isNotInstanceOf(Highlighter.Parsed.class);
      app.key("x").settle();
      assertThat(trees(app).docs()).isEmpty();
    } finally {
      if (was == null) {
        System.clearProperty("lotus.syntax.natives");
      } else {
        System.setProperty("lotus.syntax.natives", was);
      }
    }
  }

  @Test
  void aJavaFileIsColouredFromItsTreeAndReadAgainAfterAnEdit() {
    if (!LIBRARIES) {
      return;
    }
    var app = opened(true);
    var tree = entry(app).tree().orElseThrow();
    assertThat(tree.text()).isSameAs(doc(app).text());
    var h = colours(app);
    assertThat(h).isInstanceOf(Highlighter.Parsed.class).isSameAs(colours(app));
    var first = ((Highlighter.Parsed) h).lines(0, 1);
    assertThat(first.get(0).tokens()).isNotEmpty();
    assertThat(first.get(1).tokens()).hasSizeGreaterThanOrEqualTo(4);

    app.key("enter").settle();
    var after = entry(app).tree().orElseThrow();
    assertThat(after).isNotSameAs(tree);
    assertThat(after.text()).isSameAs(doc(app).text());
  }

  @Test
  void onceTheTextRestsItFoldsByItsTreeWhenNoServerGivesFolds() {
    if (!LIBRARIES) {
      return;
    }
    var app = opened(true).advance(Trees.REST).settle().frame();
    assertThat(entry(app).folds().all())
        .contains(new FoldRanges.Range(0, 6), new FoldRanges.Range(2, 5));
    assertThat(app.dump()).contains("foldRanges=");
  }

  @Test
  void expandSelectionGrowsByTheTreeWhenNoServerServesTheFile() {
    if (!LIBRARIES) {
      return;
    }
    var app = opened(true);
    app.key("down").key("down").settle();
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
}
