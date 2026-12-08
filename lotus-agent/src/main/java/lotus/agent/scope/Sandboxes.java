package lotus.agent.scope;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import lotus.agent.Sandbox;
import lotus.agent.SandboxWrites;

/**
 * The machine's sandbox for the agent's commands in one project (ADR 0103): which one there is,
 * found once per process by running it, and the policy for the project read from the disk at each
 * command (the real paths of the project, its repository's {@code .git}, the temporary folders, the
 * caches and the user's folders that exist, and the secrets). Engine: reads the disk and runs the
 * sandbox tool once; thread-safe.
 */
final class Sandboxes {

  /**
   * The sandbox this machine has, and when it has none, why.
   *
   * @param kind which
   * @param why what the session is told when there is none, else {@code ""}
   */
  record Found(Sandbox.Kind kind, String why) {
    Found {
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(why, "why");
    }
  }

  private static volatile Found found;

  private final Path root;
  private final Path home;
  private final Path settings;
  private volatile Path git;

  Sandboxes(Path root, Path home, Path settings) {
    this.root = root;
    this.home = home;
    this.settings = settings;
  }

  /** The sandbox this machine has; found at the first call, by running it. Blocks then. */
  static Found find() {
    var f = found;
    if (f == null) {
      f = detect();
      found = f;
    }
    return f;
  }

  private static Found detect() {
    var os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    if (os.startsWith("mac")) {
      var tool = Path.of("/usr/bin/sandbox-exec");
      return Files.isExecutable(tool)
              && runs(List.of(tool.toString(), "-p", "(version 1)(allow default)", "/usr/bin/true"))
          ? new Found(Sandbox.Kind.SEATBELT, "")
          : new Found(Sandbox.Kind.NONE, "macOS's sandbox-exec did not run.");
    }
    if (os.startsWith("linux")) {
      var bwrap = onPath("bwrap");
      if (bwrap == null) {
        return new Found(
            Sandbox.Kind.NONE,
            "bubblewrap (bwrap) is not installed; install it (apt install bubblewrap, dnf install"
                + " bubblewrap) to have commands sandboxed.");
      }
      var probe =
          new ArrayList<>(Sandbox.bubblewrap(new Sandbox.Policy(List.of(), List.of(), true)));
      probe.set(0, bwrap.toString());
      probe.add("true");
      return runs(probe)
          ? new Found(Sandbox.Kind.BUBBLEWRAP, "")
          : new Found(
              Sandbox.Kind.NONE, "bwrap did not run here (user namespaces may be turned off).");
    }
    return new Found(Sandbox.Kind.NONE, "Lotuspad has no sandbox for commands on this system.");
  }

  private static Path onPath(String name) {
    var dirs = new LinkedHashSet<String>();
    var path = System.getenv("PATH");
    if (path != null) {
      dirs.addAll(List.of(path.split(File.pathSeparator)));
    }
    dirs.addAll(List.of("/usr/bin", "/bin", "/usr/local/bin"));
    for (var d : dirs) {
      if (d.isBlank()) {
        continue;
      }
      var p = Path.of(d).resolve(name);
      if (Files.isExecutable(p)) {
        return p;
      }
    }
    return null;
  }

  private static boolean runs(List<String> command) {
    try {
      var p =
          new ProcessBuilder(command)
              .redirectErrorStream(true)
              .redirectOutput(ProcessBuilder.Redirect.DISCARD)
              .start();
      if (!p.waitFor(10, TimeUnit.SECONDS)) {
        p.destroyForcibly();
        return false;
      }
      return p.exitValue() == 0;
    } catch (IOException e) {
      return false;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  /**
   * What a command in this project may do now under {@code options}: write in the project, its
   * {@code .git}, the temporary folders, and the caches and the user's folders that exist and hold
   * no secret ({@link Sandbox#allowed}); every secret hidden, on macOS also those not yet made.
   */
  Sandbox.Policy policy(Sandbox.Kind kind, Sandbox.Options options) {
    var writable = new LinkedHashSet<Path>();
    real(root).ifPresent(writable::add);
    var g = git;
    if (g == null) {
      g = SandboxWrites.gitDir(root);
      git = g;
    }
    real(g).ifPresent(writable::add);
    for (var t :
        List.of(
            "/tmp",
            "/var/tmp",
            System.getProperty("java.io.tmpdir", "/tmp"),
            String.valueOf(System.getenv("TMPDIR")))) {
      if (t.equals("null") || t.isBlank()) {
        continue;
      }
      real(Path.of(t))
          .ifPresent(p -> {
            var name = p.getFileName() == null ? "" : p.getFileName().toString();
            writable.add(name.equals("T") && p.getParent() != null ? p.getParent() : p);
          });
    }
    var home = real(this.home).orElse(this.home);
    var hidden = new ArrayList<Sandbox.Hidden>();
    for (var h : Sandbox.secrets(home, real(settings).orElse(settings))) {
      var p = real(h.path());
      if (p.isPresent()) {
        hidden.add(new Sandbox.Hidden(p.get(), Files.isDirectory(p.get())));
      } else if (kind == Sandbox.Kind.SEATBELT) {
        hidden.add(h);
      }
    }
    var wanted = new ArrayList<Path>();
    for (var c : Sandbox.caches(home, kind)) {
      real(c).ifPresent(wanted::add);
    }
    for (var f : Sandbox.folders(options.folders(), home)) {
      real(f).ifPresent(wanted::add);
    }
    var secrets = new ArrayList<>(hidden);
    secrets.addAll(Sandbox.secrets(home, settings));
    writable.addAll(Sandbox.allowed(wanted, secrets));
    return new Sandbox.Policy(List.copyOf(writable), hidden, options.network());
  }

  /**
   * {@code command} as it runs: in the sandbox when {@code options} turn it on and the machine has
   * one, else as it is.
   */
  List<String> wrap(List<String> command, Sandbox.Options options) {
    if (!options.on()) {
      return command;
    }
    var kind = find().kind();
    return kind == Sandbox.Kind.NONE ? command : Sandbox.wrap(kind, policy(kind, options), command);
  }

  private static Optional<Path> real(Path p) {
    try {
      return Optional.of(p.toRealPath());
    } catch (IOException | RuntimeException e) {
      return Optional.empty();
    }
  }
}
