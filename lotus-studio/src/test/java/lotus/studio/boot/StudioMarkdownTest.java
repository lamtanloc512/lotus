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
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The Markdown preview end to end, headless, on a real folder: ⌘K V opens it beside the editor on
 * the shown file, it follows typing, a link to a file opens that file in the editor, and closing
 * the file's tab leaves the preview saying so.
 */
@QuarkusTest
class StudioMarkdownTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;

  private Path project;
  private Path readme;
  private Path guide;

  @BeforeEach
  void make() throws IOException {
    delete(folder.root());
    project = Files.createTempDirectory("studio-markdown").toRealPath();
    readme = project.resolve("README.md");
    guide = Files.createDirectories(project.resolve("docs")).resolve("guide.md");
    Files.writeString(
        readme, "# Hello Studio\n\nRead the [Guide](docs/guide.md)\n\n- one\n- two\n");
    Files.writeString(guide, "# Guide\n");
  }

  @AfterEach
  void clean() throws IOException {
    delete(project);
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
            programs.get(), Size.of(1200, 700), TextMeasurer.monospace(), Platform.MAC)
        .settle()
        .send(new FilesMessage.Open(project))
        .settle()
        .send(new EditorMessage.Open(readme))
        .settle();
  }

  private static int count(String text, String part) {
    int n = 0;
    for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1)) {
      n++;
    }
    return n;
  }

  @Test
  void theChordOpensThePreviewWhichFollowsTyping() {
    var app = opened();
    assertThat(app.state().preview().open()).isFalse();
    app.key("mod-k").key("v").settle();
    assertThat(app.state().preview().source()).contains(readme);
    assertThat(app.dump()).contains("Preview README.md").contains("Hello Studio");
    app.type("Typed words ").settle();
    assertThat(count(app.dump(), "Typed words")).isGreaterThanOrEqualTo(2);
  }

  @Test
  void aLinkToAFileOpensItAndClosingTheSourceIsSaid() {
    var app = opened();
    app.key("mod-k").key("v").settle();
    app.clickOn("Guide").settle();
    assertThat(app.state().editors().shown()).contains(guide);
    assertThat(app.state().preview().source()).contains(readme);
    app.send(new EditorMessage.Close(readme)).settle();
    assertThat(app.dump()).contains("README.md was closed, so there is nothing to preview.");
    app.key("mod-shift-p").settle().type("Close Markdown Preview").key("enter").settle();
    assertThat(app.state().preview().open()).isFalse();
  }
}
