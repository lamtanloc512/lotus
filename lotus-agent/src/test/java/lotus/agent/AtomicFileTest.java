package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AtomicFileTest {

  @TempDir Path dir;

  private long files() throws IOException {
    try (Stream<Path> s = Files.list(dir)) {
      return s.count();
    }
  }

  @Test
  void replacesContentAndCreatesFolders() throws IOException {
    var file = dir.resolve("a/b/f.txt");
    AtomicFile.writeString(file, "one");
    AtomicFile.writeString(file, "two");
    assertThat(Files.readString(file)).isEqualTo("two");
    assertThat(files()).isEqualTo(1);
  }

  private boolean posix() {
    return dir.getFileSystem().supportedFileAttributeViews().contains("posix");
  }

  @Test
  void keepsThePermissionsOfAnExistingFile() throws IOException {
    assumeTrue(posix());
    var file = dir.resolve("f.sh");
    Files.writeString(file, "old");
    Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-x---"));
    AtomicFile.writeString(file, "new");
    assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        .isEqualTo("rwxr-x---");
    assertThat(Files.readString(file)).isEqualTo("new");
  }

  @Test
  void writesThroughASymbolicLinkAndLeavesTheLink() throws IOException {
    var real = dir.resolve("real.txt");
    var link = dir.resolve("link.txt");
    Files.writeString(real, "old");
    try {
      Files.createSymbolicLink(link, real.getFileName());
    } catch (IOException | UnsupportedOperationException e) {
      Assumptions.abort("no symbolic links here: " + e.getMessage());
    }
    AtomicFile.writeString(link, "new");
    assertThat(Files.isSymbolicLink(link)).isTrue();
    assertThat(Files.readString(real)).isEqualTo("new");
    assertThat(Files.readString(link)).isEqualTo("new");
  }

  @Test
  void aFailingBodyLeavesTheOriginalAndNoTemporaryFile() throws IOException {
    var file = dir.resolve("f.txt");
    Files.writeString(file, "keep");
    assertThatThrownBy(() ->
            AtomicFile.write(
                file,
                out -> {
                  out.write("part".getBytes(StandardCharsets.UTF_8));
                  throw new IOException("disk full");
                }))
        .isInstanceOf(IOException.class)
        .hasMessage("disk full");
    assertThat(Files.readString(file)).isEqualTo("keep");
    assertThat(files()).isEqualTo(1);
  }

  @Test
  void aFailingBodyOnANewFileLeavesNothing() throws IOException {
    assertThatThrownBy(() ->
            AtomicFile.write(
                dir.resolve("n.txt"),
                out -> {
                  throw new IllegalStateException("boom");
                }))
        .isInstanceOf(IllegalStateException.class);
    assertThat(files()).isZero();
  }

  /** A private write holds on a file system without POSIX permissions too (Windows). */
  @Test
  void aPrivateFileWritesOnAnyFileSystem() throws IOException {
    var file = dir.resolve("keys");
    AtomicFile.writePrivateString(file, "secret");
    assertThat(Files.readString(file)).isEqualTo("secret");
    AtomicFile.writePrivateString(file, "again");
    assertThat(Files.readString(file)).isEqualTo("again");
    assertThat(files()).isEqualTo(1);
  }

  @Test
  void privateFilesAreOwnerOnlyEvenWhenTheyReplaceALooseOne() throws IOException {
    assumeTrue(posix());
    var fresh = dir.resolve("keys");
    AtomicFile.writePrivateString(fresh, "secret");
    assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(fresh)))
        .isEqualTo("rw-------");
    var loose = dir.resolve("loose");
    Files.writeString(loose, "old");
    Files.setPosixFilePermissions(loose, PosixFilePermissions.fromString("rw-r--r--"));
    AtomicFile.writePrivateString(loose, "secret");
    assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(loose)))
        .isEqualTo("rw-------");
    assertThat(files()).isEqualTo(2);
  }

  @Test
  void privateFoldersAreOwnerOnly() throws IOException {
    assumeTrue(posix());
    var inner = dir.resolve("x/y");
    AtomicFile.privateFolders(inner);
    assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(inner)))
        .isEqualTo("rwx------");
    assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(inner.getParent())))
        .isEqualTo("rwx------");
  }

  @Test
  void writesLargeContentIntact() throws IOException {
    var text = "line of text\n".repeat(300_000);
    var file = dir.resolve("big.txt");
    AtomicFile.writeString(file, text);
    assertThat(Files.readString(file)).isEqualTo(text);
  }
}
