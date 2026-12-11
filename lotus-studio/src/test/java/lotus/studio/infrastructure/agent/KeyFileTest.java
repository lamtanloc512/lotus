package lotus.studio.infrastructure.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assumptions.assumeThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import lotus.agent.scope.AgentSettings.Provider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@link KeyFile}: keys kept per provider, readable by the user only, forgotten when blank. */
class KeyFileTest {

  @TempDir Path home;

  @Test
  void aKeyKeptIsReadBackAndTheOthersStay() throws IOException {
    assumeThat(System.getenv("ANTHROPIC_API_KEY")).isNull();
    assumeThat(System.getenv("OPENAI_API_KEY")).isNull();
    var keys = new KeyFile(home);
    keys.keep(Provider.ANTHROPIC, " sk-ant-one ");
    keys.keep(Provider.OPENAI, "sk-two");
    assertThat(keys.key(Provider.ANTHROPIC)).isEqualTo("sk-ant-one");
    assertThat(keys.key(Provider.OPENAI)).isEqualTo("sk-two");
    keys.keep(Provider.ANTHROPIC, "");
    assertThat(keys.key(Provider.ANTHROPIC)).isEmpty();
    assertThat(keys.key(Provider.OPENAI)).isEqualTo("sk-two");
  }

  @Test
  void theFileIsTheUsersAlone() throws IOException {
    var file = home.resolve("agent.properties");
    new KeyFile(home).keep(Provider.OPENAI, "sk-two");
    assumeThat(file.getFileSystem().supportedFileAttributeViews()).contains("posix");
    assertThat(Files.getPosixFilePermissions(file))
        .containsOnly(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);
  }

  @Test
  void aCommandLineTakesNoKey() {
    var keys = new KeyFile(home);
    assertThatThrownBy(() -> keys.keep(Provider.CLAUDE_CODE, "x")).isInstanceOf(IOException.class);
    assertThat(keys.key(Provider.CODEX)).isEmpty();
  }
}
