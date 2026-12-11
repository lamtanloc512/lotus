package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import lotus.agent.FileChange;
import lotus.api.Anchor;
import lotus.api.Color;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Rect;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitCli;
import lotus.git.GitPort;
import lotus.kit.Icons;
import lotus.kit.Look;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Lotuspad on a real repository through {@link GitCli}: the installed git, run in a scratch folder
 * that does not depend on the machine's git configuration (author, branch name and every
 * configuration file come from the environment). Skipped, not failed, when git is not there. The
 * folder is opened by its unresolved path, which on macOS is a link ({@code /var} for {@code
 * /private/var}), as git prints the other.
 */
class GitEndToEndTest {

  private static final Theme THEME =
      Look.modern(false).theme(); // what a light system gets by default

  private Path root;
  private Path home;
  private GitCli engine;

  @BeforeTry
  void repository() throws IOException {
    home = Files.createTempDirectory("e2e-home");
    var env = new HashMap<String, String>();
    env.put("GIT_CONFIG_GLOBAL", home.resolve("none").toString());
    env.put("GIT_CONFIG_NOSYSTEM", "1");
    env.put("HOME", home.toString());
    env.put("XDG_CONFIG_HOME", home.resolve("xdg").toString());
    env.put("GIT_AUTHOR_NAME", "Lotus Test");
    env.put("GIT_AUTHOR_EMAIL", "lotus@example.com");
    env.put("GIT_COMMITTER_NAME", "Lotus Test");
    env.put("GIT_COMMITTER_EMAIL", "lotus@example.com");
    env.put("GIT_CONFIG_COUNT", "2");
    env.put("GIT_CONFIG_KEY_0", "init.defaultBranch");
    env.put("GIT_CONFIG_VALUE_0", "main");
    env.put("GIT_CONFIG_KEY_1", "commit.gpgsign");
    env.put("GIT_CONFIG_VALUE_1", "false");
    engine = GitCli.onPath().withEnvironment(env);
    Assume.that(engine.available());
    this.env = env;
    root = Files.createTempDirectory("e2e-repo"); // not resolved: the engine's paths are
    git("init", "-q");
    write(".gitignore", "build/\n*.log\n");
    write("a.txt", "one\ntwo\nthree\n");
    write("src/Main.java", "class Main {}\n");
    write("docs/readme.md", "# hi\n");
    git("add", "-A");
    git("commit", "-q", "-m", "first");
    write("a.txt", "one\nTWO\nthree\nfour\n");
    write("fresh.txt", "new\nfile\n");
    write("noise.log", "log\n");
    write("build/out.bin", "out\n");
  }

  private Map<String, String> env;

