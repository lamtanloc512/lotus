package lotus.process;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import net.jqwik.api.Example;

/** {@link ProcessPort#stopAll} leaves no process of the port alive, nor what it started. */
class StopAllTest {

  private static final Path TMP = Path.of(System.getProperty("java.io.tmpdir"));

  @Example
  void closingTheProcessesEndsARunningCommandAndItsChild() throws Exception {
    assumeTrue(Files.isExecutable(Path.of("/bin/sh")), "needs /bin/sh");
    var processes = new Processes(ProcessPort.NONE, new PipeProcesses());
    {
      var id = new ProcessId("sleeper");
      var run =
          Thread.ofVirtual()
              .start(() ->
                  processes.run(
                      id, Launch.pipes(List.of("/bin/sh", "-c", "sleep 30 & wait"), TMP), e -> {}));
      long until = System.currentTimeMillis() + 5000;
      while (processes.running().isEmpty() && System.currentTimeMillis() < until) {
        Thread.sleep(20);
      }
      var pid = processes.running().getFirst().pid();
      Thread.sleep(300);
      var handle = ProcessHandle.of(pid).orElseThrow();
      var family = new ArrayList<>(handle.descendants().toList());
      family.add(handle);
      assertThat(family).hasSizeGreaterThan(1);

      processes.close();
      processes.close();

      for (var h : family) {
        assertThat(h.onExit().get(5, TimeUnit.SECONDS)).isNotNull();
        assertThat(h.isAlive()).isFalse();
      }
      run.join(Duration.ofSeconds(5));
      assertThat(processes.running()).isEmpty();
    }
  }
}
