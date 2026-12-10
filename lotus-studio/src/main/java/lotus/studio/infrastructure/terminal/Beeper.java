package lotus.studio.infrastructure.terminal;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.util.List;
import lotus.api.Platform;
import lotus.studio.application.Performer;
import lotus.studio.application.terminal.Beep;

/**
 * Sounds the system's alert: {@code osascript -e beep} on macOS, the system sound on Windows,
 * {@code canberra-gtk-play} on Linux. Performs {@link Beep}.
 *
 * <p>Engine (OOP shell): runs a process; holds nothing.
 */
@Singleton
public final class Beeper implements Performer<Beep> {

  @Override
  public Class<Beep> performs() {
    return Beep.class;
  }

  @Override
  public Boolean perform(Beep request) throws IOException, InterruptedException {
    var process = new ProcessBuilder(command(Platform.current())).redirectErrorStream(true).start();
    process.getInputStream().readNBytes(16 * 1024);
    return process.waitFor() == 0;
  }

  /** The command that sounds the alert on {@code platform}. Pure. */
  static List<String> command(Platform platform) {
    return switch (platform) {
      case MAC -> List.of("osascript", "-e", "beep");
      case WINDOWS ->
          List.of(
              "powershell", "-NoProfile", "-Command", "[System.Media.SystemSounds]::Beep.Play()");
      default -> List.of("canberra-gtk-play", "-i", "bell");
    };
  }
}
