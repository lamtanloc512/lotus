package lotus.pad;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import lotus.api.Platform;

/**
 * The desktop's file manager, Trash and clipboard through its own commands: {@code open -R}, the
 * Finder and {@code pbcopy} on macOS; {@code xdg-open}, {@code gio trash} and {@code wl-copy} or
 * {@code xclip} on Linux; Explorer on Windows; the alert sound through {@code osascript},
 * PowerShell or {@code canberra-gtk-play}. Stateless; each call runs a process and waits for it.
 */
final class DesktopShell implements Pad.Shell {

  private final Platform platform;

  DesktopShell(Platform platform) {
    this.platform = platform;
  }

  @Override
  public void reveal(Path file) throws IOException, InterruptedException {
    run(
        switch (platform) {
          case MAC -> List.of("open", "-R", file.toString());
          case WINDOWS -> List.of("explorer", "/select," + file);
          default ->
              List.of(
                  "xdg-open",
                  (java.nio.file.Files.isDirectory(file) ? file : file.getParent()).toString());
        },
        null);
  }

  @Override
  public void trash(Path file) throws IOException, InterruptedException {
    switch (platform) {
      case MAC -> {
        var quoted = file.toAbsolutePath().toString().replace("\\", "\\\\").replace("\"", "\\\"");
        run(
            List.of(
                "osascript",
                "-e",
                "tell application \"Finder\" to delete POSIX file \"" + quoted + "\""),
            null);
      }
      case LINUX -> run(List.of("gio", "trash", file.toString()), null);
      default -> throw new UnsupportedOperationException("no Trash on " + platform);
    }
  }

  @Override
  public void open(Path file) throws IOException, InterruptedException {
    run(
        switch (platform) {
          case MAC -> List.of("open", file.toString());
          case WINDOWS -> List.of("cmd", "/c", "start", "", file.toString());
          default -> List.of("xdg-open", file.toString());
        },
        null);
  }

  @Override
  public void browse(String uri) throws IOException, InterruptedException {
    run(
        switch (platform) {
          case MAC -> List.of("open", uri);
          case WINDOWS -> List.of("cmd", "/c", "start", "", uri.replace("&", "^&"));
          default -> List.of("xdg-open", uri);
        },
        null);
  }

  @Override
  public void terminal(Path folder) throws IOException, InterruptedException {
    run(
        switch (platform) {
          case MAC -> List.of("open", "-a", "Terminal", folder.toString());
          case WINDOWS -> List.of("cmd", "/c", "start", "cmd", "/k", "cd /d " + folder);
          default -> List.of("x-terminal-emulator", "--working-directory=" + folder);
        },
        null);
  }

  @Override
  public void beep() throws IOException, InterruptedException {
    run(
        switch (platform) {
          case MAC -> List.of("osascript", "-e", "beep");
          case WINDOWS ->
              List.of(
                  "powershell",
                  "-NoProfile",
                  "-Command",
                  "[System.Media.SystemSounds]::Beep.Play()");
          default -> List.of("canberra-gtk-play", "-i", "bell");
        },
        null);
  }

  @Override
  public void copy(String text) throws IOException, InterruptedException {
    switch (platform) {
      case MAC -> run(List.of("pbcopy"), text);
      case WINDOWS -> run(List.of("clip"), text);
      default -> {
        try {
          run(List.of("wl-copy"), text);
        } catch (IOException e) {
          run(List.of("xclip", "-selection", "clipboard"), text);
        }
      }
    }
  }

  private static void run(List<String> command, String input)
      throws IOException, InterruptedException {
    var process = builder(command).start();
    if (input != null) {
      try (var in = process.getOutputStream()) {
        in.write(input.getBytes(StandardCharsets.UTF_8));
      }
    }
    var out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
    if (process.waitFor() != 0) {
      throw new IOException(
          command.getFirst() + ": " + (out.isEmpty() ? "exit " + process.exitValue() : out));
    }
  }

  /**
   * The process for {@code command}, told that its text is UTF-8: an app opened from the Finder has
   * no locale, and {@code pbcopy} would then read the bytes as Mac Roman.
   */
  static ProcessBuilder builder(List<String> command) {
    var builder = new ProcessBuilder(command).redirectErrorStream(true);
    builder.environment().put("LC_ALL", "en_US.UTF-8");
    return builder;
  }
}
