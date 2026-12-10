package lotus.studio.infrastructure.settings;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.studio.application.Performer;
import lotus.studio.application.settings.ChooseThemeFile;

/**
 * The system's dialog for a theme file to import: a VS Code theme ({@code .json}) or a TextMate
 * theme ({@code .tmTheme}). AppleScript on macOS, zenity on Linux, PowerShell asking Windows' own
 * picker. Performs {@link ChooseThemeFile}; empty when the user cancels.
 *
 * <p>Engine (OOP shell): runs a process; holds nothing.
 */
@Singleton
public final class ThemeFileDialog implements Performer<ChooseThemeFile> {

  private static final String PROMPT = "Import a VS Code theme";

  @Override
  public Class<ChooseThemeFile> performs() {
    return ChooseThemeFile.class;
  }

  @Override
  public Optional<Path> perform(ChooseThemeFile request) throws IOException, InterruptedException {
    var process =
        new ProcessBuilder(command(Platform.current()))
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();
    var out =
        new String(process.getInputStream().readNBytes(64 * 1024), StandardCharsets.UTF_8).strip();
    if (process.waitFor() != 0 || out.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(Path.of(out));
  }

  /** The dialog's command line on {@code platform}. Pure. */
  static List<String> command(Platform platform) {
    return switch (platform) {
      case MAC ->
          List.of("osascript", "-e", "POSIX path of (choose file with prompt \"" + PROMPT + "\")");
      case LINUX ->
          List.of(
              "zenity",
              "--file-selection",
              "--title=" + PROMPT,
              "--file-filter=Themes | *.json *.tmTheme");
      case WINDOWS ->
          List.of(
              "powershell",
              "-NoProfile",
              "-STA",
              "-WindowStyle",
              "Hidden",
              "-Command",
              "Add-Type -AssemblyName System.Windows.Forms;"
                  + " $dialog = New-Object System.Windows.Forms.OpenFileDialog;"
                  + " $dialog.Title = '"
                  + PROMPT
                  + "'; $dialog.Filter = 'Themes|*.json;*.tmTheme';"
                  + " if ($dialog.ShowDialog() -eq 'OK') { $dialog.FileName } else { exit 1 }");
    };
  }
}
