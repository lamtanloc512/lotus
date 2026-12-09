package lotus.process;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import net.jqwik.api.Example;

/** The port on pipes keeps the port's laws with real processes. */
class PipeProcessesTest {

  private final PipeProcesses port = new PipeProcesses();
  private static final Path TMP = Path.of(System.getProperty("java.io.tmpdir"));

  private List<ProcessEvent> run(ProcessId id, Launch launch, List<Boolean> listed) {
    var events = new ArrayList<ProcessEvent>();
    port.run(
        id,
        launch,
        e -> {
          events.add(e);
          listed.add(port.running().stream().anyMatch(r -> r.id().equals(id)));
        });
    return events;
  }

  private static String output(List<ProcessEvent> events) {
    var out = new StringBuilder();
    for (var e : events) {
      if (e instanceof ProcessEvent.Output o) {
        out.append(new String(o.bytes(), StandardCharsets.UTF_8));
      }
    }
    return out.toString();
  }

  /** A run folds to ended, and its id is listed exactly between Started and Ended. */
  @Example
  void aRunFoldsToEndedAndIsListedWhileItRuns() {
    assumeTrue(Files.isExecutable(Path.of("/bin/sh")), "needs /bin/sh");
    var id = new ProcessId("echo");
    var listed = new ArrayList<Boolean>();
    var events =
        run(
            id,
            Launch.pipes(List.of("/bin/sh", "-c", "echo hello; echo oops >&2; exit 3"), TMP),
            listed);
    var state = ProcessState.starting(id, 64);
    for (var e : events) {
      state = state.step(e);
    }
    assertThat(state.ended()).isTrue();
    assertThat(events.getFirst()).isInstanceOf(ProcessEvent.Started.class);
    assertThat(events.getLast()).isEqualTo(new ProcessEvent.Ended(id, new Exit.Exited(3)));
    assertThat(output(events)).contains("hello").contains("oops");
    for (int i = 0; i < events.size(); i++) {
      assertThat(listed.get(i)).isEqualTo(!(events.get(i) instanceof ProcessEvent.Ended));
    }
    assertThat(port.running()).isEmpty();
  }

  @Example
  void aProgramThatIsNotThereDoesNotStart() {
    var id = new ProcessId("nope");
    var events = run(id, Launch.pipes(List.of("/no/such/program"), TMP), new ArrayList<>());
    assertThat(events)
        .hasSize(1)
        .first()
        .isInstanceOfSatisfying(
            ProcessEvent.Ended.class,
            e -> assertThat(e.exit()).isInstanceOf(Exit.NotStarted.class));
  }

  /**
   * Stopping ends a long command and what it started; stopping twice, or an id not running, changes
   * nothing.
   */
  @Example
  void stoppingEndsItOnce() throws Exception {
    assumeTrue(Files.isExecutable(Path.of("/bin/sh")), "needs /bin/sh");
    var id = new ProcessId("sleeper");
    var events = new CopyOnWriteArrayList<ProcessEvent>();
    var t =
        Thread.ofVirtual()
            .start(() ->
                port.run(id, Launch.pipes(List.of("/bin/sh", "-c", "sleep 30"), TMP), events::add));
    for (int i = 0; i < 100 && port.running().isEmpty(); i++) {
      Thread.sleep(20);
    }
    assertThat(port.running()).extracting(ProcessPort.Running::id).containsExactly(id);
    assertThatThrownBy(() -> port.run(id, Launch.pipes(List.of("true"), TMP), e -> {}))
        .isInstanceOf(IllegalStateException.class);
    port.stop(id);
    port.stop(id);
    port.stop(new ProcessId("other"));
    t.join(5000);
    assertThat(events.getLast())
        .isInstanceOfSatisfying(
            ProcessEvent.Ended.class, e -> assertThat(e.exit()).isInstanceOf(Exit.Killed.class));
    assertThat(port.running()).isEmpty();
  }

  /** What is written reaches the process's input. */
  @Example
  void writingReachesTheInput() throws Exception {
    assumeTrue(Files.isExecutable(Path.of("/bin/sh")), "needs /bin/sh");
    var id = new ProcessId("cat");
    var events = new CopyOnWriteArrayList<ProcessEvent>();
    var t =
        Thread.ofVirtual()
            .start(() ->
                port.run(
                    id, Launch.pipes(List.of("/bin/sh", "-c", "head -n 1"), TMP), events::add));
    for (int i = 0; i < 100 && port.running().isEmpty(); i++) {
      Thread.sleep(20);
    }
    port.write(id, "ping\n".getBytes(StandardCharsets.UTF_8));
    t.join(5000);
    assertThat(output(events)).isEqualTo("ping\n");
    assertThat(events.getLast()).isEqualTo(new ProcessEvent.Ended(id, new Exit.Exited(0)));
  }

  @Example
  void aTerminalIsNotRunOnPipes() {
    var id = new ProcessId("tty");
    assertThat(
            run(id, Launch.terminal(List.of("sh"), TMP, new WindowSize(80, 24)), new ArrayList<>()))
        .hasSize(1)
        .first()
        .isInstanceOfSatisfying(
            ProcessEvent.Ended.class,
            e -> assertThat(e.exit()).isInstanceOf(Exit.NotStarted.class));
  }
}
