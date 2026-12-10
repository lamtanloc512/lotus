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
import java.util.Comparator;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The folder panel end to end, headless, on a real folder with the beans the container finds:
 * opening lists it, unfolding a folder shows what it holds, a file made on disk reaches the panel
 * through the watcher's event and the {@link Inbox}, and the folder is opened again at the next
 * launch.
 */
@QuarkusTest
class StudioFilesTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject Inbox inbox;

  private Path project;

  @BeforeEach
  void make() throws IOException {
    delete(folder.root());
    project = Files.createTempDirectory("studio-project").toRealPath();
    Files.createDirectories(project.resolve("src"));
    Files.writeString(project.resolve("src/App.java"), "class App {}\n");
    Files.writeString(project.resolve("README.md"), "# hi\n");
    inbox.drain();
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

  private Headless<Studio, Message> start() {
    return Headless.start(
            programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
        .settle();
  }

  @Test
  void openingListsTheFolderAndUnfoldingShowsWhatAFolderHolds() {
    var app = start().send(new FilesMessage.Open(project)).settle();
    assertThat(app.dump()).contains("text \"src\"").contains("text \"README.md\"");
    assertThat(app.dump()).doesNotContain("text \"App.java\"");
    app.send(new FilesMessage.Toggle(project.resolve("src"))).settle();
    assertThat(app.dump()).contains("text \"App.java\"");
  }

  @Test
  void aFileMadeOnDiskReachesThePanelThroughTheInbox() throws Exception {
    var app = start().send(new FilesMessage.Open(project)).settle();
    Files.writeString(project.resolve("NEW.txt"), "new\n");
    var deadline = Instant.now().plus(Duration.ofSeconds(15));
    while (!app.dump().contains("text \"NEW.txt\"") && Instant.now().isBefore(deadline)) {
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle();
      Thread.sleep(100);
    }
    assertThat(app.dump()).contains("text \"NEW.txt\"");
  }

  @Test
  void theFolderIsOpenedAgainAtTheNextLaunch() {
    start().send(new FilesMessage.Open(project)).settle();
    var again = start();
    assertThat(again.state().folder().root()).contains(project);
    assertThat(again.dump()).contains("text \"README.md\"");
  }
}
