package lotus.studio.infrastructure.quickopen;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import lotus.studio.application.quickopen.IndexFolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * {@link FolderIndex} walks a real folder: ignored folders and hidden files out, the limit kept.
 */
class FolderIndexTest {

  private Path root;

  @BeforeEach
  void make() throws IOException {
    root = Files.createTempDirectory("studio-index").toRealPath();
    for (var file :
        new String[] {
          "src/main/A.java",
          "src/main/B.java",
          "README.md",
          ".env",
          ".git/config",
          "web/node_modules/x/index.js",
          "target/classes/A.class",
          "docs/.hidden/secret.txt",
          "docs/guide.md"
        }) {
      var p = root.resolve(file);
      Files.createDirectories(p.getParent());
      Files.writeString(p, "x");
    }
  }

  @AfterEach
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  @Test
  void walksEveryFileButWhatIsIgnored() throws IOException {
    var files = new FolderIndex().perform(new IndexFolder(root, 100));
    assertThat(files)
        .containsExactlyInAnyOrder(
            root.resolve("src/main/A.java"),
            root.resolve("src/main/B.java"),
            root.resolve("README.md"),
            root.resolve("docs/guide.md"));
  }

  @Test
  void stopsAtTheLimit() throws IOException {
    assertThat(new FolderIndex().perform(new IndexFolder(root, 2))).hasSize(2);
  }
}
