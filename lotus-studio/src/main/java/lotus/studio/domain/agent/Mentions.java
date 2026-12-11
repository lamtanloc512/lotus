package lotus.studio.domain.agent;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import lotus.studio.domain.lsp.Lsp;

/**
 * What the composer's + menu adds to a draft: a file mentioned as {@code @path}, or a file's
 * problems as a list under its mention. Pure.
 *
 * <p>Laws ({@code MentionsTest}): what was typed stays at the start; a mention stands a space or a
 * line apart from it; a path with spaces is quoted.
 */
public final class Mentions {

  private Mentions() {}

  /** {@code path} as a mention writes it: quoted when it holds a space. */
  public static String written(String path) {
    return path.contains(" ") ? "\"" + path + "\"" : path;
  }

  /** {@code path} relative to {@code root}, with forward slashes. */
  public static String relative(Path root, Path path) {
    var p = path.toAbsolutePath().normalize();
    return (p.startsWith(root) ? root.relativize(p) : p).toString().replace('\\', '/');
  }

  /** {@code draft} with {@code @path } added, a space apart from what is there. */
  public static String file(String draft, String path) {
    var at = "@" + written(path) + " ";
    return draft.isEmpty() || draft.endsWith(" ") || draft.endsWith("\n")
        ? draft + at
        : draft + " " + at;
  }

  /**
   * {@code draft} with {@code @path:from-to} added ({@code @path:from} for one line), a space apart
   * from what is there; {@code from} and {@code to} count lines from 1, both included.
   */
  public static String lines(String draft, String path, int from, int to) {
    var at = "@" + written(path) + ":" + from + (to > from ? "-" + to : "") + " ";
    return draft.isEmpty() || draft.endsWith(" ") || draft.endsWith("\n")
        ? draft + at
        : draft + " " + at;
  }

  /**
   * {@code draft} with the problems {@code found} in {@code path} added on lines of their own: the
   * file's mention, then a line per problem with its place, severity, message and source.
   */
  public static String problems(String draft, String path, List<Lsp.Diagnostic> found) {
    var out = new StringBuilder(draft.isBlank() ? "" : draft.endsWith("\n") ? draft : draft + "\n");
    out.append("Problems in @").append(written(path)).append(":\n");
    for (var d : found) {
      out.append("- ")
          .append(d.span().start().line() + 1)
          .append(':')
          .append(d.span().start().character() + 1)
          .append(' ')
          .append(d.severity().name().toLowerCase(Locale.ROOT))
          .append(": ")
          .append(d.message().strip().replace('\n', ' '))
          .append(d.source().isEmpty() ? "" : " (" + d.source() + ")")
          .append('\n');
    }
    return out.toString();
  }
}
