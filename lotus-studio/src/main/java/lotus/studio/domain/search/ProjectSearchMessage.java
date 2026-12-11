package lotus.studio.domain.search;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.api.Result;
import lotus.studio.domain.Message;

/** What happens on the sidebar's Search page. Value types. */
public sealed interface ProjectSearchMessage extends Message {

  /** Show the page (⇧⌘F), its field focused; the text selected in the shown file is the query. */
  record Show() implements ProjectSearchMessage {}

  /** Hide the page: the sidebar shows the folder's tree again. */
  record Hide() implements ProjectSearchMessage {}

  /** The query was typed. */
  record Query(String text) implements ProjectSearchMessage {
    public Query {
      Objects.requireNonNull(text, "text");
    }
  }

  /** The replacement was typed. */
  record ReplaceTyped(String text) implements ProjectSearchMessage {
    public ReplaceTyped {
      Objects.requireNonNull(text, "text");
    }
  }

  /** The globs of the files to include were typed: the query runs again as typing it would. */
  record Include(String text) implements ProjectSearchMessage {
    public Include {
      Objects.requireNonNull(text, "text");
    }
  }

  /** The globs of the files to exclude were typed: the query runs again as typing it would. */
  record Exclude(String text) implements ProjectSearchMessage {
    public Exclude {
      Objects.requireNonNull(text, "text");
    }
  }

  /** An option was switched: the query runs again at once. */
  record Toggle(Search.Option option) implements ProjectSearchMessage {}

  /** Typing rested: run query {@code generation} if it is still the last. */
  record Due(int generation, Result<Integer> rested) implements ProjectSearchMessage {}

  /** Run the query now (Enter). */
  record Run() implements ProjectSearchMessage {}

  /** Matches in more files for query {@code generation}. */
  record Found(int generation, List<FileHits> files) implements ProjectSearchMessage {
    public Found {
      files = List.copyOf(files);
    }
  }

  /** Query {@code generation} read every file, or failed. */
  record Ended(int generation, Result<Phase.Done> done) implements ProjectSearchMessage {}

  /** Hide or show {@code file}'s matches. */
  record Fold(Path file) implements ProjectSearchMessage {
    public Fold {
      Objects.requireNonNull(file, "file");
    }
  }

  /** Open {@code file} with {@code hit} selected. */
  record Open(Path file, Hit hit) implements ProjectSearchMessage {
    public Open {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(hit, "hit");
    }
  }

  /** Replace every match in every file found. */
  record ReplaceAll() implements ProjectSearchMessage {}

  /**
   * Replace All ended: {@code files} open files changed in memory with {@code matches} matches, and
   * what was written on disk, or why not.
   */
  record Replaced(int files, int matches, Result<ReplaceSummary> written)
      implements ProjectSearchMessage {}

  /**
   * What Replace All did on disk.
   *
   * @param files how many files were written
   * @param matches how many matches they held
   * @param failed the files that could not be read or written, each with why
   */
  record ReplaceSummary(int files, int matches, List<String> failed) {
    public ReplaceSummary {
      failed = List.copyOf(failed);
    }
  }
}
