package lotus.studio.domain.encoding;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;
import lotus.api.Image;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.studio.domain.editor.Contents;

/**
 * The character sets a file is read and written in, and what a file's bytes hold: a picture when
 * its header says so, else text in UTF-16 when a byte order mark says so, else UTF-8 when it reads
 * as UTF-8, else Windows 1252 (ISO 8859-1 for the five bytes 1252 leaves out). A byte order mark is
 * kept as the text's first character, so writing the text back writes the mark back. Pure
 * functions.
 *
 * <p>Laws ({@code EncodingsLawsTest}): for every charset offered and every text it can hold, {@code
 * decoded(encode(text, eol, charset), charset)} gives the text back with {@code eol} as its line
 * break; {@link #decode} of UTF-8 bytes is the text in UTF-8; {@link #encode} refuses, naming the
 * character and its line, a text the charset cannot hold, and never writes half of it.
 */
public final class Encodings {

  private Encodings() {}

  /** The charset name of UTF-8, which is tried first and in which new files are written. */
  public static final String UTF_8 = "UTF-8";

  /** What a text that is not UTF-8 and has no byte order mark is read as. */
  public static final String FALLBACK = "windows-1252";

  /** What a file that is neither text nor a picture says. */
  public static final String CANNOT_SHOW = "Lotus Studio cannot show this kind of file.";

  /**
   * Pictures with more pixels than this are not shown: decoded, each pixel takes four bytes (200 MB
   * here).
   */
  public static final long MAX_PICTURE_PIXELS = 50_000_000;

  /**
   * A character set a file can be reopened or saved in. Value type.
   *
   * @param charset the Java charset name
   * @param label the name shown: the region, then the charset ({@code Western (Windows 1252)})
   */
  public record Encoding(String charset, String label) {
    public Encoding {
      Objects.requireNonNull(charset, "charset");
      Objects.requireNonNull(label, "label");
    }

    /** The name the status bar shows: the part of the label in brackets ({@code Windows 1252}). */
    public String shortLabel() {
      return label.substring(label.indexOf('(') + 1, label.length() - 1);
    }
  }

  /** The character sets offered, Unicode first, those this Java lacks left out. */
  public static final List<Encoding> ALL =
      Stream.of(
              new Encoding(UTF_8, "Unicode (UTF-8)"),
              new Encoding("UTF-16LE", "Unicode (UTF-16 LE)"),
              new Encoding("UTF-16BE", "Unicode (UTF-16 BE)"),
              new Encoding("windows-1252", "Western (Windows 1252)"),
              new Encoding("ISO-8859-1", "Western (ISO 8859-1)"),
              new Encoding("ISO-8859-15", "Western (ISO 8859-15)"),
              new Encoding("x-MacRoman", "Western (Mac Roman)"),
              new Encoding("windows-1250", "Central European (Windows 1250)"),
              new Encoding("ISO-8859-2", "Central European (ISO 8859-2)"),
              new Encoding("windows-1251", "Cyrillic (Windows 1251)"),
              new Encoding("KOI8-R", "Cyrillic (KOI8-R)"),
              new Encoding("windows-1253", "Greek (Windows 1253)"),
              new Encoding("windows-1254", "Turkish (Windows 1254)"),
              new Encoding("windows-1255", "Hebrew (Windows 1255)"),
              new Encoding("windows-1256", "Arabic (Windows 1256)"),
              new Encoding("windows-1257", "Baltic (Windows 1257)"),
              new Encoding("windows-1258", "Vietnamese (Windows 1258)"),
              new Encoding("x-windows-874", "Thai (Windows 874)"),
              new Encoding("Shift_JIS", "Japanese (Shift JIS)"),
              new Encoding("EUC-JP", "Japanese (EUC-JP)"),
              new Encoding("GB18030", "Simplified Chinese (GB 18030)"),
              new Encoding("GBK", "Simplified Chinese (GBK)"),
              new Encoding("Big5", "Traditional Chinese (Big5)"),
              new Encoding("EUC-KR", "Korean (EUC-KR)"))
          .filter(e -> Charset.isSupported(e.charset()))
          .toList();

  /** How the status bar names {@code charset}: {@code UTF-8}, {@code Windows 1252}. */
  public static String shortLabel(String charset) {
    return ALL.stream()
        .filter(e -> e.charset().equalsIgnoreCase(charset))
        .findFirst()
        .map(Encoding::shortLabel)
        .orElse(charset);
  }

  /** The encodings whose label or charset holds {@code query}, ignoring case, in their order. */
  public static List<Encoding> matching(String query) {
    var q = query.strip().toLowerCase(Locale.ROOT);
    return ALL.stream()
        .filter(e ->
            e.label().toLowerCase(Locale.ROOT).contains(q)
                || e.charset().toLowerCase(Locale.ROOT).contains(q))
        .toList();
  }

