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
 * The key map and the palette end to end, headless, as a Mac: ⌘K ⌘T opens Select Color Theme, a
 * stroke that continues no sequence cancels it, ⌘T alone does nothing, and ⇧⌘P, "save", Enter saves
 * the open file.
 */
@QuarkusTest
class StudioKeysTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;

  private Path project;
  private Path notes;

  @BeforeEach
  void make() throws IOException {
    delete(folder.root());
    project = Files.createTempDirectory("studio-keys").toRealPath();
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

  private Headless<Studio, Message> app() {
    return Headless.start(
            programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
        .settle();
  }

  @Test
  void commandKThenCommandTOpensSelectColorTheme() {
    var app = app();
    app.key("mod-k").settle();
    assertThat(app.state().commands().waitingLabel()).contains("⌘K …");
    assertThat(app.dump()).contains("⌘K …");
    app.key("mod-t").settle();
    assertThat(app.state().picker()).isPresent();
    assertThat(app.state().commands().waiting()).isEmpty();
  }

  @Test
  void anUnknownSecondStrokeCancelsAndCommandTAloneDoesNothing() {
    var app = app();
    app.key("mod-k").settle().key("x").settle();
    assertThat(app.state().commands().waiting()).isEmpty();
    app.key("mod-t").settle().advance(Duration.ofSeconds(2)).settle();
    assertThat(app.state().picker()).isEmpty();
  }

  @Test
  void thePaletteRunsSaveOnTheOpenFile() throws IOException {
    var app =
        app()
            .send(new FilesMessage.Open(project))
            .settle()
            .send(new FilesMessage.Select(notes))
            .settle();
    app.type("Hi ").settle();
    assertThat(app.state().editors().current().orElseThrow().dirty()).isTrue();
    app.key("mod-shift-p").settle();
    assertThat(app.state().commands().palette()).isPresent();
    assertThat(app.dump()).contains("Open Folder…", "⌘O", "Save", "Open in Terminal", "⌘K R");
    app.type("save").settle().key("enter").settle();
    assertThat(app.state().commands().palette()).isEmpty();
    assertThat(Files.readString(notes)).isEqualTo("Hi hello\n");
    assertThat(app.state().editors().current().orElseThrow().dirty()).isFalse();
  }

  @Test
  void escapeClosesThePaletteAndChangesNothing() {
    var app = app();
    var before = app.state();
    app.key("mod-shift-p").settle().type("open").settle().key("escape").settle();
    assertThat(app.state().commands()).isEqualTo(before.commands());
  }
}
