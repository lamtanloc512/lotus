package lotus.studio.infrastructure.extensions;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.studio.application.Performer;
import lotus.studio.application.extensions.ChooseExtension;

/**
 * The system's dialog for an extension to install: a {@code .vsix} or {@code .lotusext} file, or a
 * folder. AppleScript on macOS, zenity on Linux, PowerShell asking Windows' own picker. Performs
 * {@link ChooseExtension}; empty when the user cancels.
 *
 * <p>Engine (OOP shell): runs a process; holds nothing.
 */
@Singleton
public final class ExtensionDialog implements Performer<ChooseExtension> {

  private static final String FAILED = "LOTUS-STUDIO-ERROR ";

  @Override
  public Class<ChooseExtension> performs() {
    return ChooseExtension.class;
  }

  @Override
  public Optional<Path> perform(ChooseExtension request) throws IOException, InterruptedException {
    var process =
        new ProcessBuilder(command(Platform.current(), request.folder()))
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();
    var out =
        new String(process.getInputStream().readNBytes(64 * 1024), StandardCharsets.UTF_8).strip();
    if (process.waitFor() != 0) {
      var said = out.lines().filter(line -> line.startsWith(FAILED)).findFirst();
      if (said.isPresent()) {
        throw new IOException(said.get().substring(FAILED.length()).strip());
      }
      return Optional.empty();
    }
    return out.isEmpty() ? Optional.empty() : Optional.of(Path.of(out));
  }

  /** The dialog's command line on {@code platform}, for a folder or a package file. Pure. */
  static List<String> command(Platform platform, boolean folder) {
    var prompt =
        folder ? "Install an extension's folder" : "Install an extension (.vsix or .lotusext)";
    return switch (platform) {
      case MAC ->
          List.of(
              "osascript",
              "-e",
              folder
                  ? "POSIX path of (choose folder with prompt \"" + prompt + "\")"
                  : "POSIX path of (choose file with prompt \"" + prompt + "\")");
      case LINUX ->
          folder
              ? List.of("zenity", "--file-selection", "--directory", "--title=" + prompt)
              : List.of(
                  "zenity",
                  "--file-selection",
                  "--title=" + prompt,
                  "--file-filter=Extensions | *.vsix *.lotusext *.zip");
      case WINDOWS ->
          List.of(
              "powershell",
              "-NoProfile",
              "-STA",
              "-WindowStyle",
              "Hidden",
              "-Command",
              """
              $ProgressPreference = 'SilentlyContinue'
              $ErrorActionPreference = 'Stop'
              [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
              try {
                Add-Type -AssemblyName System.Windows.Forms
                %s
                if ($dialog.ShowDialog() -eq [System.Windows.Forms.DialogResult]::OK) { %s }
                else { exit 1 }
              } catch {
                Write-Output ('%s' + $_.Exception.Message)
                exit 2
              }
              """
                  .formatted(
                      folder
                          ? "$dialog = New-Object System.Windows.Forms.FolderBrowserDialog;"
                              + " $dialog.Description = '"
                              + prompt
                              + "'"
                          : "$dialog = New-Object System.Windows.Forms.OpenFileDialog;"
                              + " $dialog.Title = '"
                              + prompt
                              + "'; $dialog.Filter = 'Extensions|*.vsix;*.lotusext;*.zip'",
                      folder ? "$dialog.SelectedPath" : "$dialog.FileName",
                      FAILED));
    };
  }
}
