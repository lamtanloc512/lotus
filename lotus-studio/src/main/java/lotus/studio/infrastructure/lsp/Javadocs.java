package lotus.studio.infrastructure.lsp;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Javadoc read as Markdown, and jdtls's hover mended with it. jdtls drops a {@code {@return}} that
 * holds other inline tags: the description comes out as {@code Returns .`true}if …} and the
 * Returns item is empty. Its hover still names the declaration ({@code Source: *[…](uri#line)*}),
 * so the comment above that line is read again here and those two parts are written anew; the
 * rest of jdtls's text, with its links, is kept.
 *
 * <p>Pure. Laws ({@code JavadocsLawsTest}): text with no tag, entity or HTML comes back with its
 * spaces collapsed; no {@code {@} is left after conversion of balanced tags; the text of a
 * {@code {@code}} tag comes back verbatim; a hover that is not garbled is never touched.
 */
public final class Javadocs {

  private Javadocs() {}

  private static final Pattern EMPTY_RETURNS =
      Pattern.compile("(?m)^\\* \\*\\*Returns:\\*\\*[ \\t]*\\n {2}\\*[ \\t]*$");

  private static final Pattern SOURCE =
      Pattern.compile("Source: \\*\\[[^\\]\\n]*\\]\\(((?:jdt|file):[^)#\\s]+)#(\\d+)\\)\\*\\s*$");

  private static final Pattern BLOCKS = Pattern.compile("(?m)^\\* \\*\\*");

  /** Where a hover says its declaration is: the address of its file and the line (from 1). */
  public record Source(String uri, int line) {}

  /** Whether jdtls dropped a {@code {@return}} in {@code hover}: its Returns item is empty. */
  public static boolean garbled(String hover) {
    return EMPTY_RETURNS.matcher(hover).find();
  }

  /** The declaration {@code hover} names in its last line, if it does. */
  public static Optional<Source> source(String hover) {
    var m = SOURCE.matcher(hover);
    return m.find()
        ? Optional.of(new Source(m.group(1), Integer.parseInt(m.group(2))))
        : Optional.empty();
  }

  /**
   * {@code hover} with its description and Returns item written from the comment above line {@code
   * line} (from 1) of {@code source}; empty when the hover is not garbled or the comment is not
   * there.
   */
  public static Optional<String> mend(String hover, String source, int line) {
    if (!garbled(hover)) {
      return Optional.empty();
    }
    var comment = comment(source, line);
    if (comment.isEmpty()) {
      return Optional.empty();
    }
    var main = description(comment.get());
    var returns = inner(main, "return");
    int fence = hover.startsWith("```") ? hover.indexOf("\n```", 3) : -1;
    var blocks = BLOCKS.matcher(hover);
    if (fence < 0 || returns.isEmpty() || !blocks.find(fence)) {
      return Optional.empty();
    }
    int head = hover.indexOf('\n', fence + 4);
    if (head < 0 || head > blocks.start()) {
      return Optional.empty();
    }
    var text =
        hover.substring(0, head + 1)
            + "\n"
            + markdown(main)
            + "\n\n"
            + hover.substring(blocks.start());
    var item = markdown(returns.get()).replaceAll("\\s*\\n\\s*", " ");
    return Optional.of(
        EMPTY_RETURNS.matcher(text).replaceFirst("* **Returns:**\n  * " + quote(item)));
  }

  private static String quote(String s) {
    return s.replace("\\", "\\\\").replace("$", "\\$");
  }

  /**
   * The text of the doc comment that ends just above line {@code line} (from 1) of {@code source},
   * past blank lines and annotations: its lines without the leading {@code *}. Empty when the
   * comment that ends there is not a doc comment ({@code /*}, or one after code on its line), so no
   * earlier member's doc is taken.
   */
  public static Optional<String> comment(String source, int line) {
    var lines = source.lines().toList();
    int i = Math.min(line - 2, lines.size() - 1);
    while (i >= 0 && (lines.get(i).isBlank() || lines.get(i).strip().startsWith("@"))) {
      i--;
    }
    if (i < 0 || !lines.get(i).strip().endsWith("*/")) {
      return Optional.empty();
    }
    int j = i;
    while (j >= 0 && !opens(lines.get(j), j == i)) {
      j--;
    }
    if (j < 0
        || !lines.get(j).strip().startsWith("/**")
        || lines.get(j).strip().startsWith("/**/")) {
      return Optional.empty();
    }
    var out = new ArrayList<String>();
    for (int k = j; k <= i; k++) {
      var s = lines.get(k);
      if (k == j) {
        s = s.substring(s.indexOf("/**") + 3);
      }
      if (k == i) {
        s = s.substring(0, s.lastIndexOf("*/"));
      }
      var t = s.stripLeading();
      if (t.startsWith("*")) {
        t = t.substring(1);
        s = t.startsWith(" ") ? t.substring(1) : t;
      } else if (k != j) {
        s = t;
      }
      out.add(s);
    }
    return Optional.of(String.join("\n", out).strip());
  }

  private static boolean opens(String line, boolean last) {
    var scan = last ? line.substring(0, line.lastIndexOf("*/")) : line;
    return scan.contains("/*");
  }

  /**
   * The main description of comment text {@code comment}: what comes before its first block tag.
   */
  static String description(String comment) {
    var out = new ArrayList<String>();
    int depth = 0;
    boolean pre = false;
    for (var line : comment.split("\n", -1)) {
      if (depth == 0 && !pre && line.strip().startsWith("@")) {
        break;
      }
      out.add(line);
      for (int i = 0; i < line.length(); i++) {
        char c = line.charAt(i);
        depth += c == '{' ? 1 : c == '}' && depth > 0 ? -1 : 0;
      }
      var lower = line.toLowerCase(Locale.ROOT);
      if (lower.contains("<pre")) {
        pre = true;
      }
      if (lower.contains("</pre")) {
        pre = false;
      }
    }
    return String.join("\n", out).strip();
  }

  /** The text inside the first inline tag {@code name} of {@code text}, its braces balanced. */
  static Optional<String> inner(String text, String name) {
    int at = text.indexOf("{@" + name);
    if (at < 0) {
      return Optional.empty();
    }
    int from = at + 2 + name.length();
    int end = close(text, at);
    return end < 0 ? Optional.empty() : Optional.of(text.substring(from, end).strip());
  }

  /** The index of the brace that closes the one at {@code open}, or -1. */
  private static int close(String text, int open) {
    int depth = 0;
    for (int i = open; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '{') {
        depth++;
      } else if (c == '}' && --depth == 0) {
        return i;
      }
    }
    return -1;
  }

  /** Javadoc text (inline tags, HTML, entities) as Markdown. */
  public static String markdown(String javadoc) {
    var out = new Out();
    convert(javadoc, out);
    return out.text();
  }

  private static final class Out {
    private final StringBuilder b = new StringBuilder();
    boolean pre;

    void text(String s) {
      for (int i = 0; i < s.length(); i++) {
        char c = s.charAt(i);
        if (pre) {
          b.append(c);
        } else if (Character.isWhitespace(c)) {
          if (!b.isEmpty() && !Character.isWhitespace(b.charAt(b.length() - 1))) {
            b.append(' ');
          }
        } else {
          b.append(c);
        }
      }
    }

    void raw(String s) {
      b.append(s);
    }

    void breakLine(String s) {
      while (!b.isEmpty() && b.charAt(b.length() - 1) == ' ') {
        b.setLength(b.length() - 1);
      }
      b.append(s);
    }

    String text() {
      return b.toString().replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n{3,}", "\n\n").strip();
    }
  }

  /**
   * Whether the {@code <} at {@code i} of {@code s} opens an HTML tag: a letter, {@code /} or
   * {@code !} follows.
   */
  private static boolean opensTag(String s, int i) {
    if (i + 1 >= s.length()) {
      return false;
    }
    char next = s.charAt(i + 1);
    return Character.isLetter(next) || next == '/' || next == '!';
  }

  private static void convert(String s, Out out) {
    int i = 0;
    while (i < s.length()) {
      char c = s.charAt(i);
      if (c == '{' && s.startsWith("{@", i)) {
        int end = close(s, i);
        if (end < 0) {
          out.text(s.substring(i));
          return;
        }
        tag(s.substring(i + 2, end), out);
        i = end + 1;
      } else if (c == '<' && !opensTag(s, i)) {
        out.text("<");
        i++;
      } else if (c == '<') {
        int end = s.indexOf('>', i);
        if (end < 0) {
          out.text(s.substring(i));
          return;
        }
        html(s.substring(i + 1, end), out);
        i = end + 1;
      } else if (c == '&') {
        int end = s.indexOf(';', i);
        var entity =
            end < 0 || end - i > 8 ? Optional.<String>empty() : entity(s.substring(i + 1, end));
        if (entity.isPresent()) {
          out.text(entity.get());
          i = end + 1;
        } else {
          out.text("&");
          i++;
        }
      } else {
        out.text(String.valueOf(c));
        i++;
      }
    }
  }

  private static void tag(String body, Out out) {
    int space = 0;
    while (space < body.length() && !Character.isWhitespace(body.charAt(space))) {
      space++;
    }
    var name = body.substring(0, space);
    var rest = body.substring(space).strip();
    switch (name) {
      case "code" -> {
        if (out.pre) {
          out.raw(body.substring(Math.min(body.length(), space + 1)));
        } else {
          var code = rest.replaceAll("\\s*\\n\\s*", " ");
          var tick = code.contains("`") ? "``" : "`";
          var pad = tick.length() == 2 ? " " : "";
          out.text(tick);
          out.raw(pad + code + pad + tick);
        }
      }
      case "literal" -> out.text(rest);
      case "link", "linkplain" -> {
        var parts = reference(rest);
        var label = parts.get(1);
        if (!label.isEmpty()) {
          convert(label, out);
        } else {
          var shown = shown(parts.get(0));
          out.text(name.equals("link") ? "`" + shown + "`" : shown);
        }
      }
      case "return" -> {
        out.text("Returns ");
        convert(rest, out);
        out.text(".");
      }
      case "value" -> {
        if (!rest.isEmpty()) {
          out.text("`" + shown(rest) + "`");
        }
      }
      case "inheritDoc" -> {}
      case "snippet" -> {
        int colon = body.indexOf(':');
        var code = colon < 0 ? "" : body.substring(colon + 1).strip();
        out.breakLine("\n\n```java\n" + code + "\n```\n\n");
      }
      case "index" -> {
        var parts = reference(rest);
        out.text(parts.get(0).replace("\"", ""));
      }
      default -> convert(rest, out);
    }
  }

  /** A reference and its label: {@code Character#isWhitespace(int) white space}. */
  private static List<String> reference(String s) {
    int depth = 0;
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == '(') {
        depth++;
      } else if (c == ')') {
        depth--;
      } else if (depth == 0 && Character.isWhitespace(c)) {
        return List.of(s.substring(0, i), s.substring(i + 1).strip());
      }
    }
    return List.of(s, "");
  }

  /**
   * How a reference reads: {@code #isEmpty} as {@code isEmpty}, {@code A#b(int)} as {@code
   * A.b(int)}.
   */
  private static String shown(String ref) {
    return ref.startsWith("#") ? ref.substring(1) : ref.replace('#', '.');
  }

  private static void html(String tag, Out out) {
    var t = tag.strip();
    boolean end = t.startsWith("/");
    var name = (end ? t.substring(1) : t).split("[\\s/]", 2)[0].toLowerCase(Locale.ROOT);
    switch (name) {
      case "p", "div" -> out.breakLine("\n\n");
      case "br" -> out.breakLine("\n");
      case "code", "tt" -> {
        if (!out.pre) {
          out.raw("`");
        }
      }
      case "em", "i", "cite", "var" -> out.raw("*");
      case "strong", "b" -> out.raw("**");
      case "ul", "ol", "dl" -> out.breakLine("\n\n");
      case "li", "dt" -> {
        if (!end) {
          out.breakLine("\n* ");
        }
      }
      case "dd" -> {
        if (!end) {
          out.text(" ");
        }
      }
      case "pre" -> {
        if (end) {
          out.pre = false;
          out.breakLine("\n```\n\n");
        } else {
          out.breakLine("\n\n```java\n");
          out.pre = true;
        }
      }
      case "h1", "h2", "h3", "h4", "h5", "h6" -> {
        if (end) {
          out.raw("**");
          out.breakLine("\n\n");
        } else {
          out.breakLine("\n\n**");
        }
      }
      default -> {}
    }
  }

  private static Optional<String> entity(String name) {
    return switch (name) {
      case "lt" -> Optional.of("<");
      case "gt" -> Optional.of(">");
      case "amp" -> Optional.of("&");
      case "quot" -> Optional.of("\"");
      case "apos" -> Optional.of("'");
      case "nbsp" -> Optional.of(" ");
      case "#64" -> Optional.of("@");
      default -> {
        if (name.matches("#\\d{1,6}")) {
          yield Optional.of(Character.toString(Integer.parseInt(name.substring(1))));
        }
        if (name.matches("#[xX][0-9a-fA-F]{1,6}")) {
          yield Optional.of(Character.toString(Integer.parseInt(name.substring(2), 16)));
        }
        yield Optional.empty();
      }
    };
  }
}
