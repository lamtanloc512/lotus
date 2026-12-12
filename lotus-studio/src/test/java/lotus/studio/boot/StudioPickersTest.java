package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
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
import lotus.studio.domain.pickers.PickerItem;
import lotus.studio.domain.pickers.PickerRules;
import lotus.studio.domain.pickers.TitlePicker;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.infrastructure.workspace.WorkspaceStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The title bar's pickers end to end, headless, on a real repository with two worktrees: the
 * project button opens the worktree picker, which lists both and checks the open one, and choosing
 * the other opens its folder; the branch button lists the branches and the other worktree; outside
 * a repository the project button lists the projects opened before, kept on disk for the next
 * launch; New Session in a Worktree makes a worktree beside the repository and opens it with a
 * fresh session. Skipped when git is not installed.
 */
@QuarkusTest
class StudioPickersTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject Inbox inbox;
  @Inject WorkspaceStore store;

  private Path parent;
  private Path shop;
  private Path wip;

  @BeforeEach
  void make() throws Exception {
    assumeTrue(git(Path.of("."), "--version") == 0, "git is not installed");
    store.flush();
    delete(folder.root());
    parent = Files.createTempDirectory("studio-pickers").toRealPath();
    shop = Files.createDirectories(parent.resolve("shop"));
    wip = parent.resolve("shop-wip");
    Files.writeString(shop.resolve("a.txt"), "one\n");
    assertThat(git(shop, "init", "-q", "-b", "main")).isZero();
    assertThat(git(shop, "config", "user.name", "Ada")).isZero();
    assertThat(git(shop, "config", "user.email", "ada@example.com")).isZero();
    assertThat(git(shop, "config", "commit.gpgsign", "false")).isZero();
    assertThat(git(shop, "add", "-A")).isZero();
    assertThat(git(shop, "commit", "-q", "-m", "First")).isZero();
    assertThat(git(shop, "worktree", "add", "-q", "-b", "wip", wip.toString())).isZero();
    inbox.drain();
  }

  @AfterEach
  void clean() throws IOException {
    store.flush();
    if (parent != null) {
      delete(parent);
    }
    delete(folder.root());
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

  private static void delete(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private Headless<Studio, Message> start() {
    return Headless.start(
            programs.get(), Size.of(1200, 700), TextMeasurer.monospace(), Platform.MAC)
        .settle();
  }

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

  private static List<String> rows(Studio s) {
    return PickerRules.rows(s.pickers().open().orElseThrow()).stream()
        .map(PickerItem::name)
        .toList();
  }

  @Test
  void theProjectButtonListsTheWorktreesAndChoosingTheOtherOpensIt() throws Exception {
    var app = start().send(new FilesMessage.Open(shop)).settle();
    until(app, s -> s.git().repo().isPresent());
    app.press("shop").settle();
    until(app, s -> s.pickers().open().map(o -> o.items().size() == 2).orElse(false));
    var o = app.state().pickers().open().orElseThrow();
    assertThat(o.kind()).isEqualTo(TitlePicker.Kind.WORKTREE);
    assertThat(rows(app.state())).containsExactly("shop", "shop-wip");
    assertThat(PickerRules.rows(o).get(o.selected()).name()).isEqualTo("shop");
    assertThat(app.dump()).contains("title-picker-text").contains("text \"shop-wip\"");
    app.key("down").settle().key("enter").settle();
    until(app, s -> s.folder().root().equals(Optional.of(wip)));
    assertThat(app.state().pickers().open()).isEmpty();
    until(app, s -> s.git().repo().isPresent() && s.pickers().owner().isPresent());
    assertThat(app.state().pickers().projects()).containsExactly(shop);
    assertThat(PickerRules.branch(app.state())).contains("wip");
    app.press("shop-wip").settle();
    until(app, s -> s.pickers().open().map(p -> p.items().size() == 2).orElse(false));
    var again = app.state().pickers().open().orElseThrow();
    assertThat(PickerRules.rows(again).get(again.selected()).name()).isEqualTo("shop-wip");
  }

  @Test
  void aNewSessionInAWorktreeOpensAFreshCheckoutBesideTheRepository() throws Exception {
    var app = start().send(new FilesMessage.Open(shop)).settle();
    until(app, s -> s.git().repo().isPresent());
    app.send(new AgentMessage.NewWorktreeSession()).settle();
    until(
        app,
        s ->
            s.folder()
                .root()
                .map(r -> r.getFileName().toString().startsWith("shop-2"))
                .orElse(false));
    var made = app.state().folder().root().orElseThrow();
    assertThat(made.getParent()).isEqualTo(parent);
    assertThat(made.resolve("a.txt")).hasContent("one\n");
    until(app, s -> s.git().repo().isPresent() && s.pickers().owner().isPresent());
    assertThat(PickerRules.branch(app.state()))
        .hasValueSatisfying(b -> assertThat(b).startsWith("lotus/"));
    assertThat(app.state().pickers().projects()).containsExactly(shop);
    var a = app.state().agent();
    assertThat(a.beside()).isTrue();
    assertThat(a.sessions()).singleElement().satisfies(x -> assertThat(x.items()).isEmpty());
    assertThat(app.state().toasts().shown())
        .anySatisfy(t -> assertThat(t.title()).isEqualTo("New worktree"));
  }

  @Test
  void theBranchButtonListsTheBranchesAndTheOtherWorktree() throws Exception {
    var app = start().send(new FilesMessage.Open(shop)).settle();
    until(app, s -> s.git().repo().isPresent());
    app.press("main").settle();
    until(app, s -> s.pickers().open().map(o -> !o.items().isEmpty()).orElse(false));
    assertThat(rows(app.state())).containsExactly("main", "wip", "shop-wip", "Create Branch…");
    app.type("wip").settle().key("enter").settle();
    until(app, s -> s.folder().root().equals(Optional.of(wip)));
  }

  @Test
  void outsideARepositoryTheProjectButtonListsTheProjectsKept() throws Exception {
    var blog = Files.createDirectories(parent.resolve("blog"));
    var notes = Files.createDirectories(parent.resolve("notes"));
    var app = start().send(new FilesMessage.Open(blog)).settle();
    until(app, s -> s.pickers().owner().isPresent());
    app.send(new FilesMessage.Open(notes)).settle();
    until(app, s -> s.pickers().projects().size() == 2);
    app.press("notes").settle();
    assertThat(rows(app.state())).containsExactly("notes", "blog", "Open Folder…");
    app.type("blo").settle().key("enter").settle();
    until(app, s -> s.folder().root().equals(Optional.of(blog)));
    until(app, s -> Files.isRegularFile(folder.projects()));
    assertThat(Files.readAllLines(folder.projects()))
        .containsExactly(blog.toString(), notes.toString());
    var next = start();
    assertThat(next.state().pickers().projects()).containsExactly(blog, notes);
  }
}
