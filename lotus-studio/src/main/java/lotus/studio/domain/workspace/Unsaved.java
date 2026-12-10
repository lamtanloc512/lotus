package lotus.studio.domain.workspace;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.studio.domain.editor.Contents;

/**
 * The files with unsaved edits kept when Lotus Studio quits, opened again, still unsaved, at the
 * next launch on the folder. Written as text ({@link #encode}, {@link #decode}).
 *
 * <p>Laws: {@code decode(encode(docs))} is {@code docs}; decoding any text gives the files or an
 * error, never an exception. Pure functions.
 */
public final class Unsaved {

  private Unsaved() {}

  /** The first line of a backup: its format and version. */
  public static final String HEADER = "lotus-studio-unsaved 1";

  /**
   * One file's unsaved text, as kept. Value type.
   *
   * @param file the file
   * @param text the text as edited, lines split by {@code \n}
   * @param eol the line break it is written with
   * @param caret where the caret was, an index into {@code text}
   * @param charset the Java name of the charset it is written in, without spaces
   */
  public record Kept(Path file, Rope text, String eol, int caret, String charset) {
    public Kept {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(text, "text");
      if (!eol.equals("\n") && !eol.equals("\r\n") && !eol.equals("\r")) {
        throw new IllegalArgumentException("not a line break: " + eol.length() + " chars");
      }
      caret = Math.clamp(caret, 0, text.length());
      if (charset.isEmpty() || charset.contains(" ") || charset.contains("\n")) {
        throw new IllegalArgumentException("not a charset name: " + charset);
      }
    }
  }

  /**
   * A kept file and what its file holds on disk now: empty when it is gone or not text. Value type.
   */
  public record KeptOnDisk(Kept kept, Optional<Contents.Text> disk) {
    public KeptOnDisk {
      Objects.requireNonNull(kept, "kept");
      Objects.requireNonNull(disk, "disk");
    }
  }

  /**
   * {@code docs} as a backup: the header, then for each a line {@code doc <eol> <caret> <path
   * length> <text length> <charset>} followed by the path and the text, lengths in chars.
   */
  public static String encode(List<Kept> docs) {
    var out = new StringBuilder(HEADER).append('\n');
    for (var k : docs) {
      var path = k.file().toString();
      out.append("doc ")
          .append(eolName(k.eol()))
          .append(' ')
          .append(k.caret())
          .append(' ')
          .append(path.length())
          .append(' ')
          .append(k.text().length())
          .append(' ')
          .append(k.charset())
          .append('\n')
          .append(path)
          .append(k.text().toString());
    }
    return out.toString();
  }

  /** The files a backup keeps; an error, never an exception, for text that is not one. */
  public static Result<List<Kept>> decode(String text) {
    if (!text.startsWith(HEADER + "\n")) {
      return Result.err("not a backup of unsaved files");
    }
    var out = new ArrayList<Kept>();
    int at = HEADER.length() + 1;
    while (at < text.length()) {
      int end = text.indexOf('\n', at);
      if (end < 0) {
        return Result.err("a file's line has no end");
      }
      var line = text.substring(at, end);
      var words = line.split(" ", -1);
      if (words.length != 6 || !words[0].equals("doc")) {
        return Result.err("not a file's line: " + line);
      }
      try {
        var eol = eol(words[1]);
        int caret = Integer.parseInt(words[2]);
        int path = Integer.parseInt(words[3]);
        int length = Integer.parseInt(words[4]);
        int from = end + 1;
        if (path < 1 || length < 0 || from + (long) path + length > text.length()) {
          return Result.err("a file runs past the end");
        }
        var file = Path.of(text.substring(from, from + path));
        from += path;
        out.add(new Kept(file, Rope.of(text.substring(from, from + length)), eol, caret, words[5]));
        at = from + length;
      } catch (IllegalArgumentException e) {
        return Result.err("not a file's line: " + line);
      }
    }
    return Result.ok(List.copyOf(out));
  }

  private static String eolName(String eol) {
    return switch (eol) {
      case "\r\n" -> "CRLF";
      case "\r" -> "CR";
      default -> "LF";
    };
  }

  private static String eol(String name) {
    return switch (name) {
      case "LF" -> "\n";
      case "CRLF" -> "\r\n";
      case "CR" -> "\r";
      default -> throw new IllegalArgumentException("not a line break: " + name);
    };
  }
}
