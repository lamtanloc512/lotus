package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lotus.agent.Session;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.scope.AgentOptions;
import lotus.agent.scope.AgentSettings;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.ScopeAgents;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Lotuspad's agent on Claude Code, headless, end to end: a stand-in {@code claude} (Python, from
 * lotus-agent's tests) speaks the stream-json and control protocol, so a request shows its tool
 * card, Claude Code's question becomes an approval card the user answers, the file it changes is in
 * Review, and an error result is shown as an error.
 */
class ClaudeCodeSessionTest {

  Path dir;
  Path root;
  String home;
  ScopeAgents agents;
  Headless<Pad.Model, Pad.Msg> app;

  @BeforeTry
  void fakeClaude() throws IOException {
    dir = Files.createTempDirectory("claude-session");
    root = Files.createDirectory(dir.resolve("project"));
    Files.writeString(root.resolve("notes.txt"), "one\n");
    home = System.getProperty("user.home");
    System.setProperty("user.home", dir.toString()); // the settings file lands here
    var script =
        Path.of("../lotus-agent/src/test/resources/fake_claude.py").toAbsolutePath().normalize();
    var claude = dir.resolve("claude");
    Files.writeString(
        claude,
        "#!/bin/sh\nexec python3 -u \""
            + script
            + "\" --log \""
            + dir.resolve("argv.log")
            + "\" \"$@\"\n");
    Files.setPosixFilePermissions(claude, PosixFilePermissions.fromString("rwx------"));
    agents =
        new ScopeAgents(
            AgentOptions.DEFAULT,
            Optional.empty(),
            Optional::empty,
            () -> Optional.of(new ClaudeCode(claude, List.of())));
    agents.configure(
        new AgentSettings(
            AgentSettings.Provider.CLAUDE_CODE,
            "",
            "",
            "",
            AgentSettings.Effort.LOW,
            AgentSettings.Auth.KEY),
        AgentOptions.DEFAULT);
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, agents);
    app =
        Headless.start(
                Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 820),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle();
  }

  @AfterTry
  void clean() throws IOException {
    agents.stop(app.state().harness().session().id());
    System.setProperty("user.home", home);
    // the stopped process may still write its last files for a moment: try again until it is gone
    long deadline = System.nanoTime() + 5_000_000_000L;
    while (true) {
      try (var files = Files.walk(dir)) {
        for (var f : files.sorted(Comparator.reverseOrder()).toList()) {
          Files.deleteIfExists(f);
        }
        return;
      } catch (DirectoryNotEmptyException | NoSuchFileException e) {
        if (System.nanoTime() > deadline) {
          throw e;
        }
        try {
          Thread.sleep(50);
        } catch (InterruptedException ie) {
          Thread.currentThread().interrupt();
          throw e;
        }
      }
    }
  }

  @Example
  void anEditIsAskedAboutAllowedAndReviewed() throws IOException {
    app.type("edit it").key("enter").settle();
    assertThat(app.dump()).contains("The agent wants to:").contains("text \"Allow\"");
    assertThat(app.state().harness().session().phase()).isEqualTo(Session.Phase.ASKING);
    assertThat(Files.readString(root.resolve("notes.txt"))).isEqualTo("one\n");

    app.press("Allow").settle();
    assertThat(Files.readString(root.resolve("notes.txt"))).isEqualTo("two\n");
    var s = app.state().harness().session();
    assertThat(s.phase()).isEqualTo(Session.Phase.IDLE);
    assertThat(s.items())
        .anyMatch(i ->
            i instanceof Session.Tool t
                && t.name().equals("edit_file")
                && t.path().equals("notes.txt")
                && t.state() == Session.ToolState.DONE);
    assertThat(s.changes()).containsKey("notes.txt");
    assertThat(s.changes().get("notes.txt").before()).isEqualTo("one\n");
    assertThat(s.usage().context()).isEqualTo(115);
    assertThat(s.usage().output()).isEqualTo(7);

    app.send(new Harness.OpenDiff("notes.txt")).settle();
    assertThat(
            app.state()
                .harness()
                .layout()
                .chat()
                .preview(app.state().harness().session().id())
                .shown())
        .contains("notes.txt");
  }

  @Example
  void aCommandIsACardAndWhatItMadeIsAChange() {
    app.type("run it").key("enter").settle();
    assertThat(app.dump()).contains("text \"Allow\"");
    app.press("Allow").settle();
    var s = app.state().harness().session();
    assertThat(s.items())
        .anyMatch(i ->
            i instanceof Session.Tool t
                && t.name().equals("execute")
                && t.state() == Session.ToolState.DONE);
    assertThat(s.changes()).containsKey("made.txt");
    assertThat(app.dump()).contains("text \"done\"");
  }

  @Example
  void aNoLeavesTheFolderAlone() {
    app.type("run it").key("enter").settle();
    app.press("Deny").settle();
    assertThat(root.resolve("made.txt")).doesNotExist();
    var s = app.state().harness().session();
    assertThat(s.items())
        .anyMatch(i -> i instanceof Session.Tool t && t.state() == Session.ToolState.DENIED);
    assertThat(s.changes()).isEmpty();
  }

  @Example
  void anErrorResultIsShownAsAnError() {
    app.type("broke").key("enter").settle();
    var s = app.state().harness().session();
    assertThat(s.phase()).isEqualTo(Session.Phase.IDLE);
    assertThat(s.items()).noneMatch(i -> i instanceof Session.Reply);
    assertThat(s.items().getLast())
        .isEqualTo(new Session.Notice("Claude Code: Credit balance is too low", true));
    assertThat(app.dump()).contains("Credit balance is too low");
  }

  @Example
  void settingsSayWhoIsSignedIn() {
    app.send(new Settings.Show(Settings.Section.MODEL)).settle();
    assertThat(app.dump())
        .contains("text \"Claude Code\"")
        .contains("Signed in as ann@example.com (Ann's Org) with a Claude account")
        .contains("text \"Check again\"")
        .contains("text \"Extra high\"");
    app.send(new Settings.LoadModels()).settle();
    assertThat(app.dump()).contains("Default (recommended)").contains("text \"Fable\"");
  }
}
