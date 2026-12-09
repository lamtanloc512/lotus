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

  @TempDir Path one;
  @TempDir Path two;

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
    assertThat(Programs.find(Rules.WINDOWS, List.of(one), "foo", ".COM;.EXE;.BAT;.CMD"))
        .contains(p);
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
  void killingAnEndedProcessDoesNothing() throws Exception {
    var java = Path.of(System.getProperty("java.home"), "bin", "java");
    var p = new ProcessBuilder(java.toString(), "-version").start();
    p.waitFor();
    Programs.kill(p);
    Programs.killForcibly(p);
    assertThat(p.isAlive()).isFalse();
  }

  /** Ending a process ends what it started (a Windows shim's real program, say). */
  @Test
  void killingEndsTheProcessWithWhatItStarted() throws Exception {
    boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
    var command =
        windows
            ? List.of("cmd.exe", "/c", "ping -n 120 127.0.0.1 >nul")
            : List.of("/bin/sh", "-c", "sleep 120 & wait");
    var p = new ProcessBuilder(command).start();
    var descendants = p.descendants().toList();
    for (int i = 0; i < 100 && descendants.isEmpty(); i++) {
      Thread.sleep(50);
      descendants = p.descendants().toList();
    }
    assertThat(descendants).as("the started process has a child").isNotEmpty();
    Programs.killForcibly(p);
    assertThat(p.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    for (var child : descendants) {
      for (int i = 0; i < 40 && child.isAlive(); i++) {
        Thread.sleep(50);
      }
      assertThat(child.isAlive()).isFalse();
    }
  }

  @Test
  void aWindowsBatchProgramRunsThroughCmdWithItsArgumentsQuoted() {
    assertThat(
            Programs.launch(
                Rules.WINDOWS,
                List.of(
                    "C:\\Users\\me\\App Data\\npm\\claude.cmd", "--model", "a b", "say \"hi\"")))
        .containsExactly(
            "cmd.exe",
            "/d",
            "/s",
            "/c",
            "\"\"C:\\Users\\me\\App Data\\npm\\claude.cmd\" --model \"a b\" \"say \\\"hi\\\"\"\"");
    assertThat(Programs.launch(Rules.WINDOWS, List.of("tool.bat", "-x")))
        .containsExactly("cmd.exe", "/d", "/s", "/c", "\"tool.bat -x\"");
    assertThat(Programs.launch(Rules.WINDOWS, List.of("TOOL.CMD", "-x")).getFirst())
        .isEqualTo("cmd.exe");
  }

  @Test
  void otherProgramsRunAsTheyAre() {
    var exe = List.of("C:\\tools\\claude.exe", "--model", "a b");
    assertThat(Programs.launch(Rules.WINDOWS, exe)).isEqualTo(exe);
    var posix = List.of("/opt/claude", "--model", "a b");
    assertThat(Programs.launch(Rules.POSIX, posix)).isEqualTo(posix);
    var shellScript = List.of("/opt/tool.cmd", "-x");
    assertThat(Programs.launch(Rules.POSIX, shellScript)).isEqualTo(shellScript);
    assertThat(Programs.launch(Rules.WINDOWS, List.of())).isEmpty();
  }

  @Test
  void quotingEscapesQuotesAndTheBackslashesBeforeThem() {
    assertThat(Programs.quote("plain")).isEqualTo("plain");
    assertThat(Programs.quote("C:\\Users\\me")).isEqualTo("C:\\Users\\me");
    assertThat(Programs.quote("")).isEqualTo("\"\"");
    assertThat(Programs.quote("a b")).isEqualTo("\"a b\"");
    assertThat(Programs.quote("a&b")).isEqualTo("\"a&b\"");
    assertThat(Programs.quote("say \"hi\"")).isEqualTo("\"say \\\"hi\\\"\"");
    assertThat(Programs.quote("C:\\dir\\")).isEqualTo("C:\\dir\\"); // no space: unquoted
    assertThat(Programs.quote("C:\\my dir\\")).isEqualTo("\"C:\\my dir\\\\\"");
    assertThat(Programs.quote("a\\\"b")).isEqualTo("\"a\\\\\\\"b\"");
  }

  @Test
  void extensionsReadPathext() {
    assertThat(Programs.extensions(null)).containsExactly(".COM", ".EXE", ".BAT", ".CMD");
    assertThat(Programs.extensions(" exe ;; .Cmd ")).containsExactly(".exe", ".Cmd");
  }
}
