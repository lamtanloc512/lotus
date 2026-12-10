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
import java.util.Optional;
import java.util.function.Predicate;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.TextRange;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.search.FindMessage;
import lotus.studio.domain.search.Phase;
import lotus.studio.domain.search.ProjectSearchMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Find and replace end to end, headless, as a Mac: ⌘F finds in the shown file as typed and ⌘G steps
 * through the matches, ⌥⌘F replaces all, Escape closes; ⇧⌘F searches the folder's files, leaving
 * build output out, a result opens its file with the match selected, and Replace All rewrites the
 * closed files on disk and changes an open one only in its tab.
 */
@QuarkusTest
class StudioFindTest {

  @Inject StudioHome folder;
  @Inject Inbox inbox;
  @Inject Instance<Program<Studio, Message>> programs;

  private Path project;
  private Path notes;
  private Path main;

  @BeforeEach
  void make() throws IOException {
    delete(folder.root());
    project = Files.createTempDirectory("studio-find").toRealPath();
    notes = project.resolve("notes.txt");
    Files.writeString(notes, "apple pie\nbanana apple\ncherry\n");
    main = project.resolve("src/Main.java");
    Files.createDirectories(main.getParent());
    Files.writeString(main, "class Main { String apple = \"apple\"; }\n");
    Files.createDirectories(project.resolve("target"));
    Files.writeString(project.resolve("target/out.txt"), "apple\n");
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

  private Headless<Studio, Message> app() {
    return Headless.start(
            programs.get(), Size.of(1100, 700), TextMeasurer.monospace(), Platform.MAC)
        .settle();
  }

  /** Feeds {@code app} from the inbox until {@code done} holds, or a while. */
  private void await(Headless<Studio, Message> app, Predicate<Studio> done)
      throws InterruptedException {
    var deadline = Instant.now().plus(Duration.ofSeconds(20));
    while (!done.test(app.state()) && Instant.now().isBefore(deadline)) {
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle();
      Thread.sleep(20);
    }
    for (var m : inbox.drain()) {
      app.send(m);
    }
    app.settle();
  }

  @Test
  void findStepsThroughMatchesAndReplacesAll() {
    var app = app().send(new FilesMessage.Open(project)).settle();
    app.send(new EditorMessage.Open(notes)).settle();
    app.key("mod-f").settle().type("apple").settle();
    assertThat(app.state().find().bar().open()).isTrue();
    assertThat(app.dump()).contains("2 matches");
    assertThat(app.state().find().reveal().orElseThrow().range()).isEqualTo(new TextRange(0, 5));
    app.key("mod-g").settle();
    assertThat(app.state().find().reveal().orElseThrow().range()).isEqualTo(new TextRange(17, 22));
    app.key("mod-g").settle();
    assertThat(app.state().find().reveal().orElseThrow().range()).isEqualTo(new TextRange(0, 5));
    app.key("mod-alt-f").settle();
    assertThat(app.state().find().bar().replacing()).isTrue();
    app.send(new FindMessage.ReplaceTyped("pear")).settle();
    app.clickOn("All").settle();
    var doc = app.state().editors().current().orElseThrow();
    assertThat(doc.dirty()).isTrue();
    assertThat(app.state().notice()).isEqualTo("Replaced 2 matches");
    app.key("escape").settle();
    assertThat(app.state().find().bar().open()).isFalse();
  }

  @Test
  void findInFilesOpensAResultAndReplacesAcrossFiles() throws Exception {
    var app = app().send(new FilesMessage.Open(project)).settle();
    await(app, s -> s.quickOpen().index().isPresent());
    app.send(new EditorMessage.Open(notes)).settle();
    app.key("mod-shift-f").settle();
    assertThat(app.state().find().project().shown()).isTrue();
    assertThat(app.dump()).contains("SEARCH");
    app.type("apple").settle().key("enter").settle();
    await(
        app,
        s -> s.find().project().phase() instanceof Phase.Done && s.find().project().count() == 4);
    var p = app.state().find().project();
    assertThat(p.count()).isEqualTo(4);
    assertThat(p.results()).extracting(f -> f.file()).containsExactlyInAnyOrder(notes, main);
    assertThat(app.dump()).contains("4 results in 2 files");
    var first = p.results().stream().filter(f -> f.file().equals(main)).findFirst().orElseThrow();
    app.send(new ProjectSearchMessage.Open(main, first.hits().getFirst())).settle();
    await(app, s -> s.editors().shown().equals(Optional.of(main)));
    assertThat(app.state().editors().shown()).contains(main);
    assertThat(app.state().find().reveal().orElseThrow().file()).isEqualTo(main);
    app.send(new EditorMessage.Close(main)).settle();
    app.send(new ProjectSearchMessage.ReplaceTyped("plum")).settle();
    app.clickOn("Replace All").settle();
    await(app, s -> s.notice().startsWith("Replaced"));
    assertThat(app.state().notice()).isEqualTo("Replaced 4 matches in 2 files");
    assertThat(Files.readString(notes)).isEqualTo("apple pie\nbanana apple\ncherry\n");
    assertThat(app.state().editors().tab(notes).orElseThrow().dirty()).isTrue();
    assertThat(Files.readString(main)).isEqualTo("class Main { String plum = \"plum\"; }\n");
    assertThat(Files.readString(project.resolve("target/out.txt"))).isEqualTo("apple\n");
  }
}
