package lotus.studio.infrastructure.runnables;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.studio.application.Performer;
import lotus.studio.application.runnables.ReadProject;
import lotus.studio.domain.runnables.Runnables;

/**
 * Performs {@link ReadProject}: walks up from the file to the open folder looking for build files,
 * the outermost Maven or Gradle build and its nearest module winning, then Cargo, Go and Node.
 */
@Singleton
public final class ProjectReader implements Performer<ReadProject> {

  @Override
  public Class<ReadProject> performs() {
    return ReadProject.class;
  }

  @Override
  public Runnables.Project perform(ReadProject request) throws IOException {
    return project(request.root(), request.file());
  }

  private static Runnables.Project project(Path root, Path file) throws IOException {
    Path mavenTop = null,
        mavenModule = null,
        gradleTop = null,
        gradleModule = null,
        cargo = null,
        go = null,
        node = null;
    for (var dir = file.getParent(); dir != null && dir.startsWith(root); dir = dir.getParent()) {
      if (Files.isRegularFile(dir.resolve("pom.xml"))) {
        mavenTop = dir;
        mavenModule = mavenModule == null ? dir : mavenModule;
      }
      boolean gradle =
          Files.isRegularFile(dir.resolve("build.gradle"))
              || Files.isRegularFile(dir.resolve("build.gradle.kts"));
      if (gradle
          || Files.isRegularFile(dir.resolve("settings.gradle"))
          || Files.isRegularFile(dir.resolve("settings.gradle.kts"))) {
        gradleTop = dir;
        gradleModule = gradleModule == null && gradle ? dir : gradleModule;
      }
      cargo = cargo == null && Files.isRegularFile(dir.resolve("Cargo.toml")) ? dir : cargo;
      go = go == null && Files.isRegularFile(dir.resolve("go.mod")) ? dir : go;
      node = node == null && Files.isRegularFile(dir.resolve("package.json")) ? dir : node;
    }
    if (mavenTop != null) {
      return new Runnables.Project(
          root,
          Runnables.Build.MAVEN,
          mavenTop,
          mavenModule,
          Files.isRegularFile(mavenTop.resolve("mvnw")),
          "");
    }
    if (gradleTop != null) {
      return new Runnables.Project(
          root,
          Runnables.Build.GRADLE,
          gradleTop,
          gradleModule == null ? gradleTop : gradleModule,
          Files.isRegularFile(gradleTop.resolve("gradlew")),
          "");
    }
    if (cargo != null) {
      return new Runnables.Project(root, Runnables.Build.CARGO, cargo, cargo, false, "");
    }
    if (go != null) {
      return new Runnables.Project(root, Runnables.Build.GO, go, go, false, "");
    }
    if (node != null) {
      return new Runnables.Project(
          root,
          Runnables.Build.NODE,
          node,
          node,
          false,
          Files.readString(node.resolve("package.json")));
    }
    var folder = file.getParent() == null ? root : file.getParent();
    return new Runnables.Project(root, Runnables.Build.NONE, folder, folder, false, "");
  }
}
