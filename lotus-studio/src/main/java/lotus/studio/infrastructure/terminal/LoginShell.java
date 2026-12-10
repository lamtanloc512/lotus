package lotus.studio.infrastructure.terminal;

import jakarta.inject.Singleton;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import lotus.api.Platform;
import lotus.studio.domain.terminal.Shells;

/**
 * The variables the user's interactive login shell sets ({@code JAVA_HOME}, the {@code PATH} that
 * {@code ~/.zshrc} adds to), read once, when the first task runs: a task's shell ({@code zsh -lc})
 * is not interactive and would not read them. Kept in memory only, never on disk, since a shell's
 * setup often exports tokens. None on Windows, which has no such shell.
 *
 * <p>Engine (OOP shell): thread-safe; the first caller waits for the shell (at most {@link
 * #TIMEOUT_S} seconds), the others for the first.
 */
@Singleton
public final class LoginShell {

  /** The longest the shell may take to print its environment. */
  static final long TIMEOUT_S = 10;

  private Map<String, String> read; // guarded by this

  /** The variables, read on the first call. */
  public synchronized Map<String, String> environment() {
    if (read == null) {
      var platform = Platform.current();
      read =
          platform == Platform.WINDOWS
              ? Map.of()
              : printed(Shells.printing(System.getenv(), platform))
                  .flatMap(Shells::between)
                  .map(Shells::variables)
                  .orElse(Map.of());
    }
    return read;
  }

  private static Optional<String> printed(List<String> command) {
    try {
      var p = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
      p.getOutputStream().close();
      var out = new ByteArrayOutputStream();
      var reader =
          Thread.ofVirtual()
              .start(() -> {
                try (var in = p.getInputStream()) {
                  in.transferTo(out);
                } catch (IOException gone) {
                  return;
                }
              });
      if (!p.waitFor(TIMEOUT_S, TimeUnit.SECONDS)) {
        p.destroyForcibly();
        return Optional.empty();
      }
      reader.join(1000);
      return Optional.of(out.toString(StandardCharsets.UTF_8));
    } catch (IOException e) {
      return Optional.empty();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return Optional.empty();
    }
  }
}
