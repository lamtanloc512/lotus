package lotus.studio.domain.markdown;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;

/**
 * The Markdown preview's rules, as pure functions: which tab can be previewed, and where a link
 * pressed in it leads.
 *
 * <p>Laws ({@code PreviewRulesTest}): a link with an {@code http} or {@code https} scheme leads to
 * the web, unchanged; a link with another scheme, or only a fragment, leads nowhere; any other link
 * leads to a file, the link's path (without its fragment or query, its {@code %} escapes read)
 * resolved against the folder of the previewed file; opening and then closing leaves the preview
 * closed.
 */
public final class PreviewRules {

  private PreviewRules() {}

  private static final Pattern SCHEME =
      Pattern.compile("^([a-zA-Z][a-zA-Z0-9+.-]*):.*", Pattern.DOTALL);
  private static final Pattern DRIVE = Pattern.compile("^[a-zA-Z]:[\\\\/].*", Pattern.DOTALL);

  /** Where a link leads. Value types. */
  public sealed interface Link {

    /** A web page, opened in the browser. */
    record Web(String address) implements Link {
      public Web {
        Objects.requireNonNull(address, "address");
      }
    }

    /** A file, opened in the editor. */
    record File(Path file) implements Link {
      public File {
        Objects.requireNonNull(file, "file");
      }
    }

    /** Nowhere Lotus Studio goes: another scheme, a place in the page, a broken path. */
    record Nowhere() implements Link {}
  }

  /** Whether {@code tab} is text whose language is Markdown. */
  public static boolean markdown(Tab tab) {
    return tab instanceof Tab.Doc d && d.language().name().equals("Markdown");
  }

  /** {@code s} previewing its shown tab when that is Markdown, else {@code s} with a notice. */
  public static Studio open(Studio s) {
    var shown = s.editors().current().filter(PreviewRules::markdown);
    if (shown.isEmpty()) {
      return s.notice("Open a Markdown file to preview it.");
    }
    return s.preview(new Preview(Optional.of(shown.get().file())));
  }

  /** {@code s} with the preview closed. */
  public static Studio close(Studio s) {
    return s.preview(Preview.NONE);
  }

  /** Where {@code target}, written in a Markdown file in {@code folder}, leads. */
  public static Link link(Path folder, String target) {
    var text = target.strip();
    if (text.isEmpty() || text.startsWith("#")) {
      return new Link.Nowhere();
    }
    var scheme = SCHEME.matcher(text);
    if (scheme.matches() && !DRIVE.matcher(text).matches()) {
      var name = scheme.group(1).toLowerCase(Locale.ROOT);
      return name.equals("http") || name.equals("https") ? new Link.Web(text) : new Link.Nowhere();
    }
    var path = text;
    for (var cut : new char[] {'#', '?'}) {
      int at = path.indexOf(cut);
      if (at >= 0) {
        path = path.substring(0, at);
      }
    }
    if (path.isEmpty()) {
      return new Link.Nowhere();
    }
    try {
      return new Link.File(folder.resolve(decoded(path)).toAbsolutePath().normalize());
    } catch (InvalidPathException e) {
      return new Link.Nowhere();
    }
  }

  /**
   * {@code path} with its {@code %20}-style escapes read as UTF-8; as written when one is broken.
   */
  static String decoded(String path) {
    return percent(path).orElse(path);
  }

  private static Optional<String> percent(String path) {
    if (path.indexOf('%') < 0) {
      return Optional.of(path);
    }
    var bytes = new ByteArrayOutputStream();
    var out = new StringBuilder();
    int i = 0;
    while (i < path.length()) {
      char c = path.charAt(i);
      if (c != '%') {
        flush(bytes, out);
        out.append(c);
        i++;
        continue;
      }
      if (i + 2 >= path.length()) {
        return Optional.empty();
      }
      int hi = Character.digit(path.charAt(i + 1), 16);
      int lo = Character.digit(path.charAt(i + 2), 16);
      if (hi < 0 || lo < 0) {
        return Optional.empty();
      }
      bytes.write(hi * 16 + lo);
      i += 3;
    }
    flush(bytes, out);
    return Optional.of(out.toString());
  }

  private static void flush(ByteArrayOutputStream bytes, StringBuilder out) {
    if (bytes.size() > 0) {
      out.append(bytes.toString(StandardCharsets.UTF_8));
      bytes.reset();
    }
  }
}
