package lotus.studio.infrastructure.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.AlphaChars;
import net.jqwik.api.constraints.NotBlank;

/**
 * The window does not wait for the user's shell to print its {@code PATH}: launch reads what the
 * last launch kept.
 */
class SearchPathStartupTest {

  /** A list of folders written to the cache file reads back as it was. */
  @Property
  void theKeptFoldersReadBack(@ForAll List<@NotBlank @AlphaChars String> names) {
    var dirs = names.stream().map(n -> Path.of("/opt", n, "bin")).toList();
    assertThat(SearchPath.parse(SearchPath.print(dirs))).isEqualTo(dirs);
  }

  @Example
  void aShellThatHangsIsWaitedForNoLongerThanTheWait() throws Exception {
    var cache = Files.createTempDirectory("path").resolve("search-path");
    var asked = new AtomicReference<Thread>();
    var release = new CountDownLatch(1);
    var started = new CountDownLatch(1);
    var now =
        SearchPath.startup(
            cache,
            () -> {
              asked.set(Thread.currentThread());
              started.countDown();
              try {
                release.await(); // a shell whose setup hangs
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              return Optional.of("/from/the/shell/bin");
            },
            Duration.ofMillis(100));
    assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
    assertThat(asked.get())
        .isNotSameAs(Thread.currentThread()); // startup returned while the shell was still running
    assertThat(now).isEqualTo(SearchPath.immediate());
    assertThat(cache).doesNotExist();
    release.countDown();
    waitFor(cache);
    assertThat(SearchPath.parse(Files.readString(cache)))
        .startsWith(Path.of("/from/the/shell/bin"));
  }

  /**
   * What the last launch kept comes first, then what this launch's environment and the known places
   * add: a kept list alone would freeze both.
   */
  @Example
  void theNextLaunchStartsFromWhatTheLastOneKept() throws Exception {
    var cache = Files.createTempDirectory("path").resolve("search-path");
    Files.writeString(cache, "/kept/one\n/kept/two\n");
    var now = SearchPath.startup(cache, Optional::empty, Duration.ofSeconds(5));
    assertThat(now).startsWith(Path.of("/kept/one"), Path.of("/kept/two"));
    assertThat(now).containsAll(SearchPath.immediate());
  }

  @Example
  void withNothingKeptAShellThatAnswersInTimeIsWhatThisLaunchUses() throws Exception {
    var cache = Files.createTempDirectory("path").resolve("search-path");
    var now = SearchPath.startup(cache, () -> Optional.of("/fresh/bin"), Duration.ofSeconds(10));
    assertThat(now).startsWith(Path.of("/fresh/bin"));
    assertThat(SearchPath.parse(Files.readString(cache))).startsWith(Path.of("/fresh/bin"));
  }

  @Example
  void withSomethingKeptTheLaunchDoesNotWaitAndTheShellsAnswerIsKeptForTheNext() throws Exception {
    var cache = Files.createTempDirectory("path").resolve("search-path");
    Files.writeString(cache, "/kept/one\n");
    var release = new CountDownLatch(1);
    var now =
        SearchPath.startup(
            cache,
            () -> {
              try {
                release.await();
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              return Optional.of("/fresh/bin");
            },
            Duration.ofSeconds(10));
    assertThat(now).startsWith(Path.of("/kept/one"));
    assertThat(now).containsAll(SearchPath.immediate());
    release.countDown();
    for (int i = 0; i < 200 && !Files.readString(cache).startsWith("/fresh/bin"); i++) {
      Thread.sleep(50);
    }
    assertThat(SearchPath.parse(Files.readString(cache))).startsWith(Path.of("/fresh/bin"));
  }

  @Example
  void aShellThatSaysNothingLeavesWhatWasKept() throws Exception {
    var cache = Files.createTempDirectory("path").resolve("search-path");
    Files.writeString(cache, "/kept/one\n");
    var done = new CountDownLatch(1);
    SearchPath.startup(
        cache,
        () -> {
          done.countDown();
          return Optional.empty();
        },
        Duration.ofSeconds(5));
    assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
    Thread.sleep(100);
    assertThat(Files.readString(cache)).isEqualTo("/kept/one\n");
  }

  /** A refreshed search keeps its folders and gains what a new terminal would get now. */
  @Example
  void aRefreshedSearchKeepsItsFoldersAndGainsTheCurrentOnes() {
    var kept = List.of(Path.of("/kept/one"), Path.of("/kept/two"));
    var now = SearchPath.refreshed(kept);
    assertThat(now).containsAll(kept);
    assertThat(now).containsAll(SearchPath.immediate());
  }

  private static void waitFor(Path file) throws IOException, InterruptedException {
    for (int i = 0; i < 200 && !Files.exists(file); i++) {
      Thread.sleep(50);
    }
  }
}
