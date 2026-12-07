package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Platform;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/**
 * The system's folder and file dialogs: every platform asks one (Windows had none, so Open Folder did nothing
 * there), and each asks for what it should.
 */
class DialogsTest {

    @Property
    void everyPlatformHasBothDialogs(@ForAll Platform platform) {
        assertThat(Lotuspad.folderDialog(platform)).as(platform + " folder dialog").isNotEmpty();
        assertThat(Lotuspad.fileDialog(platform)).as(platform + " file dialog").isNotEmpty();
    }

    @Example
    void eachDialogPicksWhatItSays() {
        assertThat(Lotuspad.folderDialog(Platform.MAC)).anyMatch(arg -> arg.contains("choose folder"));
        assertThat(Lotuspad.folderDialog(Platform.LINUX)).anyMatch(arg -> arg.contains("--directory"));
        assertThat(Lotuspad.folderDialog(Platform.WINDOWS)).anyMatch(arg -> arg.contains("FolderBrowserDialog"));

        assertThat(Lotuspad.fileDialog(Platform.MAC)).anyMatch(arg -> arg.contains("multiple"));
        assertThat(Lotuspad.fileDialog(Platform.LINUX)).anyMatch(arg -> arg.contains("--multiple"));
        assertThat(Lotuspad.fileDialog(Platform.WINDOWS)).anyMatch(arg -> arg.contains("Multiselect = $true"));
    }

    /** PowerShell runs WinForms on a single-threaded apartment, and must read paths back as UTF-8 or a name breaks. */
    @Example
    void windowsRunsPowerShellHiddenStaAndUtf8() {
        for (var command : List.of(Lotuspad.folderDialog(Platform.WINDOWS), Lotuspad.fileDialog(Platform.WINDOWS))) {
            assertThat(command).startsWith("powershell").contains("-NoProfile", "-STA", "-WindowStyle", "Hidden");
            assertThat(command.getLast()).contains("[Console]::OutputEncoding = [System.Text.Encoding]::UTF8");
        }
    }

    /** A cancelled Windows dialog prints nothing and exits 1; one that failed writes why before it exits 2. */
    @Example
    void windowsCancelsQuietlyAndTellsWhyItFailed() {
        for (var command : List.of(Lotuspad.folderDialog(Platform.WINDOWS), Lotuspad.fileDialog(Platform.WINDOWS))) {
            assertThat(command.getLast())
                    .contains("ShowDialog()")
                    .contains("else { exit 1 }")
                    .contains("$ErrorActionPreference = 'Stop'")
                    .contains("Write-Output ('LOTUSPAD-ERROR ' + $_.Exception.Message)")
                    .contains("exit 2");
        }
    }
}
