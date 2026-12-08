package lotus.pad.files;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * What a Java or Kotlin file declares, read from its head: the kind of its type, so the folder
 * panel and the tabs show a class, an interface, a record, an enum or an annotation as such.
 *
 * <p>{@link #of} is pure: it scans at most {@link #HEAD} characters, skips comments, strings and
 * {@code X.class}, and picks the declaration named as the file, else the first. {@link #read} is
 * the shell's: it reads the heads of files off the UI thread, keeping what it found by path and
 * modification time ({@link #CACHE} entries), so a folder listed again reads only what changed.
 *
 * <p>Laws ({@code JavaKindsLawsTest}): a declaration after any comments, imports and annotations is
 * read as its kind; a declaration inside a comment or a string is never read; the declaration named
 * as the file wins over others; any text gives an answer and never an error.
 */
public final class JavaKinds {

  private JavaKinds() {}

  /** The kind of a type a file declares. */
  public enum Kind {
    CLASS,
    ABSTRACT_CLASS,
    INTERFACE,
    RECORD,
    ENUM,
    ANNOTATION,
    /** A Kotlin {@code object}. */
    OBJECT
  }

  /** The most characters of a file {@link #of} reads. */
  public static final int HEAD = 8_192;

  /** The most files {@link #read} remembers. */
  static final int CACHE = 8_192;

  private record Stamped(long modified, Optional<Kind> kind) {}

  private static final Map<Path, Stamped> SEEN =
      new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Path, Stamped> eldest) {
          return size() > CACHE;
        }
      };

  /** Whether {@code name} is a file whose kind {@link #of} reads: Java or Kotlin. */
  public static boolean reads(String name) {
    var lower = name.toLowerCase(Locale.ROOT);
    return lower.endsWith(".java") || lower.endsWith(".kt");
  }

  /**
   * The kind of the type {@code head}, the start of the file {@code fileName}, declares: the one
   * named as the file, else the first; nothing when it declares none in its first {@link #HEAD}
   * characters or is not a Java or Kotlin file.
   */
  public static Optional<Kind> of(String fileName, CharSequence head) {
    if (!reads(fileName)) {
      return Optional.empty();
    }
    boolean kotlin = fileName.toLowerCase(Locale.ROOT).endsWith(".kt");
    int dot = fileName.lastIndexOf('.');
    var stem = fileName.substring(0, dot);
    var tokens = tokens(head.subSequence(0, Math.min(head.length(), HEAD)));
    Optional<Kind> first = Optional.empty();
    boolean abstracted = false;
    for (int i = 0; i < tokens.size(); i++) {
      var t = tokens.get(i);
      var before = i > 0 ? tokens.get(i - 1) : "";
      var name = i + 1 < tokens.size() ? tokens.get(i + 1) : "";
      Optional<Kind> kind = Optional.empty();
      switch (t) {
        case "abstract" -> abstracted = true;
        case ";", "{", "}", "(", ")", "=" -> abstracted = false;
        case "class" -> {
          if (!before.equals(".") && !before.equals("::")) {
            kind =
                Optional.of(
                    kotlin && before.equals("enum")
                        ? Kind.ENUM
                        : kotlin && before.equals("annotation")
                            ? Kind.ANNOTATION
                            : abstracted ? Kind.ABSTRACT_CLASS : Kind.CLASS);
          }
        }
        case "interface" -> {
          if (!before.equals(".")) {
            kind = Optional.of(!kotlin && before.equals("@") ? Kind.ANNOTATION : Kind.INTERFACE);
          }
        }
        case "enum" -> kind = kotlin ? Optional.empty() : Optional.of(Kind.ENUM);
        case "record" -> kind = kotlin ? Optional.empty() : Optional.of(Kind.RECORD);
        case "object" ->
            kind =
                kotlin && !before.equals("companion") && !before.equals(".")
                    ? Optional.of(Kind.OBJECT)
                    : Optional.empty();
        default -> {}
      }
      if (kind.isPresent() && identifier(name)) {
        if (name.equals(stem)) {
          return kind;
        }
        if (first.isEmpty()) {
          first = kind;
        }
        abstracted = false;
      }
    }
    return first;
  }

  private static boolean identifier(String s) {
    return !s.isEmpty() && Character.isJavaIdentifierStart(s.charAt(0));
  }

  /**
   * The words and the punctuation that matter of {@code text}: identifiers, {@code @}, {@code .},
   * {@code ::} and brackets, without comments, strings and characters.
   */
  static List<String> tokens(CharSequence text) {
    var out = new ArrayList<String>();
    int n = text.length();
    int i = 0;
    while (i < n) {
      char c = text.charAt(i);
      if (c == '/' && i + 1 < n && text.charAt(i + 1) == '/') {
        while (i < n && text.charAt(i) != '\n') {
          i++;
        }
      } else if (c == '/' && i + 1 < n && text.charAt(i + 1) == '*') {
        int end = indexOf(text, "*/", i + 2);
        i = end < 0 ? n : end + 2;
      } else if (c == '"' && i + 2 < n && text.charAt(i + 1) == '"' && text.charAt(i + 2) == '"') {
        int end = indexOf(text, "\"\"\"", i + 3);
        i = end < 0 ? n : end + 3;
      } else if (c == '"' || c == '\'') {
        i++;
        while (i < n && text.charAt(i) != c && text.charAt(i) != '\n') {
          i += text.charAt(i) == '\\' ? 2 : 1;
        }
        i++;
      } else if (Character.isJavaIdentifierStart(c)) {
        int start = i;
        while (i < n && Character.isJavaIdentifierPart(text.charAt(i))) {
          i++;
        }
        out.add(text.subSequence(start, i).toString());
      } else if (c == ':' && i + 1 < n && text.charAt(i + 1) == ':') {
        out.add("::");
        i += 2;
      } else {
        if ("@.;{}()=".indexOf(c) >= 0) {
          out.add(String.valueOf(c));
        }
        i++;
      }
    }
    return out;
  }

  private static int indexOf(CharSequence text, String what, int from) {
    for (int i = from; i + what.length() <= text.length(); i++) {
      boolean match = true;
      for (int j = 0; j < what.length() && match; j++) {
        match = text.charAt(i + j) == what.charAt(j);
      }
      if (match) {
        return i;
      }
    }
    return -1;
  }

  /**
   * The kinds of {@code files} that are Java or Kotlin, read from their heads; a file read before
   * and not changed since is not read again. A file that cannot be read has no kind. Blocking: run
   * it in a command.
   */
  public static Map<Path, Optional<Kind>> read(Collection<Path> files) {
    var out = new HashMap<Path, Optional<Kind>>();
    for (var f : files) {
      var name = f.getFileName() == null ? "" : f.getFileName().toString();
      if (!reads(name)) {
        continue;
      }
      long modified;
      try {
        modified = Files.getLastModifiedTime(f).toMillis();
      } catch (IOException e) {
        out.put(f, Optional.empty());
        continue;
      }
      Stamped seen;
      synchronized (SEEN) {
        seen = SEEN.get(f);
      }
      if (seen != null && seen.modified() == modified) {
        out.put(f, seen.kind());
        continue;
      }
      Optional<Kind> kind;
      try (var in = Files.newInputStream(f)) {
        var head = new String(in.readNBytes(HEAD), StandardCharsets.UTF_8);
        kind = of(name, head);
      } catch (IOException e) {
        kind = Optional.empty();
      }
      synchronized (SEEN) {
        SEEN.put(f, new Stamped(modified, kind));
      }
      out.put(f, kind);
    }
    return out;
  }
}
