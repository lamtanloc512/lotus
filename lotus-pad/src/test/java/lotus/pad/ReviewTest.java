package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import javax.imageio.ImageIO;
import lotus.agent.AgentEvent;
import lotus.agent.FileChange;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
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
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import org.assertj.core.data.Offset;

/**
 * Reviewing a session (task 4.11), headless: comments on lines go to the agent as one request, the
 * session's files are committed alone, and its branch is pushed for a pull request. Git is the
 * installed one, configured from the environment only, on a scratch repository whose {@code origin}
 * fetches from GitHub's address and pushes to a bare repository beside it. Skipped, not failed,
 * without git.
 */
class ReviewTest {

  private Path base;
  private Path root;
  private Path remote;
  private Map<String, String> env;
  private GitCli engine;

  @BeforeTry
  void repository() throws IOException {
    base = Files.createTempDirectory("review");
    var home = Files.createDirectories(base.resolve("home"));
    env = new HashMap<>();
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
    root = Files.createDirectories(base.resolve("app"));
    remote = base.resolve("remote.git");
    git(base, "init", "-q", "--bare", remote.toString());
    git(root, "init", "-q");
    Files.writeString(
        root.resolve("Greeting.java"), "class Greeting {\n    String text = \"old\";\n}\n");
    Files.writeString(root.resolve("notes.txt"), "mine\n");
    git(root, "add", "-A");
    git(root, "commit", "-q", "-m", "first");
    git(root, "remote", "add", "origin", "https://github.com/acme/app.git");
    git(root, "remote", "set-url", "--push", "origin", remote.toString());
  }

