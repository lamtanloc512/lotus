package lotus.pad.files;

import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Libraries' archives read as folders (ADR 0100): a jar or a zip opened as a read-only file system
 * when its row in External Libraries is first opened, kept while it is one of the {@link #KEPT}
 * archives used last, and closed when it falls out. A path of an archive closed so comes back as
 * the same entry of the archive opened again ({@link #live}). The pure part names archives and the
 * type an entry holds; the rest is a shell: it blocks, so call it in a command; thread-safe.
 *
 * <p>Laws ({@code ArchivesLawsTest}): {@link #named} goes by the file's name alone, regardless of
 * case; {@link #type} of {@code a/b/C.java} and {@code a/b/C$D.class} is {@code a.b.C}, and nothing
 * for another file or a package's or module's own file.
 */
public final class Archives {

  private Archives() {}

  /** How many archives stay open. */
  static final int KEPT = 32;

  /**
   * Whether {@code path} names an archive a library is kept in: a {@code .jar} or a {@code .zip}.
   */
  public static boolean named(Path path) {
    var name = path.getFileName();
    if (name == null) {
      return false;
    }
    var s = name.toString().toLowerCase(Locale.ROOT);
    return s.length() > 4 && (s.endsWith(".jar") || s.endsWith(".zip"));
  }

  /**
   * The type an entry of a library's archive holds: {@code com.google.gson.Gson} for {@code
   * /com/google/gson/Gson.java} or {@code /com/google/gson/Gson$1.class}. None for any other file,
   * and for {@code package-info} and {@code module-info}.
   */
  public static Optional<String> type(Path entry) {
    var file = entry.getFileName();
    if (file == null) {
      return Optional.empty();
    }
    var name = file.toString();
    int dot = name.lastIndexOf('.');
    if (dot <= 0) {
      return Optional.empty();
    }
    var ext = name.substring(dot);
    if (!ext.equals(".java") && !ext.equals(".class")) {
      return Optional.empty();
    }
    var simple = name.substring(0, dot);
    int inner = simple.indexOf('$');
    if (inner == 0) {
      return Optional.empty();
    }
    if (inner > 0) {
      simple = simple.substring(0, inner);
    }
    if (simple.equals("package-info") || simple.equals("module-info")) {
      return Optional.empty();
    }
    var parts = new ArrayList<String>();
    for (int i = 0; i < entry.getNameCount() - 1; i++) {
      var p = entry.getName(i).toString();
      if (p.equals("META-INF")) {
        return Optional.empty();
      }
      parts.add(p);
    }
    parts.add(simple);
    return Optional.of(String.join(".", parts));
  }

  // ---- the shell -------------------------------------------------------------------------------

  private static final Map<Path, FileSystem> OPEN =
      new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Path, FileSystem> eldest) {
          if (size() <= KEPT) {
            return false;
          }
          close(eldest.getValue());
          return true;
        }
      };

  /**
   * The root of {@code archive} read as a folder, never for writing; opened now unless it is open.
   *
   * @throws IOException if it is not there or is no archive
   */
  public static Path root(Path archive) throws IOException {
    var key = archive.toAbsolutePath().normalize();
    synchronized (OPEN) {
      var fs = OPEN.get(key);
      if (fs == null || !fs.isOpen()) {
        fs = FileSystems.newFileSystem(key, Map.of("accessMode", "readOnly"));
        OPEN.put(key, fs);
      }
      return fs.getRootDirectories().iterator().next();
    }
  }

  /**
   * The folder to list for {@code folder}: an archive's root for an archive on the disk, the same
   * entry of the archive opened again for a path of one that was closed, else {@code folder}.
   */
  public static Path listed(Path folder) throws IOException {
    if (folder.getFileSystem() == FileSystems.getDefault()) {
      return named(folder) && Files.isRegularFile(folder) ? root(folder) : folder;
    }
    return live(folder);
  }

  /**
   * {@code path} itself while its archive is open; else the same entry of that archive opened
   * again. A path of no archive is itself.
   */
  public static Path live(Path path) throws IOException {
    if (path.getFileSystem().isOpen() || path.getFileSystem() == FileSystems.getDefault()) {
      return path;
    }
    var uri = path.toUri().toString();
    int bang = uri.indexOf("!/");
    if (!uri.startsWith("jar:") || bang < 0) {
      return path;
    }
    var archive = Path.of(URI.create(uri.substring("jar:".length(), bang)));
    return root(archive).resolve(path.toString());
  }

  /** The archives open now, the one used last at the end. */
  static List<Path> open() {
    synchronized (OPEN) {
      return List.copyOf(OPEN.keySet());
    }
  }

  private static void close(FileSystem fs) {
    try {
      fs.close();
    } catch (IOException | RuntimeException letGo) {
    }
  }
}
