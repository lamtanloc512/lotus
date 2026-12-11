package lotus.studio.infrastructure.lsp;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Where a library's source lives on disk, as pure functions: a server may answer a definition with
 * a place that is not a file of the project (a class in the JDK or in a jar, named {@code
 * jdt://contents/java.base/java.lang/String.class?=...}, a crate in {@code ~/.cargo}, a package in
 * {@code node_modules}). Lotuspad keeps every tab on a {@link Path}, so such a place is read once
 * and kept as a copy under {@code ~/.lotuspad/sources}:
 *
 * <pre>{@code <sources>/<server>/<container>/<hash>/<name>}</pre>
 *
 * where {@code container} is the module, jar or folder the source came from ({@code java.base}),
 * {@code hash} is the first 16 hex digits of the SHA-256 of the place's URI (the same URI always
 * gives the same path, a different one another) and {@code name} is the file's name ({@code
 * String.java}). Everything in the path comes from the URI through {@link #safe}, so no URI can
 * name a place outside {@code <sources>}.
 *
 * <p>A file below {@code .lotuspad/sources} is a library file: the tab is read-only, and the
 * servers are asked about the original URI, which the engine keeps beside the copy. Values and
 * functions only (FP); the files are written by {@link LibraryStore}.
 */
public final class Library {

  private Library() {}

  /** The file next to a copy that holds the URI it was made from. */
  public static final String ORIGIN = ".uri";

  private static final Set<String> HOME_FOLDERS = Set.of(".lotus-studio", ".lotuspad");
  private static final String SOURCES = "sources";
  private static final int NAME_LIMIT = 80;
  private static final int HASH_DIGITS = 16;

  /** Where the copies live, in the app's folder {@code app} ({@code ~/.lotus-studio}). */
  static Path folder(Path app) {
    return app.resolve(SOURCES);
  }

  /**
   * Whether {@code uri} is not a file of this machine's disk: only a server can say what is in it.
   */
  static boolean foreign(String uri) {
    return !uri.regionMatches(true, 0, "file:", 0, 5);
  }

  /**
   * What a server is told a copy made from {@code original} is: the original when the server can
   * read it (a file, or a place of a server that shows such places, jdtls's {@code jdt://}); else
   * nothing, and the copy goes as a file of its own, since a place one server named means nothing
   * to another (a {@code jdt://} copy asked of java-analyzer).
   */
  static Optional<String> askedAs(String original, boolean readsPlaces) {
    return readsPlaces || !foreign(original) ? Optional.of(original) : Optional.empty();
  }

  /**
   * The folder that holds the copy of the place {@code uri} of {@code server}'s language: {@code
   * <sources>/<server>/<container>/<hash>}.
   */
  static Path folderOf(Path sources, String server, String uri) {
    return sources.resolve(safe(server)).resolve(safe(container(uri))).resolve(hash(uri));
  }

  /** The path of the copy of the place {@code uri} for {@code server}'s language. */
  static Path pathOf(Path sources, String server, String uri) {
    return folderOf(sources, server, uri).resolve(safe(name(uri)));
  }

  /** Whether {@code file} is a copy made by {@link #pathOf}: below {@code .lotuspad/sources}. */
  public static boolean holds(Path file) {
    return sourcesIndex(file) >= 0;
  }

  /**
   * What a tab shows of where a library file came from: {@code String.java — java.base}; the file's
   * name alone when it is not a library file.
   */
  public static String label(Path file) {
    var name = file.getFileName().toString();
    return container(file).map(c -> name + " \u2014 " + c).orElse(name);
  }

  /**
   * The module, jar or folder a library file came from ({@code java.base}), when {@code file} is
   * one.
   */
  static Optional<String> container(Path file) {
    int at = sourcesIndex(file);
    // sources / server / container / hash / name
    return at >= 0 && file.getNameCount() == at + 5
        ? Optional.of(file.getName(at + 2).toString())
        : Optional.empty();
  }

  private static int sourcesIndex(Path file) {
    for (int i = 0; i + 1 < file.getNameCount(); i++) {
      if (HOME_FOLDERS.contains(file.getName(i).toString())
          && file.getName(i + 1).toString().equals(SOURCES)) {
        return i + 1;
      }
    }
    return -1;
  }

  /**
   * The first 16 hex digits of the SHA-256 of {@code uri}: stable, and different for different
   * URIs.
   */
  static String hash(String uri) {
    try {
      var digest =
          MessageDigest.getInstance("SHA-256").digest(uri.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest).substring(0, HASH_DIGITS);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("every Java has SHA-256", e);
    }
  }

  /**
   * The file's name in a URI, decoded; a compiled class a server gives ({@code String.class}) is
   * shown by its source ({@code String.java}), and an entry of a jar ({@code jar:}) keeps its name.
   * Taken by hand, not with {@link URI}, which refuses what a server's address may hold (backticks,
   * spaces).
   */
  static String name(String uri) {
    var parts = segments(uri);
    var last = parts.isEmpty() ? "" : parts.getLast();
    return last.endsWith(".class") && !uri.regionMatches(true, 0, "jar:", 0, 4)
        ? last.substring(0, last.length() - ".class".length()) + ".java"
        : last;
  }

  /**
   * Where a URI's file came from: for {@code jdt://contents/<container>/<package>/<File>.class},
   * the container (the module or the jar); for a file, the folder it is in; else the scheme.
   */
  static String container(String uri) {
    int bang = uri.indexOf("!/");
    if (uri.regionMatches(true, 0, "jar:", 0, 4) && bang > 0) {
      var archive = uri.substring(0, bang);
      return archive.substring(archive.lastIndexOf('/') + 1);
    }
    var parts = segments(uri);
    if (uri.regionMatches(true, 0, "file:", 0, 5)) {
      return parts.size() >= 2 ? parts.get(parts.size() - 2) : "files";
    }
    return parts.size() >= 2 ? parts.getFirst() : scheme(uri);
  }

  private static String scheme(String uri) {
    int colon = uri.indexOf(':');
    return colon > 0 ? uri.substring(0, colon) : "library";
  }

  /**
   * The decoded path segments of {@code uri}, without its scheme, authority, query and fragment;
   * blank ones left out.
   */
  private static List<String> segments(String uri) {
    var rest = uri;
    int colon = rest.indexOf(':');
    if (colon > 0) {
      rest = rest.substring(colon + 1);
    }
    int cut = firstOf(rest, '?', '#');
    if (cut >= 0) {
      rest = rest.substring(0, cut);
    }
    boolean authority = rest.startsWith("//");
    if (authority) {
      int slash = rest.indexOf('/', 2);
      rest = slash < 0 ? "" : rest.substring(slash);
    }
    var out = new ArrayList<String>();
    for (var part : rest.split("/")) {
      var decoded = decode(part);
      if (!decoded.isBlank()) {
        out.add(decoded);
      }
    }
    return out;
  }

  private static int firstOf(String s, char a, char b) {
    int i = s.indexOf(a);
    int j = s.indexOf(b);
    return i < 0 ? j : j < 0 ? i : Math.min(i, j);
  }

  /**
   * {@code s} with each {@code %XX} turned into its byte, as UTF-8; an escape that is not one stays
   * as written.
   */
  static String decode(String s) {
    if (s.indexOf('%') < 0) {
      return s;
    }
    var bytes = new ByteArrayOutputStream();
    for (int i = 0; i < s.length(); ) {
      int cp = s.codePointAt(i);
      if (cp == '%'
          && i + 2 < s.length()
          && hex(s.charAt(i + 1)) >= 0
          && hex(s.charAt(i + 2)) >= 0) {
        bytes.write(hex(s.charAt(i + 1)) * 16 + hex(s.charAt(i + 2)));
        i += 3;
      } else {
        bytes.writeBytes(new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8));
        i += Character.charCount(cp);
      }
    }
    return bytes.toString(StandardCharsets.UTF_8);
  }

  private static int hex(char c) {
    return "0123456789abcdef".indexOf(Character.toLowerCase(c));
  }

  /**
   * {@code part} as one safe name for a file or folder: letters, digits, {@code . _ + -} stay,
   * everything else (a path separator, a colon, a control character) becomes {@code _}; never
   * empty, never starting with a dot (so never {@code ..}, and never the name {@link #ORIGIN}), at
   * most 80 characters, keeping the end (the extension).
   */
  static String safe(String part) {
    var out = new StringBuilder();
    part.codePoints()
        .forEach(cp -> {
          boolean ok =
              cp < 128
                  ? Character.isLetterOrDigit(cp)
                      || cp == '.'
                      || cp == '_'
                      || cp == '+'
                      || cp == '-'
                  : Character.isLetterOrDigit(cp);
          out.append(ok ? new String(Character.toChars(cp)) : "_");
        });
    var s = out.toString();
    if (s.length() > NAME_LIMIT) {
      s = s.substring(s.length() - NAME_LIMIT);
    }
    while (s.startsWith(".")) {
      s = s.substring(1);
    }
    return s.isEmpty() ? "source" : s;
  }
}
