package lotus.studio.infrastructure.search;

import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import lotus.api.Result;
import lotus.studio.application.Performer;
import lotus.studio.application.quickopen.IndexFolder;
import lotus.studio.application.search.SearchFiles;
import lotus.studio.domain.Message;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.encoding.Encodings;
import lotus.studio.domain.quickopen.FileIndex;
import lotus.studio.domain.search.FileHits;
import lotus.studio.domain.search.Hit;
import lotus.studio.domain.search.Phase;
import lotus.studio.domain.search.ProjectSearch;
import lotus.studio.domain.search.ProjectSearchMessage;
import lotus.studio.domain.search.ProjectSearchRules;
import lotus.studio.infrastructure.quickopen.FolderIndex;

/**
 * Performs {@link SearchFiles}: reads each file of the folder's index (or the folder walked as Go
 * to File walks it, so what {@code Ignored} leaves out is never read) that the files to include and
 * to exclude keep ({@link ProjectSearchRules#filtered}), an open file as its tab holds it, and
 * fires the matches as {@link ProjectSearchMessage.Found} for the {@code Inbox}, a batch at most
 * every {@link #BATCH}, so a large folder costs the loop a few messages. Bounded: at most {@link
 * FileIndex#LIMIT} files, none over the request's {@code most} bytes ({@code
 * search.max_file_size}), {@link ProjectSearch#PER_FILE} matches in a file and {@link
 * ProjectSearch#LIMIT} in all. Pictures and binary files are skipped; text is read in the charset
 * its bytes say, as the editor reads it. It stops when a newer query is asked ({@link
 * Generations}).
 *
 * <p>Engine (OOP shell): reads the disk; holds nothing between searches.
 */
@Singleton
public final class FileSearcher implements Performer<SearchFiles> {

  /** The least time between two batches of matches. */
  static final Duration BATCH = Duration.ofMillis(60);

  private final Consumer<Message> fire;
  private final Generations generations;
  private final Function<Path, List<Path>> walk;

  @Inject
  public FileSearcher(Event<Message> events, Generations generations, FolderIndex index) {
    this(
        events::fire,
        generations,
        root -> {
          try {
            return index.perform(new IndexFolder(root, FileIndex.LIMIT));
          } catch (IOException e) {
            return List.of();
          }
        });
  }

  /**
   * @param fire takes the batches of matches
   * @param generations the newest query asked
   * @param walk the files under a folder, for a search before the folder was indexed
   */
  FileSearcher(Consumer<Message> fire, Generations generations, Function<Path, List<Path>> walk) {
    this.fire = Objects.requireNonNull(fire, "fire");
    this.generations = Objects.requireNonNull(generations, "generations");
    this.walk = Objects.requireNonNull(walk, "walk");
  }

  @Override
  public Class<SearchFiles> performs() {
    return SearchFiles.class;
  }

  @Override
  public Phase.Done perform(SearchFiles request) throws IOException {
    int gen = request.generation();
    generations.asked(gen);
    var files =
        ProjectSearchRules.filtered(
            request.files().orElseGet(() -> walk.apply(request.root())),
            request.root(),
            request.include(),
            request.exclude());
    var pending = new ArrayList<FileHits>();
    long last = System.nanoTime();
    int total = 0;
    int searched = 0;
    boolean truncated = false;
    for (int i = 0; i < files.size() && i < FileIndex.LIMIT; i++) {
      if (!generations.current(gen)) {
        break;
      }
      var file = files.get(i);
      var open = request.open().get(file);
      var text = open != null ? Optional.<CharSequence>of(open) : text(file, request.most());
      if (text.isEmpty()) {
        continue;
      }
      searched++;
      var found =
          ProjectSearchRules.hits(
              text.get(),
              request.find(),
              Math.min(ProjectSearch.PER_FILE, ProjectSearch.LIMIT - total));
      if (found instanceof Result.Err<List<Hit>>(var why)) {
        throw new IOException(why);
      }
      var hits = ((Result.Ok<List<Hit>>) found).value();
      if (!hits.isEmpty()) {
        total += hits.size();
        pending.add(new FileHits(file, hits));
      }
      if (total >= ProjectSearch.LIMIT) {
        truncated = true;
        break;
      }
      if (!pending.isEmpty() && System.nanoTime() - last >= BATCH.toNanos()) {
        fire.accept(new ProjectSearchMessage.Found(gen, pending));
        pending.clear();
        last = System.nanoTime();
      }
    }
    if (!pending.isEmpty()) {
      fire.accept(new ProjectSearchMessage.Found(gen, pending));
    }
    return new Phase.Done(searched, truncated);
  }

  /**
   * The text of {@code file} as the editor reads it, or empty when over {@code most} bytes or not
   * text.
   */
  static Optional<CharSequence> text(Path file, long most) {
    try {
      if (Files.size(file) > most) {
        return Optional.empty();
      }
      return Encodings.decode(Files.readAllBytes(file)) instanceof Contents.Text t
          ? Optional.of(t.text())
          : Optional.empty();
    } catch (IOException e) {
      return Optional.empty();
    }
  }
}
