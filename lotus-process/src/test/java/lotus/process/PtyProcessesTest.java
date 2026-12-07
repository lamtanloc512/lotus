package lotus.process;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import net.jqwik.api.Example;

/**
 * The port on pseudo-terminals keeps the port's laws with a real shell, where the system has
 * terminals.
 */
class PtyProcessesTest {

  private final PtyProcesses terminals = new PtyProcesses();
  private final Processes port = new Processes(terminals, new PipeProcesses());
  private static final Path TMP = Path.of(System.getProperty("java.io.tmpdir"));

  private static String output(List<ProcessEvent> events) {
    var out = new ByteArrayOutputStream();
    for (var e : List.copyOf(events)) {
      if (e instanceof ProcessEvent.Output o) {
        out.writeBytes(o.bytes());
      }
    }
    return out.toString(StandardCharsets.UTF_8);
  }

  private static boolean await(List<ProcessEvent> events, String needle)
      throws InterruptedException {
    long end = System.nanoTime() + Duration.ofSeconds(10).toNanos();
    while (System.nanoTime() < end) {
      if (output(events).contains(needle)) {
        return true;
      }
      Thread.sleep(10);
    }
    return false;
  }

  /** Runs {@code launch} on a thread of its own and returns once it started (or ended). */
  private Thread start(ProcessId id, Launch launch, List<ProcessEvent> events, List<Boolean> listed)
      throws InterruptedException {
    var t =
        Thread.ofPlatform()
            .start(() ->
                port.run(
                    id,
                    launch,
                    e -> {
                      events.add(e);
                      listed.add(port.running().stream().anyMatch(r -> r.id().equals(id)));
                    }));
    long end = System.nanoTime() + Duration.ofSeconds(10).toNanos();
    while (events.isEmpty() && System.nanoTime() < end) {
      Thread.sleep(5);
    }
    return t;
  }

  @Example
  void aShellOnATerminalTakesKeysAndSizeAndEndsWithItsCode() throws Exception {
    assumeThat(PtyProcesses.supported() && Files.isExecutable(Path.of("/bin/sh"))).isTrue();
    var id = new ProcessId("shell");
    var events = new CopyOnWriteArrayList<ProcessEvent>();
    var listed = new CopyOnWriteArrayList<Boolean>();
    var t =
        start(
            id,
            Launch.terminal(List.of("/bin/sh"), TMP, new WindowSize(100, 30))
                .withEnvironment(Map.of("PS1", "$ ", "LOTUS_MARK", "here")),
            events,
            listed);
    port.write(id, "tty; stty size; echo $LOTUS_MARK-ok\n".getBytes(StandardCharsets.UTF_8));
    assertThat(await(events, "here-ok")).as(output(events)).isTrue();
    assertThat(output(events)).containsPattern("/dev/(pts/|ttys)\\d+").contains("30 100");
    assertThat(port.running()).extracting(ProcessPort.Running::id).containsExactly(id);

    port.resize(id, new WindowSize(132, 40));
    port.write(
        id, "stty size; printf 'caf\\303\\251\\n'; exit 7\n".getBytes(StandardCharsets.UTF_8));
    t.join(TimeUnit.SECONDS.toMillis(10));
    assertThat(t.isAlive()).isFalse();
    assertThat(output(events)).contains("40 132").contains("café");
    var state = ProcessState.starting(id, 1 << 16);
    for (var e : events) {
      state = state.step(e);
    }
    assertThat(state.ended()).isTrue();
    assertThat(events.getLast()).isEqualTo(new ProcessEvent.Ended(id, new Exit.Exited(7)));
    for (int i = 0; i < events.size(); i++) {
      assertThat(listed.get(i)).isEqualTo(!(events.get(i) instanceof ProcessEvent.Ended));
    }
    assertThat(port.running()).isEmpty();
  }

