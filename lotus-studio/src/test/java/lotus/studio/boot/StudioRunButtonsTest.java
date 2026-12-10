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
import lotus.core.Interaction;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.infrastructure.workspace.WorkspaceStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The run buttons end to end, headless, on a real folder: a button on a test class, its test and
 * its entry point, none with {@code gutter.runnables} off, and a press on a test with no build says
 * so and runs nothing.
 */
@QuarkusTest
class StudioRunButtonsTest {

  @Inject StudioHome home;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject WorkspaceStore store;
  @Inject Inbox inbox;

  private Path project;
  private Path test;

  @BeforeEach
  void make() throws IOException {
    store.flush();
    delete(home.root());
    project = Files.createTempDirectory("studio-run").toRealPath();
    test = Files.createDirectories(project.resolve("src/app")).resolve("MathTest.java");
    Files.writeString(
        test,
        """
        package app;

        class MathTest {
            @Test
            void adds() {
            }

            public static void main(String[] args) {
            }
        }
        """);
    inbox.drain();
  }

  @AfterEach
  void clean() throws IOException {
    store.flush();
    delete(project);
    delete(home.root());
  }

  private static void delete(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private Headless<Studio, Message> open() {
    return Headless.start(
            programs.get(), Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
        .settle()
        .send(new FilesMessage.Open(project))
        .settle()
        .send(new EditorMessage.Open(test))
        .settle();
  }

  private static Interaction.EditorView editor(Headless<Studio, Message> app) {
    return app.overlay().editors().values().iterator().next();
  }

  @Test
  void theClassItsTestAndItsMainEachHaveAButtonOnTheirLine() {
    var v = editor(open());
    var ys = v.gutterView().buttons().stream().map(b -> b.cell().y()).toList();
    assertThat(ys).containsExactly(v.rows().get(2).y(), v.rows().get(4).y(), v.rows().get(7).y());
  }

  @Test
  void theSettingTakesTheButtonsAway() {
    var app = open();
    app.send(new SettingsMessage.Set("gutter.runnables", "false")).settle();
    assertThat(editor(app).gutterView().buttons()).isEmpty();
  }

  @Test
  void pressingATestWithNoBuildSaysSoAndRunsNothing() {
    var app = open();
    var cell = editor(app).gutterView().buttons().get(1).cell();
    app.click(cell.x() + cell.width() / 2, cell.y() + cell.height() / 2).settle();
    app.advance(Duration.ofMillis(200)).settle();
    assertThat(app.state().terminals().tabs()).isEmpty();
    assertThat(app.state().tasks().last()).isEmpty();
    assertThat(app.dump()).contains("Lotus Studio cannot tell how to run this");
  }
}
