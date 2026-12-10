package lotus.studio.infrastructure.files;

import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lotus.studio.domain.files.Archives;

/**
 * Libraries' archives opened as folders (ADR 0100): a jar or a zip opened as a read-only file
 * system when its row in External Libraries is first opened, kept while it is one of the {@link
 * #KEPT} archives used last, and closed when it falls out. A path of an archive closed so comes
 * back as the same entry of the archive opened again ({@link #live}).
 *
 * <p>Engine (OOP shell): blocks; thread-safe.
 */
public final class OpenArchives {

  private OpenArchives() {}

  /** How many archives stay open. */
  static final int KEPT = 32;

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
    if (!Archives.holds(folder)) {
      return Archives.named(folder) && Files.isRegularFile(folder) ? root(folder) : folder;
    }
    return live(folder);
  }

  /**
   * {@code path} itself while its archive is open; else the same entry of that archive opened
   * again. A path of no archive is itself.
   */
  public static Path live(Path path) throws IOException {
    if (path.getFileSystem().isOpen() || !Archives.holds(path)) {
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
