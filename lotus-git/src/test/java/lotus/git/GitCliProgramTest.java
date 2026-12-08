package lotus.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import lotus.git.Git.Compare;
import lotus.git.Git.Rev;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link GitCli} against stand-in programs (shell scripts that sleep, fail or print what they were
 * given), for what real git will not do on demand, and the pure parts of the engine.
 */
class GitCliProgramTest {

  @BeforeEach
  void needsAShell() {
    assumeFalse(
        System.getProperty("os.name", "").startsWith("Windows"), "the stand-ins are shell scripts");
  }

  private static GitCli standIn(Path dir, String body) throws IOException {
    var script = dir.resolve("fake-git");
    Files.writeString(script, "#!/bin/sh\n" + body + "\n");
    assertThat(script.toFile().setExecutable(true)).isTrue();
    return GitCli.at(script);
  }

  @Test
  void aGitThatDoesNotExist(@TempDir Path tmp) throws IOException {
    var none = GitCli.at(tmp.resolve("no such git"));
    assertThat(none.available()).isFalse();
    assertThat(none.root(tmp)).isEmpty();
    for (var call :
        List.<ThrowingCall>of(
            () -> none.status(tmp),
            () -> none.branches(tmp),
            () -> none.worktrees(tmp),
            () -> none.show(tmp, Rev.HEAD, "a"),
            () -> none.diff(tmp, Compare.HEAD, "a", 3),
            () -> none.blame(tmp, "a", "x"))) {
      assertThatThrownBy(call::run)
          .isInstanceOf(GitException.class)
          .hasMessage("Git is not installed")
          .satisfies(e -> assertThat(((GitException) e).notInstalled()).isTrue());
    }
  }

  private interface ThrowingCall {
    void run() throws IOException;
  }

  @Test
  void aCommandOverTheTimeLimitIsDestroyedAndFails(@TempDir Path tmp) throws IOException {
    var slow = standIn(tmp, "sleep 30").withTimeout(Duration.ofMillis(400));
    long start = System.nanoTime();
    assertThatThrownBy(() -> slow.status(tmp))
        .isInstanceOf(GitException.class)
        .hasMessageContaining("took longer than 0.4 s and was stopped")
        .satisfies(e -> assertThat(((GitException) e).notInstalled()).isFalse());
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    assertThat(slow.available()).as("a git that hangs on --version is not available").isFalse();
  }

