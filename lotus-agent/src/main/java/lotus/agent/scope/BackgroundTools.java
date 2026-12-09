package lotus.agent.scope;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;
import lotus.process.Exit;
import lotus.process.Launch;
import lotus.process.ProcessEvent;
import lotus.process.ProcessId;
import lotus.process.ProcessPort;
import lotus.process.ProcessState;
import lotus.process.Programs;

/**
 * Commands the agent leaves running: a dev server, a watcher, a long build. {@code
 * start_background} starts one under a name and returns its first output; {@code read_background}
 * shows how it is doing and its latest output; {@code stop_background} stops it. They run on a
 * {@link ProcessPort} (pipes), so they are the app's processes, stopped when the agent closes.
 * Engine (OOP): keeps each name's {@link ProcessState}; thread-safe.
 */
public final class BackgroundTools implements AutoCloseable {

  /** How much of each command's output is kept. */
  static final int TAIL = 64 * 1024;

  /** How long {@code start_background} waits for first output. */
  static final long FIRST_OUTPUT_MS = 1500;

  private final Path root;
  private final ProcessPort port;
  private final Map<String, ProcessState> states = new ConcurrentHashMap<>();

  /**
   * The commands {@code execute} ran that the user moved here, by name, with the output they print.
   */
  private final Map<String, Adopted> adopted = new ConcurrentHashMap<>();

  /**
   * A command started by {@code execute} and moved to the background, and the output it has printed
   * so far.
   */
  private record Adopted(Process process, Captured output) {}

  /** What each command line runs as: in the sandbox while it is on (ADR 0103). */
  private volatile UnaryOperator<List<String>> sandbox = UnaryOperator.identity();

  /** Runs each command line as {@code wrap} makes it. */
  void sandbox(UnaryOperator<List<String>> wrap) {
    sandbox = Objects.requireNonNull(wrap, "wrap");
  }

  /** What each command is given besides this process's environment (its {@code PATH}, say). */
  private volatile Map<String, String> environment = Map.of();

  /** Gives each started command {@code env} besides this process's own environment. */
  void environment(Map<String, String> env) {
    environment = Map.copyOf(env);
  }

  BackgroundTools(Path root, ProcessPort port) {
    this.root = Objects.requireNonNull(root, "root");
    this.port = Objects.requireNonNull(port, "port");
  }

  @Tool(
      converter = PlainText.class,
      name = "start_background",
      description =
          "Start a command that keeps running (a dev server, a watcher, a long build) in the"
              + " project folder, under a name, and return its first output. Read it later with"
              + " read_background and stop it with stop_background. Use execute for commands that"
              + " finish.")
  public String start(
      @ToolParam(name = "command", description = "The command line") String command,
      @ToolParam(name = "name", description = "A short name for it, such as dev-server")
          String name)
      throws InterruptedException {
    var key = name == null || name.isBlank() ? "background" : name.strip();
    var id = new ProcessId(key);
    var old = states.get(key);
    if (old != null && !old.ended()) {
      return "Error: " + key + " is running already; stop it first or choose another name";
    }
    states.put(key, ProcessState.starting(id, TAIL));
    Thread.ofVirtual()
        .name("background-" + key)
        .start(() -> {
          try {
            port.run(
                id,
                Launch.pipes(sandbox.apply(Shell.of(command)), root).withEnvironment(environment),
                e -> states.computeIfPresent(key, (k, s) -> s.step(e)));
          } catch (RuntimeException e) {
            states.computeIfPresent(
                key,
                (k, s) ->
                    s.step(
                        new ProcessEvent.Ended(
                            id, new Exit.NotStarted(String.valueOf(e.getMessage())))));
          }
        });
    long until = System.currentTimeMillis() + FIRST_OUTPUT_MS;
    while (System.currentTimeMillis() < until) {
      var s = states.get(key);
      if (s.ended() || s.output().total() > 0) {
        Thread.sleep(200); // a little more of what it prints
        break;
      }
      Thread.sleep(50);
    }
    return describe(key, states.get(key));
  }

