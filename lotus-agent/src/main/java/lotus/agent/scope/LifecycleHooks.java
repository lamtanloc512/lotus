package lotus.agent.scope;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import lotus.agent.Lifecycle;

/**
 * Runs the user's lifecycle hooks ({@link Lifecycle}) in one project folder: the commands of an
 * event that match run at once, each on a virtual thread of its own under the login shell ({@link
 * Shell}), in the folder, with {@code CLAUDE_PROJECT_DIR} set to it and the event's JSON on their
 * standard input; one that outlives its timeout is killed with what it started. Their output is
 * kept bounded. Engine: holds the commands; thread-safe; {@link #run} blocks its caller, never the
 * UI thread's, until the last command ends.
 */
final class LifecycleHooks {

  /** The most characters kept of what one command prints on each stream. */
  static final int MAX_OUTPUT = 64 * 1024;

  private final Path root;
  private volatile List<Lifecycle.Command> commands = List.of();

  LifecycleHooks(Path root) {
    this.root = root;
  }

  /** Runs {@code list} from now on. */
  void set(List<Lifecycle.Command> list) {
    commands = List.copyOf(list);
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
   * a session's source), each given {@code input}; what they said together. Blocks.
   *
   * @param label how the session names the event: {@code PreToolUse:Bash}
   */
  Lifecycle.Reply run(Lifecycle.Event event, String subject, String label, String input) {
    var chosen = Lifecycle.select(commands, event, subject);
    if (chosen.isEmpty()) {
      return Lifecycle.Reply.EMPTY;
    }
    var running = new ArrayList<CompletableFuture<Lifecycle.Reply>>();
    for (var c : chosen) {
      var done = new CompletableFuture<Lifecycle.Reply>();
      Thread.ofVirtual().name("hook").start(() -> done.complete(one(c, label, input)));
      running.add(done);
    }
    var replies = new ArrayList<Lifecycle.Reply>();
    for (var r : running) {
      replies.add(r.join());
    }
    return Lifecycle.Reply.of(replies);
  }

  private Lifecycle.Reply one(Lifecycle.Command c, String label, String input) {
    Process process;
    try {
      var pb = new ProcessBuilder(Shell.of(c.command())).directory(root.toFile());
      pb.environment().put("CLAUDE_PROJECT_DIR", root.toString());
      process = pb.start();
    } catch (IOException | RuntimeException e) {
      return Lifecycle.reply(
          c.event(), label, c.command(), -1, "", "", "could not start: " + e.getMessage());
    }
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
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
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
      process.descendants().forEach(ProcessHandle::destroyForcibly);
      process.destroyForcibly();
      Thread.currentThread().interrupt();
      return Lifecycle.reply(c.event(), label, c.command(), -1, "", "", "interrupted");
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
