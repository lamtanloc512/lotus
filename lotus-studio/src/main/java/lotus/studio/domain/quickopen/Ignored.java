package lotus.studio.domain.quickopen;

import java.util.Set;

/**
 * What the index of a folder leaves out: hidden files and folders (a name starting with {@code .}),
 * build output and version control ({@link #SKIPPED}), and what {@link #EXCLUSIONS} matches. Paths
 * are relative to the open folder, names split by {@code /}. Pure rules.
 *
 * <p>Laws ({@code IgnoredLawsTest}): what a folder leaves out includes everything in it; a skipped
 * or hidden name is left out at any depth; {@link #excludes} is exactly "some folder on the way is
 * left out by {@link #folder}, or the file by {@link #file}", which is how the walk prunes.
 */
public final class Ignored {

  private Ignored() {}

  /** Folders never indexed: build output and version control. */
  public static final Set<String> SKIPPED =
      Set.of(
          ".git",
          ".hg",
          ".svn",
          "node_modules",
          "target",
          "build",
          ".gradle",
          ".idea",
          "out",
          "dist");

  /** The globs left out by default. */
  public static final Globs EXCLUSIONS =
      Globs.of(
          "**/.git, **/.svn, **/.hg, **/.jj, **/CVS, **/.DS_Store, **/Thumbs.db,"
              + " **/.classpath, **/.settings");

  /** Whether the walk skips the folder at {@code relative} and everything in it. */
  public static boolean folder(String relative) {
    var name = name(relative);
    return name.startsWith(".") || SKIPPED.contains(name) || EXCLUSIONS.excludes(relative);
  }

  /** Whether the walk leaves out the file at {@code relative}, its folders kept. */
  public static boolean file(String relative) {
    return name(relative).startsWith(".") || EXCLUSIONS.excludes(relative);
  }

  /** Whether the file at {@code relative} is left out of the index, by its folders or itself. */
  public static boolean excludes(String relative) {
    var path = relative.replace('\\', '/');
    for (int end = path.indexOf('/'); end >= 0; end = path.indexOf('/', end + 1)) {
      if (folder(path.substring(0, end))) {
        return true;
      }
    }
    return file(path);
  }

  private static String name(String relative) {
    var path = relative.replace('\\', '/');
    return path.substring(path.lastIndexOf('/') + 1);
  }
}
