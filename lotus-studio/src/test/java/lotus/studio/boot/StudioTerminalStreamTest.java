package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import lotus.api.Program;
import lotus.core.Loop;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.process.PtyProcesses;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.terminal.TerminalMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A program redrawing one line with carriage returns reaches the loop's state while it runs,
 * through the real wiring (the {@link Inbox} stream into a background loop, woken per message): the
 * screen the user watches follows the program, instead of standing still until it ends.
 */
@QuarkusTest
class StudioTerminalStreamTest {

  @TempDir Path folder;

  @Inject Inbox inbox;
  @Inject Program<Studio, Message> program;

  @BeforeEach
  void make() {
    assumeTrue(Files.isExecutable(Path.of("/bin/sh")) && PtyProcesses.supported());
    inbox.drain();
  }

  private static int spinOf(String transcript) {
    var m = Pattern.compile("FREEZE(\\d+)").matcher(transcript);
    int last = -1;
    while (m.find()) {
      last = Integer.parseInt(m.group(1));
    }
    return last;
  }

  @Test
  void aCarriageReturnProgramKeepsReachingTheState() throws Exception {
    var wakes = new AtomicInteger();
    try (var loop =
        Loop.background(
            inbox.attach(program),
            Size.of(1000, 700),
            TextMeasurer.monospace(),
            wakes::incrementAndGet)) {
      loop.send(
          new TerminalMessage.Run(
              "spin",
              "for i in $(seq 1 150); do printf '\\rFREEZE%03d' $i; sleep 0.1; done; echo FDONE",
              Optional.of(folder.toRealPath())));
      long deadline = System.currentTimeMillis() + 25_000;
      int best = -1;
      boolean sawMiddle = false;
      while (System.currentTimeMillis() < deadline) {
        loop.frame();
        var tab =
            loop.state().terminals().tabs().stream()
                .filter(x -> x.title().equals("spin"))
                .findFirst()
                .orElse(null);
        if (tab != null) {
          int spin = spinOf(tab.term().screen().transcript());
          if (spin > best) {
            sawMiddle |= spin > 0 && spin < 140;
            best = spin;
          }
          if (spin >= 140) {
            break;
          }
        }
        Thread.sleep(50);
      }
      assertThat(best).isGreaterThanOrEqualTo(140);
      assertThat(sawMiddle).isTrue();
      assertThat(wakes.get()).isGreaterThan(100);
    }
  }
}
