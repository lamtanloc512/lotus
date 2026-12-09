package lotus.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Pattern;
import lotus.process.Programs;

/**
 * A backend's sandbox refusing to write a repository's {@code .git}, and letting it: Codex's {@code
 * workspace-write} keeps {@code .git} read-only, Claude Code's sandbox its hooks and config, so a
 * branch, a worktree or a commit fails until the backend's own settings name the folder. {@link
 * #deniedGit} is pure; the rest reads and writes files and runs git (shell).
 */
public final class SandboxWrites {

  private static final Pattern DENIED =
      Pattern.compile(
          "(?i)operation not permitted|read-only file system|permission denied|cannot lock|could"
              + " not lock|unable to create|unable to write|unable to lock|could not create");

  private SandboxWrites() {}

  /**
   * Whether a command that printed {@code output} failed because it could not write into a
   * repository's {@code .git}: a line that names {@code .git} and says the write was refused, as
   * git and the shell put it.
   */
  public static boolean deniedGit(String output) {
    return output.lines().anyMatch(l -> l.contains(".git") && DENIED.matcher(l).find());
  }

  /**
   * The {@code .git} folder the repository around {@code root} keeps its branches in, shared by its
   * worktrees, as {@code git rev-parse --git-common-dir} says; {@code root/.git} when git cannot
   * say. Runs git; blocks.
   */
  public static Path gitDir(Path root) {
    var dir = root.toAbsolutePath().normalize();
    try {
      var p =
          new ProcessBuilder(
                  "git",
                  "-C",
                  dir.toString(),
                  "rev-parse",
                  "--path-format=absolute",
                  "--git-common-dir")
              .redirectError(ProcessBuilder.Redirect.DISCARD)
              .start();
      var out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
      if (p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0 && !out.isEmpty()) {
        return Path.of(out).normalize();
      }
      Programs.kill(p);
    } catch (IOException | RuntimeException e) {
      // no git: the usual place
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    return dir.resolve(".git");
  }

  /**
   * Rewrites the settings {@code file} as {@code edit} says, its text {@code ""} when it does not
   * exist: written whole through a file beside it, a linked file through its link, and not at all
   * when nothing changes. Throws when the file cannot be read or written, or when {@code edit}
   * gives nothing ({@code refused} says why).
   */
  public static void rewrite(Path file, Function<String, Optional<String>> edit, String refused)
      throws IOException {
    var real = Files.exists(file) ? file.toRealPath() : file;
    var before = Files.isRegularFile(real) ? Files.readString(real) : "";
    var after = edit.apply(before).orElseThrow(() -> new IOException(refused));
    if (after.equals(before)) {
      return;
    }
    Files.createDirectories(real.toAbsolutePath().getParent());
    var temp = real.resolveSibling(real.getFileName() + ".lotuspad");
    Files.writeString(temp, after);
    Files.move(temp, real, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
  }
}
