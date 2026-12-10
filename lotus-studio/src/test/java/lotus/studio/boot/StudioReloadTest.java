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
import java.util.Set;
import java.util.function.Predicate;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Rope;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.OnDisk;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Open files follow the disk end to end, headless, on a real folder with the beans the container
 * finds: a file changed by something else reaches its tab through the watcher and the {@link
 * Inbox}; an edited tab asks instead; the editor's own ⌘S asks nothing; a file deleted keeps its
 * tab's text, and saving writes it again.
 */
@QuarkusTest
class StudioReloadTest {

  private static final Duration WAIT = Duration.ofSeconds(15);

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject Inbox inbox;

  private Path project;
  private Path notes;

  @BeforeEach
  void make() throws IOException {
    delete(folder.root());
    project = Files.createTempDirectory("studio-reload").toRealPath();
    Files.createDirectories(project.resolve("docs"));
    notes = project.resolve("docs/notes.txt");
    Files.writeString(notes, "hello\n");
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

  /** The folder open, {@code docs/notes.txt} open in a tab though its folder is folded. */
  private Headless<Studio, Message> opened() {
    return Headless.start(
            programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
        .settle()
        .send(new FilesMessage.Open(project))
        .settle()
        .send(new FilesMessage.Select(notes))
        .settle();
  }

  private static Tab.Doc doc(Headless<Studio, Message> app) {
    return (Tab.Doc) app.state().editors().current().orElseThrow();
  }

  /** What comes in through the inbox handed to {@code app} until {@code done} holds, or a while. */
  private boolean await(Headless<Studio, Message> app, Predicate<Headless<Studio, Message>> done)
      throws InterruptedException {
    return await(app, done, WAIT);
  }

  private boolean await(
      Headless<Studio, Message> app, Predicate<Headless<Studio, Message>> done, Duration wait)
      throws InterruptedException {
    var deadline = Instant.now().plus(wait);
    while (!done.test(app) && Instant.now().isBefore(deadline)) {
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle();
      Thread.sleep(100);
    }
    return done.test(app);
  }

  @Test
  void aFileChangedOnDiskShowsItsNewTextInItsTab() throws Exception {
    var app = opened();
    assertThat(app.state().folder().open()).doesNotContain(project.resolve("docs"));
    Files.writeString(notes, "hello from outside\n");
    assertThat(await(app, a -> doc(a).text().equals(Rope.of("hello from outside\n")))).isTrue();
    assertThat(app.dump()).contains("hello from outside");
    assertThat(doc(app).dirty()).isFalse();
  }

  @Test
  void anEditedFileChangedOnDiskAsksAndKeepsTheEdits() throws Exception {
    var app = opened().type("mine ").settle();
    Files.writeString(notes, "theirs\n");
    assertThat(await(app, a -> doc(a).onDisk() instanceof OnDisk.Changed)).isTrue();
    assertThat(doc(app).text()).isEqualTo(Rope.of("mine hello\n"));
    assertThat(app.dump()).contains("notes.txt changed on disk");
    app.clickOn("Reload").settle();
    assertThat(doc(app).text()).isEqualTo(Rope.of("theirs\n"));
    assertThat(app.dump()).doesNotContain("changed on disk");
  }

  @Test
  void theEditorsOwnSaveAsksNothing() throws Exception {
    var app = opened().type("saved ").settle().key("mod-s").settle();
    assertThat(Files.readString(notes)).isEqualTo("saved hello\n");
    await(app, a -> false, Duration.ofSeconds(4));
    app.send(new FilesMessage.Changed(Set.of(notes.getParent()))).settle();
    assertThat(doc(app).onDisk()).isEqualTo(OnDisk.SAME);
    assertThat(doc(app).dirty()).isFalse();
    assertThat(app.dump()).doesNotContain("changed on disk");
  }

  @Test
  void aDeletedFileKeepsItsTextAndSavingWritesItAgain() throws Exception {
    var app = opened();
    Files.delete(notes);
    assertThat(await(app, a -> doc(a).onDisk() instanceof OnDisk.Gone)).isTrue();
    assertThat(doc(app).text()).isEqualTo(Rope.of("hello\n"));
    assertThat(app.dump()).contains("notes.txt is no longer on disk");
    app.key("mod-s").settle();
    assertThat(Files.readString(notes)).isEqualTo("hello\n");
    assertThat(doc(app).onDisk()).isEqualTo(OnDisk.SAME);
  }
}
