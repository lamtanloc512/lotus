package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import lotus.api.Anchor;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.settings.Viewing;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.infrastructure.workspace.WorkspaceStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Lotuspad's editor commands end to end, headless, on a real folder, by their keys: ⌃G opens Go to
 * Line and Enter moves the caret; ⌘= and ⌘0 zoom the code; ⌘K Z wraps it; ⌘K W closes every tab,
 * asking about the one with edits; a tab's right-click menu closes the others; and the title bar's
 * layout menu lays out three columns.
 */
@QuarkusTest
class StudioEditorCommandsTest {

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
    project = Files.createTempDirectory("studio-commands").toRealPath();
    a = project.resolve("a.txt");
    b = project.resolve("b.txt");
    Files.writeString(a, "one\ntwo\nthree\n");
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

  private Headless<Studio, Message> opened() {
    return Headless.start(
            programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
        .settle()
        .send(new FilesMessage.Open(project))
        .settle()
        .send(new EditorMessage.Open(a))
        .settle()
        .send(new EditorMessage.Open(b))
        .settle()
        .send(new EditorMessage.Open(a))
        .settle();
  }

  @Test
  void goToLineMovesTheCaret() {
    var app = opened();
    app.key("ctrl-g").settle();
    assertThat(app.state().goToLine()).contains("");
    app.type("3").settle();
    app.key("enter").settle();
    assertThat(app.state().goToLine()).isEmpty();
    var doc = (Tab.Doc) app.state().editors().current().orElseThrow();
    assertThat(doc.caret().line()).isEqualTo(3);
  }

  @Test
  void zoomAndWrapChangeTheEditorsSettings() {
    var app = opened();
    app.key("mod-equal").settle();
    assertThat(app.state().settings().viewing().codeSize())
        .isEqualTo(Viewing.DEFAULT.codeSize() + 1);
    app.key("mod-0").settle();
    assertThat(app.state().settings().viewing().codeSize()).isEqualTo(Viewing.DEFAULT.codeSize());
    app.key("mod-k").key("z").settle();
    assertThat(app.state().settings().viewing().wrap()).isTrue();
  }

  @Test
  void closeAllAsksAboutTheEditedTab() {
    var app = opened();
    app.type("x").settle();
    app.key("mod-k").key("w").settle();
    assertThat(app.state().editors().tabs()).extracting(Tab::file).containsExactly(a);
    assertThat(app.state().editors().asking()).contains(a);
  }

  @Test
  void aTabsMenuClosesTheOthersAndTheLayoutMenuLaysOutColumns() {
    var app = opened();
    app.send(new MenuMessage.Show(new ContextMenu.OnTab(a), new Anchor(100, 40, 0, 0))).settle();
    assertThat(app.state().menu()).isPresent();
    app.send(new MenuMessage.Pick(new EditorMessage.CloseOthers(a))).settle();
    assertThat(app.state().menu()).isEmpty();
    assertThat(app.state().editors().tabs()).extracting(Tab::file).containsExactly(a);
    app.send(new EditorMessage.Open(b)).settle();
    app.key("mod-shift-p").settle();
    app.type("Three Columns").settle();
    app.key("enter").settle();
    assertThat(app.state().editors().panes().leaves()).hasSize(3);
  }

  @Test
  void theKeyMapAndTheDefaultBindingsOpenInTabs() throws IOException {
    var app = opened();
    app.key("mod-k").key("mod-s").settle();
    assertThat(app.state().editors().current().map(Tab::file)).contains(folder.keymap());
    assertThat(Files.readString(folder.keymap())).contains("Lotus Studio's key map");
    app.key("mod-shift-p").settle();
    app.type("Open Default Key Bindings").settle();
    app.key("enter").settle();
    var defaults = folder.keymap().resolveSibling("default-keymap");
    assertThat(app.state().editors().current().map(Tab::file)).contains(defaults);
    assertThat(Files.readString(defaults)).contains("mod-shift-p = view.command-palette");
  }
}
