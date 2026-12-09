package lotus.studio.domain.quickopen;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Every file under the open folder that Go to File can list, up to {@link #LIMIT}, each with its
 * path relative to the folder already in lower case, so a keystroke matches without allocating.
 * Value type.
 *
 * <p>Laws: the files are under {@code root}, each once, in the order of their relative paths; none
 * is left out by {@link Ignored}.
 *
 * @param root the folder indexed
 * @param files its files, in the order of their relative paths
 * @param capped whether the walk stopped at {@link #LIMIT}, so some files are missing
 */
public record FileIndex(Path root, List<File> files, boolean capped) {

  /** The most files a folder's index holds; the walk stops there. */
  public static final int LIMIT = 20_000;

  public FileIndex {
    Objects.requireNonNull(root, "root");
    files = List.copyOf(files);
  }

  /**
   * One file of the index. Value type.
   *
   * @param path the file
   * @param lower its path relative to the root, {@code /} between names, in lower case
   * @param name where its name starts in {@code lower}
   */
  public record File(Path path, String lower, int name) {
    public File {
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(lower, "lower");
    }
  }

  /**
   * The index of {@code files} under {@code root} as the walk found them: those outside {@code
   * root} or left out by {@link Ignored} dropped, repeats dropped, sorted by relative path.
   */
  public static FileIndex of(Path root, List<Path> files, int limit) {
    var out = new ArrayList<File>(files.size());
    var seen = new HashSet<Path>();
    for (var p : files) {
      if (!p.startsWith(root) || p.equals(root) || !seen.add(p)) {
        continue;
      }
      var relative = root.relativize(p).toString().replace('\\', '/');
      if (Ignored.excludes(relative)) {
        continue;
      }
      var lower = relative.toLowerCase(Locale.ROOT);
      out.add(new File(p, lower, lower.lastIndexOf('/') + 1));
    }
    out.sort(Comparator.comparing(File::lower).thenComparing(f -> f.path().toString()));
    return new FileIndex(root, out, files.size() >= limit);
  }
}
