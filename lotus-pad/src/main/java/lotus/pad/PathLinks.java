package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.pad.markdown.Markdown;

/**
 * The files and folders a reply names, as the reader sees and opens them (ADR 0099). The agent is
 * asked to write each as a link to its absolute path; here an absolute path the reader would see
 * reads short (inside the session's folder as a path in it, under the home folder as {@code ~/…}),
 * and keeps its whole path as where it leads: a link's label that is a path, a code span that is an
 * absolute path, and a path in prose that starts in the session's folder, the home folder or {@code
 * ~/} all become links a press opens.
 *
 * <p>Pure. Laws ({@code PathLinksLawsTest}): a block that names no such path is returned as it is;
 * linking twice is linking once; every link made leads ({@link Harness#chatLink}) to the path that
 * was written; the text shown is the text written with each path made short.
 */
final class PathLinks {

  private PathLinks() {}

  private static final Pattern LINE =
      Pattern.compile("(?::\\d+(?::\\d+)?(?:-\\d+)?|#L\\d+(?:-L?\\d+)?)$");

  private static final Pattern DRIVE = Pattern.compile("^[A-Za-z]:[\\\\/].*");

  /** {@code block} with the paths it names short and linked, in {@code root} and {@code home}. */
  static Markdown.Block linked(Markdown.Block block, Path root, Path home) {
    return switch (block) {
      case Markdown.Paragraph p -> new Markdown.Paragraph(spans(p.spans(), root, home));
      case Markdown.Heading h -> new Markdown.Heading(h.level(), spans(h.spans(), root, home));
      case Markdown.Item i ->
          new Markdown.Item(i.depth(), i.marker(), spans(i.spans(), root, home));
      case Markdown.Quote q ->
          new Markdown.Quote(q.blocks().stream().map(b -> linked(b, root, home)).toList());
      case Markdown.Table t ->
          new Markdown.Table(
              cells(t.header(), root, home),
              t.rows().stream().map(r -> cells(r, root, home)).toList());
      case Markdown.Fence f -> f;
      case Markdown.Rule r -> r;
    };
  }

  private static List<Markdown.Cell> cells(List<Markdown.Cell> cells, Path root, Path home) {
    return cells.stream().map(c -> new Markdown.Cell(spans(c.spans(), root, home))).toList();
  }

  /** {@code spans} with the paths they name short and linked. */
  static List<Markdown.Span> spans(List<Markdown.Span> spans, Path root, Path home) {
    var out = new ArrayList<Markdown.Span>(spans.size());
    for (var span : spans) {
      if (!(span instanceof Markdown.Text t)) {
        out.add(span);
      } else if (t.link().isPresent()) {
        out.add(absolute(t.text()) ? with(t, shown(t.text(), root, home), t.link()) : t);
      } else if (t.code()) {
        out.add(
            named(t.text(), root, home)
                ? with(t, shown(t.text(), root, home), Optional.of(t.text()))
                : t);
      } else {
        prose(t, root, home, out);
      }
    }
    return out;
  }

  private static Markdown.Text with(Markdown.Text t, String text, Optional<String> link) {
    return new Markdown.Text(text, t.strong(), t.emphasis(), t.code(), link);
  }

  /** {@code t}'s text, each path in it that starts where {@link #starts} says linked. */
  private static void prose(Markdown.Text t, Path root, Path home, List<Markdown.Span> out) {
    var text = t.text();
    int from = 0;
    int i = 0;
    while (i < text.length()) {
      int end = starts(text, i, root, home) ? end(text, i) : -1;
      if (end > i) {
        if (i > from) {
          out.add(with(t, text.substring(from, i), Optional.empty()));
        }
        var path = text.substring(i, end);
        out.add(with(t, shown(path, root, home), Optional.of(path)));
        from = end;
        i = end;
      } else {
        i++;
      }
    }
    if (from == 0) {
      out.add(t);
    } else if (from < text.length()) {
      out.add(with(t, text.substring(from), Optional.empty()));
    }
  }

  /**
   * Whether a path starts at {@code i} of {@code text}: after a space, a bracket or a quote (or at
   * the start), the session's folder, the home folder or {@code ~/}.
   */
  private static boolean starts(String text, int i, Path root, Path home) {
    if (i > 0 && "\t\n (\"'“‘[<".indexOf(text.charAt(i - 1)) < 0) {
      return false;
    }
    return under(text, i, root.toString())
        || under(text, i, home.toString())
        || text.startsWith("~/", i);
  }

  private static boolean under(String text, String folder) {
    return under(text, 0, folder);
  }

  private static boolean under(String text, int i, String folder) {
    int after = i + folder.length();
    return text.startsWith(folder, i)
        && (text.length() == after || text.charAt(after) == '/' || text.charAt(after) == '\\');
  }

  /**
   * Where the path that starts at {@code i} ends: at a space, a quote or a closing bracket it did
   * not open, past its line. A bracket the path opens is part of it ({@code app/(marketing)/},
   * {@code [slug]}).
   */
  private static int end(String text, int i) {
    int j = i;
    int round = 0;
    int square = 0;
    for (; j < text.length(); j++) {
      char c = text.charAt(j);
      if (Character.isWhitespace(c) || "\"'”’<>`".indexOf(c) >= 0) {
        break;
      }
      if (c == '(') {
        round++;
      } else if (c == '[') {
        square++;
      } else if (c == ')') {
        if (round == 0) {
          break;
        }
        round--;
      } else if (c == ']') {
        if (square == 0) {
          break;
        }
        square--;
      }
    }
    while (j > i && ".,;:!?".indexOf(text.charAt(j - 1)) >= 0) {
      j--;
    }
    return j;
  }

  /** Whether a code span's {@code text} is a whole path in the session's folder or the home. */
  private static boolean named(String text, Path root, Path home) {
    return !text.isEmpty()
        && text.chars().noneMatch(Character::isWhitespace)
        && (under(text, root.toString()) || under(text, home.toString()) || text.startsWith("~/"));
  }

  /** Whether {@code text} is an absolute path, as a link's label may be. */
  static boolean absolute(String text) {
    return !text.isEmpty()
        && text.chars().noneMatch(Character::isWhitespace)
        && (text.startsWith("/") || text.startsWith("~/") || DRIVE.matcher(text).matches());
  }

  /**
   * How the path {@code written} reads: in {@code root} as a path in it, under {@code home} as
   * {@code ~/…}, else as written; its line, a folder's trailing slash kept.
   */
  static String shown(String written, Path root, Path home) {
    var line = LINE.matcher(written);
    var at = line.find() ? written.substring(line.start()) : "";
    var path = written.substring(0, written.length() - at.length());
    var rootText = root.toString();
    var homeText = home.toString();
    String out;
    if (under(path, rootText) && path.length() > rootText.length() + 1) {
      out = path.substring(rootText.length() + 1);
    } else if (under(path, homeText) && path.length() > homeText.length()) {
      out = "~" + path.substring(homeText.length());
    } else {
      out = path;
    }
    return out + at;
  }
}
