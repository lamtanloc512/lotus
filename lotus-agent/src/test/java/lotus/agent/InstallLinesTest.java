package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.function.Function;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.codex.Codex;
import lotus.agent.opencode.OpenCode;
import lotus.agent.scope.ConsoleLogin;
import lotus.api.Platform;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/** Each backend's install line is one its platform's shell runs: on Windows, Command Prompt and PowerShell alike. */
class InstallLinesTest {

    private static final List<Function<Platform, String>> LINES =
            List.of(ClaudeCode::install, Codex::install, OpenCode::install, ConsoleLogin::install);

    /** What only a Unix shell understands, or what Command Prompt or Windows PowerShell 5 reads otherwise. */
    static final List<String> UNIX_ONLY = List.of("brew ", "curl ", "| bash", "| sh", "apt", "~/", "$HOME", "export ",
            "&&", "sudo ", "'");

    @Example
    void windowsLinesAreWindowsCommands() {
        for (var line : LINES) {
            var windows = line.apply(Platform.WINDOWS);
            assertThat(UNIX_ONLY).as(windows).noneMatch(windows::contains);
        }
    }

    @Example
    void eachWindowsLineIsTheOneItsToolDocuments() {
        assertThat(ClaudeCode.install(Platform.WINDOWS))
                .isEqualTo("powershell -ExecutionPolicy ByPass -c \"irm https://claude.ai/install.ps1 | iex\"");
        assertThat(Codex.install(Platform.WINDOWS))
                .isEqualTo("powershell -ExecutionPolicy ByPass -c \"irm https://chatgpt.com/codex/install.ps1 | iex\"");
        assertThat(OpenCode.install(Platform.WINDOWS)).isEqualTo("npm install -g opencode-ai");
        assertThat(ConsoleLogin.install(Platform.WINDOWS))
                .isEqualTo("go install github.com/anthropics/anthropic-cli/v2/cmd/ant@latest");
    }

    @Property
    void macOsAndLinuxShareALine(@ForAll("lines") Function<Platform, String> line) {
        assertThat(line.apply(Platform.LINUX)).isEqualTo(line.apply(Platform.MAC));
    }

    @Example
    void theLineShownIsThisMachines() {
        assertThat(ClaudeCode.INSTALL).isEqualTo(ClaudeCode.install(Platform.current()));
        assertThat(Codex.INSTALL).isEqualTo(Codex.install(Platform.current()));
        assertThat(OpenCode.INSTALL).isEqualTo(OpenCode.install(Platform.current()));
        assertThat(ConsoleLogin.INSTALL).isEqualTo(ConsoleLogin.install(Platform.current()));
    }

    @net.jqwik.api.Provide
    net.jqwik.api.Arbitrary<Function<Platform, String>> lines() {
        return net.jqwik.api.Arbitraries.of(LINES);
    }
}
