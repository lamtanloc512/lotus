package lotus.studio.infrastructure.terminal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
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
 * A program redrawing one line with carriage returns (a spinner, a progress bar) at the app's own
 * frame interval: every redraw reaches {@link TerminalMessage.Shown} while the program still runs,
 * not only the last one at its end. Skipped where the system has no pseudo-terminals (Windows).
 */
class ConsolesStreamingTest {

  @TempDir Path folder;

  private final List<Message> fired = new CopyOnWriteArrayList<>();
  private Consoles consoles;

  @BeforeEach
  void make() {
    assumeTrue(Platform.current() != Platform.WINDOWS && PtyProcesses.supported());
    consoles = new Consoles(fired::add, Processes::local, Consoles.FRAME, Map::of);
  }

  @Test
  void carriageReturnUpdatesArriveWhileRunning() throws Exception {
    var exit =
        consoles.run(
            new RunTerminal(
                7,
                Optional.of(folder.toRealPath()),
                Optional.of(
                    "i=0; while [ $i -lt 40 ]; do printf '\\rspin%d' $i; sleep 0.1; i=$((i+1)); done; echo; echo finished"),
                80,
                24,
                100));
    assertThat(exit).isEqualTo(new Exit.Exited(0));
    var screens = new ArrayList<String>();
    for (var m : fired) {
      if (m instanceof TerminalMessage.Shown(var id, var term, var replies)) {
        screens.add(term.screen().transcript());
      }
    }
    // streamed, not delivered at the end: many frames, an early redraw among them, the last
    // complete
    assertThat(screens).hasSizeGreaterThan(10);
    assertThat(screens).anyMatch(s -> s.endsWith("spin3"));
    assertThat(screens.getLast()).contains("spin39").contains("finished");
  }
}
