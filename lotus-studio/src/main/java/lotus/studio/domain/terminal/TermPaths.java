package lotus.studio.domain.terminal;

import java.nio.file.Path;
import java.util.OptionalInt;

/**
 * The stand-in paths of terminals shown in the editor area: a terminal there is a tab of the
 * editor, and a tab is known by a path, so terminal {@code id}'s is {@code .terminal/<id>}, which
 * names no file. Pure functions.
 *
 * <p>Laws ({@code TermPathsLawsTest}): {@link #id} of {@link #path} gives the id back; no absolute
 * path and no other relative one is a terminal's.
 */
public final class TermPaths {

  private TermPaths() {}

  private static final String FOLDER = ".terminal";

  /** The stand-in path of terminal {@code id}. */
  public static Path path(int id) {
    if (id < 0) {
      throw new IllegalArgumentException("a terminal's id is not negative: " + id);
    }
    return Path.of(FOLDER, String.valueOf(id));
  }

  /** The terminal {@code file} stands for, if it stands for one. */
  public static OptionalInt id(Path file) {
    if (file.isAbsolute()
        || file.getNameCount() != 2
        || !file.getName(0).toString().equals(FOLDER)) {
      return OptionalInt.empty();
    }
    var n = file.getName(1).toString();
    if (n.isEmpty() || n.length() > 9 || !n.chars().allMatch(Character::isDigit)) {
      return OptionalInt.empty();
    }
    return OptionalInt.of(Integer.parseInt(n));
  }

  /** Whether {@code file} stands for a terminal. */
  public static boolean is(Path file) {
    return id(file).isPresent();
  }
}
