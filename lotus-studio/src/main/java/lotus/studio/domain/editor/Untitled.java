package lotus.studio.domain.editor;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Untitled documents: a tab made by New File that names no file yet. Its {@link Tab#file} is a
 * relative path of one name, {@code Untitled <n>}, which stands for it until Save As gives it a
 * file; nothing on disk is read or written for it. Pure functions.
 *
 * <p>Laws ({@code UntitledLawsTest}): {@link #is} holds for every {@link #path} and for no absolute
 * path; {@link #next} names a path no tab has, numbered one past the untitled tabs open when that
 * name is free.
 */
public final class Untitled {

  private Untitled() {}

  private static final String PREFIX = "Untitled ";

  /** The stand-in path of the untitled document numbered {@code n}. */
  public static Path path(int n) {
    if (n < 1) {
      throw new IllegalArgumentException("an untitled document's number starts at 1: " + n);
    }
    return Path.of(PREFIX + n);
  }

  /** Whether {@code file} stands for an untitled document rather than naming a file. */
  public static boolean is(Path file) {
    if (file.isAbsolute() || file.getNameCount() != 1) {
      return false;
    }
    var name = file.toString();
    if (!name.startsWith(PREFIX) || name.length() == PREFIX.length()) {
      return false;
    }
    for (int i = PREFIX.length(); i < name.length(); i++) {
      if (!Character.isDigit(name.charAt(i))) {
        return false;
      }
    }
    return true;
  }

  /**
   * The path for a new untitled document among {@code tabs}: {@code Untitled <n>} with {@code n}
   * one past the untitled ones open, or the next number after it that no tab has.
   */
  public static Path next(List<Tab> tabs) {
    int n = 1;
    for (var t : tabs) {
      if (is(t.file())) {
        n++;
      }
    }
    while (true) {
      var p = path(n);
      if (tabs.stream().noneMatch(t -> t.file().equals(p))) {
        return p;
      }
      n++;
    }
  }

  /** The name Save As offers for {@code file}: {@code untitled-1.txt} for {@code Untitled 1}. */
  public static String suggestion(Path file) {
    return file.toString().toLowerCase(Locale.ROOT).replace(' ', '-') + ".txt";
  }
}
