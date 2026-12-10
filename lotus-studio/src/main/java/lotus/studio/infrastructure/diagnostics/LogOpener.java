package lotus.studio.infrastructure.diagnostics;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import lotus.api.Platform;
import lotus.studio.application.Performer;
import lotus.studio.application.diagnostics.OpenLog;
import lotus.studio.infrastructure.StudioHome;

/**
 * Opens Lotus Studio's log file ({@link StudioHome#log}, which the container writes) in the
 * system's app for it: {@code open} on macOS, {@code start} on Windows, {@code xdg-open} on Linux.
 * Performs {@link OpenLog}.
 *
 * <p>Engine (OOP shell): runs a process and waits for it.
 */
@Singleton
public final class LogOpener implements Performer<OpenLog> {

  private final StudioHome home;

  @Inject
  public LogOpener(StudioHome home) {
    this.home = home;
  }

  @Override
  public Class<OpenLog> performs() {
    return OpenLog.class;
  }

  @Override
  public Boolean perform(OpenLog request) throws IOException, InterruptedException {
    var file = home.log();
    if (!Files.isRegularFile(file)) {
      throw new IOException("there is no log at " + file + " yet");
    }
    var process =
        new ProcessBuilder(command(Platform.current(), file)).redirectErrorStream(true).start();
    process.getInputStream().readAllBytes();
    if (process.waitFor() != 0) {
      throw new IOException("could not open " + file);
    }
    return true;
  }

  /** The command that opens {@code file} on {@code platform}. Pure. */
  static List<String> command(Platform platform, Path file) {
    return switch (platform) {
      case MAC -> List.of("open", file.toString());
      case WINDOWS -> List.of("cmd", "/c", "start", "", file.toString());
      default -> List.of("xdg-open", file.toString());
    };
  }
}
