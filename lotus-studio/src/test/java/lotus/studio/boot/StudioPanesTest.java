package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Rope;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.panes.PanesMessage;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.infrastructure.workspace.WorkspaceStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Split panes end to end, headless, on a real folder: ⌘\ shows the file beside itself and the first
 * pane's editor keeps its caret and undo; typing in one pane edits the file both show; ⌘W in one of
 * them only takes it out of that pane; the find bar opens over the focused pane alone; and the next
 * launch brings the split back.
 */
@QuarkusTest
class StudioPanesTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject WorkspaceStore store;

  private Path project;
  private Path a;
  private Path b;

  @BeforeEach
  void make() throws IOException {
    store.flush();
    delete(folder.root());
    project = Files.createTempDirectory("studio-panes").toRealPath();
    a = project.resolve("a.txt");
    b = project.resolve("b.txt");
    Files.writeString(a, "one\ntwo\n");
    Files.writeString(b, "bee\n");
  }

  @AfterEach
  void clean() throws IOException {
    store.flush();
    delete(project);
    delete(folder.root());
  }

  private static void delete(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private Headless<Studio, Message> launch() {
    return Headless.start(
            programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
        .settle();
  }

  private Headless<Studio, Message> opened() {
    return launch()
        .send(new FilesMessage.Open(project))
        .settle()
        .send(new EditorMessage.Open(b))
        .settle()
        .send(new EditorMessage.Open(a))
        .settle();
  }

  private static String text(Headless<Studio, Message> app, Path file) {
    return ((Tab.Doc) app.state().editors().tab(file).orElseThrow()).text().toString();
  }

  @Test
  void splittingKeepsTheFirstPanesEditorAndShowsTheFileBesideIt() {
    var app = opened();
    app.key("down").type("X").settle();
    assertThat(text(app, a)).isEqualTo("one\nXtwo\n");
    app.key("mod-backslash").settle();
    var p = app.state().editors().panes();
    assertThat(p.leaves()).hasSize(2);
    assertThat(p.leaves().get(1).tabs()).containsExactly(a);
    assertThat(app.dump()).contains("editor 1:1 \"|one\"");
    app.send(new PanesMessage.Focus(p.leaves().getFirst().id())).settle();
    assertThat(app.dump()).contains("editor 2:2 \"X|two\"");
    app.key("mod-z").settle();
    assertThat(text(app, a)).isEqualTo("one\ntwo\n");
  }

  @Test
  void typingInOnePaneEditsTheFileBothShow() {
    var app = opened();
    app.key("mod-backslash").settle();
    app.type("Y").settle();
    assertThat(text(app, a)).isEqualTo("Yone\ntwo\n");
    assertThat(app.dump()).contains("editor 1:2 \"Y|one\"");
    assertThat(app.state().editors().panes().focused()).isEqualTo(2);
  }

  @Test
  void aClickInAPaneNotFocusedFocusesIt() {
    var app = opened();
    app.key("mod-backslash").settle();
    var left = app.state().editors().panes().leaves().getFirst().id();
    app.click(400, 300).settle();
    assertThat(app.state().editors().panes().focused()).isEqualTo(left);
    assertThat(app.focused().orElseThrow().toString()).contains("PaneKey[leaf=" + left + "]");
  }

  @Test
  void closingInOneOfTwoPanesKeepsTheFileOpen() {
    var app = opened();
    app.key("mod-backslash").settle();
    app.key("mod-w").settle();
    var e = app.state().editors();
    assertThat(e.panes().split()).isFalse();
    assertThat(e.tabs()).extracting(Tab::file).containsExactly(b, a);
    assertThat(e.shown()).contains(a);
  }

  @Test
  void aTabMovedToAnotherPaneLeavesItsOwn() {
    var app = opened();
    app.key("mod-backslash").settle();
    var p = app.state().editors().panes();
    var left = p.leaves().getFirst().id();
    var right = p.leaves().get(1).id();
    app.send(new PanesMessage.ShowIn(right, b)).settle();
    app.send(new PanesMessage.CloseIn(left, b)).settle();
    var after = app.state().editors().panes();
    assertThat(after.leaf(left).orElseThrow().tabs()).containsExactly(a);
    assertThat(after.leaf(right).orElseThrow().tabs()).containsExactly(b, a);
  }

  @Test
  void theFindBarOpensOverTheFocusedPaneAlone() {
    var app = opened();
    app.key("mod-backslash").settle();
    app.key("mod-f").settle();
    var dump = app.dump();
    assertThat(dump.split("Aa", -1)).hasSize(2);
  }

  @Test
  void theNextLaunchBringsTheSplitBack() {
    var app = opened();
    app.key("mod-k").key("down").settle();
    assertThat(app.state().editors().panes().split()).isTrue();
    app.key("mod-q").settle();
    var next = launch();
    var p = next.state().editors().panes();
    assertThat(p.split()).isTrue();
    assertThat(p.leaves().get(1).tabs()).containsExactly(a);
    assertThat(next.state().editors().shown()).contains(a);
    assertThat(next.state().editors().tabs()).extracting(Tab::file).containsExactly(b, a);
    assertThat(Rope.of(text(next, a))).isEqualTo(Rope.of("one\ntwo\n"));
  }
}
