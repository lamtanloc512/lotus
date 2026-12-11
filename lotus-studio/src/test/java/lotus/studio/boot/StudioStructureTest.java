package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import lotus.api.FoldRanges;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Interaction;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.Structure;
import lotus.studio.domain.lsp.StructureMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Folding ranges and Expand Selection from a language server in Studio's editor, headless, with
 * {@link FakeLanguages} scripting the server (ADR 0120): its folds replace indentation once it
 * answers, an edit moves them until the next answer and a stale answer is dropped, Expand asks
 * once and climbs the answer, Shrink walks back, and a file no server serves grows by its shape
 * without asking.
 */
@QuarkusTest
class StudioStructureTest {

  private static final String MAIN =
      "def greet(name):\n    if name:\n        return name\n    return \"x\"\n\ngreet(\"x\")\n";

  private static final String EXPAND = "mod-ctrl-shift-right";
  private static final String SHRINK = "mod-ctrl-shift-left";

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject Inbox inbox;
  @Inject FakeLanguages servers;

  private Path project;
  private Path main;
  private Path notes;

  @BeforeEach
  void make() throws IOException {
    StudioLspTest.delete(folder.root());
    servers.reset();
    servers.folds(List.of(new Lsp.Folding(0, 3), new Lsp.Folding(4, 5)));
    servers.selections(
        List.of(
            List.of(
                span(0, 10, 0, 14), span(0, 9, 0, 15), span(0, 0, 0, 16), span(0, 0, 3, 14))));
    project = Files.createTempDirectory("studio-structure").toRealPath();
    main = project.resolve("Main.java");
    notes = project.resolve("notes.txt");
    Files.writeString(main, MAIN);
    Files.writeString(notes, "plain words\n");
    inbox.drain();
  }

  @AfterEach
  void clean() throws IOException {
    StudioLspTest.delete(project);
  }

  private static Lsp.Span span(int l1, int c1, int l2, int c2) {
    return new Lsp.Span(new Lsp.Pos(l1, c1), new Lsp.Pos(l2, c2));
  }

  private Headless<Studio, Message> opened(Path file) throws Exception {
    var app =
        Headless.start(programs.get(), Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
            .settle()
            .send(new FilesMessage.Open(project))
            .settle();
    servers.report(Lsp.Status.ready("java", "JDT LS"));
    until(app, s -> s.lsp().status().containsKey("java"));
    return app.send(new FilesMessage.Select(file)).settle();
  }

  /** Feeds the inbox and runs the clock until {@code done}, or fails after a while. */
  private void until(Headless<Studio, Message> app, Predicate<Studio> done) throws Exception {
    var deadline = Instant.now().plus(Duration.ofSeconds(10));
    while (!done.test(app.state()) && Instant.now().isBefore(deadline)) {
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle().advance(Duration.ofMillis(100)).settle();
      Thread.sleep(20);
    }
    assertThat(done.test(app.state())).as("reached in time").isTrue();
  }

  private static Headless<Studio, Message> rest(Headless<Studio, Message> app) {
    return app.settle().advance(Structure.REST).settle();
  }

  private static List<Interaction.FoldMark> marks(Headless<Studio, Message> app) {
    var out = new ArrayList<Interaction.FoldMark>();
    for (var view : app.overlay().editors().values()) {
      if (!view.rows().isEmpty()) {
        for (var row : view.rows()) {
          out.add(row.fold());
        }
        return out;
      }
    }
    return out;
  }

  private Structure.Entry entry(Headless<Studio, Message> app) {
    return app.state().lsp().structure().of(main).orElseThrow();
  }

  private static Tab.Doc doc(Headless<Studio, Message> app) {
    return (Tab.Doc) app.state().editors().current().orElseThrow();
  }

  private static String selected(Headless<Studio, Message> app) {
    var d = doc(app);
    return d.text().toString().substring(d.caret().start(), d.caret().end());
  }

  @Test
  void theServersFoldingRangesReplaceIndentationOnceItAnswers() throws Exception {
    var app = opened(main).frame();
    assertThat(marks(app).get(1)).as("by indentation").isEqualTo(Interaction.FoldMark.OPEN);
    rest(app).frame();
    assertThat(servers.structure()).contains("folds Main.java");
    assertThat(app.dump()).contains("foldRanges=2");
    var marks = marks(app);
    assertThat(marks.get(0)).isEqualTo(Interaction.FoldMark.OPEN);
    assertThat(marks.get(1)).isEqualTo(Interaction.FoldMark.NONE);
    assertThat(marks.get(4)).isEqualTo(Interaction.FoldMark.OPEN);
  }

  @Test
  void aServerWithNoRangesLeavesIndentationFolds() throws Exception {
    servers.folds(List.of());
    var app = rest(opened(main)).frame();
    assertThat(servers.structure()).contains("folds Main.java");
    assertThat(app.dump()).doesNotContain("foldRanges=");
    assertThat(marks(app).get(1)).isEqualTo(Interaction.FoldMark.OPEN);
  }

  @Test
  void anEditMovesTheRangesUntilTheNextAnswerAndAStaleAnswerIsDropped() throws Exception {
    var app = rest(opened(main));
    var asked = entry(app).text();
    app.key("enter").settle();
    var moved = entry(app);
    assertThat(moved.fresh()).isFalse();
    assertThat(moved.folds().all())
        .containsExactly(new FoldRanges.Range(1, 4), new FoldRanges.Range(5, 6));
    app.send(
            new StructureMessage.Folded(main, asked, Result.ok(List.of(new Lsp.Folding(0, 1)))))
        .settle();
    assertThat(entry(app).folds()).isEqualTo(moved.folds());
    servers.folds(List.of(new Lsp.Folding(1, 4)));
    rest(app);
    assertThat(entry(app).fresh()).isTrue();
    assertThat(entry(app).folds().all()).containsExactly(new FoldRanges.Range(1, 4));
  }

  @Test
  void expandAsksTheServerOnceThenClimbsItsRangesAndShrinkWalksBack() throws Exception {
    var app = rest(opened(main));
    for (int i = 0; i < 11; i++) {
      app.key("right");
    }
    app.settle();
    app.key(EXPAND).settle().frame();
    assertThat(servers.structure()).containsOnlyOnce("selection Main.java 0:11");
    assertThat(selected(app)).isEqualTo("name");
    app.key(EXPAND).settle().frame();
    assertThat(selected(app)).isEqualTo("(name)");
    app.key(EXPAND).settle().frame();
    assertThat(selected(app)).isEqualTo("def greet(name):");
    assertThat(servers.structure().stream().filter(l -> l.startsWith("selection"))).hasSize(1);
    app.key(SHRINK).key(SHRINK).key(SHRINK).settle().frame();
    assertThat(doc(app).caret().index()).isEqualTo(11);
    assertThat(selected(app)).isEmpty();
  }

  @Test
  void aFileNoServerServesGrowsByItsShapeWithoutAsking() throws Exception {
    var app = opened(notes);
    app.key("right").key("right").settle();
    app.key(EXPAND).settle().frame();
    assertThat(selected(app)).isEqualTo("plain");
    app.key(EXPAND).settle().frame();
    assertThat(selected(app)).isEqualTo("plain words");
    assertThat(servers.structure().stream().filter(l -> l.startsWith("selection"))).isEmpty();
  }
}
