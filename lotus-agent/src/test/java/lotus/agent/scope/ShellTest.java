package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

/** A command reads what the user's login profile exports, and none of what it prints. */
@DisabledOnOs(OS.WINDOWS)
class ShellTest {

  Path home;

  @BeforeEach
  void profile() throws IOException {
    home = Files.createTempDirectory("shell-home");
    Files.writeString(
        home.resolve(".bash_profile"),
        """
        echo "profile noise"
        echo '${x^^}: bad substitution' >&2
        export LOTUS_FROM_PROFILE=kept
        """);
  }

  @AfterEach
  void clean() throws IOException {
    try (var files = Files.walk(home)) {
      for (var f : files.sorted(Comparator.reverseOrder()).toList()) {
        Files.delete(f);
      }
    }
  }

  private Run run(String command) throws IOException, InterruptedException {
    var pb =
        new ProcessBuilder(Shell.of(command)).directory(home.toFile()).redirectErrorStream(true);
    pb.environment().put("HOME", home.toString());
    var p = pb.start();
    var out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    return new Run(out, p.waitFor());
  }

  private record Run(String output, int exit) {}

  @Test
  void theProfilesExportsHoldAndItsOutputIsNotTheCommands() throws Exception {
    var r = run("echo \"$LOTUS_FROM_PROFILE $#\"; echo err >&2");
    assertThat(r.output()).isEqualTo("kept 0\nerr\n");
    assertThat(r.exit()).isZero();
  }

  @Test
  void aProfileThatLosesTheSystemFoldersStillLeavesTheSystemsTools() throws Exception {
    Files.writeString(
        home.resolve(".bash_profile"), "export PATH=\"/bin:\"\nexport PATH=\"$PATH:/opt/mine\"\n");
    var r =
        run(
            "printf 'a  b' | sed 's/  */ /g'; echo; case \":$PATH:\" in *:/opt/mine:*) echo kept;; esac");
    assertThat(r.output()).isEqualTo("a b\nkept\n");
    assertThat(r.exit()).isZero();
  }

  @Test
  void theCommandsExitStatusIsTheLines() throws Exception {
    assertThat(run("exit 3").exit()).isEqualTo(3);
    assertThat(run("for f in a b; do printf '%s' \"$f\"; done; false").output()).isEqualTo("ab");
  }
}