  @AfterTry
  void clean() throws IOException {
    if (base != null && Files.exists(base)) {
      try (var walk = Files.walk(base)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private String git(Path dir, String... args) throws IOException {
    var command = new ArrayList<String>();
    command.add(engine.program().toString());
    command.addAll(List.of(args));
    var builder = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true);
    builder.environment().putAll(env);
    var p = builder.start();
    var out = new String(p.getInputStream().readAllBytes());
    try {
      assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    assertThat(p.exitValue()).as("git %s: %s", List.of(args), out).isZero();
    return out;
  }

  /** Changes "old" to "new" in Greeting.java at once, and records what it was asked. */
  static final class Editing implements AgentPort {
    @Override
    public List<Catalog.Entry> models(AgentSettings s) {
      return List.of();
    }

    final List<String> requests = new ArrayList<>();
    String summary = "Say new instead of old";
    UnaryOperator<String> change = text -> text.replace("old", "new");

    @Override
    public void run(
        Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
      requests.add(request);
      try {
        var file = folder.resolve("Greeting.java");
        var before = Files.readString(file);
        var after = change.apply(before);
        if (!after.equals(before)) {
          Files.writeString(file, after);
          emit.accept(new AgentEvent.FileChanged("Greeting.java", before, after));
        }
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
      emit.accept(new AgentEvent.Text("b1", "Done."));
      emit.accept(new AgentEvent.Finished("", false));
    }

    @Override
    public void answer(
        Path folder,
        String session,
        Map<String, Boolean> allowed,
        Session.Mode mode,
        Consumer<AgentEvent> emit) {}

    volatile boolean ready = true;
    final List<String> summaries = new ArrayList<>();

    @Override
    public String summarize(Path folder, String prompt) {
      summaries.add(prompt);
      return "```\n" + summary + "\n```";
    }

    @Override
    public void stop(String session) {}

    @Override
    public boolean ready() {
      return ready;
    }

    @Override
    public boolean canUseCodex() {
      return true;
    }

    @Override
    public String signInCodex() {
      ready = true;
      return "codex";
    }

    @Override
    public String model() {
      return "scripted";
    }

    @Override
    public String saveKey(String key) {
      return "scripted";
    }
  }

  /** Records the pages it is asked to open. */
  static final class Browsing implements Pad.Shell {
    final List<String> pages = new ArrayList<>();

    @Override
    public void reveal(Path file) {}

    @Override
    public void trash(Path file) {}

    @Override
    public void copy(String text) {}

    @Override
    public void browse(String uri) {
      pages.add(uri);
    }
  }

  private Headless<Pad.Model, Pad.Msg> pad(AgentPort agent, Pad.Shell shell, GitPort git) {
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            agent,
            p -> {},
            Pad.Watcher.NONE,
            shell,
            List::of,
            LanguagePort.NONE,
            SessionStore.NONE,
            git);
    return Headless.start(
            Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1300, 860),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle();
  }

  @Example
  void reviewStaysCenteredWithRoomForItsFooterAfterResizing() {
    var app = pad(new Editing(), new Browsing(), engine);
    app.type("Say new").key("enter").settle().send(new Review.Show()).settle();
    for (var size : List.of(Size.of(1514, 1028), Size.of(900, 580))) {
      app.resize(size).settle();
      var panel = reviewPanel(app);
      var bounds = panel.bounds();
      assertThat(bounds.width()).isGreaterThan(size.width() - 220).isLessThan(size.width() - 60);
      assertThat(bounds.x()).isCloseTo(size.width() - bounds.right(), Offset.offset(1f));
      assertThat(bounds.height()).isGreaterThan(size.height() - 60);
      assertThat(bounds.x()).isPositive();
      assertThat(bounds.y()).isPositive();
      assertThat(panel.children().getLast().bounds().bottom()).isLessThan(size.height());
    }
  }

  private static LayoutBox<Pad.Msg> reviewPanel(Headless<Pad.Model, Pad.Msg> app) {
    return entering(app).children().getFirst();
  }

  /** The box the dialog enters and leaves with: the review's panel, centred. */
  private static LayoutBox<Pad.Msg> entering(Headless<Pad.Model, Pad.Msg> app) {
    var dialog =
        app.measured().root().children().stream()
            .filter(box ->
                box.node() instanceof Node.Keyed<Pad.Msg> keyed
                    && keyed.key().value().equals("dialog"))
            .findFirst()
            .orElseThrow();
    return dialog.children().getLast().children().getFirst();
  }

  private static Optional<Rect> textBounds(LayoutBox<Pad.Msg> box, String label) {
    if (box.content() instanceof Node.Text<Pad.Msg> text && text.content().equals(label)) {
      return Optional.of(box.bounds());
    }
    return box.children().stream()
        .map(child -> textBounds(child, label))
        .flatMap(Optional::stream)
        .findFirst();
  }

  @Example
  void splitWidensTheReviewAndKeepsCommentsOnTheirOwnSide() {
    var agent = new Editing();
    var app = pad(agent, new Browsing(), engine);
    app.type("Say new")
        .key("enter")
        .settle()
        .send(new Review.Show())
        .resize(Size.of(1845, 900))
        .settle();
    var unified = reviewPanel(app).bounds();
    app.clickOn("Split").settle();
    var split = reviewPanel(app).bounds();
    assertThat(split.width()).isGreaterThan(unified.width() + 250);
    assertThat(split.height()).isEqualTo(unified.height());
    assertThat(split.right()).isLessThan(1845);
    var oldCode = textBounds(reviewPanel(app), "\"old\"").orElseThrow().center();
    var newCode = textBounds(reviewPanel(app), "\"new\"").orElseThrow().center();
    assertThat(oldCode.x()).isLessThan(split.center().x());
    assertThat(newCode.x()).isGreaterThan(split.center().x());
    assertThat(oldCode.y()).isEqualTo(newCode.y());

    app.clickOn("\"old\"").settle().type("Keep the previous wording").settle();
    app.clickOn("Unified").settle();
    assertThat(reviewPanel(app).bounds()).isEqualTo(unified);
    var review = (Review.Open) app.state().harness().dialog().orElseThrow();
    assertThat(review.writing())
        .hasValueSatisfying(note -> {
          assertThat(note.removed()).isTrue();
          assertThat(note.text()).isEqualTo("Keep the previous wording");
        });
    app.clickOn("Add to Queue").settle().clickOn("Split").settle();
    app.clickOn("\"new\"").settle().type("Extract a constant").key("enter").settle();
    app.resize(Size.of(900, 580)).settle();
    assertThat(reviewPanel(app).bounds().right()).isLessThan(900);
    app.clickOn("Send Queue to Agent").settle();
    assertThat(agent.requests).hasSize(2);
    assertThat(agent.requests.getLast())
        .contains(
            "Greeting.java:2 (a line you removed)\n"
                + "> String text = \"old\";\n"
                + "Keep the previous wording",
            "Greeting.java:2\n> String text = \"new\";\nExtract a constant");
  }

  @Example
  void commentsOnLinesGoToTheAgentAsOneRequestAndTheDraftStays() {
    var agent = new Editing();
    var app = pad(agent, new Browsing(), engine);
    app.type("Say new").key("enter").settle();
    app.send(new Harness.Draft("half written")).settle();
    assertThat(app.state().harness().draft()).isEqualTo("half written");
    app.press("Review").settle(); // beside the changed files in the side panel
    assertThat(app.state().harness().dialog()).containsInstanceOf(Review.Open.class);
    assertThat(app.dump()).contains("text \"Review changes\"").contains("No comments queued");

    app.clickOn("\"new\"").settle(); // the added line
    app.type("Use a constant").key("enter").settle();
    app.clickOn("\"old\"").settle(); // the removed one
    app.type("Why not keep it?").settle();
    assertThat(app.dump())
        .contains("text \"Use a constant\"")
        .contains("text \"1 comment queued\"");
    app.press("Add to Queue").settle();
    assertThat(app.dump()).contains("text \"2 comments queued\"");
    assertThat(agent.requests).hasSize(1);

    app.press("Send Queue to Agent").settle();
    assertThat(agent.requests).hasSize(2);
    assertThat(agent.requests.get(1))
        .isEqualTo(
            """
            Review comments on your changes; please address each:

            Greeting.java:2 (a line you removed)
            > String text = "old";
            Why not keep it?

            Greeting.java:2
            > String text = "new";
            Use a constant
            """);
    assertThat(app.state().harness().dialog()).isEmpty();
    assertThat(app.state().harness().draft()).isEqualTo("half written");
  }

  /**
   * With the model gone, Suggest and Send Queue to Agent ask for one over the review, which comes
   * back with each; once a model is ready each happens once (ADR 0106).
   */
  @Example
  void reviewAsksForAModelAndCarriesOnOnce() {
    var agent = new Editing();
    var app = pad(agent, new Browsing(), engine);
    app.type("Say new").key("enter").settle();
    agent.ready = false;
    app.send(new Harness.SignOut()).settle();
    assertThat(app.state().harness().ready()).isFalse();

    app.send(new Review.Show()).settle();
    app.send(new Review.Suggest()).settle();
    var asked = (Connect.Open) app.state().harness().dialog().orElseThrow();
    assertThat(asked.then()).contains(new Review.Suggest());
    assertThat(asked.under()).containsInstanceOf(Review.Open.class);
    assertThat(agent.summaries).isEmpty();
    app.send(new Harness.SignInCodex()).settle();
    assertThat(agent.summaries).hasSize(1);
    assertThat(((Review.Open) app.state().harness().dialog().orElseThrow()).message())
        .isEqualTo("Say new instead of old");

    agent.ready = false;
    app.send(new Harness.SignOut()).settle();
    app.clickOn("\"new\"").settle();
    app.type("Use a constant").key("enter").settle();
    app.send(new Review.Send()).settle();
    assertThat(app.state().harness().dialog()).containsInstanceOf(Connect.Open.class);
    assertThat(agent.requests).hasSize(1);
    app.send(new Harness.SignInCodex()).settle();
    assertThat(agent.requests).hasSize(2);
    assertThat(agent.requests.get(1)).contains("Use a constant");
    app.advance(Duration.ofSeconds(3)).settle();
    assertThat(agent.requests).as("exactly once").hasSize(2);
  }

  @Example
  void theSessionsFilesAreCommittedAloneThenItsBranchIsPushedForAPullRequest() throws IOException {
    var agent = new Editing();
    var shell = new Browsing();
    var app = pad(agent, shell, engine);
    Files.writeString(
        root.resolve("notes.txt"), "mine, changed\n"); // the user's own work: not the session's
    app.type("Say new").key("enter").settle();
    app.send(new Review.Show()).settle();
    app.press("Suggest").settle();
    assertThat(((Review.Open) app.state().harness().dialog().orElseThrow()).message())
        .isEqualTo("Say new instead of old");

    app.press("Commit").settle();
    assertThat(git(root, "log", "-1", "--format=%s")).isEqualTo("Say new instead of old\n");
    assertThat(git(root, "show", "--name-only", "--format=", "HEAD")).isEqualTo("Greeting.java\n");
    assertThat(git(root, "status", "--porcelain")).isEqualTo(" M notes.txt\n");
    assertThat(app.state().harness().session().changes().values()).allMatch(FileChange::reviewed);
    assertThat(app.dump())
        .contains("Everything the agent changed is reviewed")
        .contains("Committed ");

    app.press("Create Pull Request").settle(); // on main: refused
    assertThat(app.dump()).contains("Could not push: A pull request needs a branch of its own");
    assertThat(shell.pages).isEmpty();

    git(root, "switch", "-q", "-c", "lotus/greeting");
    app.press("Create Pull Request").settle();
    assertThat(git(remote, "rev-parse", "lotus/greeting"))
        .isEqualTo(git(root, "rev-parse", "HEAD"));
    assertThat(shell.pages)
        .containsExactly("https://github.com/acme/app/compare/lotus/greeting?expand=1");
    assertThat(app.dump()).contains("Pushed lotus/greeting");
  }

  @Example
  void aCommitNeedsAMessageAndRefusesWhenGitSeesNothing() throws IOException {
    var agent = new Editing();
    var app = pad(agent, new Browsing(), engine);
    app.type("Say new").key("enter").settle();
    app.send(new Review.Show()).settle();
    app.press("Commit").settle(); // no message: nothing happens
    assertThat(git(root, "log", "--format=%s")).isEqualTo("first\n");
    git(root, "checkout", "--", "Greeting.java"); // the agent's change is gone from the disk
    app.send(new Review.Message("Nothing")).press("Commit").settle();
    assertThat(app.dump()).contains("Could not commit: Git sees no changes in the files the agent");
    assertThat(git(root, "log", "--format=%s")).isEqualTo("first\n");
  }

  @Example
  void drawsALineWhereTheOtherSidesLinesGoInWhenAskedTo() throws IOException {
    var dir = System.getenv("LOTUS_SHOTS");
    if (dir == null || dir.isBlank()) {
      return;
    }
    var out = Files.createDirectories(Path.of(dir));
    for (var theme : List.of(Theme.light(), Theme.dark())) {
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var agent = new Editing();
        agent.change =
            t ->
                t.replace(
                    "class Greeting {\n", "class Greeting {\n    int count;\n    int more;\n");
        var env =
            new Pad.Env(
                () -> {},
                Optional::empty,
                p -> {},
                agent,
                p -> {},
                Pad.Watcher.NONE,
                new Browsing(),
                List::of,
                LanguagePort.NONE,
                SessionStore.NONE,
                engine);
        var app =
            Headless.start(
                    Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
                    Size.of(1500, 700),
                    text,
                    Platform.MAC)
                .settle();
        app.send(new Harness.Draft("Count"))
            .settle()
            .send(new Harness.Send())
            .settle()
            .send(new Review.Show())
            .settle();
        app.clickOn("Split").settle().idle();
        var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
        Files.write(
            out.resolve("review-gap" + (theme.darkMode() ? "-dark" : "") + ".png"),
            Snapshot.png(app.overlay(), text, options));
      }
    }
  }

  @Example
  void aCommentOpenedWithTheReviewComesInWithTheDialogNotBeforeIt() throws IOException {
    var app = pad(new Editing(), new Browsing(), engine);
    app.type("Say new").key("enter").settle();
    var id = app.state().harness().session().id();
    var line = new Review.Note("Greeting.java", 2, false, "    String text = \"new\";", "");
    app.send(new Review.OpenAt(id, line)).frame();
    var ring = app.overlay().ring().orElseThrow();
    var entering = entering(app);
    assertThat(app.overlay().layerOf(entering).opacity()).isZero();
    assertThat(ring.within().orElseThrow().box()).isSameAs(entering);
    var options =
        new RenderOptions(
            Theme.light().background(), Theme.light().foreground(), Color.hex(0x0000FF), 1);
    try (var text = SkiaText.inter()) {
      var b = ring.bounds();
      int x = Math.round(b.x());
      int y = Math.round(b.y() + b.height() / 2);
      var opening =
          ImageIO.read(new ByteArrayInputStream(Snapshot.png(app.overlay(), text, options)));
      assertThat(blueness(opening.getRGB(x, y))).as("no ring before the dialog").isLessThan(0x40);
      app.settle().idle();
      assertThat(app.overlay().ring().orElseThrow().within()).isEmpty();
      var shown =
          ImageIO.read(new ByteArrayInputStream(Snapshot.png(app.overlay(), text, options)));
      assertThat(blueness(shown.getRGB(x, y))).as("the ring, with the dialog").isGreaterThan(0x80);
    }
  }

  /** How much bluer than red a pixel is: the test's ring is pure blue. */
  private static int blueness(int argb) {
    return (argb & 0xFF) - ((argb >> 16) & 0xFF);
  }

  @Example
  void sideBySideACommentOpensUnderItsLineNotAfterTheHunk() {
    var app = pad(new Editing(), new Browsing(), engine);
    app.type("Say new").key("enter").settle().send(new Review.Show());
    app.resize(Size.of(1845, 900)).settle().clickOn("Split").settle();
    var top = textBounds(reviewPanel(app), "Greeting").orElseThrow();
    var end = textBounds(reviewPanel(app), "}").orElseThrow();
    app.clickOn("Greeting").settle();
    var form = textBounds(reviewPanel(app), "Add to Queue").orElseThrow();
    assertThat(form.y()).isGreaterThan(top.bottom());
    assertThat(textBounds(reviewPanel(app), "}").orElseThrow().y())
        .as("the rest of the hunk goes on under the comment")
        .isGreaterThan(form.bottom())
        .isGreaterThan(end.y());
  }
}
