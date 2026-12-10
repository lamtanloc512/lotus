package lotus.studio.infrastructure.files;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import lotus.api.Platform;

/**
 * The desktop's file manager, Trash and clipboard through its own commands: {@code open -R}, the
 * Finder and {@code pbcopy} on macOS; Explorer and {@code clip} on Windows; {@code xdg-open},
 * {@code gio trash} and {@code wl-copy} or {@code xclip} on Linux. Stateless; each call runs a
 * process and waits for it.
 */
final class DesktopCommands {

  private DesktopCommands() {}

  /** Shows {@code file} in the file manager, picked where the system can. */
  static void reveal(Path file) throws IOException, InterruptedException {
    run(
        switch (Platform.current()) {
          case MAC -> List.of("open", "-R", file.toString());
          case WINDOWS -> List.of("explorer", "/select," + file);
          default ->
              List.of("xdg-open", (Files.isDirectory(file) ? file : file.getParent()).toString());
        },
        null);
  }

  /** Opens the system's terminal in {@code folder}. */
  static void terminal(Path folder) throws IOException, InterruptedException {
    run(
        switch (Platform.current()) {
          case MAC -> List.of("open", "-a", "Terminal", folder.toString());
          case WINDOWS -> List.of("cmd", "/c", "start", "cmd", "/k", "cd /d " + folder);
          default -> List.of("x-terminal-emulator", "--working-directory=" + folder);
        },
        null);
  }

  /** Moves {@code file} to the Trash. */
  static void trash(Path file) throws IOException, InterruptedException {
    switch (Platform.current()) {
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
      default -> throw new IOException("there is no Trash to move files to here");
    }
  }

  /** Puts {@code text} on the clipboard. */
  static void copy(String text) throws IOException, InterruptedException {
    switch (Platform.current()) {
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
    var builder = new ProcessBuilder(command).redirectErrorStream(true);
    builder.environment().put("LC_ALL", "en_US.UTF-8");
    var process = builder.start();
    try (var in = process.getOutputStream()) {
      if (input != null) {
        in.write(input.getBytes(StandardCharsets.UTF_8));
      }
    }
    var out =
        new String(process.getInputStream().readNBytes(64 * 1024), StandardCharsets.UTF_8).strip();
    if (process.waitFor() != 0) {
      throw new IOException(
          command.getFirst() + ": " + (out.isEmpty() ? "exit " + process.exitValue() : out));
    }
  }
}
