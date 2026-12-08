package lotus.agent.secrets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * {@code secret-tool} driven as a process: a hung one is given up on, and items match libsecret's.
 */
class SecretToolTest {

  private static Path script(String body) throws IOException {
    var dir = Files.createTempDirectory("secret-tool");
    assumeTrue(dir.getFileSystem().supportedFileAttributeViews().contains("posix"));
    var tool = dir.resolve("secret-tool");
    Files.writeString(tool, "#!/bin/sh\n" + body + "\n");
    Files.setPosixFilePermissions(tool, PosixFilePermissions.fromString("rwx------"));
    return tool;
  }

  @Test
  void aSecretToolThatHangsIsGivenUpOnInItsTime() throws IOException {
    var tool = new SecretTool(script("sleep 30").toString(), Duration.ofSeconds(1));
    assertTimeoutPreemptively(
        Duration.ofSeconds(8),
        () ->
            assertThatThrownBy(() -> tool.get("mcp", "user/gh/TOKEN"))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("did not finish"));
  }

  @Test
  void whatItSaysIsRead() throws IOException {
    var tool =
        new SecretTool(
            script("cat > /dev/null; printf 'value-%s' \"$3\"").toString(), Duration.ofSeconds(5));
    assertThat(tool.get("mcp", "user/gh/TOKEN")).contains("value-lotuspad:mcp");
  }

  @Test
  void itFindsAnItemByTheAttributesLibSecretKeepsItUnder() {
    assertThat(SecretTool.attributes("mcp", "user/gh/TOKEN"))
        .containsExactly("service", LibSecret.attribute("mcp"), "account", "user/gh/TOKEN");
    assertThat(LibSecret.attribute("mcp")).isEqualTo("lotuspad:mcp");
  }
}