  /**
   * What {@code bytes} hold: a picture its header names, text in the charset they read in (UTF-16
   * by its mark, else UTF-8, else {@link #FALLBACK}), or {@link Contents.Unreadable}: a text in a
   * one-byte charset holding a NUL is binary, and so is a picture with more than {@link
   * #MAX_PICTURE_PIXELS}.
   */
  public static Contents decode(byte[] bytes) {
    var picture = Image.of(bytes);
    if (picture.isPresent()) {
      var i = picture.get();
      return (long) i.width() * i.height() > MAX_PICTURE_PIXELS
          ? new Contents.Unreadable(
              "This "
                  + i.format().label()
                  + " picture is "
                  + i.width()
                  + " × "
                  + i.height()
                  + " pixels, more than the "
                  + MAX_PICTURE_PIXELS / 1_000_000
                  + " million Lotus Studio shows.")
          : new Contents.Picture(i, bytes.length);
    }
    if (bytes.length >= 2 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xfe) {
      return decoded(bytes, "UTF-16LE");
    }
    if (bytes.length >= 2 && (bytes[0] & 0xff) == 0xfe && (bytes[1] & 0xff) == 0xff) {
      return decoded(bytes, "UTF-16BE");
    }
    var utf8 = decoded(bytes, UTF_8);
    if (utf8 instanceof Contents.Text || binary(bytes)) {
      return utf8;
    }
    var fallback = decoded(bytes, FALLBACK);
    return fallback instanceof Contents.Text ? fallback : decoded(bytes, "ISO-8859-1");
  }

  /**
   * The text of {@code bytes} in {@code charset}, its line breaks made {@code \n} and the one it
   * used first kept ({@code \r\n}, else {@code \r}, else {@code \n}); {@link Contents.Unreadable}
   * when they are not text in it or hold a NUL.
   */
  public static Contents decoded(byte[] bytes, String charset) {
    String text;
    try {
      text =
          Charset.forName(charset)
              .newDecoder()
              .onMalformedInput(CodingErrorAction.REPORT)
              .onUnmappableCharacter(CodingErrorAction.REPORT)
              .decode(ByteBuffer.wrap(bytes))
              .toString();
    } catch (CharacterCodingException | IllegalArgumentException e) {
      return new Contents.Unreadable(CANNOT_SHOW);
    }
    if (text.indexOf('\0') >= 0) {
      return new Contents.Unreadable(CANNOT_SHOW);
    }
    var eol = text.contains("\r\n") ? "\r\n" : text.indexOf('\r') >= 0 ? "\r" : "\n";
    var lines = text.indexOf('\r') < 0 ? text : text.replace("\r\n", "\n").replace('\r', '\n');
    return new Contents.Text(Rope.of(lines), eol, charset);
  }

  /**
   * {@code text} in {@code charset}, each {@code \n} written as {@code eol}; an error naming the
   * first character the charset has no place for and its line, or a charset Java does not know.
   */
  public static Result<byte[]> encode(CharSequence text, String eol, String charset) {
    CharsetEncoder encoder;
    try {
      encoder =
          Charset.forName(charset)
              .newEncoder()
              .onMalformedInput(CodingErrorAction.REPORT)
              .onUnmappableCharacter(CodingErrorAction.REPORT);
    } catch (IllegalArgumentException e) {
      return Result.err("Java does not know the character set " + charset);
    }
    var s = text.toString();
    if (!encoder.canEncode(s)) {
      return Result.err(missing(s, encoder, charset));
    }
    var out = eol.equals("\n") ? s : s.replace("\n", eol);
    try {
      var buffer = encoder.reset().encode(CharBuffer.wrap(out));
      var bytes = new byte[buffer.remaining()];
      buffer.get(bytes);
      return Result.ok(bytes);
    } catch (CharacterCodingException e) {
      return Result.err(missing(s, encoder, charset));
    }
  }

  private static String missing(String s, CharsetEncoder encoder, String charset) {
    int line = 1;
    for (int k = 0; k < s.length(); ) {
      int c = s.codePointAt(k);
      var one = new String(Character.toChars(c));
      if (!encoder.canEncode(one)) {
        return shortLabel(charset)
            + " has no place for “"
            + one
            + "” (U+"
            + String.format(Locale.ROOT, "%04X", c)
            + ") on line "
            + line;
      }
      if (c == '\n') {
        line++;
      }
      k += Character.charCount(c);
    }
    return shortLabel(charset) + " cannot hold this text";
  }

  private static boolean binary(byte[] bytes) {
    for (int i = 0; i < Math.min(bytes.length, 8192); i++) {
      if (bytes[i] == 0) {
        return true;
      }
    }
    return false;
  }
}
