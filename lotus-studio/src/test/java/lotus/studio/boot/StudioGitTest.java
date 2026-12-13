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
import lotus.api.InlineBlock;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.Git;
import lotus.git.Gutter;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.git.Base;
import lotus.studio.domain.git.BlameRules;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.git.HunkMessage;
import lotus.studio.domain.git.Repo;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Git end to end, headless, on a real repository made for the test (git init, one commit) with the
 * beans the container finds: the status reaches the Git page and the folder tints, a changed file
 * shows its marks in the gutter and its blame, staging and committing go through git and the status
 * follows, and a commit made outside reaches the window through the git folders' watcher. Skipped
 * when git is not installed.
 */
@QuarkusTest
class StudioGitTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject Inbox inbox;

  private Path project;

  @BeforeEach
  void make() throws Exception {
    assumeTrue(git(Path.of("."), "--version") == 0, "git is not installed");
    delete(folder.root());
    project = Files.createTempDirectory("studio-git").toRealPath();
    Files.writeString(project.resolve("a.txt"), "one\ntwo\nthree\n");
    Files.writeString(project.resolve(".gitignore"), "build/\n");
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

  private Headless<Studio, Message> start() {
    return Headless.start(
            programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
        .settle();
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

  private static Repo repo(Studio s) {
    return s.git().repo().orElseThrow();
  }

  @Test
  void aChangedFileShowsOnThePageWithItsTintMarksAndBlame() throws Exception {
    Files.writeString(project.resolve("a.txt"), "one\nTWO\nthree\nfour\n");
    var app = start().send(new FilesMessage.Open(project)).settle();
    until(app, s -> s.git().repo().isPresent());
    assertThat(repo(app.state()).tint(project.resolve("a.txt"), false)).contains(Git.Tint.MODIFIED);
    app.send(new GitPageMessage.Show(true)).settle();
    assertThat(app.dump()).contains("text \"CHANGES\"").contains("text \"a.txt\"");
    app.send(new EditorMessage.Open(project.resolve("a.txt"))).settle();
    until(
        app,
        s ->
            s.editors().current().orElseThrow() instanceof Tab.Doc d
                && GitRules.marks(s.git(), d).size() == 2);
    var d = (Tab.Doc) app.state().editors().current().orElseThrow();
    var marks = GitRules.marks(app.state().git(), d);
    assertThat(marks.get(0).kind()).isEqualTo(Gutter.Kind.MODIFIED);
    assertThat(marks.get(0).from()).isEqualTo(1);
    assertThat(marks.get(1).kind()).isEqualTo(Gutter.Kind.ADDED);
    assertThat(marks.get(1).from()).isEqualTo(3);
    until(app, s -> BlameRules.lineCommit(s.git(), d).isPresent());
    assertThat(BlameRules.lineCommit(app.state().git(), d).orElseThrow().summary())
        .isEqualTo("First");
  }

  @Test
  void theRightPanelsChangesListWhatGitSaysIsChanged() throws Exception {
    Files.writeString(project.resolve("a.txt"), "one\nTWO\nthree\n");
    Files.writeString(project.resolve("b.txt"), "new\n");
    var app = start().send(new FilesMessage.Open(project)).settle();
    until(app, s -> s.git().repo().isPresent() && repo(s).status().entries().size() == 2);
    app.send(new WindowMessage.ShowAgent()).settle().send(new WindowMessage.ShowRight()).settle();
    var dump = app.dump();
    assertThat(dump).contains("text \"Changes\"", "text \"2 files\"");
    assertThat(dump).contains("text \"a.txt\"", "text \"b.txt\"", "text \"M\"", "text \"U\"");
    assertThat(dump).doesNotContain("The session has changed no file");
  }

  @Test
  void restoringAChangeActsAtOnceAndOneUndoBringsItBack() throws Exception {
    var changed = "one\nTWO\nthree\nfour\n";
    var file = project.resolve("a.txt");
    Files.writeString(file, changed);
    var app = start().send(new FilesMessage.Open(project)).settle();
    until(app, s -> s.git().repo().isPresent());
    app.send(new EditorMessage.Open(file)).settle();
    until(
        app,
        s ->
            s.editors().current().orElseThrow() instanceof Tab.Doc d
                && GitRules.marks(s.git(), d).size() == 2);
    var d = (Tab.Doc) app.state().editors().current().orElseThrow();
    var first = GitRules.marks(app.state().git(), d).getFirst();
    app.send(new HunkMessage.Restore(file, first.baseFrom())).settle();
    assertThat(text(app, file)).isEqualTo("one\ntwo\nthree\nfour\n");
    assertThat(app.state().folder().panel().alert()).isEmpty();
    assertThat(app.state().notice()).isEqualTo("Restored line 2");
    app.key("mod-z").settle();
    assertThat(text(app, file)).isEqualTo(changed);
  }

  @Test
  void anEditUndoneLeavesNoMarks() throws Exception {
    var file = project.resolve("a.txt");
    var app = start().send(new FilesMessage.Open(project)).settle();
    until(app, s -> s.git().repo().isPresent());
    app.send(new EditorMessage.Open(file)).settle();
    until(app, s -> s.git().files().get(file) instanceof Base.Based);
    app.key("down").settle();
    app.key("end").settle();
    app.type("abc").settle();
    app.advance(Duration.ofSeconds(1)).settle();
    app.key("enter").settle();
    app.type("def").settle();
    until(
        app,
        s -> !GitRules.marks(s.git(), (Tab.Doc) s.editors().current().orElseThrow()).isEmpty());
    assertThat(app.dump()).contains("gutterMarks=");
    for (int i = 0; i < 20 && !text(app, file).equals("one\ntwo\nthree\n"); i++) {
      app.key("mod-z").settle();
      app.advance(Duration.ofMillis(100)).settle();
    }
    assertThat(text(app, file)).isEqualTo("one\ntwo\nthree\n");
    app.advance(Duration.ofSeconds(1)).settle();
    for (var m : inbox.drain()) {
      app.send(m);
    }
    app.settle().advance(Duration.ofSeconds(1)).settle();
    assertThat(
            GitRules.marks(
                app.state().git(), (Tab.Doc) app.state().editors().current().orElseThrow()))
        .isEmpty();
    assertThat(app.dump()).doesNotContain("gutterMarks=");
  }

  @Test
  void anEditUndoneInAFileChangedElsewhereLeavesOnlyThatChange() throws Exception {
    var file = project.resolve("a.txt");
    Files.writeString(file, "one\ntwo\nthree\nfour\n");
    var app = start().send(new FilesMessage.Open(project)).settle();
    until(app, s -> s.git().repo().isPresent());
    app.send(new EditorMessage.Open(file)).settle();
    until(app, s -> s.git().files().get(file) instanceof Base.Based b && b.marks().size() == 1);
    app.key("down").settle();
    app.key("end").settle();
    app.type("abc").settle();
    app.advance(Duration.ofSeconds(1)).settle();
    app.key("enter").settle();
    app.type("def").settle();
    until(
        app,
        s -> GitRules.marks(s.git(), (Tab.Doc) s.editors().current().orElseThrow()).size() > 1);
    assertThat(app.dump()).contains("gutterMarks=");
    for (int i = 0; i < 20 && !text(app, file).equals("one\ntwo\nthree\nfour\n"); i++) {
      app.key("mod-z").settle();
      app.advance(Duration.ofMillis(100)).settle();
    }
    assertThat(text(app, file)).isEqualTo("one\ntwo\nthree\nfour\n");
    app.advance(Duration.ofSeconds(1)).settle();
    for (var m : inbox.drain()) {
      app.send(m);
    }
    app.settle().advance(Duration.ofSeconds(1)).settle();
    assertThat(
            GitRules.marks(
                app.state().git(), (Tab.Doc) app.state().editors().current().orElseThrow()))
        .hasSize(1);
  }

  @Test
  void theDiffOpensTheReviewWhereACommentGoesToTheAgent() throws Exception {
    Files.writeString(project.resolve("a.txt"), "one\nTWO\nthree\n");
    var app = start().send(new FilesMessage.Open(project)).settle();
    until(app, s -> s.git().repo().isPresent() && !repo(s).status().entries().isEmpty());
    app.send(new GitPageMessage.OpenDiff("a.txt", false)).settle();
    until(app, s -> s.git().diff().isPresent());
    app.press("Review…").settle();
    until(app, s -> s.review().isPresent() && s.review().get().patch().isPresent());
    assertThat(app.state().git().diff()).isEmpty();
    assertThat(app.state().review().get().files()).containsExactly("a.txt");
    var hunk = app.state().review().get().patch().get().hunks().getFirst();
    int added = 0;
    while (hunk.lines().get(added).kind() != lotus.git.Patch.Kind.ADDED) {
      added++;
    }
    app.send(new lotus.studio.domain.review.ReviewMessage.ChooseSpot(0, added)).settle();
    app.send(new lotus.studio.domain.review.ReviewMessage.CommentTyped("Keep it lower case"))
        .settle();
    assertThat(app.state().review().get().comments().getFirst().place()).isEqualTo("line 2: TWO");
    app.press("Send Comments to Agent").settle();
    assertThat(app.state().review()).isEmpty();
    var id = app.state().agent().session().id();
    assertThat(app.state().agent().drafts().get(id))
        .contains("a.txt, line 2: TWO")
        .contains("Keep it lower case");
  }

  @Test
  void theBlameWaitsForTheCaretToRestAsItsDelaySays() throws Exception {
    var file = project.resolve("a.txt");
    Files.writeString(file, "one\nTWO\nthree\nfour\n");
    var app = start().send(new FilesMessage.Open(project)).settle();
    app.send(new SettingsMessage.Set("git.inline_blame.delay_ms", "800")).settle();
    until(app, s -> s.git().repo().isPresent());
    app.send(new EditorMessage.Open(file)).settle();
    until(
        app,
        s ->
            s.editors().current().orElseThrow() instanceof Tab.Doc d
                && BlameRules.lineCommit(s.git(), d).isPresent());
    app.send(new EditorMessage.Caret(file, new Position(3, 1, 8, 0))).settle();
    var d = (Tab.Doc) app.state().editors().current().orElseThrow();
    assertThat(BlameRules.rested(app.state().git(), d, 800)).isFalse();
    app.advance(Duration.ofMillis(400)).settle();
    assertThat(BlameRules.rested(app.state().git(), d, 800)).isFalse();
    app.advance(Duration.ofMillis(500)).settle();
    assertThat(BlameRules.rested(app.state().git(), d, 800)).isTrue();
  }

  @Test
  void anOpenChangeShowsStageAndRestoreOnlyWithItsSetting() throws Exception {
    var file = project.resolve("a.txt");
    Files.writeString(file, "one\nTWO\nthree\n");
    var app = start().send(new FilesMessage.Open(project)).settle();
    until(app, s -> s.git().repo().isPresent());
    app.send(new EditorMessage.Open(file)).settle();
    until(
        app,
        s ->
            s.editors().current().orElseThrow() instanceof Tab.Doc d
                && GitRules.marks(s.git(), d).size() == 1);
    var d = (Tab.Doc) app.state().editors().current().orElseThrow();
    var mark = GitRules.marks(app.state().git(), d).getFirst();
    app.send(new HunkMessage.Toggle(file, mark.baseFrom())).settle();
    app.send(new EditorMessage.Caret(file, new Position(2, 1, 4, 0))).settle();
    assertThat(actions(app)).contains("Stage", "Restore", "Close");
    app.send(new SettingsMessage.Set("git.show_stage_restore_buttons", "false")).settle();
    assertThat(actions(app)).doesNotContain("Stage", "Restore").contains("Close");
  }

  /** The labels of the buttons on the open change at the caret. */
  private static List<String> actions(Headless<Studio, Message> app) {
    var bars = app.overlay().editors().values().iterator().next().toolbars();
    assertThat(bars).isNotEmpty();
    return bars.getFirst().block().actions().stream().map(InlineBlock.Action::label).toList();
  }

  @Test
  void aFetchRunsByItselfWhileItsSettingIsOn() throws Exception {
    var origin = Files.createTempDirectory("studio-origin").toRealPath();
    try {
      assertThat(git(origin, "init", "-q", "--bare")).isZero();
      assertThat(git(project, "remote", "add", "origin", origin.toString())).isZero();
      assertThat(git(project, "push", "-q", "origin", "main")).isZero();
      assertThat(git(project, "update-ref", "-d", "refs/remotes/origin/main")).isZero();
      var app = start().send(new FilesMessage.Open(project)).settle();
      until(app, s -> s.git().repo().filter(r -> r.origin().isPresent()).isPresent());
      app.send(new SettingsMessage.Set("git.auto_fetch.interval_secs", "15")).settle();
      app.send(new SettingsMessage.Set("git.auto_fetch.enabled", "false")).settle();
      assertThat(app.state().git().fetch().running()).isFalse();
      app.send(new SettingsMessage.Set("git.auto_fetch.enabled", "true")).settle();
      assertThat(app.state().git().fetch().running()).isTrue();
      var deadline = Instant.now().plus(Duration.ofSeconds(20));
      while (git(project, "rev-parse", "-q", "--verify", "refs/remotes/origin/main") != 0
          && Instant.now().isBefore(deadline)) {
        for (var m : inbox.drain()) {
          app.send(m);
        }
        app.settle().advance(Duration.ofSeconds(2)).settle();
        Thread.sleep(50);
      }
      assertThat(git(project, "rev-parse", "-q", "--verify", "refs/remotes/origin/main")).isZero();
      app.send(new SettingsMessage.Set("git.auto_fetch.enabled", "false")).settle();
      assertThat(app.state().git().fetch().running()).isFalse();
    } finally {
      delete(origin);
    }
  }

  private static String text(Headless<Studio, Message> app, Path file) {
    return ((Tab.Doc) app.state().editors().tab(file).orElseThrow()).text().toString();
  }

  @Test
  void stagingAndCommittingGoThroughGit() throws Exception {
    Files.writeString(project.resolve("b.txt"), "new\n");
    var app = start().send(new FilesMessage.Open(project)).settle();
    until(app, s -> s.git().repo().map(r -> r.changes() == 1).orElse(false));
    app.send(new GitPageMessage.Show(true)).settle();
    app.send(new GitPageMessage.Stage(List.of("b.txt"))).settle();
    until(
        app, s -> s.git().repo().map(r -> r.status().entries().getFirst().staged()).orElse(false));
    assertThat(app.dump()).contains("text \"STAGED CHANGES\"");
    app.send(new GitPageMessage.Typed("Add b")).settle();
    app.send(new GitPageMessage.Commit()).settle();
    until(app, s -> s.git().repo().map(r -> r.changes() == 0).orElse(false));
    assertThat(gitOut(project, "log", "--format=%s")).startsWith("Add b\n");
    assertThat(app.state().notice()).startsWith("Committed ");
    assertThat(app.dump()).contains("Nothing to commit");
  }

  @Test
  void aCommitMadeOutsideReachesTheWindow() throws Exception {
    var app = start().send(new FilesMessage.Open(project)).settle();
    until(app, s -> s.git().repo().isPresent());
    var head = repo(app.state()).head();
    Files.writeString(project.resolve("c.txt"), "c\n");
    assertThat(git(project, "add", "c.txt")).isZero();
    assertThat(git(project, "commit", "-q", "-m", "Outside")).isZero();
    until(app, s -> s.git().repo().map(r -> !r.head().equals(head)).orElse(false));
  }
}
