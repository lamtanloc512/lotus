package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assumptions.assumeThat;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class GitProcessTest {

  private static void posix() {
    assumeThat(System.getProperty("os.name").toLowerCase()).doesNotContain("win");
  }

  @Test
  void aCommandThatHangsIsKilledAtTheLimit() {
    posix();
    var start = System.nanoTime();
    assertThatThrownBy(() ->
            GitProcess.run(
                List.of("sh", "-c", "sleep 30 & sleep 30"), null, Duration.ofMillis(500)))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("took too long");
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
  }

  @Test
  void aHungCommandThatKeepsWritingIsKilledToo() {
    posix();
    assertThatThrownBy(() ->
            GitProcess.run(
                List.of("sh", "-c", "while true; do echo x; done"), null, Duration.ofMillis(500)))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("took too long");
  }

  @Test
  void aFailureReportsBoundedHeadAndTail() {
    posix();
    assertThatThrownBy(() ->
            GitProcess.run(
                List.of(
                    "sh",
                    "-c",
                    "echo START; head -c 100000 /dev/zero | tr '\\0' a; echo; echo END; exit 3"),
                null,
                Duration.ofSeconds(20)))
        .isInstanceOf(IOException.class)
        .satisfies(e -> {
          assertThat(e.getMessage()).startsWith("sh failed: START").endsWith("END");
          assertThat(e.getMessage().length()).isLessThan(2 * GitProcess.KEEP + 100);
        });
  }

  @Test
  void aCommandThatSucceedsReturns() throws IOException {
    posix();
    GitProcess.run(List.of("sh", "-c", "echo hi"), null, Duration.ofSeconds(20));
  }
}
