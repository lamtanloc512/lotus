package lotus.studio.infrastructure.terminal;

import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.Shutdown;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import lotus.api.Platform;
import lotus.core.vt.Screen;
import lotus.core.vt.TermFeed;
import lotus.core.vt.Terminal;
import lotus.process.Exit;
import lotus.process.Launch;
import lotus.process.ProcessEvent;
import lotus.process.ProcessId;
import lotus.process.ProcessPort;
import lotus.process.Processes;
import lotus.process.WindowSize;
import lotus.studio.application.terminal.RunTerminal;
import lotus.studio.domain.Message;
import lotus.studio.domain.terminal.Shells;
import lotus.studio.domain.terminal.TerminalMessage;
import lotus.studio.domain.terminal.TerminalRules;

/**
 * The terminal panel's programs and their screens. Each program runs on pseudo-terminals ({@link
 * Processes#local}, made when the first one is asked for), and its output is parsed on the port's
 * reader thread by a {@link TermFeed}, which hands over the newest screen at most once per {@link
 * #FRAME}, fired as {@link TerminalMessage.Shown} for the {@code Inbox}: so the UI thread never
 * parses, a flood costs the loop one small message per frame, and the program waits while the
 * parser is behind instead of a queue growing. Every program still running is ended at the
 * container's {@link Shutdown}.
 *
 * <p>Engine (OOP shell): keeps the feed of each running program by its tab's id; thread-safe.
 */
@Singleton
public final class Consoles {

  /** The least time between two screens of one terminal: about a frame at 120 Hz. */
  public static final Duration FRAME = Duration.ofMillis(8);

  /** How long programs get to end after the hang-up at shutdown, before they are killed. */
  private static final Duration GRACE = Duration.ofSeconds(2);

  private final Consumer<Message> fire;
  private final Supplier<ProcessPort> make;
  private final Duration interval;
  private final Supplier<Map<String, String>> login;
  private final ConcurrentHashMap<Integer, TermFeed> feeds = new ConcurrentHashMap<>();
  private ProcessPort port; // guarded by this; made when first asked for

  @Inject
  public Consoles(Event<Message> events, LoginShell login) {
    this(events::fire, Processes::local, FRAME, login::environment);
  }

  /**
   * @param fire takes what the programs tell: their start and their screens
   * @param make makes the port the programs run on, when the first is asked for
   * @param interval the least time between two screens of one program; zero fires each read's
   *     screen on the reader's thread, in order
   * @param login the variables of the user's login shell, which a task's environment takes
   */
  Consoles(
      Consumer<Message> fire,
      Supplier<ProcessPort> make,
      Duration interval,
      Supplier<Map<String, String>> login) {
    this.fire = Objects.requireNonNull(fire, "fire");
    this.make = Objects.requireNonNull(make, "make");
    this.interval = Objects.requireNonNull(interval, "interval");
    this.login = Objects.requireNonNull(login, "login");
  }

  /**
   * Runs {@code r}'s program until it ends, firing {@link TerminalMessage.Started} and its screens;
   * a task's screen starts with its folder and command line and ends with how it ended.
   *
   * @return how it ended
   */
  Exit run(RunTerminal r) {
    var env = System.getenv();
    var platform = Platform.current();
    var home = System.getProperty("user.home", "");
    var setup = r.setup();
    List<String> command =
        r.line()
            .map(line -> Shells.command(line, env, platform))
            .orElseGet(() -> Shells.shell(setup.shell(), env, platform));
    var folder = r.folder().orElseGet(() -> Path.of(home));
    var launch =
        Launch.terminal(command, folder, new WindowSize(r.columns(), r.rows()))
            .withEnvironment(
                Shells.environment(
                    env, r.line().isPresent() ? login.get() : Map.of(), setup.variables()));
    var activate =
        r.line().isEmpty() && setup.venv() && platform != Platform.WINDOWS
            ? venv(folder, command)
            : Optional.<String>empty();
    int id = r.id();
    var feed =
        TermFeed.of(
            Terminal.of(Screen.blank(r.columns(), r.rows(), r.scrollback())),
            interval,
            f -> fire.accept(new TerminalMessage.Shown(id, f.terminal(), f.replies())));
    if (feeds.putIfAbsent(id, feed) != null) {
      feed.close();
      throw new IllegalStateException("terminal " + id + " runs already");
    }
    r.line().ifPresent(line -> accept(feed, TerminalRules.header(folder, line, home)));
    var exit = new AtomicReference<Exit>(new Exit.NotStarted("it never ended"));
    try {
      port()
          .run(
              pid(id),
              launch,
              e -> {
                switch (e) {
                  case ProcessEvent.Output(var p, var bytes) -> feed.accept(bytes, 0, bytes.length);
                  case ProcessEvent.Started _ -> {
                    fire.accept(new TerminalMessage.Started(id, command.getFirst()));
                    activate.ifPresent(line -> fire.accept(new TerminalMessage.Input(id, line)));
                  }
                  case ProcessEvent.Ended(var p, var how) -> {
                    if (r.line().isPresent()) {
                      accept(feed, TerminalRules.footer(how));
                    }
                    exit.set(how);
                  }
                }
              });
    } finally {
      feed.close();
      feeds.remove(id, feed);
    }
    return exit.get();
  }

  /**
   * The line that activates the first of {@link Shells#VENVS} in {@code folder} with an activation
   * script for {@code shell}, if any. Reads the disk.
   */
  static Optional<String> venv(Path folder, List<String> shell) {
    return Shells.VENVS.stream()
        .map(folder::resolve)
        .filter(v -> Files.isRegularFile(Shells.script(v, shell)))
        .findFirst()
        .map(v -> Shells.activation(v, shell));
  }

  /** Writes {@code text} to tab {@code id}'s program. */
  void write(int id, String text) throws IOException {
    port().write(pid(id), text.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * Resizes tab {@code id}'s screen and pseudo-terminal together; nothing if it does not run. Two
   * resizes on two threads do not interleave, so the screen and the program never end at different
   * sizes.
   */
  void resize(int id, int columns, int rows) {
    var feed = feeds.get(id);
    if (feed == null) {
      return;
    }
    synchronized (feed) {
      feed.resize(columns, rows);
      port().resize(pid(id), new WindowSize(columns, rows));
    }
  }

  /** Clears tab {@code id}'s screen and scrollback; nothing if it does not run. */
  void clear(int id) {
    var feed = feeds.get(id);
    if (feed != null) {
      feed.change(Screen::cleared);
    }
  }

  /** Hangs up tab {@code id}'s program; its run then ends. */
  void stop(int id) {
    port().stop(pid(id));
  }

  /** How many programs run now. */
  public int running() {
    synchronized (this) {
      return port == null ? 0 : port.running().size();
    }
  }

  void close(@Observes Shutdown shutdown) {
    ProcessPort made;
    synchronized (this) {
      made = port;
    }
    if (made != null) {
      made.stopAll(GRACE);
    }
  }

  private synchronized ProcessPort port() {
    if (port == null) {
      port = make.get();
    }
    return port;
  }

  private static void accept(TermFeed feed, String text) {
    var bytes = text.getBytes(StandardCharsets.UTF_8);
    feed.accept(bytes, 0, bytes.length);
  }

  private static ProcessId pid(int id) {
    return new ProcessId("terminal-" + id);
  }
}
