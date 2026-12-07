package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.function.Function;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.codex.Codex;
import lotus.agent.opencode.OpenCode;
import lotus.agent.scope.ConsoleLogin;
import lotus.api.Platform;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Each backend's install line is one its platform's shell runs: on Windows, Command Prompt and
 * PowerShell alike.
 */
class InstallLinesTest {

  private static final List<Function<Platform, String>> LINES =
      List.of(ClaudeCode::install, Codex::install, OpenCode::install, ConsoleLogin::install);

  /**
   * What only a Unix shell understands, or what Command Prompt or Windows PowerShell 5 reads
   * otherwise.
   */
  static final List<String> UNIX_ONLY =
      List.of(
          "brew ", "curl ", "| bash", "| sh", "apt", "~/", "$HOME", "export ", "&&", "sudo ", "'");

  @Example
  void windowsLinesAreWindowsCommands() {
    for (var line : LINES) {
      var windows = line.apply(Platform.WINDOWS);
      assertThat(UNIX_ONLY).as(windows).noneMatch(windows::contains);
      assertThat(windows).as("PowerShell blocks npm.ps1").doesNotStartWith("npm ");
    }
  }

  @Example
  void eachWindowsLineIsTheOneItsToolDocuments() {
    assertThat(ClaudeCode.install(Platform.WINDOWS))
        .isEqualTo(
            "powershell -ExecutionPolicy ByPass -c \"irm https://claude.ai/install.ps1 | iex\"");
    assertThat(Codex.install(Platform.WINDOWS))
        .isEqualTo(
            "powershell -ExecutionPolicy ByPass -c \"irm https://chatgpt.com/codex/install.ps1 |"
                + " iex\"");
    assertThat(OpenCode.install(Platform.WINDOWS)).isEqualTo("npm.cmd install -g @opencode/cli");
    assertThat(ConsoleLogin.install(Platform.WINDOWS))
        .isEqualTo("go install github.com/anthropics/anthropic-cli/v2/cmd/ant@latest");
  }

  @Property
  void macOsAndLinuxShareALine(@ForAll("lines") Function<Platform, String> line) {
    assertThat(line.apply(Platform.LINUX)).isEqualTo(line.apply(Platform.MAC));
  }

  @Example
  void openCodeIsInstalledAtVersionTwoEverywhere() {
    assertThat(OpenCode.install(Platform.MAC))
        .isEqualTo("curl -fsSL https://opencode.ai/v2/install | bash");
    assertThat(OpenCode.install(Platform.WINDOWS)).doesNotContain("opencode-ai");
  }

  @Provide
  Arbitrary<Function<Platform, String>> lines() {
    return Arbitraries.of(LINES);
  }
}
