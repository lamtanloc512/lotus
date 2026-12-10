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
import java.util.List;
import java.util.function.Predicate;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The language servers end to end, headless, with {@link FakeLanguages} in place of real servers: a
 * Java file opened, edited, saved and closed is told to its server in that order; a Kotlin file,
 * which no installed server serves, says so once.
 */
@QuarkusTest
class StudioLspTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject Inbox inbox;
  @Inject FakeLanguages servers;

  private Path project;
  private Path main;

  @BeforeEach
  void make() throws IOException {
    delete(folder.root());
    servers.reset();
    project = Files.createTempDirectory("studio-lsp").toRealPath();
    main = project.resolve("Main.java");
    Files.writeString(main, "class Main {\n  int x;\n}\n");
    inbox.drain();
  }

  @AfterEach
  void clean() throws IOException {
    delete(project);
  }

  static void delete(Path dir) throws IOException {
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
        .send(new FilesMessage.Select(main))
        .settle();
  }

  /** Feeds the inbox and runs the clock until {@code done}, or fails after a while. */
  private void until(Headless<Studio, Message> app, Predicate<Studio> done) throws Exception {
    var deadline = Instant.now().plus(Duration.ofSeconds(10));
    while (!done.test(app.state()) && Instant.now().isBefore(deadline)) {
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle().advance(Duration.ofMillis(100)).settle();
      Thread.sleep(20);
    }
    assertThat(done.test(app.state())).as("reached in time").isTrue();
  }

  @Test
  void aFileOpenedEditedSavedAndClosedIsToldInOrder() throws Exception {
    var app = opened();
    assertThat(servers.text(main)).contains("class Main {\n  int x;\n}\n");
    app.type("// ").settle();
    assertThat(servers.text(main)).contains("// class Main {\n  int x;\n}\n");
    app.key("mod-s").settle();
    app.key("mod-w").settle();
    assertThat(servers.told())
        .containsSubsequence(
            "open Main.java", "change Main.java", "save Main.java", "close Main.java");
    assertThat(servers.text(main)).isEmpty();
  }

  @Test
  void aServerReportsProblemsAndItsState() throws Exception {
    var app = opened();
    servers.report(Lsp.Status.ready("java", "JDT LS"));
    servers.report(
        new Lsp.Diagnostics(
            main,
            List.of(
                new Lsp.Diagnostic(
                    new Lsp.Span(new Lsp.Pos(1, 2), new Lsp.Pos(1, 5)),
                    Lsp.Severity.ERROR,
                    "int is not allowed here",
                    "javac"))));
    until(app, s -> !s.lsp().of(main).isEmpty());
    assertThat(app.state().lsp().status()).containsEntry("java", "JDT LS ready");
    servers.report(new Lsp.Diagnostics(main, List.of()));
    until(app, s -> s.lsp().problems().isEmpty());
  }

  @Test
  void aLanguageWithNoServerIsSaidOnce() throws Exception {
    var kt = project.resolve("Main.kt");
    Files.writeString(kt, "fun main() {}\n");
    var other = project.resolve("Other.kt");
    Files.writeString(other, "val x = 1\n");
    var app = opened().send(new FilesMessage.Select(kt)).settle();
    assertThat(app.state().notice()).contains("kotlin").contains("brew install kotlin-lsp");
    assertThat(app.state().lsp().told()).containsExactly("kotlin");
    assertThat(Lsp.Status.stateOf(app.state().lsp().status().get("kotlin")))
        .isEqualTo(Lsp.ServerState.MISSING);
    var said = app.state().notice();
    app.send(new FilesMessage.Select(other)).settle();
    assertThat(app.state().lsp().told()).containsExactly("kotlin");
    assertThat(app.state().notice()).isEqualTo(said);
  }
}
