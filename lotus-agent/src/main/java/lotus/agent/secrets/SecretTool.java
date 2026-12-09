package lotus.agent.secrets;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lotus.process.Programs;

/**
 * Secrets in the Secret Service through {@code secret-tool}, for a Linux where libsecret does not
 * load in process. A value goes to {@code secret-tool store} on its standard input and comes back
 * on its output, never in its arguments, where {@code ps} would show it. Used only when the service
 * answers a first lookup. Thread-safe: each call is its own process.
 */
final class SecretTool implements Secrets {

  private static final Duration WAIT = Duration.ofSeconds(30);

  private final String program;
  private final Duration wait;

  /** {@code program}, given {@code wait} to finish each call. */
  SecretTool(String program, Duration wait) {
    this.program = program;
    this.wait = wait;
  }

  /** {@code secret-tool}, when it is on {@code PATH} and the Secret Service answers. */
  static Optional<SecretTool> load() {
    var path = System.getenv("PATH");
    if (path == null) {
      return Optional.empty();
    }
    for (var dir : path.split(File.pathSeparator)) {
      if (dir.isBlank()) {
        continue;
      }
      var p = Path.of(dir, "secret-tool");
      if (Files.isExecutable(p)) {
        var tool = new SecretTool(p.toString(), WAIT);
        try {
          var probe =
              tool.run(List.of("lookup", "service", "lotuspad:probe", "account", "probe"), "");
          return probe.exit() == 0 || probe.err().isBlank() ? Optional.of(tool) : Optional.empty();
        } catch (IOException e) {
          return Optional.empty();
        }
      }
    }
    return Optional.empty();
  }

  private record Ran(int exit, String out, String err) {}

  private Ran run(List<String> args, String input) throws IOException {
    var line = new ArrayList<String>();
    line.add(program);
    line.addAll(args);
    var p = new ProcessBuilder(line).start();
    var out = CompletableFuture.supplyAsync(() -> drain(p.getInputStream()), DRAINS);
    var err = CompletableFuture.supplyAsync(() -> drain(p.getErrorStream()), DRAINS);
    try {
      try (var in = p.getOutputStream()) {
        in.write(input.getBytes(StandardCharsets.UTF_8));
      } catch (IOException e) {
        // it ended before reading its input; its exit and error stream say why
      }
      if (!p.waitFor(wait.toMillis(), TimeUnit.MILLISECONDS)) {
        Programs.killForcibly(p);
        throw new IOException("secret-tool did not finish in " + wait.toSeconds() + " s");
      }
      return new Ran(
          p.exitValue(),
          out.get(wait.toMillis(), TimeUnit.MILLISECONDS),
          err.get(wait.toMillis(), TimeUnit.MILLISECONDS));
    } catch (InterruptedException e) {
      Programs.killForcibly(p);
      Thread.currentThread().interrupt();
      throw new IOException("interrupted while secret-tool ran", e);
    } catch (ExecutionException | TimeoutException e) {
      Programs.killForcibly(p);
      throw new IOException("could not read what secret-tool said: " + e.getMessage(), e);
    }
  }

  private static final Executor DRAINS = Executors.newVirtualThreadPerTaskExecutor();

  private static String drain(InputStream stream) {
    try (stream) {
      return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * The attributes an item of {@code service} and {@code account} is found by, the same as {@link
   * LibSecret}'s, so either reads what the other kept.
   */
  static List<String> attributes(String service, String account) {
    return List.of("service", LibSecret.attribute(service), "account", account);
  }

  @Override
  public void put(String service, String account, String value) throws IOException {
    var args = new ArrayList<String>();
    args.add("store");
    args.add("--label=Lotuspad: " + service + " / " + account);
    args.addAll(attributes(service, account));
    var ran = run(args, value);
    if (ran.exit() != 0) {
      throw new IOException("secret-tool could not keep " + account + ": " + ran.err().strip());
    }
  }

  @Override
  public Optional<String> get(String service, String account) throws IOException {
    var args = new ArrayList<String>();
    args.add("lookup");
    args.addAll(attributes(service, account));
    var ran = run(args, "");
    if (ran.exit() == 0) {
      return Optional.of(ran.out());
    }
    if (ran.err().isBlank()) {
      return Optional.empty();
    }
    throw new IOException("secret-tool could not read " + account + ": " + ran.err().strip());
  }

  @Override
  public void delete(String service, String account) throws IOException {
    var args = new ArrayList<String>();
    args.add("clear");
    args.addAll(attributes(service, account));
    var ran = run(args, "");
    if (ran.exit() != 0 && !ran.err().isBlank()) {
      throw new IOException("secret-tool could not delete " + account + ": " + ran.err().strip());
    }
  }

  @Override
  public String where() {
    return "Secret Service";
  }
}
