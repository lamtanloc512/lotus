package lotus.studio.application.search;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Rope;
import lotus.studio.application.Request;
import lotus.studio.domain.quickopen.Globs;
import lotus.studio.domain.search.Phase;
import lotus.studio.domain.search.ProjectSearch;
import lotus.studio.domain.search.ProjectSearchMessage;
import lotus.studio.domain.search.Search;

/**
 * Search the files under {@code root} for query {@code generation}: {@code files} when the folder
 * was indexed, else the folder walked as Go to File walks it, less those the filters leave out
 * ({@code ProjectSearchRules.filtered}); a file open in a tab is read as {@code open} holds it, and
 * none over {@code most} bytes is read. Matches are told as {@link ProjectSearchMessage.Found} as
 * they come, at most {@link ProjectSearch#LIMIT}; the search stops when a newer query starts.
 * Answers how it ended. Value type.
 *
 * @param generation the query's number
 * @param root the open folder
 * @param files the folder's index, when walked
 * @param open the text of each file open in a tab, as edited
 * @param find what to find
 * @param include the globs of the files to read; none, every file
 * @param exclude the globs of the files not to read
 * @param most the largest file read, in bytes
 */
public record SearchFiles(
    int generation,
    Path root,
    Optional<List<Path>> files,
    Map<Path, Rope> open,
    Search.Find find,
    Globs include,
    Globs exclude,
    long most)
    implements Request<Phase.Done> {
  public SearchFiles {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(files, "files");
    open = Map.copyOf(open);
    Objects.requireNonNull(find, "find");
    Objects.requireNonNull(include, "include");
    Objects.requireNonNull(exclude, "exclude");
  }
}
