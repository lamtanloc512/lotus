package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.Optional;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Rect;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.desktop.WindowOptions.Titlebar;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.OnDisk;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The folder panel read as a project and its menus, end to end, headless, on a real folder with the
 * beans the container finds: the build's name and External Libraries show, a package is one row, a
 * file is made from the menu and opens, a renamed file's tab follows it, and a delete asks first
 * and leaves the open tab showing the file gone.
 */
@QuarkusTest
class StudioTreeTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject Inbox inbox;

  private Path project;

  @BeforeEach
  void make() throws IOException {
    if (Files.exists(folder.root())) {
      delete(folder.root());
    }
    project = Files.createTempDirectory("studio-tree").toRealPath();
    Files.writeString(
        project.resolve("pom.xml"),
        "<project><artifactId>demo-app</artifactId>"
            + "<dependencies><dependency><artifactId>x</artifactId></dependency></dependencies>"
            + "</project>\n");
    var pkg = Files.createDirectories(project.resolve("src/main/java/org/demo"));
    Files.writeString(pkg.resolve("App.java"), "class App {}\n");
    Files.writeString(project.resolve("notes.txt"), "notes\n");
    Files.writeString(
        project.resolve("package.json"), "{\"dependencies\":{\"left-pad\":\"^1.3.0\"}}\n");
    var leftPad = Files.createDirectories(project.resolve("node_modules/left-pad"));
    Files.writeString(leftPad.resolve("package.json"), "{\"version\":\"1.3.0\"}\n");
    inbox.drain();
  }

  @AfterEach
  void clean() throws IOException {
    delete(project);
  }

  private static void delete(Path dir) throws IOException {
    try (var walk = Files.walk(dir)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  /**
   * Right-clicks the folder panel's row named {@code name}: the first text showing it below the
   * title bar, whose tab pills show the open files' names too.
   */
  private static Headless<Studio, Message> rightClickRow(
      Headless<Studio, Message> app, String name) {
    var row = below(app.laidOut().root(), name).orElseThrow();
    return app.rightClick(row.center().x(), row.center().y()).settle();
  }

  private static Optional<Rect> below(LayoutBox<?> box, String name) {
    if (box.content() instanceof Node.Text<?> t
        && t.content().equals(name)
        && box.bounds().y() >= Titlebar.HEIGHT) {
      return Optional.of(box.bounds());
    }
    for (var c : box.children()) {
      var found = below(c, name);
      if (found.isPresent()) {
        return found;
      }
    }
    return Optional.empty();
  }

  private Headless<Studio, Message> open() {
    var app =
        Headless.start(programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
            .settle()
            .send(new FilesMessage.Open(project))
            .settle();
    for (var dir : new String[] {"src", "src/main", "src/main/java"}) {
      app.send(new FilesMessage.Toggle(project.resolve(dir))).settle();
    }
    return app.advance(Duration.ofSeconds(1)).settle();
  }

  @Test
  void theProjectShowsItsBuildsNameAPackageRowAndItsLibraries() {
    var app = open();
    assertThat(app.dump())
        .contains("text \"[demo-app]\"")
        .contains("text \"org.demo\"")
        .contains("text \"External Libraries\"")
        .doesNotContain("text \"node_modules\"");
    app.clickOn("org.demo").settle();
    assertThat(app.dump()).contains("text \"App.java\"");
    app.clickOn("External Libraries").settle();
    app.clickOn("dependencies").settle();
    assertThat(app.dump()).contains("text \"left-pad\"").contains("text \"1.3.0\"");
  }

  @Test
  void aFileMadeFromTheMenuOpensInTheEditor() {
    var app = open();
    app.rightClick("java").settle().clickOn("New File…").settle();
    app.send(new PanelMessage.Typed("Readme.md")).settle().key("enter").settle();
    var made = project.resolve("src/main/java/Readme.md");
    assertThat(made).exists();
    assertThat(app.state().editors().shown()).contains(made);
  }

  @Test
  void aRenamedFilesTabFollowsIt() {
    var app = open();
    var notes = project.resolve("notes.txt");
    app.send(new EditorMessage.Open(notes)).settle();
    rightClickRow(app, "notes.txt").clickOn("Rename…").settle();
    app.send(new PanelMessage.Typed("ideas.txt")).settle().key("enter").settle();
    var ideas = project.resolve("ideas.txt");
    assertThat(ideas).exists();
    assertThat(notes).doesNotExist();
    assertThat(app.state().editors().shown()).contains(ideas);
    assertThat(app.state().editors().tab(notes)).isEmpty();
    assertThat(app.dump()).contains("text \"ideas.txt\"");
  }

  @Test
  void deletingAsksFirstAndTheOpenTabShowsTheFileGone() {
    var app = open();
    var notes = project.resolve("notes.txt");
    app.send(new EditorMessage.Open(notes)).settle();
    rightClickRow(app, "notes.txt").clickOn("Delete…").settle();
    assertThat(app.dump()).contains("text \"Delete notes.txt?\"");
    assertThat(notes).exists();
    app.clickOn("Cancel").settle().advance(Duration.ofSeconds(1)).settle();
    assertThat(notes).exists();
    rightClickRow(app, "notes.txt").clickOn("Delete…").settle();
    app.press("Delete").settle();
    assertThat(notes).doesNotExist();
    assertThat(app.state().editors().tab(notes))
        .get()
        .isInstanceOfSatisfying(
            Tab.Doc.class, d -> assertThat(d.onDisk()).isInstanceOf(OnDisk.Gone.class));
  }
}
