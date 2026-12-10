package lotus.studio.infrastructure.tasks;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import lotus.studio.application.tasks.ReadBuildFiles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BuildFilesTest {

  @TempDir Path root;

  @Test
  void aFileIsNamedAsItIsOnDiskEvenWhereTheDiskIgnoresCase() throws Exception {
    Files.writeString(root.resolve("Makefile"), "build:\n\techo hi\n");

    var found = new BuildFiles().perform(new ReadBuildFiles(root));

    assertThat(found).containsOnlyKeys("Makefile");
  }
}
