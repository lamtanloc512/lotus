package lotus.studio.infrastructure.lsp;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * The JDK's sources as the folder panel shows them, under External Libraries: the {@code
 * lib/src.zip} of the JDK the Java server compiles the project against, read as a file system
 * ({@code <module>/<package path>/<Type>.java}). The pure part reads where that JDK is from a
 * server's {@code jdt://} address, which package a {@code package} or {@code import} line names at
 * a column, and which type a file of the sources is; the shell opens the archive, once per JDK and
 * never for writing.
 *
 * <p>Laws ({@code JdkSourcesLawsTest}): {@link #packageAt} names a prefix of the line's name ending
 * at the segment the column is in, and nothing on a type's segment of an import; {@link #type} of a
 * source's path is its package and name; {@link #home} reads back the folder a {@code jdt://}
 * address was made from.
 */
public final class JdkSources {

  /** {@code /lib/jrt-fs.jar} as jdtls writes it, separators possibly doubled. */
  private static final Pattern LIB_JAR = Pattern.compile("/lib/+jrt-fs\\.jar");

  private JdkSources() {}

  /**
   * The sources of one JDK.
   *
   * @param home the JDK's folder
   * @param zip the root of its {@code lib/src.zip}, a path of the archive's file system
   * @param label how the panel names it: {@code JDK 25.0.4}
   */
  public record Root(Path home, Path zip, String label) {}

  /** What is known of the JDK of the open folder's Java server. */
  public sealed interface Known {
    /** Not asked yet. */
    record Unknown() implements Known {}

    /** Asked; the answer is on its way. */
    record Asking() implements Known {}

    /** Its sources. */
    record Found(Root sources) implements Known {}

    /** The server named no JDK with sources. */
    record None() implements Known {}

    /** The root, when found. */
    default Optional<Root> found() {
      return this instanceof Found(var r) ? Optional.of(r) : Optional.empty();
    }
  }

  public static final Known UNKNOWN = new Known.Unknown();

  private static final Pattern NAMED =
      Pattern.compile(
          "^\\s*(package|import)\\s+(static\\s+)?([A-Za-z_$][\\w$]*(?:\\s*\\.\\s*(?:[A-Za-z_$][\\w$]*|\\*))*)");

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
   * The type a file of the sources holds: {@code java.lang.String} for {@code
   * /java.base/java/lang/String.java}.
   */
  public static Optional<String> type(Path entry) {
    int n = entry.getNameCount();
    if (n < 2) {
      return Optional.empty();
    }
    var name = entry.getFileName().toString();
    if (!name.endsWith(".java")) {
      return Optional.empty();
    }
    var parts = new ArrayList<String>();
    for (int i = 1; i < n - 1; i++) {
      parts.add(entry.getName(i).toString());
    }
    parts.add(name.substring(0, name.length() - ".java".length()));
    return Optional.of(String.join(".", parts));
  }

  /**
   * The JDK folder a {@code jdt://} address of jdtls names in its query ({@code
   * ...?=project/%5C/Users%5C/me%5C/jdk%5C/lib%5C/jrt-fs.jar%60java.base=...}): what comes before
   * its {@code /lib/}. Empty for an address of anything else.
   */
  public static Optional<Path> home(String uri) {
    int q = uri.indexOf("?=");
    if (!uri.startsWith("jdt:") || q < 0) {
      return Optional.empty();
    }
    String query;
    try {
      query =
          URLDecoder.decode(uri.substring(q + 2).replace("+", "%2B"), StandardCharsets.UTF_8)
              .replace('\\', '/');
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
    int slash = query.indexOf('/');
    // the separators around lib may be doubled (a backslash that was beside a slash)
    var lib = LIB_JAR.matcher(query);
    if (slash < 0 || !lib.find(slash + 1)) {
      return Optional.empty();
    }
    var folder = query.substring(slash + 1, lib.start()).replaceAll("/{2,}", "/");
    if (!folder.startsWith("/") && !folder.matches("[A-Za-z]:.*")) {
      return Optional.empty();
    }
    try {
      return Optional.of(Path.of(folder));
    } catch (InvalidPathException e) {
      return Optional.empty();
    }
  }

  /**
   * How the panel names a JDK whose {@code release} file says {@code release}: {@code JDK 25.0.4}.
   */
  static String label(String release) {
    return "JDK " + Jdks.version(release).orElse("");
  }

  /**
   * The folder of the package {@code name} under one of the modules {@code modules} of the sources
   * at {@code zip}, found by {@code exists}: the first module holding it.
   */
  public static Optional<Path> folder(
      Path zip, List<Path> modules, String name, Predicate<Path> exists) {
    for (var module : modules) {
      var folder = module;
      for (var part : name.split("\\.")) {
        folder = folder.resolve(part);
      }
      if (exists.test(folder)) {
        return Optional.of(folder);
      }
    }
    return Optional.empty();
  }

  /** The folders sources live in, a package's path starting right under them. */
  private static final Set<String> SOURCE_ROOTS = Set.of("java", "kotlin", "scala", "groovy");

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

  // ---- the shell: archives opened once
  // ---------------------------------------------------------------

  private static final Map<Path, FileSystem> OPEN = new ConcurrentHashMap<>();

  /**
   * The sources of the JDK at {@code home}, read-only, when it holds {@code lib/src.zip}. Blocks:
   * call in a command.
   */
  public static Optional<Root> open(Path home) throws IOException {
    var zip = home.resolve("lib").resolve("src.zip");
    if (!Files.isRegularFile(zip)) {
      return Optional.empty();
    }
    var release = home.resolve("release");
    var label = label(Files.isRegularFile(release) ? Files.readString(release) : "");
    FileSystem fs;
    try {
      fs =
          OPEN.computeIfAbsent(
              zip.toRealPath(),
              z -> {
                try {
                  return FileSystems.newFileSystem(z, Map.of("accessMode", "readOnly"));
                } catch (IOException e) {
                  throw new UncheckedIOException(e);
                }
              });
    } catch (UncheckedIOException e) {
      throw e.getCause();
    }
    return Optional.of(
        new Root(home, fs.getRootDirectories().iterator().next(), label.isBlank() ? "JDK" : label));
  }

  /**
   * Whether {@code path} is a path of an archive read as a folder (a JDK's sources, a library's
   * jar, {@code files.Archives}), not of the disk.
   */
  public static boolean holds(Path path) {
    return path.getFileSystem() != FileSystems.getDefault();
  }

  /**
   * The folder of the package {@code name} in {@code root}'s sources. Blocks: call in a command.
   */
  public static Optional<Path> folder(Root root, String name) throws IOException {
    List<Path> modules;
    try (var list = Files.list(root.zip())) {
      modules = list.filter(Files::isDirectory).sorted().toList();
    }
    return folder(root.zip(), modules, name, Files::isDirectory);
  }
}
