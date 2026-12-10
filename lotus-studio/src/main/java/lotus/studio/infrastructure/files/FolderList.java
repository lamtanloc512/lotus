package lotus.studio.infrastructure.files;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import lotus.studio.application.Performer;
import lotus.studio.application.files.ListFolder;
import lotus.studio.domain.files.Entry;

/**
 * Lists a folder: folders first, then files, each by name ignoring case; {@code .git} and {@code
 * .DS_Store} left out. Performs {@link ListFolder}.
 *
 * <p>Engine (OOP shell): reads the disk; holds nothing.
 */
@Singleton
public final class FolderList implements Performer<ListFolder> {

  /** Names never shown. */
  static final Set<String> HIDDEN = Set.of(".git", ".DS_Store");

  private static final Comparator<Entry> ORDER =
      Comparator.comparing((Entry e) -> !e.folder())
          .thenComparing(e -> e.name().toLowerCase(Locale.ROOT))
          .thenComparing(Entry::name);

  @Override
  public Class<ListFolder> performs() {
    return ListFolder.class;
  }

  @Override
  public List<Entry> perform(ListFolder request) throws IOException {
    return list(request.folder());
  }

  /**
   * What {@code folder} holds, folders first, as the panel shows it. A jar or zip on the disk lists
   * what it holds at its root, as a read-only folder ({@link OpenArchives}).
   */
  static List<Entry> list(Path folder) throws IOException {
    try (var files = Files.list(OpenArchives.listed(folder))) {
      return files
          .map(p -> new Entry(p.toAbsolutePath().normalize(), Files.isDirectory(p)))
          .filter(e -> !HIDDEN.contains(e.name()))
          .sorted(ORDER)
          .toList();
    }
  }
}
