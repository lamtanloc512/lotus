package lotus.studio.infrastructure.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import lotus.studio.application.files.PeekFolder;
import lotus.studio.domain.files.Builds.Root;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A look into a folder on disk: its build's name, its modules, declared roots and chains. */
class FolderPeekTest {

  private Path project;

  @BeforeEach
  void make() throws IOException {
    project = Files.createTempDirectory("peek").toRealPath();
    Files.writeString(
        project.resolve("pom.xml"),
        "<project><parent><artifactId>p</artifactId></parent><artifactId>app</artifactId>"
            + "<build><sourceDirectory>src/code</sourceDirectory></build></project>");
    Files.createDirectories(project.resolve("core"));
    Files.writeString(project.resolve("core/build.gradle"), "");
    Files.createDirectories(project.resolve("src/main/java/org/demo/app"));
    Files.writeString(project.resolve("src/main/java/org/demo/app/A.java"), "");
  }

  @AfterEach
  void clean() throws IOException {
    try (var walk = Files.walk(project)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  @Test
  void aFolderSaysItsBuildsNameItsModulesAndItsDeclaredRoots() throws IOException {
    var entries = FolderList.list(project);
    var peek = new FolderPeek().perform(new PeekFolder(project, entries, false));
    assertThat(peek.build()).isTrue();
    assertThat(peek.name()).contains("app");
    assertThat(peek.modules()).containsExactly(project.resolve("core"));
    assertThat(peek.declared()).containsEntry(project.resolve("src/code"), Root.SOURCE);
    assertThat(peek.chains()).isEmpty();
  }

  @Test
  void inASourceRootTheChainsOfSingleFoldersAreListed() throws IOException {
    var java = project.resolve("src/main/java");
    var peek = new FolderPeek().perform(new PeekFolder(java, FolderList.list(java), true));
    assertThat(peek.chains())
        .containsKeys(java.resolve("org"), java.resolve("org/demo"), java.resolve("org/demo/app"));
  }
}
