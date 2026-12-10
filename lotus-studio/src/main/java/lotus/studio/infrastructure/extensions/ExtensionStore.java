package lotus.studio.infrastructure.extensions;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import lotus.api.Result;
import lotus.studio.domain.extensions.ExtensionIndex;
import lotus.studio.domain.extensions.ExtensionManifest;
import lotus.studio.domain.extensions.Installed;
import lotus.studio.infrastructure.StudioHome;

/**
 * The installed extensions, kept in a folder ({@link StudioHome#extensions()}): one folder per
 * extension, named {@code id-version}, and {@link ExtensionIndex#FILE} beside them. An install
 * unpacks into a fresh staging folder, reads and checks the manifest there (every theme it names a
 * plain file inside it), then moves the folder into place and writes the index, so a failed install
 * leaves what was there. One change at a time.
 *
 * <p>Engine (OOP shell): reads and writes the disk.
 */
@Singleton
public class ExtensionStore {

  /** A theme file offered by an installed extension that is on. */
  public record Theme(String extension, String label, Path file) {}

  private final Path root;
  private final Object lock = new Object();

  @Inject
  public ExtensionStore(StudioHome home) {
    this(home.extensions());
  }

  ExtensionStore(Path root) {
    this.root = root.toAbsolutePath().normalize();
  }

  /** The installed extensions that can be read, in id order. */
  public List<Installed> list() throws IOException {
    synchronized (lock) {
      var out = new ArrayList<Installed>();
      for (var e : index().entries()) {
        if (manifest(root.resolve(e.folder())) instanceof Result.Ok<ExtensionManifest>(var m)) {
          out.add(new Installed(e, m));
        }
      }
      return List.copyOf(out);
    }
  }

  /** The colour themes of the extensions that are on, in id order, then the manifest's. */
  public List<Theme> themes() throws IOException {
    var out = new ArrayList<Theme>();
    for (var i : list()) {
      if (!i.entry().enabled()) {
        continue;
      }
      var folder = root.resolve(i.entry().folder());
      for (var t : i.manifest().themes()) {
        out.add(new Theme(i.manifest().name(), t.label(), folder.resolve(t.path())));
      }
    }
    return List.copyOf(out);
  }