  @Test
  void whatTheTimedOutProcessStartedIsDestroyedToo(@TempDir Path tmp) throws IOException {
    var marker = tmp.resolve("marker");
    var slow =
        standIn(tmp, "(sleep 2; echo alive > '" + marker + "') &\nsleep 30")
            .withTimeout(Duration.ofMillis(300));
    assertThatThrownBy(() -> slow.status(tmp)).isInstanceOf(GitException.class);
    try {
      Thread.sleep(2500);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    assertThat(marker).doesNotExist();
  }

  @Test
  void anInterruptedCallDestroysTheProcessAndKeepsTheFlag(@TempDir Path tmp) throws Exception {
    var slow = standIn(tmp, "sleep 30");
    var caught = new AtomicReference<Throwable>();
    var flag = new AtomicReference<Boolean>();
    var thread =
        Thread.ofVirtual()
            .start(() -> {
              try {
                slow.status(tmp);
              } catch (IOException e) {
                caught.set(e);
                flag.set(Thread.currentThread().isInterrupted());
              }
            });
    Thread.sleep(300);
    long start = System.nanoTime();
    thread.interrupt();
    thread.join(5000);
    assertThat(thread.isAlive()).isFalse();
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
    assertThat(caught.get()).isInstanceOf(GitException.class).hasMessageContaining("was cancelled");
    assertThat(flag.get()).isTrue();
  }

  @Test
  void exitsThatAreAnswersAndExitsThatAreFailures(@TempDir Path tmp) throws IOException {
    var outside =
        standIn(
            tmp,
            "echo 'fatal: not a git repository (or any of the parent directories): .git' >&2\n"
                + "exit 128");
    assertThat(outside.root(tmp)).isEmpty();
    assertThatThrownBy(() -> outside.status(tmp))
        .isInstanceOf(GitException.class)
        .hasMessageContaining("not a git repository");

    var bareFolder =
        standIn(tmp, "echo 'fatal: this operation must be run in a work tree' >&2\nexit 128");
    assertThat(bareFolder.root(tmp)).isEmpty();

    var unsafe =
        standIn(
            tmp, "echo \"fatal: detected dubious ownership in repository at '/x'\" >&2\nexit 128");
    assertThatThrownBy(() -> unsafe.root(tmp))
        .isInstanceOf(GitException.class)
        .hasMessageContaining("dubious ownership")
        .satisfies(e -> assertThat(((GitException) e).exit()).isEqualTo(128));

    var locked =
        standIn(tmp, "echo 'fatal: Unable to create index.lock: File exists.' >&2\nexit 128");
    assertThatThrownBy(() -> locked.branches(tmp)).hasMessageContaining("index.lock");

    var quiet = standIn(tmp, "exit 3");
    assertThatThrownBy(() -> quiet.worktrees(tmp))
        .isInstanceOf(GitException.class)
        .hasMessage("git worktree list --porcelain -z failed (exit 3)");
  }

  @Test
  void outputThatIsNotWhatTheParserReadsIsAFailureWithTheCause(@TempDir Path tmp)
      throws IOException {
    var odd = standIn(tmp, "printf 'x y z\\n'");
    assertThatThrownBy(() -> odd.branches(tmp))
        .isInstanceOf(GitException.class)
        .hasMessageContaining("Cannot read what git printed")
        .hasCauseInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void itRunsInTheRootWithTheArgumentsOfGitArgsAndAFixedEnvironment(@TempDir Path tmp)
      throws IOException {
    var dump = tmp.resolve("dump");
    var root = Files.createDirectories(tmp.resolve("root dir"));
    var engine =
        standIn(
                tmp,
                "pwd > \"$DUMP\"\n"
                    + "printf '%s\\n' \"$@\" >> \"$DUMP\"\n"
                    + "env >> \"$DUMP\"\n"
                    + "cat > \"$DUMP.in\"")
            .withEnvironment(Map.of("DUMP", dump.toString(), "GIT_DIR", "/elsewhere"));
    engine.status(root);
    var lines = Files.readAllLines(dump);
    assertThat(lines.get(0)).isEqualTo(root.toRealPath().toString());
    assertThat(lines.subList(1, 1 + 6 + Git.Args.STATUS.size()))
        .containsExactlyElementsOf(
            Stream.concat(
                    List.of(
                        "-c",
                        "color.ui=false",
                        "-c",
                        "core.quotePath=false",
                        "-c",
                        "core.fsmonitor=false")
                        .stream(),
                    Git.Args.STATUS.stream())
                .toList());
    assertThat(lines)
        .contains(
            "LC_ALL=C",
            "GIT_TERMINAL_PROMPT=0",
            "GIT_PAGER=cat",
            "GIT_LITERAL_PATHSPECS=1",
            "GIT_EDITOR=false",
            "GIT_OPTIONAL_LOCKS=0");
    assertThat(Files.readString(Path.of(dump + ".in"))).as("standard input is closed").isEmpty();
  }

  @Test
  void blameSendsTheBufferOnStandardInput(@TempDir Path tmp) throws IOException {
    var dump = tmp.resolve("dump");
    var engine =
        standIn(
                tmp,
                "cat > \"$DUMP\"\n"
                    + "printf '%s %s %s 1\\n' 0000000000000000000000000000000000000000 1 1\n"
                    + "printf 'author A\\nauthor-time 5\\n\\tline\\n'")
            .withEnvironment(Map.of("DUMP", dump.toString()));
    var buffer = "héllo\r\nwörld\n".repeat(50_000);
    engine.blame(tmp, "a.txt", buffer);
    assertThat(Files.readString(dump)).isEqualTo(buffer);
  }

  @Test
  void aFullPipeNeverBlocksTheProcess(@TempDir Path tmp) throws IOException {
    var noisy =
        standIn(
            tmp,
            "head -c 3000000 /dev/zero | tr '\\0' x >&2\n"
                + "head -c 3000000 /dev/zero | tr '\\0' y\n"
                + "exit 1");
    assertThatThrownBy(() -> noisy.status(tmp))
        .isInstanceOf(GitException.class)
        .satisfies(
            e -> assertThat(e.getMessage()).hasSizeLessThanOrEqualTo(64 << 10).startsWith("xxxx"));

    var deaf = standIn(tmp, "head -c 3000000 /dev/zero | tr '\\0' 'x'");
    assertThatThrownBy(() -> deaf.blame(tmp, "a", "line\n".repeat(1_000_000)))
        .isInstanceOf(GitException.class)
        .hasMessageContaining("Cannot read what git printed");
  }

  @Test
  void theVersionItNeeds() {
    assertThat(GitCli.supported("git version 2.36.0\n")).isTrue();
    assertThat(GitCli.supported("git version 2.54.0 (Apple Git-157)")).isTrue();
    assertThat(GitCli.supported("git version 2.39.2.windows.1")).isTrue();
    assertThat(GitCli.supported("git version 3.0.0")).isTrue();
    assertThat(GitCli.supported("git version 2.35.9")).isFalse();
    assertThat(GitCli.supported("git version 1.9.1")).isFalse();
    assertThat(GitCli.supported("xcode-select: note: no developer tools were found")).isFalse();
    assertThat(GitCli.supported("")).isFalse();
  }

  @Test
  void blobsAreToldFromTheRest() {
    assertThat(GitCli.isBlob("3f6e0f2c1a2b3c4d5e6f708192a3b4c5d6e7f809 blob 12\n")).isTrue();
    assertThat(GitCli.isBlob("3f6e0f2c1a2b3c4d5e6f708192a3b4c5d6e7f809 tree 120\n")).isFalse();
    assertThat(GitCli.isBlob("3f6e0f2c1a2b3c4d5e6f708192a3b4c5d6e7f809 commit 200\n")).isFalse();
    assertThat(GitCli.isBlob("HEAD:a.txt missing\n")).isFalse();
    assertThat(GitCli.isBlob("HEAD:a b blob.txt missing\n")).isFalse();
    assertThat(GitCli.isBlob("")).isFalse();
  }

  @Provide
  Arbitrary<Map<String, String>> variables() {
    var keys =
        Arbitraries.of(
            "PATH",
            "HOME",
            "GIT_DIR",
            "GIT_WORK_TREE",
            "GIT_INDEX_FILE",
            "GIT_ASKPASS",
            "SSH_ASKPASS",
            "GIT_TRACE",
            "GIT_TRACE2_EVENT",
            "GIT_SSH_COMMAND",
            "LC_ALL",
            "GIT_PAGER",
            "LANGUAGE",
            "GIT_TERMINAL_PROMPT",
            "GIT_EDITOR",
            "GIT_LITERAL_PATHSPECS",
            "XDG_CONFIG_HOME");
    return Arbitraries.maps(keys, Arbitraries.of("", "1", "/x", "vim", "0")).ofMaxSize(10);
  }

  /**
   * The environment is fixed where it matters and the caller's elsewhere, whatever the caller had.
   */
  @Property
  void theEnvironmentIsFixedWhereItMatters(
      @ForAll("variables") Map<String, String> inherited,
      @ForAll("variables") Map<String, String> extra) {
    var env = GitCli.environment(inherited, extra);
    var base = GitCli.environment(inherited, Map.of());
    for (var gone :
        List.of(
            "GIT_DIR",
            "GIT_WORK_TREE",
            "GIT_INDEX_FILE",
            "GIT_ASKPASS",
            "SSH_ASKPASS",
            "GIT_TRACE",
            "GIT_TRACE2_EVENT",
            "LANGUAGE")) {
      assertThat(base).doesNotContainKey(gone);
    }
    assertThat(base)
        .containsEntry("LC_ALL", "C")
        .containsEntry("GIT_TERMINAL_PROMPT", "0")
        .containsEntry("GIT_PAGER", "cat")
        .containsEntry("GIT_EDITOR", "false")
        .containsEntry("GIT_LITERAL_PATHSPECS", "1");
    for (var e : extra.entrySet()) {
      assertThat(env).containsEntry(e.getKey(), e.getValue());
    }
    for (var e : inherited.entrySet()) {
      if (List.of("PATH", "HOME", "GIT_SSH_COMMAND", "XDG_CONFIG_HOME").contains(e.getKey())
          && !extra.containsKey(e.getKey())) {
        assertThat(env).containsEntry(e.getKey(), e.getValue());
      }
    }
    assertThat(GitCli.environment(inherited, extra)).isEqualTo(env);
    assertThat(new HashMap<>(env).keySet()).containsAll(base.keySet());
  }
}
