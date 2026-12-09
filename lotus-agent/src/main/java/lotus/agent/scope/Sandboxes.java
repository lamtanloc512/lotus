package lotus.agent.scope;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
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
import lotus.agent.claude.ProjectSettings;
import lotus.process.Programs;

/**
 * The machine's sandbox for the agent's commands in one project (ADR 0103): which one there is,
 * found once per process by running it, and the policy for the project, read from the disk and git
 * at the first command and kept for the agent's life (the real paths of the project, its
 * repository's folder, the temporary folders, the caches and the user's folders, the files and git
 * config kept read-only, and the secrets). Engine: reads the disk and runs the sandbox tool and git
 * once; thread-safe.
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
  private Decided decided;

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
        Programs.killForcibly(p);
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
   * What a command in this project may do under {@code options}, decided at the first command and
   * kept for this agent's life, so a command cannot move what a later one may write: write in the
   * project, its repository's folder, the temporary folders, and the caches and the user's folders
   * that hold no secret ({@link Sandbox#allowed}) and are not links ({@link Sandbox#settled}); not
   * in the files Lotuspad runs commands from nor the repository's config and hooks ({@link
   * Sandbox#guarded}); every secret hidden, on macOS also those not yet made.
   */
  synchronized Sandbox.Policy policy(Sandbox.Kind kind, Sandbox.Options options) {
    var d = decided;
    if (d == null || d.kind() != kind || !d.options().equals(options)) {
      d = new Decided(kind, options, decide(kind, options));
      decided = d;
    }
    return d.policy();
  }

  private record Decided(Sandbox.Kind kind, Sandbox.Options options, Sandbox.Policy policy) {}

  private Sandbox.Policy decide(Sandbox.Kind kind, Sandbox.Options options) {
    var writable = new LinkedHashSet<Path>();
    var project = folder(root);
    project.ifPresent(writable::add);
    var repo = project.flatMap(Sandboxes::repo);
    repo.flatMap(r -> folder(r.common())).ifPresent(writable::add);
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
    var asked = new ArrayList<>(Sandbox.caches(home, kind));
    asked.addAll(Sandbox.folders(options.folders(), home));
    for (var c : asked) {
      var r = real(c);
      Sandbox.settled(c, r, r.isPresent() && Files.isDirectory(r.get()), kind)
          .ifPresent(wanted::add);
    }
    var secrets = new ArrayList<>(hidden);
    secrets.addAll(Sandbox.secrets(home, settings));
    writable.addAll(Sandbox.allowed(wanted, secrets));
    var readOnly =
        project
            .map(p -> Sandbox.guarded(p, ProjectSettings.TRUSTED, repo))
            .orElse(List.<Sandbox.ReadOnly>of())
            .stream()
            .filter(r -> kind == Sandbox.Kind.SEATBELT || Files.exists(r.path(), NOFOLLOW_LINKS))
            .toList();
    return new Sandbox.Policy(List.copyOf(writable), readOnly, hidden, options.network());
  }

  /**
   * {@code p}'s real path when it is a folder and not itself a link; a folder above it may be one
   * (a project opened through a link), since a command cannot move what is above the project.
   */
  private static Optional<Path> folder(Path p) {
    return Files.isSymbolicLink(p) ? Optional.empty() : real(p).filter(Files::isDirectory);
  }

  /** The repository around {@code root}, as git says; empty outside one. Runs git; blocks. */
  static Optional<Sandbox.Repo> repo(Path root) {
    try {
      var p =
          new ProcessBuilder(
                  "git",
                  "-c",
                  "core.fsmonitor=false",
                  "-C",
                  root.toString(),
                  "rev-parse",
                  "--path-format=absolute",
                  "--git-common-dir",
                  "--absolute-git-dir",
                  "--git-path",
                  "hooks")
              .redirectError(ProcessBuilder.Redirect.DISCARD)
              .start();
      var out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).lines();
      var lines = out.map(String::strip).filter(l -> !l.isEmpty()).toList();
      if (p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0 && lines.size() == 3) {
        return Optional.of(
            new Sandbox.Repo(
                realOr(Path.of(lines.get(0))),
                realOr(Path.of(lines.get(1))),
                realOr(Path.of(lines.get(2)))));
      }
      Programs.kill(p);
    } catch (IOException | RuntimeException e) {
      // no git
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    return Optional.empty();
  }

  private static Path realOr(Path p) {
    var n = p.normalize();
    return real(n)
        .orElseGet(() -> real(n.getParent()).map(d -> d.resolve(n.getFileName())).orElse(n));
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
