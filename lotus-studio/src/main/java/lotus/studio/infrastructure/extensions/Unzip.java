package lotus.studio.infrastructure.extensions;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.zip.ZipFile;

/**
 * Unpacks a zip that is not trusted (a downloaded or chosen extension package) into a folder of its
 * own. Every entry must land inside that folder: a name that is absolute, names a drive, holds a
 * NUL or a backslash, or climbs out with {@code ..} stops the whole unpacking (zip slip). The bytes
 * written and the entries are counted as they are written, not as the archive claims, and capped.
 * Links are never made: every entry is a plain file or folder. Stateless.
 */
final class Unzip {

  private Unzip() {}

  /**
   * The most a package may hold.
   *
   * @param bytes the bytes written, all files together
   * @param entries the files and folders
   */
  record Limits(long bytes, int entries) {}

  /** What an extension package may unpack to at most. */
  static final Limits EXTENSION = new Limits(256L << 20, 20_000);

  /**
   * Unpacks {@code zip} into {@code into}, which must not exist yet.
   *
   * @throws IOException when it cannot be read, an entry would land outside {@code into}, or it is
   *     larger than {@code limits}; what was written stays for the caller to remove
   */
  static void extract(Path zip, Path into, Limits limits) throws IOException {
    Files.createDirectories(into.getParent());
    Files.createDirectory(into);
    var root = into.toRealPath();
    long budget = limits.bytes();
    int entries = 0;
    var buffer = new byte[1 << 16];
    try (var file = new ZipFile(zip.toFile())) {
      var all = file.entries();
      while (all.hasMoreElements()) {
        var entry = all.nextElement();
        if (++entries > limits.entries()) {
          throw new IOException("the package holds more than " + limits.entries() + " files");
        }
        var target = inside(root, entry.getName());
        if (entry.isDirectory()) {
          Files.createDirectories(target);
          continue;
        }
        Files.createDirectories(target.getParent());
        if (!target.getParent().toRealPath().startsWith(root)) {
          throw new IOException("the package's entry " + entry.getName() + " leaves its folder");
        }
        try (var in = file.getInputStream(entry);
            var out =
                Files.newOutputStream(
                    target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
          for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
            budget -= n;
            if (budget < 0) {
              throw new IOException(
                  "the package unpacks to more than " + (limits.bytes() >> 20) + " MB");
            }
            out.write(buffer, 0, n);
          }
        }
      }
    }
  }

  /**
   * Where the entry {@code name} lands below {@code root}.
   *
   * @throws IOException when it would land outside, or the name is not a plain relative path
   */
  static Path inside(Path root, String name) throws IOException {
    if (name.isEmpty()
        || name.indexOf('\0') >= 0
        || name.indexOf('\\') >= 0
        || name.startsWith("/")
        || name.matches("(?s)^[A-Za-z]:.*")) {
      throw new IOException("the package's entry " + name + " is not a path inside it");
    }
    for (var part : name.split("/")) {
      if (part.equals("..")) {
        throw new IOException("the package's entry " + name + " leaves its folder");
      }
    }
    try {
      var target = root.resolve(name).normalize();
      if (!target.startsWith(root) || target.equals(root)) {
        throw new IOException("the package's entry " + name + " leaves its folder");
      }
      if (Files.isSymbolicLink(target)
          || Files.exists(target, LinkOption.NOFOLLOW_LINKS)
              && !Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
        throw new IOException("the package holds " + name + " twice");
      }
      return target;
    } catch (InvalidPathException e) {
      throw new IOException("the package's entry " + name + " is not a path here", e);
    }
  }
}
