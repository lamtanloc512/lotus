package lotus.studio.application.pickers;

import java.nio.file.Path;
import java.util.List;
import lotus.studio.application.Request;

/** Write the projects {@code projects}, in order, for the next launch. Value type. */
public record KeepProjects(List<Path> projects) implements Request<Boolean> {
  public KeepProjects {
    projects = List.copyOf(projects);
  }
}
