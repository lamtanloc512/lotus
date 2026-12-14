package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The packages a Java file's {@code package} and {@code import} lines name, and their folders in
 * the project (ADR 0100): what a command-click on such a line reveals in the panel. Pure.
 *
 * <p>Laws ({@code JavaPackagesLawsTest}): a click on a segment of a package's name gives the
 * segments up to it; off the name, on a type's segment of an import and on another kind of line,
 * nothing; a project folder is one whose path ends with the package's, under a source root when
 * there is one.
 */
public final class JavaPackages {

  private JavaPackages() {}

  private static final Pattern NAMED =
      Pattern.compile(
          "^\\s*(package|import)\\s+(static\\s+)?([A-Za-z_$][\\w$]*(?:\\s*\\.\\s*(?:[A-Za-z_$][\\w$]*|\\*))*)");

  /** The folders sources live in, a package's path starting right under them. */
  private static final Set<String> SOURCE_ROOTS = Set.of("java", "kotlin", "scala", "groovy");

  /**
   * The package the {@code package} or {@code import} line {@code line} names at {@code column}:
   * the segments up to the one the column is in ({@code java.lang} for a click on {@code lang} of
   * {@code import java.lang.String;}). Empty off the name, on a type's segment of an import (one
   * that starts with a capital, and what follows it) and on a line of another kind.
   */
  public static Optional<String> packageAt(String line, int column) {
    var m = NAMED.matcher(line);
    if (!m.find() || column < m.start(3) || column >= m.end(3)) {
      return Optional.empty();
    }
    boolean declares = m.group(1).equals("package");
    var name = m.group(3);
    var segments = new ArrayList<String>();
    int chosen = -1;
    int from = 0;
    for (int i = 0; i <= name.length(); i++) {
      if (i == name.length() || name.charAt(i) == '.') {
        segments.add(name.substring(from, i).strip());
        if (chosen < 0 && column <= m.start(3) + i) {
          chosen = segments.size() - 1;
        }
        from = i + 1;
      }
    }
    for (int i = 0; i <= chosen; i++) {
      var s = segments.get(i);
      if (s.equals("*") || !declares && Character.isUpperCase(s.charAt(0))) {
        return Optional.empty();
      }
    }
    return Optional.of(String.join(".", segments.subList(0, chosen + 1)));
  }

  /**
   * The package a command-click at {@code index} of the Java file {@code name} with text {@code
   * text} names, read off the line it falls on; empty for a file of another language.
   */
  public static Optional<String> clicked(String name, CharSequence text, int index) {
    if (!name.endsWith(".java") || index < 0 || index > text.length()) {
      return Optional.empty();
    }
    int start = index;
    while (start > 0 && text.charAt(start - 1) != '\n') {
      start--;
    }
    int end = index;
    while (end < text.length() && text.charAt(end) != '\n') {
      end++;
    }
    return packageAt(text.subSequence(start, end).toString(), index - start);
  }

  /**
   * The folder of the package {@code name} in the project: the folder of a file of {@code index}
   * whose path ends with the package's, right under a source folder ({@code src/main/java}), else
   * under anything.
   */
  public static Optional<Path> projectFolder(List<Path> index, String name) {
    var tail = Path.of("", name.split("\\."));
    var folders =
        index.stream()
            .map(Path::getParent)
            .filter(p -> p != null && p.endsWith(tail))
            .distinct()
            .toList();
    return folders.stream()
        .filter(p -> {
          int at = p.getNameCount() - tail.getNameCount() - 1;
          return at >= 0 && SOURCE_ROOTS.contains(p.getName(at).toString());
        })
        .findFirst()
        .or(() -> folders.stream().findFirst());
  }
}