  /**
   * Takes {@code process}, which {@code execute} started and whose output goes on into {@code
   * output}, under a new name, so {@code read_background} and {@code stop_background} reach it;
   * returns the name.
   */
  String adopt(Process process, Captured output) {
    int n = 1;
    while (states.containsKey("command-" + n) || adopted.containsKey("command-" + n)) {
      n++;
    }
    var name = "command-" + n;
    adopted.put(name, new Adopted(process, output));
    return name;
  }

  /** How adopted command {@code a} is doing, and the end of its output. */
  private static String describe(String name, Adopted a) {
    var phase =
        a.process().isAlive()
            ? "running (pid " + a.process().pid() + ")"
            : "ended with exit code " + a.process().exitValue();
    var text = a.output().text();
    if (text.length() > 8000) {
      text = "…" + text.substring(text.length() - 8000);
    }
    return name
        + " is "
        + phase
        + (text.isBlank() ? ", no output yet." : ". Latest output:\n" + text);
  }

  @Tool(
      converter = PlainText.class,
      name = "read_background",
      readOnly = true,
      description =
          "How a command started with start_background is"
              + " doing, and the latest of its output.")
  public String read(@ToolParam(name = "name", description = "Its name") String name) {
    var key = name == null ? "" : name.strip();
    var a = adopted.get(key);
    if (a != null) {
      return describe(key, a);
    }
    var s = states.get(key);
    if (s == null) {
      var names = new TreeSet<>(states.keySet());
      names.addAll(adopted.keySet());
      return names.isEmpty()
          ? "Nothing runs in the background."
          : "No background command " + key + "; there are: " + String.join(", ", names);
    }
    return describe(key, s);
  }

  @Tool(
      converter = PlainText.class,
      name = "stop_background",
      readOnly = true,
      description = "Stop a command started with start_background.")
  public String stop(@ToolParam(name = "name", description = "Its name") String name)
      throws InterruptedException {
    var key = name == null ? "" : name.strip();
    var a = adopted.get(key);
    if (a != null) {
      if (!a.process().isAlive()) {
        return key + " has ended already";
      }
      a.process().descendants().forEach(ProcessHandle::destroyForcibly);
      Programs.killForcibly(a.process());
      a.process().waitFor(3, TimeUnit.SECONDS);
      return describe(key, a);
    }
    var s = states.get(key);
    if (s == null || s.ended()) {
      return s == null ? "No background command " + key : key + " has ended already";
    }
    port.stop(new ProcessId(key));
    for (int i = 0; i < 60 && !states.get(key).ended(); i++) {
      Thread.sleep(50);
    }
    return describe(key, states.get(key));
  }

  /** How {@code s} is doing, and the end of its output. */
  static String describe(String name, ProcessState s) {
    var phase =
        switch (s.phase()) {
          case ProcessState.Phase.Starting x -> "starting";
          case ProcessState.Phase.Running r -> "running (pid " + r.pid() + ")";
          case ProcessState.Phase.Ended(var exit) ->
              switch (exit) {
                case Exit.Exited(var code) -> "ended with exit code " + code;
                case Exit.Killed(var signal) -> "stopped (signal " + signal + ")";
                case Exit.NotStarted(var reason) -> "did not start: " + reason;
              };
        };
    var text = new String(s.output().bytes(), StandardCharsets.UTF_8);
    if (text.length() > 8000) {
      text = "…" + text.substring(text.length() - 8000);
    }
    return name
        + " is "
        + phase
        + (text.isBlank() ? ", no output yet." : ". Latest output:\n" + text);
  }

  /** The names and states of the commands started so far. */
  Map<String, ProcessState> states() {
    return Map.copyOf(states);
  }

  @Override
  public void close() {
    for (var a : adopted.values()) {
      a.process().descendants().forEach(ProcessHandle::destroyForcibly);
      Programs.killForcibly(a.process());
    }
    port.stopAll(Duration.ofSeconds(3));
  }
}
