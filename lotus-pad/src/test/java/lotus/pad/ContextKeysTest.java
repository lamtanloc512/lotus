package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitPort;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.commands.Command;
import lotus.pad.commands.ZedKeys;
import lotus.pad.lsp.LanguagePort;
import lotus.process.ProcessEvent;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * A key belongs to a context and is heard before the window's: the agent view, the terminal, the
 * Git page.
 */
class ContextKeysTest {

  private Path root;
  private TerminalsTest.Recorded port;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("context-keys");
    Files.writeString(root.resolve("a.py"), "x = 1\n");
    port = new TerminalsTest.Recorded();
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Pad.Model, Pad.Msg> pad(Platform platform) {
    var shell =
        new Pad.Shell() {
          @Override
          public void reveal(Path file) {}

          @Override
          public void trash(Path file) {}

          @Override
          public void copy(String text) {}
        };
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            shell,
            List::of,
            LanguagePort.NONE,
            SessionStore.NONE,
            GitPort.NONE,
            port);
    return Headless.start(
        Lotuspad.program(root, Theme.dark(), Optional.empty(), env, PadView.Chrome.PLAIN),
        Size.of(1200, 800),
        TextMeasurer.monospace(),
        platform);
  }

  private static String stopKey() {
    return PadCommands.KEYS
        .first(ZedKeys.AGENT, Command.Id.of("agent.stop"))
        .orElseThrow()
        .toString();
  }

  @Example
  void commandPeriodStopsTheAgentInTheAgentViewAndIsTheQuickFixInTheEditor() {
    var agent =
        pad(Platform.current()).settle().send(new Harness.ShowView(Harness.View.AGENT)).settle();
    assertThat(agent.state().harness().view()).isEqualTo(Harness.View.AGENT);
    assertThat(agent.dump()).contains("onKey(" + stopKey() + ")=Stop");
    // the agent box is deeper than the window's root, so it hears the key first
    assertThat(agent.dump().indexOf("onKey(mod-period)=Stop"))
        .isGreaterThan(agent.dump().indexOf("onKey(mod-period)=QuickFix"));
    var editor = pad(Platform.current()).send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    assertThat(editor.dump())
        .doesNotContain("onKey(mod-period)=Stop")
        .contains("onKey(mod-period)=QuickFix");
    // the agent's own key is still there in the editor view, for the window
    assertThat(editor.dump()).contains("onKey(mod-alt-period)=Stop");
  }

  @Example
  void theTerminalsKeysAreBoundOnItsPanelAndNotElsewhere() {
    var app = pad(Platform.current()).send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    assertThat(app.dump()).doesNotContain("Input[");
    app.key("ctrl-backquote").settle();
    var clear =
        PadCommands.KEYS
            .first(ZedKeys.TERMINAL, Command.Id.of("terminal.clear"))
            .orElseThrow()
            .toString();
    assertThat(app.dump()).contains("onKey(" + clear + ")=Clear[id=");
    var pid = Terminals.Tab.pid(app.state().terminals().active());
    port.emit(
        pid, new ProcessEvent.Output(pid, "line\r\n".repeat(80).getBytes(StandardCharsets.UTF_8)));
    app.settle();
    assertThat(app.state().terminals().shown().orElseThrow().term().screen().scrollbackSize())
        .isPositive();
    app.key(clear).settle();
    assertThat(app.state().terminals().shown().orElseThrow().term().screen().scrollbackSize())
        .isZero();
    assertThat(port.written.toString()).isEmpty(); // the program is not told
  }

  @Example
  void aShellKeyThatStartsASequenceInTheWindowStillGoesToTheShell() {
    var app = pad(Platform.LINUX).send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    app.key("ctrl-backquote").settle();
    app.key("ctrl-k")
        .settle(); // Ctrl+K of readline, which is also the first stroke of Ctrl+K Ctrl+S
    assertThat(app.chord()).isEmpty();
    assertThat(port.written.toString()).contains("\u000b");
  }
}
