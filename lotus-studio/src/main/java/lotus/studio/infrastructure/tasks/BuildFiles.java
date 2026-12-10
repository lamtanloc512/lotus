package lotus.studio.infrastructure.tasks;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import lotus.studio.application.Performer;
import lotus.studio.application.tasks.ReadBuildFiles;
import lotus.studio.domain.tasks.TaskRules;

/**
 * Performs {@link ReadBuildFiles}: the build files at a folder's top, those it reads up to {@link
 * #MOST} bytes each.
 */
@Singleton
public final class BuildFiles implements Performer<ReadBuildFiles> {

  /** The largest build file whose text is read; a larger one counts as there, with no text. */
  static final long MOST = 1_000_000;

  @Override
  public Class<ReadBuildFiles> performs() {
    return ReadBuildFiles.class;
  }

  @Override
  public Map<String, String> perform(ReadBuildFiles request) throws IOException {
    var present = new HashSet<String>();
    try (var entries = Files.list(request.root())) {
      entries.forEach(e -> present.add(e.getFileName().toString()));
    }
    var out = new HashMap<String, String>();
    for (var name : TaskRules.FILES) {
      var p = request.root().resolve(name);
      if (present.contains(name) && Files.isRegularFile(p)) {
        out.put(name, TaskRules.read(name) && Files.size(p) < MOST ? Files.readString(p) : "");
      }
    }
    return Map.copyOf(out);
  }
}
