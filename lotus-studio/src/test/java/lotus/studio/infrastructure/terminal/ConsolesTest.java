package lotus.studio.infrastructure.terminal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import lotus.api.Platform;
import lotus.process.Exit;
import lotus.process.Processes;
import lotus.process.PtyProcesses;
import lotus.studio.application.terminal.RunTerminal;
import lotus.studio.domain.Message;
import lotus.studio.domain.terminal.TerminalMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The terminals' engine on real pseudo-terminals: a command's output comes back as {@link
 * TerminalMessage.Shown} messages, parsed, after {@link TerminalMessage.Started}; what is written
 * reaches the program. Skipped where the system has no pseudo-terminals (Windows).
 */
class ConsolesTest {

  @TempDir Path folder;

  private final List<Message> fired = new CopyOnWriteArrayList<>();
  private Consoles consoles;

  @BeforeEach
  void make() {
    assumeTrue(Platform.current() != Platform.WINDOWS && PtyProcesses.supported());
    consoles = new Consoles(fired::add, Processes::local, Duration.ZERO, Map::of);
  }

  private String screen() {
    var last = "";
    for (var m : fired) {
      if (m instanceof TerminalMessage.Shown(var id, var term, var replies)) {
        last = term.screen().transcript();
      }
    }
    return last;
  }

  @Test
  void anEchosOutputComesBackAsAMessage() throws Exception {
    var exit =
        consoles.run(
            new RunTerminal(
                1,
                Optional.of(folder.toRealPath()),
                Optional.of("echo lotus-pty-ok"),
                80,
                24,
                100));
    assertThat(exit).isEqualTo(new Exit.Exited(0));
    assertThat(fired.getFirst()).isInstanceOf(TerminalMessage.Shown.class);
    assertThat(fired).anyMatch(m -> m instanceof TerminalMessage.Started(var id, var p) && id == 1);
    assertThat(screen())
        .contains("$ echo lotus-pty-ok")
        .contains("\nlotus-pty-ok")
        .contains("Process finished with exit code 0");
    assertThat(consoles.running()).isZero();
  }

  @Test
  void whatIsWrittenReachesTheProgram() throws Exception {
    Files.writeString(folder.resolve("x"), "");
    var run =
        CompletableFuture.supplyAsync(() ->
            consoles.run(
                new RunTerminal(
                    2, Optional.of(folder), Optional.of("read x; echo got:$x"), 80, 24, 100)));
    var deadline = Instant.now().plusSeconds(20);
    while (fired.stream().noneMatch(m -> m instanceof TerminalMessage.Started)
        && Instant.now().isBefore(deadline)) {
      Thread.sleep(20);
    }
    consoles.write(2, "hi\r");
    assertThat(run.get(20, TimeUnit.SECONDS)).isEqualTo(new Exit.Exited(0));
    assertThat(screen()).contains("got:hi");
  }

  @Test
  void aShellRunsAsTheSettingsSayWithTheirVariablesAndItsVirtualEnvironment() throws Exception {
    var bin = Files.createDirectories(folder.resolve(".venv/bin"));
    Files.writeString(bin.resolve("activate"), "");
    var setup =
        new RunTerminal.Setup(
            "/bin/sh -c 'echo got:$LOTUS_SETTING; sleep 1'", Map.of("LOTUS_SETTING", "yes"), true);
    var exit =
        consoles.run(
            new RunTerminal(
                3, Optional.of(folder.toRealPath()), Optional.empty(), 80, 24, 100, setup));
    assertThat(exit).isEqualTo(new Exit.Exited(0));
    assertThat(screen()).contains("got:yes");
    assertThat(fired)
        .anyMatch(m ->
            m instanceof TerminalMessage.Input(var id, var text)
                && id == 3
                && text.startsWith(". '")
                && text.contains(".venv/bin/activate"));
  }
}