  /**
   * The terminal is the program's controlling terminal, whatever the program: a resize reaches it
   * as SIGWINCH and Ctrl-C as SIGINT, and it can open {@code /dev/tty}. zsh, unlike bash, takes no
   * controlling terminal itself.
   */
  @Example
  void theTerminalControlsTheProgramSoResizesAndCtrlCReachIt() throws Exception {
    var shell =
        Stream.of("/bin/zsh", "/bin/dash", "/bin/sh")
            .map(Path::of)
            .filter(Files::isExecutable)
            .findFirst();
    assumeThat(PtyProcesses.supported() && shell.isPresent()).isTrue();
    var id = new ProcessId("controlled");
    var events = new CopyOnWriteArrayList<ProcessEvent>();
    var script =
        "trap 'echo winch-$(stty size | tr \" \" x)' WINCH; trap 'echo interrupted' INT; "
            + "echo tty >/dev/tty && echo ready; while :; do sleep 0.05; done";
    var t =
        start(
            id,
            Launch.terminal(
                List.of(shell.get().toString(), "-c", script), TMP, new WindowSize(80, 24)),
            events,
            new CopyOnWriteArrayList<>());
    assertThat(await(events, "ready")).as(output(events)).isTrue();
    port.resize(id, new WindowSize(120, 33));
    assertThat(await(events, "winch-33x120")).as(output(events)).isTrue();
    port.write(id, "\u0003".getBytes(StandardCharsets.UTF_8));
    assertThat(await(events, "interrupted")).as(output(events)).isTrue();
    port.stop(id);
    t.join(TimeUnit.SECONDS.toMillis(10));
  }

  @Example
  void stopHangsUpTheShellAndItsForegroundJobOnceOnly() throws Exception {
    assumeThat(PtyProcesses.supported() && Files.isExecutable(Path.of("/bin/sh"))).isTrue();
    var id = new ProcessId("sleeper");
    var events = new CopyOnWriteArrayList<ProcessEvent>();
    var t =
        start(
            id,
            Launch.terminal(
                List.of("/bin/sh", "-c", "echo up; sleep 300"), TMP, new WindowSize(80, 24)),
            events,
            new CopyOnWriteArrayList<>());
    assertThat(await(events, "up")).isTrue();
    port.stop(id);
    port.stop(id);
    t.join(TimeUnit.SECONDS.toMillis(10));
    assertThat(t.isAlive()).isFalse();
    assertThat(events.getLast()).isInstanceOf(ProcessEvent.Ended.class);
    assertThat(((ProcessEvent.Ended) events.getLast()).exit()).isInstanceOf(Exit.Killed.class);
    port.stop(id); // ended: ignored
    assertThat(port.running()).isEmpty();
  }

  @Example
  void programsDieWithTheApp() throws Exception {
    assumeThat(PtyProcesses.supported() && Files.isExecutable(Path.of("/bin/sh"))).isTrue();
    var events = new CopyOnWriteArrayList<ProcessEvent>();
    var id = new ProcessId("left-running");
    var t =
        start(
            id,
            Launch.terminal(
                List.of("/bin/sh", "-c", "echo up; sleep 300 & sleep 300"),
                TMP,
                new WindowSize(80, 24)),
            events,
            new CopyOnWriteArrayList<>());
    assertThat(await(events, "up")).isTrue();
    var pid = port.running().getFirst().pid();
    var family = ProcessHandle.of(pid).orElseThrow().descendants().toList();
    terminals.hangUpAll(); // what the shutdown hook does as the JVM exits
    t.join(TimeUnit.SECONDS.toMillis(10));
    assertThat(events.getLast()).isInstanceOf(ProcessEvent.Ended.class);
    long end = System.nanoTime() + Duration.ofSeconds(5).toNanos();
    while (family.stream().anyMatch(ProcessHandle::isAlive) && System.nanoTime() < end) {
      Thread.sleep(20);
    }
    assertThat(family).noneMatch(ProcessHandle::isAlive);
  }

  @Example
  void aProgramThatIsNotThereEndsAndPipesStillRunThroughTheSamePort() throws Exception {
    assumeThat(PtyProcesses.supported()).isTrue();
    var events = new CopyOnWriteArrayList<ProcessEvent>();
    port.run(
        new ProcessId("nope"),
        Launch.terminal(List.of("/no/such/program-x"), TMP, new WindowSize(80, 24)),
        events::add);
    // posix_spawnp may start a child that cannot exec (it exits 127) or refuse at once: either way
    // it ends
    assertThat(events.getLast()).isInstanceOf(ProcessEvent.Ended.class);
    var piped = new CopyOnWriteArrayList<ProcessEvent>();
    port.run(
        new ProcessId("echo"),
        Launch.pipes(List.of("/bin/sh", "-c", "echo piped"), TMP),
        piped::add);
    assertThat(output(piped)).contains("piped");
    assertThat(piped.getLast())
        .isEqualTo(new ProcessEvent.Ended(new ProcessId("echo"), new Exit.Exited(0)));
  }
}
