package lotus.studio.infrastructure.files;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.studio.application.Performer;
import lotus.studio.application.files.ChooseFolder;

/**
 * The system's folder dialog: AppleScript's {@code choose folder} on macOS, zenity (else kdialog)
 * on Linux, PowerShell asking Windows' own picker. Performs {@link ChooseFolder}; empty when the
 * user cancels.
 *
 * <p>Engine (OOP shell): runs a process; holds nothing.
 */
@Singleton
public final class FolderDialog implements Performer<ChooseFolder> {

  /** What a Windows script prints before why it failed, so failure is not taken for a cancel. */
  private static final String FAILED = "LOTUS-STUDIO-ERROR ";

  @Override
  public Class<ChooseFolder> performs() {
    return ChooseFolder.class;
  }

  @Override
  public Optional<Path> perform(ChooseFolder request) throws IOException, InterruptedException {
    var platform = Platform.current();
    var process = start(platform == Platform.LINUX ? LINUX : List.of(command(platform)));
    var out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
    if (process.waitFor() != 0) {
      var said = out.lines().filter(line -> line.startsWith(FAILED)).findFirst();
      if (said.isPresent()) {
        throw new IOException(said.get().substring(FAILED.length()).strip());
      }
      return Optional.empty();
    }
    return out.isEmpty() ? Optional.empty() : Optional.of(Path.of(out));
  }

  /** Linux's dialogs, in the order tried: GNOME's zenity, then KDE's kdialog. */
  static final List<List<String>> LINUX =
      List.of(
          List.of(
              "zenity", "--file-selection", "--directory", "--title=Open a folder in Lotus Studio"),
          List.of(
              "kdialog",
              "--getexistingdirectory",
              System.getProperty("user.home"),
              "--title",
              "Open a folder in Lotus Studio"));

  /** The first of {@code commands} that starts; says which to install when none is there. */
  private static Process start(List<List<String>> commands) throws IOException {
    for (var c : commands) {
      try {
        return new ProcessBuilder(c).redirectError(ProcessBuilder.Redirect.DISCARD).start();
      } catch (IOException missing) {
        // the next dialog
      }
    }
    throw new IOException(
        "no folder dialog found: install "
            + String.join(" or ", commands.stream().map(List::getFirst).toList()));
  }

  /** The dialog's command line on {@code platform}. Pure. */
  static List<String> command(Platform platform) {
    return switch (platform) {
      case MAC ->
          List.of(
              "osascript",
              "-e",
              "POSIX path of (choose folder with prompt \"Open a folder in Lotus Studio\")");
      case LINUX -> LINUX.getFirst();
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
                $dialog = New-Object System.Windows.Forms.FolderBrowserDialog
                $dialog.Description = 'Open a folder in Lotus Studio'
                if ($dialog.ShowDialog() -eq [System.Windows.Forms.DialogResult]::OK) { $dialog.SelectedPath }
                else { exit 1 }
              } catch {
                Write-Output ('%s' + $_.Exception.Message)
                exit 2
              }
              """
                  .formatted(FAILED));
    };
  }
}
