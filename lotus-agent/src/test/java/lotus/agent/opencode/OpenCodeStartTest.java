package lotus.agent.opencode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * Starting {@code opencode serve} ends within its deadline, whatever the program prints or keeps
 * back.
 */
@DisabledOnOs(OS.WINDOWS)
class OpenCodeStartTest {

  @TempDir Path dir;

  private Path fake(String body) throws IOException {
    var opencode = dir.resolve("opencode");
    Files.writeString(opencode, "#!/bin/sh\n" + body);
    Files.setPosixFilePermissions(opencode, PosixFilePermissions.fromString("rwx------"));
    return opencode;
  }

  @Test
  void aServerThatPrintsOtherLinesThenFallsSilentFailsWithinTheDeadline() throws IOException {
    var opencode =
        fake(
            "echo 'opencode server listening on http://127.0.0.1:4096'\n"
                + "echo 'Warning: OPENCODE_SERVER_PASSWORD is not set'\n"
                + "exec sleep 60\n");
    var backend = new OpenCode(opencode, List.of(), Duration.ofSeconds(2));
    long start = System.nanoTime();
    assertThatThrownBy(backend::server)
        .isInstanceOf(IOException.class)
        .hasMessageContaining("within 2 s")
        .hasMessageContaining("OpenCode 2")
        .hasMessageContaining(OpenCode.INSTALL);
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(6));
    backend.close();
  }

  @Test
  void aServerThatEndsBeforeSayingWhereItListensFailsAtOnce() throws IOException {
    var backend =
        new OpenCode(
            fake("echo 'unknown command serve'\nexit 1\n"), List.of(), Duration.ofSeconds(20));
    long start = System.nanoTime();
    assertThatThrownBy(backend::server)
        .isInstanceOf(IOException.class)
        .hasMessageContaining("OpenCode 2");
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
    backend.close();
  }

  @Test
  void aServerThatSaysItsAddressAndPasswordIsUsed() throws IOException {
    var backend =
        new OpenCode(
            fake(
                "echo 'starting'\necho 'server listening on http://127.0.0.1:4999'\n"
                    + "echo 'server password s3cret'\nexec sleep 60\n"),
            List.of(),
            Duration.ofSeconds(5));
    try {
      var server = backend.server();
      assertThat(server.base().toString()).isEqualTo("http://127.0.0.1:4999");
      assertThat(server.auth()).startsWith("Basic ");
    } finally {
      backend.close();
    }
  }
}
