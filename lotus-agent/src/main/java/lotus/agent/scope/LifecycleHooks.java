package lotus.agent.scope;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import lotus.agent.Lifecycle;
import lotus.process.Programs;

/**
 * Runs the user's lifecycle hooks ({@link Lifecycle}) in one project folder: the commands of an
 * event that match run at once, each on a virtual thread of its own under the login shell ({@link
 * Shell}), in the folder, with {@code CLAUDE_PROJECT_DIR} set to it and the event's JSON on their
 * standard input; one that outlives its timeout is killed with what it started. Their output is
 * kept bounded. Each run belongs to a session; {@link #stop} kills that session's commands with
 * what they started, and a caller interrupted while it waits kills its own. Engine: holds the
 * commands and the running processes; thread-safe; {@link #run} blocks its caller, never the UI
 * thread's, until the last command ends.
 */
final class LifecycleHooks {

  /** The most characters kept of what one command prints on each stream. */
  static final int MAX_OUTPUT = 64 * 1024;

  private final Path root;
  private volatile List<Lifecycle.Command> commands = List.of();
  private final Map<Process, String> running = new ConcurrentHashMap<>();
  private final Set<Process> stopped = ConcurrentHashMap.newKeySet();

  LifecycleHooks(Path root) {
    this.root = root;
  }

  /** Runs {@code list} from now on. */
  void set(List<Lifecycle.Command> list) {
    commands = List.copyOf(list);
  }

  /** What each hook command is given besides this process's environment (its {@code PATH}). */
  private volatile Map<String, String> environment = Map.of();

  /** Gives each hook command {@code env} besides this process's own environment. */
  void environment(Map<String, String> env) {
    environment = Map.copyOf(env);
  }

  /** Whether any command runs on {@code event}. */
  boolean any(Lifecycle.Event event) {
    for (var c : commands) {
      if (c.event() == event) {
        return true;
      }
    }
    return false;
  }

  /**
   * Runs the commands of {@code event} for {@code subject} (a tool's name as Claude Code has it, or
   * a session's source) on behalf of session {@code owner}, each given {@code input}; what they
   * said together. Blocks; interrupted, it kills them and says nothing.
   *
   * @param label how the session names the event: {@code PreToolUse:Bash}
   */
  Lifecycle.Reply run(
      String owner, Lifecycle.Event event, String subject, String label, String input) {
    var chosen = Lifecycle.select(commands, event, subject);
    if (chosen.isEmpty()) {
      return Lifecycle.Reply.EMPTY;
    }
    var mine = ConcurrentHashMap.<Process>newKeySet();
    var running = new ArrayList<CompletableFuture<Lifecycle.Reply>>();
    for (var c : chosen) {
      var done = new CompletableFuture<Lifecycle.Reply>();
      Thread.ofVirtual().name("hook").start(() -> done.complete(one(owner, mine, c, label, input)));
      running.add(done);
    }
    var replies = new ArrayList<Lifecycle.Reply>();
    try {
      for (var r : running) {
        replies.add(r.get());
      }
    } catch (InterruptedException e) {
      mine.forEach(LifecycleHooks::kill);
      Thread.currentThread().interrupt();
      return Lifecycle.Reply.EMPTY;
    } catch (ExecutionException e) {
      return Lifecycle.Reply.EMPTY;
    }
    return Lifecycle.Reply.of(replies);
  }

  /** Kills the commands running for session {@code owner}, with what they started. */
  void stop(String owner) {
    running.forEach((p, o) -> {
      if (o.equals(owner)) {
        stopped.add(p);
        kill(p);
      }
    });
  }

  private static void kill(Process p) {
    Programs.killForcibly(p);
  }

  private Lifecycle.Reply one(
      String owner, Set<Process> mine, Lifecycle.Command c, String label, String input) {
    Process process;
    try {
      var pb = new ProcessBuilder(Shell.of(c.command())).directory(root.toFile());
      pb.environment().putAll(environment);
      pb.environment().put("CLAUDE_PROJECT_DIR", root.toString());
      process = pb.start();
    } catch (IOException | RuntimeException e) {
      return Lifecycle.reply(
          c.event(), label, c.command(), -1, "", "", "could not start: " + e.getMessage());
    }
    running.put(process, owner);
    mine.add(process);
    try {
      return waited(process, c, label, input);
    } finally {
      running.remove(process);
      mine.remove(process);
      if (stopped.remove(process)) {
        kill(process);
      }
    }
  }

  private Lifecycle.Reply waited(Process process, Lifecycle.Command c, String label, String input) {
    var out = new Captured(MAX_OUTPUT, MAX_OUTPUT);
    var err = new Captured(MAX_OUTPUT, MAX_OUTPUT);
    var readers =
        List.of(
            Thread.ofVirtual().start(() -> drain(process.getInputStream(), out)),
            Thread.ofVirtual().start(() -> drain(process.getErrorStream(), err)));
    Thread.ofVirtual()
        .start(() -> {
          try (var stdin = process.getOutputStream()) {
            stdin.write(input.getBytes(StandardCharsets.UTF_8));
          } catch (IOException e) {
            // the command does not read its input
          }
        });
    try {
      if (!process.waitFor(c.limit().toMillis(), TimeUnit.MILLISECONDS)) {
        kill(process);
        return Lifecycle.reply(
            c.event(),
            label,
            c.command(),
            -1,
            "",
            "",
            "did not end within " + c.limit().toSeconds() + " s");
      }
      for (var r : readers) {
        r.join(2000);
      }
    } catch (InterruptedException e) {
      kill(process);
      Thread.currentThread().interrupt();
      return Lifecycle.reply(c.event(), label, c.command(), -1, "", "", "interrupted");
    }
    if (stopped.contains(process)) {
      return Lifecycle.Reply.EMPTY;
    }
    return Lifecycle.reply(
        c.event(), label, c.command(), process.exitValue(), out.text(), err.text(), "");
  }

  private static void drain(InputStream in, Captured to) {
    try (in) {
      in.transferTo(to);
    } catch (IOException e) {
      // the command ended
    }
  }
}
