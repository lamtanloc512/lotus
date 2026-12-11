package lotus.studio.application.search;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.search.ProjectSearchMessage;
import lotus.studio.domain.search.Search;

/**
 * Replace every match of {@code find} by {@code with} in {@code files}, none of them open in a tab:
 * each read as it is now and written back in its own character set and line break; one over {@code
 * most} bytes is not changed. Answers what was written. Value type.
 */
public record ReplaceInFiles(List<Path> files, Search.Find find, String with, long most)
    implements Request<ProjectSearchMessage.ReplaceSummary> {
  public ReplaceInFiles {
    files = List.copyOf(files);
    Objects.requireNonNull(find, "find");
    Objects.requireNonNull(with, "with");
  }
}
