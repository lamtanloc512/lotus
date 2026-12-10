package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Lsp;

/**
 * Apply {@code edits} to files no tab holds, on disk, each in its own charset and line break;
 * answers the files that could not be changed, with why. Value type.
 */
public record EditFiles(Map<Path, List<Lsp.Edit>> edits) implements Request<List<String>> {
  public EditFiles {
    edits = Map.copyOf(edits);
  }
}
