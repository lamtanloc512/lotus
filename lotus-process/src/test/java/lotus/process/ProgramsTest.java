package lotus.process;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import lotus.process.Programs.Rules;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProgramsTest {

    @TempDir
    Path one;
    @TempDir
    Path two;

    private static Path file(Path dir, String name) throws IOException {
        var p = dir.resolve(name);
        Files.writeString(p, "x");
        p.toFile().setExecutable(true);
        return p;
    }

    @Test
    void posixFindsTheBareNameInTheFirstFolderThatHasIt() throws IOException {
        var a = file(two, "claude");
        file(one, "claude.cmd");
        assertThat(Programs.find(Rules.POSIX, List.of(one, two), "claude", null)).contains(a);
        assertThat(Programs.find(Rules.POSIX, List.of(one), "claude", null)).isEmpty();
    }

    @Test
    void posixSkipsAFileThatIsNotExecutable() throws IOException {
        var p = file(one, "tool");
        p.toFile().setExecutable(false);
        if (Files.isExecutable(p)) {
            return;
        }
        assertThat(Programs.find(Rules.POSIX, List.of(one), "tool", null)).isEmpty();
    }

    @Test
    void windowsFindsACmdFileForTheBareName() throws IOException {
        var p = file(one, "foo.cmd");
        assertThat(Programs.find(Rules.WINDOWS, List.of(one), "foo", ".COM;.EXE;.BAT;.CMD")).contains(p);
        assertThat(Programs.find(Rules.WINDOWS, List.of(one), "foo", null)).contains(p);
    }

    @Test
    void windowsPrefersExtensionsInPathextOrder() throws IOException {
        file(one, "foo.cmd");
        var exe = file(one, "foo.exe");
        assertThat(Programs.find(Rules.WINDOWS, List.of(one), "foo", ".EXE;.CMD")).contains(exe);
        var cmd = one.resolve("foo.cmd");
        assertThat(Programs.find(Rules.WINDOWS, List.of(one), "foo", ".CMD;.EXE")).contains(cmd);
    }

    @Test
    void windowsPrefersAnEarlierFolderOverAnEarlierExtension() throws IOException {
        var cmd = file(one, "foo.cmd");
        file(two, "foo.exe");
        assertThat(Programs.find(Rules.WINDOWS, List.of(one, two), "foo", null)).contains(cmd);
    }

    @Test
    void windowsRespectsAnExplicitExtension() throws IOException {
        var cmd = file(one, "foo.cmd");
        file(one, "foo.exe");
        assertThat(Programs.find(Rules.WINDOWS, List.of(one), "foo.cmd", null)).contains(cmd);
        assertThat(Programs.find(Rules.WINDOWS, List.of(one), "foo.bat", null)).isEmpty();
    }

    @Test
    void windowsDoesNotTakeTheBareNameWithoutAnExtension() throws IOException {
        file(one, "foo");
        assertThat(Programs.find(Rules.WINDOWS, List.of(one), "foo", null)).isEmpty();
    }

    @Test
    void extensionsReadPathext() {
        assertThat(Programs.extensions(null)).containsExactly(".COM", ".EXE", ".BAT", ".CMD");
        assertThat(Programs.extensions(" exe ;; .Cmd ")).containsExactly(".exe", ".Cmd");
    }
}