  @AfterTry
  void clean() throws IOException {
    for (var dir : List.of(root, home)) {
      if (dir != null && Files.exists(dir)) {
        try (var walk = Files.walk(dir)) {
          walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
      }
    }
  }

  private void git(String... args) throws IOException {
    var command = new ArrayList<String>();
    command.add(engine.program().toString());
    command.addAll(List.of(args));
    var builder = new ProcessBuilder(command).directory(root.toFile()).redirectErrorStream(true);
    builder.environment().putAll(env);
    var p = builder.start();
    var out = new String(p.getInputStream().readAllBytes());
    try {
      assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    assertThat(p.exitValue()).as("git %s: %s", List.of(args), out).isZero();
  }

  private void write(String file, String text) throws IOException {
    Files.createDirectories(root.resolve(file).getParent());
    Files.writeString(root.resolve(file), text);
  }

  private Headless<Pad.Model, Pad.Msg> pad() {
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            SessionStore.NONE,
            engine);
    return Headless.start(
            Lotuspad.program(root, THEME, Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1200, 800),
            TextMeasurer.monospace(),
            Platform.MAC)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .settle();
  }

  private static String marks(Headless<Pad.Model, Pad.Msg> app) {
    var dump = app.dump();
    int at = dump.indexOf(" gutterMarks=");
    return at < 0 ? "" : dump.substring(at + 13, dump.indexOf(' ', at + 1));
  }

  private static String colorOf(Headless<Pad.Model, Pad.Msg> app, String label) {
    var dump = app.dump();
    int at = dump.indexOf("text \"" + label + "\" [");
    var line = dump.substring(at, dump.indexOf('\n', at));
    int c = line.indexOf("color=");
    return line.substring(c + 6, c + 15);
  }

  private static String hex(Color c) {
    return GutterBarsTest.hex(c);
  }

  @Example
  void theTitleSwitchesWorktreesAndShowsTheCheckoutAndItsBranch() throws IOException {
    var linked = home.resolve("checkout-cart");
    git("worktree", "add", "-q", "-b", "feature/cart", linked.toString());
    var app = pad();
    var main = root.getFileName().toString();
    assertThat(app.access().dump())
        .contains("button \"Worktree " + main + "\"")
        .contains("button \"Branch main\"");
    app.press(main).settle();
    assertThat(app.access().dump())
        .contains("dialog \"Switch worktree\"")
        .contains("list_item \"" + main + "\" checked=on selected")
        .contains("list_item \"checkout-cart\"");
    app.type("feature/cart").settle().key("enter").settle();

    assertThat(app.state().root()).isEqualTo(linked.toRealPath());
    assertThat(app.access().dump())
        .contains("button \"Worktree checkout-cart\"")
        .contains("button \"Branch feature/cart\"");
    assertThat(engine.status(root).head().branch()).isEqualTo("main");
    app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
    assertThat(app.access().dump())
        .as("the Agent view has no pickers; its header's Environment names the checkout")
        .doesNotContain("button \"Worktree checkout-cart\"");
    Tooltips.press(app, "Environment").settle();
    assertThat(app.dump()).contains("text \"feature/cart\"").contains("text \"Worktree\"");
    app.key("escape").settle().send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    app.press("checkout-cart").settle();
    assertThat(app.access().dump())
        .contains("dialog \"Switch worktree\"")
        .contains("list_item \"checkout-cart\" checked=on selected")
        .contains("list_item \"" + main + "\"");
    app.key("enter").settle();
    assertThat(app.state().root()).isEqualTo(linked.toRealPath());
    app.press("checkout-cart").settle().type(main).key("enter").settle();
    assertThat(app.state().root()).isEqualTo(root.toRealPath());
    assertThat(app.access().dump())
        .contains("button \"Worktree " + main + "\"")
        .contains("button \"Branch main\"");
  }

  @Example
  void aRealRepositoryShowsBarsTintsAndFollowsACommit() throws IOException {
    var app = pad();
    var repo = app.state().projects().changes().repo().orElseThrow();
    assertThat(repo.top())
        .as("in the spelling of the folder that is open")
        .isEqualTo(root.toAbsolutePath().normalize());
    assertThat(repo.head()).hasSize(40);

    assertThat(colorOf(app, "a.txt")).isEqualTo(hex(THEME.warning())); // modified
    assertThat(colorOf(app, "fresh.txt")).isEqualTo(hex(THEME.success())); // untracked
    assertThat(colorOf(app, "noise.log"))
        .isEqualTo(hex(THEME.mutedForeground().withAlpha(0.7))); // ignored
    assertThat(colorOf(app, "build")).isEqualTo(hex(THEME.mutedForeground().withAlpha(0.7)));
    assertThat(colorOf(app, "src")).isEqualTo(hex(THEME.foreground())); // clean

    app.doubleClick("a.txt").settle();
    assertThat(marks(app)).isEqualTo("1..2=" + hex(THEME.info()) + ",3..4=" + hex(THEME.success()));
    app.key("cmd-down").type("five").frame();
    assertThat(marks(app)).contains("3..5=" + hex(THEME.success()));

    app.doubleClick("fresh.txt").settle();
    assertThat(marks(app)).isEqualTo("0..2=" + hex(THEME.success()));

    app.key(TestKeys.of("view.tab-1"))
        .frame()
        .key("mod-z")
        .frame(); // back in a.txt, the typed word undone
    git("add", "-A");
    git("commit", "-q", "-m", "second");
    app.send(new Pad.Changed(Set.of(root))).settle();
    assertThat(app.state().projects().changes().repo().orElseThrow().head())
        .isNotEqualTo(repo.head());
    assertThat(marks(app)).as("the commit is the base now").isEmpty();
    assertThat(app.state().projects().changes().repo().orElseThrow().tints())
        .as("nothing changed, and ignored files tint no folder")
        .isEmpty();
  }

  /** Git's output in the scratch repository, as one string. */
  private String gitOut(String... args) throws IOException {
    var command = new ArrayList<String>();
    command.add(engine.program().toString());
    command.addAll(List.of(args));
    var builder = new ProcessBuilder(command).directory(root.toFile());
    builder.environment().putAll(env);
    var p = builder.start();
    var out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    try {
      p.waitFor(30, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    return out;
  }

  private static GitPanel.Lists lists(Headless<Pad.Model, Pad.Msg> app) {
    return GitPanel.lists(app.state().projects().changes().repo().orElseThrow().status());
  }

  @Example
  void theGitPanelStagesCommitsAndSwitchesBranches() throws IOException {
    var app = pad().send(new StatusBar.Page(Workspace.Page.GIT)).settle(); // the activity bar's Git
    assertThat(app.state().projects().panel().shown()).isTrue();
    assertThat(app.dump())
        .as("the page counts the changed files: a.txt and fresh.txt")
        .contains("text \"Changes\u00a02\"");
    assertThat(app.dump())
        .contains("text \"CHANGES\"")
        .contains("text \"main\"")
        .doesNotContain("text \"STAGED CHANGES\"");
    assertThat(lists(app).unstaged())
        .extracting(GitPanel::pathOf)
        .containsExactlyInAnyOrder("a.txt", "fresh.txt");

    app.send(new GitPanel.Stage(List.of("fresh.txt"))).settle();
    assertThat(lists(app).staged()).extracting(GitPanel::pathOf).containsExactly("fresh.txt");
    assertThat(app.dump()).contains("text \"STAGED CHANGES\"");
    assertThat(
            GitPanel.canCommit(
                app.state().projects().panel(), app.state().projects().changes().repo()))
        .as("no message yet")
        .isFalse();

    var hint = "Message (⌘↩ to commit)";
    app.clickOn(hint).frame();
    var hintBox =
        find(
                app.measured().root(),
                box -> box.content() instanceof Node.Text<?> text && text.content().equals(hint))
            .orElseThrow();
    var caret =
        app.overlay().editors().values().stream()
            .flatMap(view -> view.caret().stream())
            .findFirst()
            .orElseThrow();
    assertThat(caret.right())
        .as("the caret fits to the left of the hint")
        .isLessThanOrEqualTo(hintBox.bounds().x());
    app.type("Add fresh").frame().key("mod-enter").settle();
    assertThat(gitOut("log", "-1", "--format=%s").strip()).isEqualTo("Add fresh");
    assertThat(app.state().projects().panel().message()).isEmpty();
    assertThat(lists(app).staged()).isEmpty();
    assertThat(app.state().toasts().shown()).anyMatch(t -> t.title().startsWith("Committed "));

    // a file's diff: stage one of its two hunks
    var many = new StringBuilder();
    for (int i = 1; i <= 20; i++) {
      many.append("line ").append(i).append('\n');
    }
    write("long.txt", many.toString());
    git("add", "long.txt");
    git("commit", "-q", "-m", "long");
    write(
        "long.txt",
        many.toString().replace("line 2\n", "line two\n").replace("line 19\n", "line nineteen\n"));
    app.send(new Pad.Changed(Set.of(root))).settle();
    app.send(new GitPanel.OpenDiff("long.txt", false)).settle();
    var dialog = (GitPanel.Diff) app.state().harness().dialog().orElseThrow();
    assertThat(dialog.patch().hunks()).hasSize(2);
    assertThat(app.dump()).contains("text \"Stage File\"").contains("text \"line two\"");
    app.send(new GitPanel.Hunk(1, GitPort.Apply.STAGE)).settle();
    assertThat(gitOut("diff", "--cached").contains("+line nineteen")).isTrue();
    assertThat(gitOut("diff", "--cached").contains("+line two")).isFalse();
    dialog = (GitPanel.Diff) app.state().harness().dialog().orElseThrow();
    assertThat(dialog.patch().hunks()).as("the dialog reads the file again").hasSize(1);

    // a discard asks first
    app.press("Discard").settle();
    assertThat(app.state().toasts().alert())
        .map(Alerts.Alert::title)
        .contains("Discard this hunk?");
    assertThat(Files.readString(root.resolve("long.txt"))).contains("line two");
    app.send(new Alerts.Confirm()).settle();
    assertThat(Files.readString(root.resolve("long.txt")))
        .doesNotContain("line two")
        .contains("line nineteen");
    assertThat(app.state().harness().dialog())
        .as("nothing left unstaged: the dialog closes")
        .isEmpty();

    // branches: a new one from the field, then back through the menu's message
    app.send(new GitPanel.NewBranch()).settle().type("feature/x").frame().key("enter").settle();
    assertThat(app.state().projects().changes().repo().orElseThrow().status().head().branch())
        .isEqualTo("feature/x");
    assertThat(app.state().projects().panel().branch()).isEmpty();
    app.send(new GitPanel.ShowBranches(new Anchor(10, 10, 1200, 800))).settle();
    var menu = app.state().menu().orElseThrow();
    assertThat(menu.target()).isInstanceOf(Menus.Branches.class);
    assertThat(app.dump()).contains("text \"main\"").contains("text \"New Branch…\"");
    app.press("main").settle();
    assertThat(app.state().toasts().alert())
        .as("the tree has changes: the switch asks first")
        .map(Alerts.Alert::title)
        .contains("Switch to main with uncommitted changes?");
    assertThat(app.state().projects().changes().repo().orElseThrow().status().head().branch())
        .isEqualTo("feature/x");
    app.send(new Alerts.Confirm()).settle();
    assertThat(app.state().projects().changes().repo().orElseThrow().status().head().branch())
        .isEqualTo("main");
  }

  /**
   * A diff opens wide in a tab of the editor from the dialog, which offers no "Open in Editor"
   * there.
   */
  @Example
  void aDiffOpensInATabOfTheEditorFromTheDialog() throws IOException {
    var many = new StringBuilder();
    for (int i = 1; i <= 20; i++) {
      many.append("line ").append(i).append('\n');
    }
    write("long.txt", many.toString());
    git("add", "long.txt");
    git("commit", "-q", "-m", "long");
    write("long.txt", many.toString().replace("line 2\n", "line two\n"));
    var app =
        pad()
            .send(new Pad.Changed(Set.of(root)))
            .settle(); // the editor view: the file opens in a tab there

    app.send(new GitPanel.OpenDiff("long.txt", false)).settle();
    assertThat(app.dump())
        .doesNotContain("text \"Open in Editor\"")
        .contains("text \"Open in New Tab\"");
    app.press("Open in New Tab").settle();

    assertThat(app.state().harness().dialog()).isEmpty();
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
    assertThat(app.state().docs()).hasSize(1);
    var diff = (Pad.Diff) app.state().docs().getFirst();
    assertThat(diff.file()).isEqualTo("long.txt");
    assertThat(diff.patch().hunks()).isNotEmpty();
    assertThat(app.dump()).contains("text \"line two\"");
  }

  @Example
  void theGitPageShowsATreeGroupsItAndReadsTheHistory() throws IOException {
    write("src/Main.java", "class Main { }\n");
    var app = pad().send(new StatusBar.Page(Workspace.Page.GIT)).settle();
    var options =
        find(
                app.measured().root(),
                box ->
                    box.content() instanceof Node.Graphic<?> graphic
                        && graphic.icon().equals(Icons.SLIDERS_HORIZONTAL))
            .orElseThrow()
            .bounds()
            .center();
    app.click(options.x(), options.y()).settle();
    assertThat(app.dump())
        .contains("text \"Tree\"")
        .contains("text \"Staged & Unstaged\"")
        .contains("text \"Publish Branch\"");
    app.press("Tree").settle();
    app.click(options.x(), options.y()).settle();
    app.press("None").settle();
    var panel = app.state().projects().panel();
    assertThat(panel.listing()).isEqualTo(GitPanel.Listing.TREE);
    assertThat(panel.grouping()).isEqualTo(GitPanel.Grouping.NONE);
    assertThat(app.dump())
        .contains("text \"src\"")
        .contains("text \"Main.java\"")
        .contains("text \"Stage All\"")
        .doesNotContain("text \"STAGED CHANGES\"");
    app.press("src").settle(); // a folder's row folds it
    assertThat(app.dump()).contains("text \"src\"").doesNotContain("text \"Main.java\"");
    app.press("Stage All").settle();
    assertThat(lists(app).unstaged()).isEmpty();
    assertThat(app.dump()).contains("text \"Unstage All\"");

    // the History page: the commit, its files, what it did to one
    app.press("History").settle();
    assertThat(app.dump()).contains("text \"first\"");
    app.press("first").settle();
    assertThat(app.dump()).contains("text \"readme.md\"").contains("text \"Main.java\"");
    app.press("readme.md").settle();
    var dialog = (Harness.CommitView) app.state().harness().dialog().orElseThrow();
    assertThat(dialog.change().before()).isEmpty();
    assertThat(dialog.change().after()).isEqualTo("# hi\n");
    app.send(new Harness.CloseDialog()).settle();

    // a branch with no upstream is published to the remote, and then it only fetches
    git("init", "-q", "--bare", home.resolve("remote.git").toString());
    git("remote", "add", "origin", home.resolve("remote.git").toString());
    app.send(new Pad.Changed(Set.of(root))).settle();
    app.press("Changes\u00a03").settle();
    app.press("Publish").settle();
    assertThat(gitOut("rev-parse", "--abbrev-ref", "main@{upstream}").strip())
        .isEqualTo("origin/main");
    assertThat(app.state().toasts().shown()).anyMatch(t -> t.title().equals("Published"));
    assertThat(app.dump()).contains("text \"Fetch\"");
    app.press("Fetch").settle();
    assertThat(app.state().toasts().shown()).anyMatch(t -> t.title().equals("Fetched"));
  }

  private static Optional<LayoutBox<Pad.Msg>> find(
      LayoutBox<Pad.Msg> box, Predicate<LayoutBox<Pad.Msg>> matches) {
    if (matches.test(box)) {
      return Optional.of(box);
    }
    return box.children().stream().flatMap(child -> find(child, matches).stream()).findFirst();
  }

  /**
   * A right click on the leftmost text {@code label}: the git panel's row, not a tab with the same
   * name.
   */
  private static void rightClickInPanel(Headless<Pad.Model, Pad.Msg> app, String label) {
    var found = new ArrayList<Rect>();
    var stack = new ArrayDeque<LayoutBox<Pad.Msg>>();
    stack.push(app.measured().root());
    while (!stack.isEmpty()) {
      var b = stack.pop();
      if (b.content() instanceof Node.Text<Pad.Msg> t && t.content().equals(label)) {
        found.add(b.bounds());
      }
      b.children().forEach(stack::push);
    }
    var at = found.stream().min(Comparator.comparingDouble(Rect::x)).orElseThrow();
    app.rightClick(at.x() + at.width() / 2, at.y() + at.height() / 2).settle();
  }

  /**
   * A click on the rightmost text {@code label}: the menu's item, over the panel's button with the
   * same name.
   */
  private static void pick(Headless<Pad.Model, Pad.Msg> app, String label) {
    var found = new ArrayList<Rect>();
    var stack = new ArrayDeque<LayoutBox<Pad.Msg>>();
    stack.push(app.measured().root());
    while (!stack.isEmpty()) {
      var b = stack.pop();
      if (b.content() instanceof Node.Text<Pad.Msg> t && t.content().equals(label)) {
        found.add(b.bounds());
      }
      b.children().forEach(stack::push);
    }
    var at = found.stream().max(Comparator.comparingDouble(Rect::x)).orElseThrow();
    app.click(at.x() + at.width() / 2, at.y() + at.height() / 2).settle();
  }

  /** Opens the Git page's options menu. */
  private static void options(Headless<Pad.Model, Pad.Msg> app) {
    var at =
        find(
                app.measured().root(),
                box ->
                    box.content() instanceof Node.Graphic<?> graphic
                        && graphic.icon().equals(Icons.SLIDERS_HORIZONTAL))
            .orElseThrow()
            .bounds()
            .center();
    app.click(at.x(), at.y()).settle();
  }

  /**
   * The options menu stages and unstages everything, stashes every change and brings it back, takes
   * the last commit back with its changes staged, and pulls with a rebase and force pushes against
   * a remote.
   */
  @Example
  void theOptionsMenuStashesUncommitsAndForcePushes() throws IOException {
    var app = pad().send(new StatusBar.Page(Workspace.Page.GIT)).settle();
    options(app);
    assertThat(app.dump())
        .contains("text \"Stage All\"")
        .contains("text \"Discard Tracked Changes…\"")
        .contains("text \"Trash Untracked Files…\"")
        .contains("text \"Stash All\"")
        .contains("text \"Undo Last Commit\"")
        .contains("text \"Force Push\"");
    pick(app, "Stage All");
    assertThat(lists(app).unstaged()).isEmpty();
    options(app);
    pick(app, "Unstage All");
    assertThat(lists(app).staged()).isEmpty();

    options(app);
    pick(app, "Stash All");
    assertThat(app.state().toasts().shown()).anyMatch(t -> t.title().equals("Stashed"));
    assertThat(lists(app).size()).isZero();
    assertThat(Files.readString(root.resolve("a.txt"))).isEqualTo("one\ntwo\nthree\n");
    assertThat(root.resolve("fresh.txt")).as("untracked files are put aside too").doesNotExist();
    options(app);
    pick(app, "Pop Stash");
    assertThat(app.state().toasts().shown()).anyMatch(t -> t.title().equals("Stash applied"));
    assertThat(Files.readString(root.resolve("a.txt"))).isEqualTo("one\nTWO\nthree\nfour\n");
    assertThat(root.resolve("fresh.txt")).exists();

    git("add", "a.txt");
    git("commit", "-q", "-m", "second");
    options(app);
    pick(app, "Undo Last Commit");
    assertThat(app.state().toasts().shown()).anyMatch(t -> t.title().equals("Commit undone"));
    assertThat(gitOut("log", "--format=%s").strip()).isEqualTo("first");
    assertThat(gitOut("diff", "--cached", "--name-only").strip()).isEqualTo("a.txt");

    // against a remote: published, then the branch rewritten and force pushed
    git("init", "-q", "--bare", home.resolve("remote.git").toString());
    git("remote", "add", "origin", home.resolve("remote.git").toString());
    git("commit", "-q", "-m", "second");
    git("push", "-q", "--set-upstream", "origin", "main");
    git("commit", "-q", "--amend", "-m", "second, reworded");
    app.send(new Pad.Changed(Set.of(root))).settle();
    options(app);
    pick(app, "Force Push");
    assertThat(app.state().toasts().alert()).map(Alerts.Alert::title).contains("Force push?");
    assertThat(gitOut("log", "-1", "--format=%s", "origin/main").strip()).isEqualTo("second");
    app.send(new Alerts.Confirm()).settle();
    assertThat(app.state().toasts().shown()).anyMatch(t -> t.title().equals("Force pushed"));
    assertThat(gitOut("log", "-1", "--format=%s", "origin/main").strip())
        .isEqualTo("second, reworded");
    options(app);
    pick(app, "Pull (Rebase)");
    assertThat(app.state().toasts().shown()).anyMatch(t -> t.title().equals("Pulled"));
  }

  /** A folder's row has its menu: stage the folder, and keep it out of git in this clone only. */
  @Example
  void aFoldersMenuStagesItAndExcludesIt() throws IOException {
    write("src/Main.java", "class Main { }\n");
    write("src/Other.java", "class Other { }\n");
    var app = pad().send(new StatusBar.Page(Workspace.Page.GIT)).settle();
    options(app);
    pick(app, "Tree");
    rightClickInPanel(app, "src");
    assertThat(app.state().menu().orElseThrow().target())
        .isEqualTo(
            new Menus.GitFolder(
                "src", List.of("src/Main.java", "src/Other.java"), List.of(), false));
    assertThat(app.dump())
        .contains("text \"Stage Folder\"")
        .contains("text \"Discard Folder…\"")
        .contains("text \"Copy Relative Paths\"");
    pick(app, "Stage Folder");
    assertThat(gitOut("diff", "--cached", "--name-only").lines().toList())
        .containsExactly("src/Main.java", "src/Other.java");

    rightClickInPanel(app, "fresh.txt");
    pick(app, "Add to .git/info/exclude");
    assertThat(Files.readString(root.resolve(".git/info/exclude"))).contains("/fresh.txt\n");
    assertThat(gitOut("status", "--porcelain")).doesNotContain("fresh.txt");
    assertThat(gitOut("status", "--porcelain"))
        .as("nothing to commit about it")
        .doesNotContain(".gitignore");
  }

  @Example
  void changesAreDiscardedFromARowsMenuAfterAConfirmation() throws IOException {
    var app = pad();
    app.send(new Pad.Open(root.resolve("a.txt"))).settle();
    app.send(new Pad.Open(root.resolve("fresh.txt"))).settle();
    app.send(new StatusBar.Page(Workspace.Page.GIT)).settle();

    // the row's menu offers it; choosing it only asks
    rightClickInPanel(
        app, "a.txt"); // the tab has the name too: the panel's row is the one on the left
    assertThat(app.state().menu().orElseThrow().target())
        .isEqualTo(new Menus.GitFile("a.txt", false, false, false));
    assertThat(app.dump())
        .contains("text \"Discard Changes…\"")
        .contains("text \"Stage File\"")
        .contains("text \"Open Diff\"")
        .contains("text \"Trash File\"")
        .contains("text \"Add to .git/info/exclude\"");
    app.press("Discard Changes…").settle();
    assertThat(app.state().menu()).isEmpty();
    assertThat(app.state().toasts().alert())
        .map(Alerts.Alert::title)
        .contains("Discard changes to a.txt?");
    assertThat(Files.readString(root.resolve("a.txt")))
        .as("nothing happens before the answer")
        .isEqualTo("one\nTWO\nthree\nfour\n");

    // the answer: the file is as committed, its tab shows it, and git lists it no more
    app.send(new Alerts.Confirm()).settle();
    assertThat(app.state().toasts().alert()).as("an answered question goes away").isEmpty();
    assertThat(Files.readString(root.resolve("a.txt"))).isEqualTo("one\ntwo\nthree\n");
    assertThat(lists(app).unstaged()).extracting(GitPanel::pathOf).containsExactly("fresh.txt");
    assertThat(
            app.state().docs().stream()
                .filter(d -> d.path().equals(Optional.of(root.resolve("a.txt"))))
                .map(d -> d.asText().orElseThrow().text().toString()))
        .containsExactly("one\ntwo\nthree\n");

    // an untracked file is deleted, and its tab closes
    rightClickInPanel(app, "fresh.txt");
    assertThat(app.dump()).contains("text \"Delete File…\"").contains("text \"Add to .gitignore\"");
    app.press("Delete File…").settle();
    assertThat(app.state().toasts().alert()).map(Alerts.Alert::title).contains("Delete fresh.txt?");
    app.send(new Alerts.Confirm()).settle();
    assertThat(root.resolve("fresh.txt")).doesNotExist();
    assertThat(app.state().docs())
        .noneMatch(d -> d.path().equals(Optional.of(root.resolve("fresh.txt"))));
    assertThat(lists(app).size()).isZero();
    assertThat(app.dump()).contains("Nothing to commit");
  }

  /**
   * A press on a changed file opens the review at it, with the side it is listed on: its lines, in
   * the code size; All changes shows the side's other files, an untracked one from nothing; the
   * staged side is HEAD to the index.
   */
  @Example
  void aChangedFileOpensTheReviewAtItWithItsSide() throws IOException {
    write("src/Main.java", "class Main { int x; }\n");
    git("add", "src/Main.java");
    var app = pad().send(new StatusBar.Page(Workspace.Page.GIT)).settle();
    app.press("a.txt").settle();
    var review = (Review.Open) app.state().harness().dialog().orElseThrow();
    assertThat(review.git())
        .hasValueSatisfying(g -> {
          assertThat(g.staged()).isFalse();
          assertThat(g.files()).extracting(FileChange::path).containsExactly("a.txt", "fresh.txt");
        });
    var dump = app.dump();
    assertThat(dump)
        .contains("Changes in ")
        .contains("text \"TWO\"")
        .doesNotContain("text \"file\"");
    assertThat(review.writing()).as("no comment opens by itself").isEmpty();
    assertThat(dump).contains("size=" + app.state().prefs().codeSize());
    app.press("All changes").settle();
    assertThat(app.dump()).contains("text \"file\"").doesNotContain("Commit message");
    app.send(new GitPanel.ReviewAt("src/Main.java", true)).settle();
    var staged = (Review.Open) app.state().harness().dialog().orElseThrow();
    assertThat(staged.git().orElseThrow().files())
        .extracting(FileChange::path)
        .containsExactly("src/Main.java");
    assertThat(app.dump()).contains("Staged changes in ");
  }

  @Example
  void aStagedChangeSurvivesDiscardingTheGroupAndTheDiffOffersDiscardToo() throws IOException {
    write("a.txt", "one\nSTAGED\nthree\n");
    git("add", "a.txt");
    write("a.txt", "one\nSTAGED\nthree\nand more\n");
    var app =
        pad()
            .send(new StatusBar.Page(Workspace.Page.GIT))
            .settle(); // a.txt staged and changed again

    app.send(new GitPanel.OpenDiff("a.txt", false)).settle();
    assertThat(app.dump()).contains("text \"Discard File…\"");
    // the group's own button asks for every file in it
    app.send(new GitPanel.DiscardAsk(lists(app).unstaged().stream().map(GitPanel::pathOf).toList()))
        .settle();
    assertThat(app.state().toasts().alert())
        .hasValueSatisfying(a -> {
          assertThat(a.title()).isEqualTo("Discard changes to 2 files?");
          assertThat(a.message()).contains("1 untracked file is deleted");
        });
    app.send(new Alerts.Confirm()).settle();
    assertThat(Files.readString(root.resolve("a.txt"))).isEqualTo("one\nSTAGED\nthree\n");
    assertThat(root.resolve("fresh.txt")).doesNotExist();
    assertThat(lists(app).staged()).extracting(GitPanel::pathOf).containsExactly("a.txt");
    assertThat(lists(app).unstaged()).isEmpty();
    assertThat(app.state().harness().dialog()).as("the diff had nothing left: it closes").isEmpty();
    assertThat(gitOut("diff", "--cached")).contains("+STAGED");
  }

  @Example
  void aFailedCommitSaysWhyAndKeepsTheMessage() throws IOException {
    Files.createDirectories(root.resolve(".git/hooks"));
    var hook = root.resolve(".git/hooks/pre-commit");
    Files.writeString(hook, "#!/bin/sh\necho 'tests are red' >&2\nexit 1\n");
    hook.toFile().setExecutable(true);
    var app =
        pad()
            .send(new GitPanel.Show(true))
            .send(new GitPanel.Stage(List.of("a.txt")))
            .settle()
            .send(new GitPanel.Message("Will not pass"))
            .send(new GitPanel.Commit())
            .settle();
    assertThat(app.state().projects().panel().message()).isEqualTo("Will not pass");
    assertThat(app.state().projects().panel().busy()).isFalse();
    assertThat(app.state().toasts().shown())
        .anyMatch(
            t -> t.title().equals("Could not commit") && t.message().contains("tests are red"));
  }

  @Example
  void aFolderWithoutARepositoryShowsNothingAndSaysNothing() throws IOException {
    Files.delete(root.resolve(".gitignore"));
    try (var walk = Files.walk(root.resolve(".git"))) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
    var app = pad().doubleClick("a.txt").settle();
    assertThat(marks(app)).isEmpty();
    assertThat(colorOf(app, "fresh.txt")).isEqualTo(hex(THEME.foreground()));
    assertThat(app.state().toasts().shown()).isEmpty();
    assertThat(app.state().projects().changes().repo()).isEmpty();
  }

  @Example
  void aRepositoryWithoutCommitsShowsNoBars() throws IOException {
    try (var walk = Files.walk(root.resolve(".git"))) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
    git("init", "-q");
    var app = pad().doubleClick("fresh.txt").settle();
    assertThat(marks(app)).isEmpty();
    assertThat(app.state().toasts().shown()).isEmpty();
  }

  /**
   * The watcher is pointed at the folders {@link Changes#gitFolders} names: a commit and staging
   * are reported.
   */
  @Example
  void theWatcherSeesCommitsAndStagingInsideDotGit() throws Exception {
    var folders = Changes.gitFolders(root.toRealPath());
    assertThat(folders)
        .containsExactly(
            root.toRealPath().resolve(".git"), root.toRealPath().resolve(".git/refs/heads"));
    var seen = new LinkedBlockingQueue<Set<Path>>();
    try (var watcher = new FolderWatcher()) {
      watcher.watch(Set.copyOf(folders));
      Thread.ofVirtual()
          .start(() -> {
            try {
              watcher.run(seen::add);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
          });
      git("add", "fresh.txt"); // the index
      var staged = seen.poll(20, TimeUnit.SECONDS);
      assertThat(staged).as("staging is seen").isNotNull().contains(folders.getFirst());
      seen.clear();
      git("commit", "-q", "-m", "second"); // HEAD's branch, the index, the message
      var committed = seen.poll(20, TimeUnit.SECONDS);
      assertThat(committed).as("a commit is seen").isNotNull();
      assertThat(committed).containsAnyElementsOf(folders);
    }
  }

  @Example
  void gitIsFoundInTheSearchPathGivenAndIsNoneWhenItDoesNotRun() throws IOException {
    var bin = Files.createTempDirectory("e2e-bin");
    try {
      var fake = Files.writeString(bin.resolve("git"), "#!/bin/sh\nexit 1\n");
      fake.toFile().setExecutable(true);
      assertThat(Lotuspad.git(List.of(bin))).as("a git that does not run").isSameAs(GitPort.NONE);
      var real = Lotuspad.git(List.of(engine.program().getParent()));
      assertThat(real).isInstanceOf(GitCli.class);
      assertThat(((GitCli) real).program()).isEqualTo(engine.program());
    } finally {
      Files.deleteIfExists(bin.resolve("git"));
      Files.deleteIfExists(bin);
    }
  }

  private static String ghost(Headless<Pad.Model, Pad.Msg> app) {
    var dump = app.dump();
    int at = dump.indexOf(" ghost=");
    return at < 0 ? "" : dump.substring(at + 7, dump.indexOf('\n', at));
  }

  @Example
  void theCaretsLineIsBlamedAndTheBufferComparesWithHead() throws IOException {
    var app = pad();
    app.doubleClick("a.txt").settle();
    assertThat(ghost(app)).as("asked once the text rests").isEmpty();
    app.advance(Blame.REST).settle();
    var today = FileGit.date(Instant.now());
    assertThat(ghost(app)).startsWith("3:      Lotus Test, " + today + " · first");

    app.key("down").frame(); // "TWO" is changed on disk since the commit
    assertThat(ghost(app)).startsWith("7:      You, not committed yet");
    assertThat(Blame.hasLineCommit(app.state())).isFalse();

    app.key("up").frame().send(new Blame.ShowLineCommit()).settle();
    assertThat(app.state().harness().dialog()).get().isInstanceOf(Harness.CommitView.class);
    app.send(new Harness.CloseDialog()).settle();

    app.type("x")
        .frame(); // an edit hides the blame until the text rests again, then it is the buffer's
    assertThat(ghost(app)).isEmpty();
    app.advance(Blame.REST).settle();
    assertThat(ghost(app)).startsWith("4:      You, not committed yet");

    app.send(new Blame.CompareWithHead()).settle();
    var shown = app.state().harness().dialog().orElseThrow();
    assertThat(shown).isInstanceOf(Harness.HeadView.class);
    var change = ((Harness.HeadView) shown).change();
    assertThat(change.before()).isEqualTo("one\ntwo\nthree\n");
    assertThat(change.after()).isEqualTo("xone\nTWO\nthree\nfour\n");
    assertThat(app.dump()).contains("text \"HEAD\"");
    app.send(new Harness.CloseDialog()).settle();

    app.send(new Settings.ToggleBlame()).settle();
    assertThat(app.state().prefs().blame()).isFalse();
    assertThat(ghost(app)).as("off in Settings").isEmpty();
  }

  @Example
  void aFileHeadLacksIsAllUncommittedAndHasNothingToCompare() {
    var app = pad();
    app.doubleClick("fresh.txt").settle();
    app.advance(Blame.REST).settle();
    assertThat(ghost(app)).startsWith("3:      You, not committed yet");
    app.send(new Blame.CompareWithHead()).settle();
    assertThat(app.state().harness().dialog()).isEmpty();
    assertThat(app.dump()).contains("Not in HEAD");
  }
}
