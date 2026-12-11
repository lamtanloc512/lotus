package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Rect;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.desktop.WindowOptions.Titlebar;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Agent;
import lotus.studio.domain.agent.Panels;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Panes;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.window.Sidebars;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.infrastructure.workspace.WorkspaceStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The title bar end to end, headless: the open files' pills sit in it while the editor is one pane,
 * and move to each pane's own strip when it splits; a pill pressed there shows its file and its
 * close button closes it; the sidebar toggle hides and shows the sidebar, and its splitter widens
 * it or, dragged narrow, closes it; the Agent side of the switch says it is not here yet.
 */
@QuarkusTest
class StudioTitleBarTest {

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
    project = Files.createTempDirectory("studio-title").toRealPath();
    a = project.resolve("a.txt");
    b = project.resolve("b.txt");
    Files.writeString(a, "one\n");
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
    return opened(Size.of(1000, 700));
  }

  private Headless<Studio, Message> opened(Size size) {
    return Headless.start(programs.get(), size, TextMeasurer.monospace(), Platform.MAC)
        .settle()
        .send(new FilesMessage.Open(project))
        .settle()
        .send(new EditorMessage.Open(a))
        .settle()
        .send(new EditorMessage.Open(b))
        .settle();
  }

  /** The bounds of every box keyed with a tab's pill, in tree order. */
  private static List<Rect> pills(Headless<Studio, Message> app) {
    var out = new ArrayList<Rect>();
    collect(app.laidOut().root(), out);
    return out;
  }

  private static void collect(LayoutBox<?> box, List<Rect> out) {
    if (box.node() instanceof Node.Keyed<?> k && k.key().value() instanceof Panes.TabKey) {
      out.add(box.bounds());
    }
    for (var c : box.children()) {
      collect(c, out);
    }
  }

  @Test
  void thePillsSitInTheTitleBarUntilTheEditorSplits() {
    var app = opened();
    var one = pills(app);
    assertThat(one).hasSize(2).allMatch(r -> r.y() + r.height() <= Titlebar.HEIGHT);
    app.key("mod-backslash").settle();
    var split = pills(app);
    assertThat(split).hasSize(3).allMatch(r -> r.y() >= Titlebar.HEIGHT);
  }

  @Test
  void aPillInTheTitleBarShowsItsFileAndClosesIt() {
    var app = opened();
    app.clickOn("a.txt").settle();
    assertThat(app.state().editors().current().orElseThrow().file()).isEqualTo(a);
    var pill = pills(app).getFirst();
    app.click(pill.x() + pill.width() - 12, pill.y() + pill.height() / 2).settle();
    assertThat(app.state().editors().tabs()).hasSize(1);
  }

  @Test
  void theSidebarTogglesAndTheAgentSwitchShowsTheAgentView() {
    var app = opened();
    assertThat(app.dump()).contains("PROJECT");
    app.key("mod-b").settle();
    assertThat(app.state().sidebar()).isFalse();
    assertThat(app.dump()).doesNotContain("PROJECT");
    app.key("mod-b").settle();
    assertThat(app.dump()).contains("PROJECT");
    app.clickOn("Agent").settle();
    assertThat(app.state().agent().view()).isTrue();
    assertThat(app.dump()).contains("Ask").contains("New Session").doesNotContain("PROJECT");
    app.clickOn("Editor").settle();
    assertThat(app.state().agent().view()).isFalse();
    assertThat(app.dump()).contains("PROJECT").doesNotContain("Edits");
  }

  /** The bounds of the box keyed {@code key}. */
  private static Rect keyed(LayoutBox<?> box, String key) {
    if (box.node() instanceof Node.Keyed<?> k && key.equals(k.key().value())) {
      return box.bounds();
    }
    for (var c : box.children()) {
      var r = keyed(c, key);
      if (r != null) {
        return r;
      }
    }
    return null;
  }

  @Test
  void theSplitterWidensTheSidebarAndClosesItWhenDraggedNarrow() {
    var app = opened();
    var side = keyed(app.laidOut().root(), "sidebar");
    var split = keyed(app.laidOut().root(), "splitter");
    float x = split.x() + split.width() / 2;
    float y = split.y() + split.height() / 2;
    app.down(x, y).hover(x + 100, y).up(x + 100, y).settle();
    var wider = keyed(app.laidOut().root(), "sidebar");
    assertThat(wider.width()).isGreaterThan(side.width() + 50);
    assertThat(app.state().sidebarWidth()).isGreaterThan(Sidebars.WIDTH);
    var moved = keyed(app.laidOut().root(), "splitter");
    float mx = moved.x() + moved.width() / 2;
    app.down(mx, y).hover(side.x() + 20, y).up(side.x() + 20, y).settle();
    assertThat(app.state().sidebar()).isFalse();
    assertThat(keyed(app.laidOut().root(), "sidebar")).isNull();
  }

  @Test
  void theSplitterWidensTheAgentViewsSidebar() {
    var app = opened();
    app.send(new WindowMessage.ShowAgent()).settle();
    var side = keyed(app.laidOut().root(), "sidebar");
    var split = keyed(app.laidOut().root(), "splitter");
    float x = split.x() + split.width() / 2;
    float y = split.y() + split.height() / 2;
    app.down(x, y).hover(x + 100, y).up(x + 100, y).settle();
    var wider = keyed(app.laidOut().root(), "sidebar");
    assertThat(app.state().agent().sidebar()).isGreaterThan(Agent.SIDEBAR);
    assertThat(wider.width()).isGreaterThan(side.width() + 50);
  }

  @Test
  void theRightSplitterWidensTheOverviewAndClosesItWhenDraggedNarrow() {
    var app = opened(Size.of(1600, 900));
    app.send(new WindowMessage.ShowAgent()).send(new WindowMessage.ShowRight()).settle();
    var panel = keyed(app.laidOut().root(), "overview");
    assertThat(panel.width()).isEqualTo(Panels.WIDTH);
    var split = keyed(app.laidOut().root(), "right-splitter");
    float x = split.x() + split.width() / 2;
    float y = split.y() + split.height() / 2;
    app.down(x, y).hover(x - 100, y).up(x - 100, y).settle();
    assertThat(keyed(app.laidOut().root(), "overview").width()).isEqualTo(Panels.WIDTH + 100);
    assertThat(app.state().agent().panels().right()).isEqualTo(Panels.WIDTH + 100);
    assertThat(app.state().agent().panels().beside()).isEqualTo(Panels.WIDTH);
    var moved = keyed(app.laidOut().root(), "right-splitter");
    float mx = moved.x() + moved.width() / 2;
    float edge = panel.x() + panel.width() - 20;
    app.down(mx, y).hover(edge, y).up(edge, y).settle();
    assertThat(app.state().agent().right()).isFalse();
    assertThat(keyed(app.laidOut().root(), "overview")).isNull();
  }

  @Test
  void theGripWidensTheConversationBesideTheEditor() {
    var app = opened(Size.of(1600, 900));
    app.send(new WindowMessage.ShowRight()).settle();
    var panel = keyed(app.laidOut().root(), "agent-beside");
    assertThat(panel.width()).isEqualTo(Panels.WIDTH);
    var grip = keyed(app.laidOut().root(), "beside-splitter");
    float x = grip.x() + grip.width() / 2;
    float y = grip.y() + grip.height() / 2;
    app.down(x, y).hover(x - 80, y).up(x - 80, y).settle();
    assertThat(keyed(app.laidOut().root(), "agent-beside").width()).isEqualTo(Panels.WIDTH + 80);
    assertThat(app.state().agent().panels().beside()).isEqualTo(Panels.WIDTH + 80);
    assertThat(app.state().agent().panels().right()).isEqualTo(Panels.WIDTH);
  }
}
