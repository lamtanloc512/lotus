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
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The editor end to end, headless, on a real folder: picking a file in the panel opens it in a tab,
 * typing edits it, ⌘S writes it, and ⌘W on unsaved edits asks before closing.
 */
@QuarkusTest
class StudioEditorTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;

  private Path project;
  private Path notes;

  @BeforeEach
  void make() throws IOException {
    delete(folder.root());
    project = Files.createTempDirectory("studio-editor").toRealPath();
    notes = project.resolve("notes.txt");
    Files.writeString(notes, "hello\n");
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
            programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
        .settle()
        .send(new FilesMessage.Open(project))
        .settle()
        .send(new FilesMessage.Select(notes))
        .settle();
  }

  @Test
  void pickingAFileOpensItAndTypingThenSavingWritesIt() throws IOException {
    var app = opened();
    assertThat(app.state().editors().shown()).contains(notes);
    assertThat(app.dump()).contains("hello");
    app.type("Hi ").settle();
    assertThat(app.state().editors().current().orElseThrow().dirty()).isTrue();
    app.key("mod-s").settle();
    assertThat(Files.readString(notes)).isEqualTo("Hi hello\n");
    assertThat(app.state().editors().current().orElseThrow().dirty()).isFalse();
  }

  @Test
  void closingUnsavedEditsAsksFirst() throws IOException {
    var app = opened();
    app.type("x").settle().key("mod-w").settle();
    assertThat(app.state().editors().asking()).contains(notes);
    assertThat(app.dump()).contains("Save the changes you made to notes.txt?");
    app.key("escape").settle();
    assertThat(app.state().editors().tabs()).hasSize(1);
    assertThat(app.state().editors().asking()).isEmpty();
    assertThat(Files.readString(notes)).isEqualTo("hello\n");
    app.key("mod-w").settle().clickOn("Don't Save").settle();
    assertThat(app.state().editors().tabs()).isEmpty();
    assertThat(Files.readString(notes)).isEqualTo("hello\n");
  }
}
