package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * A backend's sandbox refusing to write {@code .git}, headless: the conversation asks once to let
 * it; Allow writes the backend's settings and has the agent try again, Not now leaves it; a backend
 * without a sandbox is never asked about.
 */
class SandboxAskTest {

  private static final String REFUSED =
      """
      fatal: cannot lock ref 'refs/heads/experiment/hex-helper':
      unable to create directory for .git/refs/heads/experiment/hex-helper\
      """;

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("sandbox-ask");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  /**
   * A backend that runs commands in a sandbox when {@code sandboxed}, and records what it was let
   * write and asked.
   */
  static final class Sandboxed extends WorkingStatusTest.IdleAgent {
    final List<Path> allowed = new ArrayList<>();
    final List<String> requests = new ArrayList<>();
    final boolean sandboxed;

    Sandboxed(boolean sandboxed) {
      this.sandboxed = sandboxed;
    }

    @Override
    public Optional<Path> sandboxSettings(String backend) {
      return sandboxed ? Optional.of(Path.of("/home/me/.codex/config.toml")) : Optional.empty();
    }

    @Override
    public Path allowGitWrites(String backend, Path folder) {
      allowed.add(folder);
      return folder.resolve(".git");
    }

    @Override
    public void run(
        Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
      requests.add(request);
    }
  }

  /** Lotuspad with its shown session working on "Make a worktree", a git command running. */
  private Headless<Pad.Model, Pad.Msg> working(Sandboxed agent) {
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, agent);
    var base = Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN);
    var start = base.init();
    var h = start.harness();
    var s =
        Session.apply(
            h.session().ask("Make a worktree"),
            new AgentEvent.ToolCall(
                "c1",
                "execute",
                "{\"command\":\"git worktree add -b experiment/hex-helper ../hex HEAD\"}",
                ""));
    var running = start.harness(h.put(s).layout(h.layout().elapsed(s.id(), Optional.of(0))));
    var program = new Program<>(running, base.initCmd(), base.view(), base.update());
    return Headless.start(program, Size.of(1300, 820), TextMeasurer.monospace(), Platform.MAC, true)
        .settle();
  }

  private static String id(Headless<Pad.Model, Pad.Msg> app) {
    return app.state().harness().session().id();
  }

  private static void emit(Headless<Pad.Model, Pad.Msg> app, AgentEvent event) {
    app.send(new Harness.Event(id(app), event)).settle();
  }

  @Example
  void aRefusedGitWriteAsksAndAllowWritesTheSettingsAndTriesAgain() {
    var agent = new Sandboxed(true);
    var app = working(agent);
    emit(app, new AgentEvent.ToolResult("c1", REFUSED, AgentEvent.Outcome.FAILED));
    emit(app, new AgentEvent.Finished("", false));
    assertThat(app.state().harness().layout().asksGit(id(app))).isTrue();
    assertThat(app.dump()).contains("cannot write this repository's .git");

    app.clickOn("Allow").settle();
    assertThat(agent.allowed).containsExactly(root);
    assertThat(app.state().harness().layout().asksGit(id(app))).isFalse();
    assertThat(app.dump()).doesNotContain("cannot write this repository's .git");
    assertThat(app.state().harness().session().items())
        .anySatisfy(i ->
            assertThat(i)
                .isInstanceOfSatisfying(
                    Session.Notice.class,
                    n ->
                        assertThat(n.text())
                            .endsWith(
                                " may write "
                                    + root.resolve(".git")
                                    + " now (/home/me/.codex/config.toml).")));
    assertThat(agent.requests).containsExactly(Harness.RETRY_GIT);
  }

  @Example
  void notNowLeavesTheSettingsAndAsksNoMore() {
    var agent = new Sandboxed(true);
    var app = working(agent);
    emit(app, new AgentEvent.ToolResult("c1", REFUSED, AgentEvent.Outcome.FAILED));
    app.clickOn("Not now").settle();
    emit(app, new AgentEvent.ToolCall("c2", "execute", "{\"command\":\"git branch b\"}", ""));
    emit(app, new AgentEvent.ToolResult("c2", REFUSED, AgentEvent.Outcome.FAILED));
    assertThat(agent.allowed).isEmpty();
    assertThat(app.state().harness().layout().asksGit(id(app))).isFalse();
    assertThat(app.dump()).doesNotContain("cannot write this repository's .git");
  }

  @Example
  void aBackendWithoutASandboxOrACommandThatRanIsNotAskedAbout() {
    var own = working(new Sandboxed(false));
    emit(own, new AgentEvent.ToolResult("c1", REFUSED, AgentEvent.Outcome.FAILED));
    assertThat(own.state().harness().layout().asksGit(id(own))).isFalse();

    var ran = working(new Sandboxed(true));
    emit(ran, new AgentEvent.ToolResult("c1", REFUSED, AgentEvent.Outcome.DONE));
    assertThat(ran.state().harness().layout().asksGit(id(ran))).isFalse();
  }
}
