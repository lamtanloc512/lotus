package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import net.jqwik.api.Example;

/**
 * A sandbox's refused write into {@code .git}, as git and the shell report it, and a settings file
 * rewritten whole.
 */
class SandboxWritesTest {

  @Example
  void aRefusedBranchOrWorktreeIsADeniedGitWrite() {
    assertThat(
            SandboxWrites.deniedGit(
                """
                fatal: cannot lock ref 'refs/heads/experiment/hex-helper':
                unable to create directory for .git/refs/heads/experiment/hex-helper\
                """))
        .isTrue();
    assertThat(
            SandboxWrites.deniedGit(
                "fatal: cannot lock ref 'refs/heads/b': Unable to create"
                    + " '/r/.git/refs/heads/b.lock': Operation not permitted"))
        .isTrue();
    assertThat(SandboxWrites.deniedGit("touch: /r/.git/x: Read-only file system")).isTrue();
  }

  @Example
  void otherFailuresAreNot() {
    assertThat(
            SandboxWrites.deniedGit(
                "fatal: not a git repository (or any of the parent directories): .git"))
        .isFalse();
    assertThat(SandboxWrites.deniedGit("touch: /r/out.txt: Operation not permitted")).isFalse();
  }

  @Example
  void aRewriteFollowsALinkAndLeavesNoTemporaryFile() throws Exception {
    var dir = Files.createTempDirectory("sandbox-writes");
    var real = Files.writeString(dir.resolve("real.toml"), "a = 1\n");
    var link = Files.createSymbolicLink(dir.resolve("config.toml"), real);
    SandboxWrites.rewrite(link, t -> Optional.of(t + "b = 2\n"), "");
    assertThat(Files.isSymbolicLink(link)).isTrue();
    assertThat(Files.readString(real)).isEqualTo("a = 1\nb = 2\n");
    try (var files = Files.list(dir)) {
      assertThat(files.map(Path::getFileName).map(Path::toString))
          .containsExactlyInAnyOrder("real.toml", "config.toml");
    }
  }
}