  /**
   * Installs the extension at {@code source}: a {@code .vsix}, a {@code .lotusext} (a zip of the
   * extension's folder) or a folder. One of the same id is replaced, and the new one is on.
   *
   * @throws IOException when the source cannot be read, is not an extension (the message says why)
   *     or cannot be kept
   */
  public Installed install(Path source, ExtensionIndex.Source from) throws IOException {
    synchronized (lock) {
      var staging = root.resolve(".staging").resolve(UUID.randomUUID().toString());
      try {
        var unpacked = unpack(source, staging.resolve("unpacked"));
        var manifest =
            switch (manifest(unpacked)) {
              case Result.Ok<ExtensionManifest>(var m) -> m;
              case Result.Err<ExtensionManifest>(var why) -> throw new IOException(why);
            };
        for (var t : manifest.themes()) {
          var file = unpacked.resolve(t.path()).normalize();
          if (!file.startsWith(unpacked) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException(
                "theme \""
                    + t.label()
                    + "\" names a file the extension does not have: "
                    + t.path());
          }
        }
        var folder = ExtensionIndex.folderOf(manifest.id(), manifest.version());
        var target = root.resolve(folder);
        var before = index();
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
          Files.move(target, staging.resolve("replaced"), StandardCopyOption.ATOMIC_MOVE);
        }
        Files.move(unpacked, target, StandardCopyOption.ATOMIC_MOVE);
        var entry = new ExtensionIndex.Entry(manifest.id(), manifest.version(), folder, true, from);
        write(before.with(entry));
        before
            .get(manifest.id())
            .filter(old -> !old.folder().equals(folder))
            .ifPresent(old -> delete(root.resolve(old.folder())));
        return new Installed(entry, manifest);
      } finally {
        delete(staging);
      }
    }
  }

  /** Removes the extension {@code id} and its folder; nothing when it is not installed. */
  public void uninstall(String id) throws IOException {
    synchronized (lock) {
      var before = index();
      var entry = before.get(id);
      if (entry.isEmpty()) {
        return;
      }
      write(before.without(id));
      delete(root.resolve(entry.get().folder()));
    }
  }

  /** The manifest of the extension in {@code folder}: Lotus's when it has one, else VS Code's. */
  static Result<ExtensionManifest> manifest(Path folder) {
    for (var format : List.of(ExtensionManifest.Format.LOTUS, ExtensionManifest.Format.VSCODE)) {
      var file = folder.resolve(format.file);
      if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
        try {
          if (Files.size(file) > ExtensionManifest.LIMIT) {
            return Result.err(format.file + " is too large");
          }
          return ExtensionManifest.read(format, Files.readString(file));
        } catch (IOException e) {
          return Result.err("cannot read " + format.file + ": " + e.getMessage());
        }
      }
    }
    return Result.err(
        "no "
            + ExtensionManifest.Format.LOTUS.file
            + " or "
            + ExtensionManifest.Format.VSCODE.file);
  }

  private ExtensionIndex index() throws IOException {
    var file = root.resolve(ExtensionIndex.FILE);
    return Files.isRegularFile(file)
        ? ExtensionIndex.parse(Files.readString(file))
        : ExtensionIndex.EMPTY;
  }

  private void write(ExtensionIndex index) throws IOException {
    Files.createDirectories(root);
    var tmp = root.resolve(ExtensionIndex.FILE + "." + UUID.randomUUID() + ".tmp");
    Files.writeString(tmp, index.render());
    Files.move(
        tmp,
        root.resolve(ExtensionIndex.FILE),
        StandardCopyOption.ATOMIC_MOVE,
        StandardCopyOption.REPLACE_EXISTING);
  }

  /**
   * The extension's folder after unpacking {@code source} below {@code into}: a {@code .vsix}'s
   * {@code extension} folder, a package's root or its one top folder, or a copy of a folder.
   */
  private static Path unpack(Path source, Path into) throws IOException {
    Files.createDirectories(into);
    var name =
        source.getFileName() == null
            ? ""
            : source.getFileName().toString().toLowerCase(Locale.ROOT);
    if (Files.isDirectory(source)) {
      var copy = into.resolve("folder");
      copyTree(source.toRealPath(), copy);
      return copy;
    }
    if (!name.endsWith(".vsix") && !name.endsWith(".lotusext") && !name.endsWith(".zip")) {
      throw new IOException(
          source.getFileName() + " is not a .vsix or .lotusext package or a folder");
    }
    var out = into.resolve("zip");
    Unzip.extract(source, out, Unzip.EXTENSION);
    if (name.endsWith(".vsix")) {
      var extension = out.resolve("extension");
      if (!Files.isDirectory(extension, LinkOption.NOFOLLOW_LINKS)) {
        throw new IOException(
            source.getFileName() + " has no extension folder: not a VS Code package");
      }
      return extension;
    }
    if (manifest(out) instanceof Result.Ok<ExtensionManifest>) {
      return out;
    }
    try (var top = Files.list(out)) {
      var dirs = top.filter(p -> Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)).toList();
      return dirs.size() == 1 ? dirs.getFirst() : out;
    }
  }

  private static void copyTree(Path from, Path to) throws IOException {
    long bytes = Unzip.EXTENSION.bytes();
    int entries = Unzip.EXTENSION.entries();
    try (var walk = Files.walk(from)) {
      for (var p : walk.toList()) {
        if (Files.isSymbolicLink(p)) {
          continue;
        }
        var target = to.resolve(from.relativize(p).toString());
        if (--entries < 0) {
          throw new IOException("the folder holds too many files to be an extension");
        }
        if (Files.isDirectory(p)) {
          Files.createDirectories(target);
        } else {
          bytes -= Files.size(p);
          if (bytes < 0) {
            throw new IOException("the folder is too large to be an extension");
          }
          Files.createDirectories(target.getParent());
          Files.copy(p, target);
        }
      }
    }
  }

  private static void delete(Path p) {
    if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) {
      return;
    }
    try (var walk = Files.walk(p)) {
      for (var f : walk.sorted(Comparator.reverseOrder()).toList()) {
        Files.deleteIfExists(f);
      }
    } catch (IOException e) {
      System.err.println("lotus-studio: could not remove " + p + ": " + e.getMessage());
    }
  }
}
