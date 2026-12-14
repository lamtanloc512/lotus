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

  @Test
  void aDraggedTabShowsABarWhereItWouldLand() throws Exception {
    var c = project.resolve("c.txt");
    Files.writeString(c, "sea\n");
    var app = opened();
    app.send(new EditorMessage.Keep(b)).settle();
    app.send(new EditorMessage.Keep(a)).settle();
    app.send(new EditorMessage.Open(c)).settle().send(new EditorMessage.Keep(c)).settle();
    var leaf = app.state().editors().panes().leaves().getFirst();
    var order = leaf.tabs();
    assertThat(order).hasSize(3);
    var first = order.getFirst();
    var last = order.getLast();
    assertThat(barX(app)).isEmpty();
    app.send(drag(leaf.id(), last, first, lotus.api.Drag.Phase.MOVE)).settle();
    assertThat(
            app.state()
                .editors()
                .panes()
                .drop()
                .flatMap(lotus.studio.domain.editor.Panes.Drop::strip))
        .contains(
            new lotus.studio.domain.editor.Panes.Landing(leaf.id(), java.util.Optional.of(first)));
    shot(app, "studio-tab-drop-before");
    assertThat(barX(app).orElseThrow())
        .as("the bar is before the tab it lands before")
        .isLessThan(textX(app, first.getFileName().toString()));
    app.send(drag(leaf.id(), last, first, lotus.api.Drag.Phase.END)).settle();
    assertThat(barX(app)).isEmpty();
    var moved = app.state().editors().panes().leaves().getFirst().tabs();
    app.send(drag(leaf.id(), moved.getFirst(), moved.getLast(), lotus.api.Drag.Phase.MOVE))
        .settle();
    shot(app, "studio-tab-drop-after");
    assertThat(barX(app).orElseThrow())
        .as("the bar is after the tab it lands after")
        .isGreaterThan(textX(app, moved.getLast().getFileName().toString()));
  }

  /** The x of the drop bar in the frame, if one is drawn: a box two wide in the primary colour. */
  private static java.util.Optional<Float> barX(Headless<Studio, Message> app) {
    var p = app.state().look().theme().primary();
    var colour = String.format("#%02X%02X%02X%02X", p.alpha(), p.red(), p.green(), p.blue());
    var m =
        java.util.regex.Pattern.compile(
                "\\[([0-9.]+),[0-9.]+ 2x[0-9.]+\\] background=" + colour + " radius=1 width=2")
            .matcher(app.dump());
    return m.find()
        ? java.util.Optional.of(Float.parseFloat(m.group(1)))
        : java.util.Optional.empty();
  }

  /** The x of the first text {@code s} in the frame. */
  private static float textX(Headless<Studio, Message> app, String s) {
    var m =
        java.util.regex.Pattern.compile(
                "text \"" + java.util.regex.Pattern.quote(s) + "\" \\[([0-9.]+),")
            .matcher(app.dump());
    assertThat(m.find()).isTrue();
    return Float.parseFloat(m.group(1));
  }

  private static PanesMessage.DragTab drag(
      int leaf, Path file, Path over, lotus.api.Drag.Phase phase) {
    return new PanesMessage.DragTab(
        leaf,
        file,
        new lotus.api.Drag(
            phase,
            0,
            0,
            0,
            0,
            lotus.api.Drag.Room.NONE,
            phase == lotus.api.Drag.Phase.END
                ? java.util.List.of()
                : java.util.List.of(new lotus.studio.domain.editor.Panes.TabKey(leaf, over))));
  }

  private static void shot(Headless<Studio, Message> app, String name) throws IOException {
    var dir = System.getProperty("lotus.shots");
    if (dir == null) {
      return;
    }
    var theme = app.state().look().theme();
    try (var text = lotus.render.SkiaText.of(theme.fonts().sans())) {
      Files.write(
          Path.of(dir).resolve(name + ".png"),
          lotus.render.Snapshot.png(
              app.overlay(),
              text,
              new lotus.render.RenderOptions(
                  theme.background(), theme.foreground(), theme.ring(), 2)));
    }
  }
}
