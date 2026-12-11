package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import lotus.agent.AgentEvent;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.review.ReviewMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Reviewing a session's changes end to end, headless, on a real repository made for the test: the
 * files the agent changed are asked of git, the diff of the one shown is read from disk, another
 * one picked is read in its turn, a file the session put back drops out, and the commit goes
 * through git and closes the panel. Skipped when git is not installed.
 */
@QuarkusTest
class StudioReviewTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject Inbox inbox;

  private Path project;

  @BeforeEach
  void make() throws Exception {
    assumeTrue(git(Path.of("."), "--version") == 0, "git is not installed");
    delete(folder.root());
    project = Files.createTempDirectory("studio-review").toRealPath();
    Files.writeString(project.resolve("a.txt"), "one\ntwo\nthree\n");
    Files.writeString(project.resolve("b.txt"), "left\nright\n");
    assertThat(git(project, "init", "-q", "-b", "main")).isZero();
    assertThat(git(project, "config", "user.name", "Ada")).isZero();
    assertThat(git(project, "config", "user.email", "ada@example.com")).isZero();
    assertThat(git(project, "config", "commit.gpgsign", "false")).isZero();
    assertThat(git(project, "add", "-A")).isZero();
    assertThat(git(project, "commit", "-q", "-m", "First")).isZero();
    inbox.drain();
  }

  @AfterEach
  void clean() throws IOException {
    if (project != null) {
      delete(project);
    }
  }

  private static int git(Path in, String... args) throws Exception {
    var command = new ArrayList<String>();
    command.add("git");
    command.addAll(List.of(args));
    try {
      var p = new ProcessBuilder(command).directory(in.toFile()).redirectErrorStream(true).start();
      p.getInputStream().readAllBytes();
      return p.waitFor();
    } catch (IOException missing) {
      return -1;
    }
  }

  private static String gitOut(Path in, String... args) throws Exception {
    var command = new ArrayList<String>();
    command.add("git");
    command.addAll(List.of(args));
    var p = new ProcessBuilder(command).directory(in.toFile()).start();
    var out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    p.waitFor();
    return out;
  }

  private static void delete(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /** The window on the project, with the agent's session told {@code changed}. */
  private Headless<Studio, Message> start(String... changed) throws IOException {
    var app =
        Headless.start(programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
            .settle();
    app.send(new FilesMessage.Open(project)).settle();
    var before = "one\ntwo\nthree\n";
    for (var file : changed) {
      var after = Files.readString(project.resolve(file));
      app.send(new AgentMessage.Event("s1", new AgentEvent.FileChanged(file, before, after)))
          .settle();
    }
    return app;
  }

  /** Feeds the inbox and runs the clock until {@code done}, or fails after a while. */
  private void until(Headless<Studio, Message> app, Predicate<Studio> done) throws Exception {
    var deadline = Instant.now().plus(Duration.ofSeconds(20));
    while (!done.test(app.state()) && Instant.now().isBefore(deadline)) {
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle().advance(Duration.ofMillis(300)).settle();
      Thread.sleep(50);
    }
    assertThat(done.test(app.state())).as("reached in time").isTrue();
  }

  @Test
  void theChangesTheAgentMadeAreListedWithTheDiffOfTheFirst() throws Exception {
    Files.writeString(project.resolve("a.txt"), "one\ntwo, changed\nthree\n");
    var app = start("a.txt");
    app.send(new ReviewMessage.Open("s1")).settle();
    until(app, s -> s.review().flatMap(r -> r.patch()).isPresent());

    var review = app.state().review().orElseThrow();
    assertThat(review.files()).containsExactly("a.txt");
    assertThat(review.shown()).contains("a.txt");
    assertThat(review.patch().orElseThrow().hunks()).hasSize(1);
    assertThat(review.selected()).containsExactly("a.txt");
    var dump = app.dump();
    assertThat(dump).contains("Review changes").contains("a.txt").contains("two, changed");
  }

  @Test
  void pickingAnotherFileReadsItsDiffInItsTurn() throws Exception {
    Files.writeString(project.resolve("a.txt"), "one\ntwo, changed\nthree\n");
    Files.writeString(project.resolve("b.txt"), "left\nright, changed\n");
    var app = start("a.txt", "b.txt");
    app.send(new ReviewMessage.Open("s1")).settle();
    until(app, s -> s.review().flatMap(r -> r.patch()).isPresent());
    assertThat(app.dump()).contains("two, changed");

    app.send(new ReviewMessage.Pick("b.txt")).settle();
    until(
        app,
        s ->
            s.review()
                .filter(r -> r.patch().isPresent())
                .filter(r -> r.shown().orElseThrow().equals("b.txt"))
                .isPresent());
    assertThat(app.state().review().orElseThrow().patch().orElseThrow().hunks()).hasSize(1);
    assertThat(app.dump()).contains("right, changed").doesNotContain("two, changed");
  }

  @Test
  void aFileTheSessionPutBackIsNotListed() throws Exception {
    var app = start("a.txt");
    assertThat(app.state().review()).isEmpty();
    app.send(new ReviewMessage.Open("s1")).settle();
    until(app, s -> s.review().isPresent());
    var deadline = Instant.now().plus(Duration.ofSeconds(10));
    while (!app.state().review().orElseThrow().files().isEmpty()
        && Instant.now().isBefore(deadline)) {
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle().advance(Duration.ofMillis(200)).settle();
      Thread.sleep(30);
    }
    assertThat(app.state().review().orElseThrow().files()).isEmpty();
    assertThat(app.dump()).contains("The session changed no file.");
  }

  @Test
  void theChosenFilesAreCommittedWithTheMessageWritten() throws Exception {
    Files.writeString(project.resolve("a.txt"), "one\ntwo, changed\nthree\n");
    var app = start("a.txt");
    app.send(new ReviewMessage.Open("s1")).settle();
    until(app, s -> s.review().flatMap(r -> r.patch()).isPresent());

    app.send(new ReviewMessage.Typed("Change two\n\nThe agent did.")).settle();
    app.send(new ReviewMessage.Commit()).settle();
    until(app, s -> s.review().isEmpty());

    assertThat(app.state().notice()).contains("Committed");
    assertThat(gitOut(project, "log", "--format=%s")).startsWith("Change two");
    assertThat(gitOut(project, "log", "--format=%s").lines().count()).isEqualTo(2);
    assertThat(gitOut(project, "status", "--porcelain")).isEmpty();
  }

  @Test
  void aCommitWithNothingChosenSaysSoAndLeavesTheReviewOpen() throws Exception {
    Files.writeString(project.resolve("a.txt"), "one\ntwo, changed\nthree\n");
    var app = start("a.txt");
    app.send(new ReviewMessage.Open("s1")).settle();
    until(app, s -> s.review().flatMap(r -> r.patch()).isPresent());

    app.send(new ReviewMessage.Toggle("a.txt")).settle();
    app.send(new ReviewMessage.Typed("Nothing chosen")).settle();
    app.send(new ReviewMessage.Commit()).settle().advance(Duration.ofSeconds(1)).settle();

    assertThat(app.state().review()).isPresent();
    assertThat(app.state().review().orElseThrow().error())
        .contains("Pick at least one file to commit.");
    assertThat(app.dump()).contains("Pick at least one file to commit.");
    assertThat(gitOut(project, "log", "--format=%s").lines().count()).isEqualTo(1);
  }

  @Test
  void aCommentOnALineGoesWithTheCommit() throws Exception {
    Files.writeString(project.resolve("a.txt"), "one\ntwo, changed\nthree\n");
    var app = start("a.txt");
    app.send(new ReviewMessage.Open("s1")).settle();
    until(app, s -> s.review().flatMap(r -> r.patch()).isPresent());

    app.send(new ReviewMessage.ChooseSpot(0, 1)).settle();
    app.send(new ReviewMessage.CommentTyped("Say what changed here.")).settle();
    app.send(new ReviewMessage.Typed("Change two")).settle();
    assertThat(app.dump())
        .contains("Say what changed here.")
        .contains("1 comment goes with the commit");

    app.send(new ReviewMessage.Commit()).settle();
    until(app, s -> s.review().isEmpty());

    var message = gitOut(project, "log", "-1", "--format=%B");
    assertThat(message)
        .contains("Change two")
        .contains("Reviewed:")
        .contains("Say what changed here.");
  }

  @Test
  void escapingThePanelClosesIt() throws Exception {
    Files.writeString(project.resolve("a.txt"), "one\ntwo, changed\nthree\n");
    var app = start("a.txt");
    app.send(new ReviewMessage.Open("s1")).settle();
    until(app, s -> s.review().isPresent());

    app.key("escape").settle().advance(Duration.ofSeconds(1)).settle();

    assertThat(app.state().review()).isEmpty();
    assertThat(app.dump()).doesNotContain("Review changes");
  }
}
