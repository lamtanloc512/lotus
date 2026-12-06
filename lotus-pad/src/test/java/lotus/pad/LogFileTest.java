package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import lotus.api.Platform;
import net.jqwik.api.Example;

/** Where each platform's log is, and how a log that grew is kept. */
class LogFileTest {

    private static final Path HOME = Path.of("/home/u");

    @Example
    void macKeepsItsLogInLibraryLogs() {
        assertThat(Diagnostics.log(Platform.MAC, Map.of(), HOME)).isEqualTo(HOME.resolve("Library/Logs/Lotuspad.log"));
    }

    @Example
    void linuxFollowsXdgStateHomeElseLocalState() {
        assertThat(Diagnostics.log(Platform.LINUX, Map.of(), HOME)).isEqualTo(HOME.resolve(".local/state/lotuspad/lotuspad.log"));
        assertThat(Diagnostics.log(Platform.LINUX, Map.of("XDG_STATE_HOME", "/x/state"), HOME))
                .isEqualTo(Path.of("/x/state/lotuspad/lotuspad.log"));
        assertThat(Diagnostics.log(Platform.LINUX, Map.of("XDG_STATE_HOME", " "), HOME))
                .isEqualTo(HOME.resolve(".local/state/lotuspad/lotuspad.log"));
    }

    @Example
    void windowsFollowsLocalAppData() {
        assertThat(Diagnostics.log(Platform.WINDOWS, Map.of("LOCALAPPDATA", "/c/Users/u/AppData/Local"), HOME))
                .isEqualTo(Path.of("/c/Users/u/AppData/Local/Lotuspad/lotuspad.log"));
        assertThat(Diagnostics.log(Platform.WINDOWS, Map.of(), HOME))
                .isEqualTo(HOME.resolve("AppData/Local/Lotuspad/lotuspad.log"));
    }

    @Example
    void onlyAPackagedWindowsRunIsRedirected() {
        assertThat(LogFile.packagedOnWindows(Platform.WINDOWS, "C:\\Lotuspad\\Lotuspad.exe")).isTrue();
        assertThat(LogFile.packagedOnWindows(Platform.WINDOWS, null)).isFalse();
        assertThat(LogFile.packagedOnWindows(Platform.LINUX, "/opt/Lotuspad")).isFalse();
        assertThat(LogFile.packagedOnWindows(Platform.MAC, "/x")).isFalse();
    }

    @Example
    void aLogOverTheLimitIsKeptAsOneAndTheOldOneAsTwo() throws IOException {
        var dir = Files.createTempDirectory("logfile");
        var log = dir.resolve("lotuspad.log");
        Files.writeString(log, "small");
        LogFile.rotate(log, 10);
        assertThat(log).hasContent("small");

        Files.writeString(log, "first log, long");
        LogFile.rotate(log, 10);
        assertThat(log).doesNotExist();
        assertThat(dir.resolve("lotuspad.log.1")).hasContent("first log, long");

        Files.writeString(log, "second log, long");
        LogFile.rotate(log, 10);
        assertThat(dir.resolve("lotuspad.log.1")).hasContent("second log, long");
        assertThat(dir.resolve("lotuspad.log.2")).hasContent("first log, long");

        Files.writeString(log, "third log, long");
        LogFile.rotate(log, 10);
        assertThat(dir.resolve("lotuspad.log.1")).hasContent("third log, long");
        assertThat(dir.resolve("lotuspad.log.2")).hasContent("second log, long");
        assertThat(dir.resolve("lotuspad.log.3")).doesNotExist();
    }
}
