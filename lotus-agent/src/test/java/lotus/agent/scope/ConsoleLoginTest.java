package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** Signing in through a stand-in {@code ant} that keeps its state in a file, as the real one keeps a profile. */
class ConsoleLoginTest {

    Path dir;
    Path ant;

    @BeforeTry
    void fakeAnt() throws IOException {
        dir = Files.createTempDirectory("ant");
        ant = dir.resolve("ant");
        Files.writeString(ant, """
                #!/bin/sh
                state="$(dirname "$0")/state"
                case "$1 $2" in
                  "auth login") echo in > "$state"; echo "Signed in." ;;
                  "auth logout") rm -f "$state" ;;
                  "auth print-credentials")
                    if [ -f "$state" ]; then n=$(cat "$(dirname "$0")/count" 2>/dev/null || echo 0); n=$((n+1));
                      echo $n > "$(dirname "$0")/count"; echo "tok-$n"; else echo "error: not logged in" >&2; exit 1; fi ;;
                  *) exit 2 ;;
                esac
                """);
        Files.setPosixFilePermissions(ant, PosixFilePermissions.fromString("rwx------"));
    }

    @AfterTry
    void clean() throws IOException {
        try (var files = Files.list(dir)) {
            for (var f : files.toList()) {
                Files.delete(f);
            }
        }
        Files.delete(dir);
    }

    /** {@code ant} is found on the search path. */
    @Example
    void findsAntOnThePath() {
        assertThat(ConsoleLogin.find(List.of(dir.resolve("none"), dir))).contains(ant);
        assertThat(ConsoleLogin.find(List.of(dir.resolve("none")))).isEmpty();
    }

    /** Before signing in there is no token, and the reason is the command line's own. */
    @Example
    void withoutSigningInThereIsNoToken() {
        var login = new ConsoleLogin(ant);
        assertThat(login.signedIn()).isFalse();
        assertThatThrownBy(login::get).isInstanceOf(IllegalStateException.class).hasMessageContaining("not logged in");
    }

    /** Signing in gives a token, reused for a few minutes rather than asked for on every call; signing out ends it. */
    @Example
    void signingInGivesATokenThatIsReused() throws IOException {
        var login = new ConsoleLogin(ant);
        login.login();
        assertThat(login.get()).isEqualTo("tok-1");
        assertThat(login.get()).isEqualTo("tok-1"); // cached: ant ran once
        assertThat(login.signedIn()).isTrue();
        login.logout();
        assertThat(login.signedIn()).isFalse();
    }

    /** Settings that use the Console account are ready without a key, and keep the choice when saved and read. */
    @Example
    void consoleSettingsAreReadyWithoutAKey() {
        var s = new AgentSettings(AgentSettings.Provider.ANTHROPIC, "", AgentSettings.DEFAULT_CLAUDE, "");
        assertThat(s.ready()).isFalse();
        var signed = s.withAuth(AgentSettings.Auth.CONSOLE);
        assertThat(signed.ready()).isTrue();
        assertThat(signed.withModel("claude-opus-5-5").auth()).isEqualTo(AgentSettings.Auth.CONSOLE);
        assertThat(signed.withKey("sk-ant-x").auth()).isEqualTo(AgentSettings.Auth.KEY); // a typed key takes over
        var openai = new AgentSettings(AgentSettings.Provider.OPENAI, "", "gpt-5", "").withAuth(AgentSettings.Auth.CONSOLE);
        assertThat(openai.console()).isFalse();
    }

    /** The Console model asks for a token only when it is used, so building the agent needs no sign-in. */
    @Example
    void theConsoleModelIsLazy() {
        var asked = new java.util.concurrent.atomic.AtomicInteger();
        var s = new AgentSettings(AgentSettings.Provider.ANTHROPIC, "", "claude-opus-5-5", "")
                .withAuth(AgentSettings.Auth.CONSOLE);
        var model = Models.of(s, () -> "tok-" + asked.incrementAndGet());
        assertThat(model).isInstanceOf(Models.Signed.class);
        assertThat(model.getModelName()).isEqualTo("claude-opus-5-5");
        assertThat(model.getContextWindowSize()).isEqualTo(1_000_000);
        assertThat(asked).hasValue(0);
    }

    /** The command lines' effort names: Extra high is {@code xhigh}, then {@code max} and {@code ultra} (Codex's newest models). */
    @Example
    void effortsNameClaudesLevels() {
        assertThat(java.util.Arrays.stream(AgentSettings.Effort.values()).map(e -> e.claude))
                .containsExactly("low", "medium", "high", "xhigh", "max", "ultra");
    }
}
