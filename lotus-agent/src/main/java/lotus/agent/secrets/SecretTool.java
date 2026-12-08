package lotus.agent.secrets;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Secrets in the Secret Service through {@code secret-tool}, for a Linux where libsecret does not
 * load in process. A value goes to {@code secret-tool store} on its standard input and comes back
 * on its output, never in its arguments, where {@code ps} would show it. Used only when the service
 * answers a first lookup. Thread-safe: each call is its own process.
 */
final class SecretTool implements Secrets {

  private static final long WAIT_SECONDS = 30;

  private final String program;

  private SecretTool(String program) {
    this.program = program;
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
        var tool = new SecretTool(p.toString());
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
    try (var in = p.getOutputStream()) {
      in.write(input.getBytes(StandardCharsets.UTF_8));
    }
    var out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    var err = new String(p.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
    try {
      if (!p.waitFor(WAIT_SECONDS, TimeUnit.SECONDS)) {
        p.destroyForcibly();
        throw new IOException("secret-tool did not finish in " + WAIT_SECONDS + " s");
      }
    } catch (InterruptedException e) {
      p.destroyForcibly();
      Thread.currentThread().interrupt();
      throw new IOException("interrupted while secret-tool ran", e);
    }
    return new Ran(p.exitValue(), out, err);
  }

  private static List<String> attributes(String service, String account) {
    return List.of("service", "lotuspad:" + service, "account", account);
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
