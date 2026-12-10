package lotus.studio.application.search;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Rope;
import lotus.studio.application.Request;
import lotus.studio.domain.search.Phase;
import lotus.studio.domain.search.ProjectSearch;
import lotus.studio.domain.search.ProjectSearchMessage;
import lotus.studio.domain.search.Search;

/**
 * Search the files under {@code root} for query {@code generation}: {@code files} when the folder
 * was indexed, else the folder walked as Go to File walks it; a file open in a tab is read as
 * {@code open} holds it. Matches are told as {@link ProjectSearchMessage.Found} as they come, at
 * most {@link ProjectSearch#LIMIT}; the search stops when a newer query starts. Answers how it
 * ended. Value type.
 *
 * @param generation the query's number
 * @param root the open folder
 * @param files the folder's index, when walked
 * @param open the text of each file open in a tab, as edited
 * @param find what to find
 */
public record SearchFiles(
    int generation, Path root, Optional<List<Path>> files, Map<Path, Rope> open, Search.Find find)
    implements Request<Phase.Done> {
  public SearchFiles {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(files, "files");
    open = Map.copyOf(open);
    Objects.requireNonNull(find, "find");
  }
}
