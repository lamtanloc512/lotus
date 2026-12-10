package lotus.studio.infrastructure.workspace;

import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.Shutdown;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import lotus.api.Result;
import lotus.studio.application.workspace.KeepWorkspace;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.Untitled;
import lotus.studio.domain.encoding.Encodings;
import lotus.studio.domain.workspace.Found;
import lotus.studio.domain.workspace.Snapshot;
import lotus.studio.domain.workspace.Unsaved;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.infrastructure.editor.TextFiles;

/**
 * Where the windows and the unsaved files are kept, one file each per folder, named by a hash of
 * the folder's path: {@code workspaces/<hash>.workspace} and {@code unsaved/<hash>.txt} in Lotus
 * Studio's folder. Each is written whole beside its place and moved in, so a crash never leaves
 * half of one. It also holds the newest window remembered ({@link #remember}) and writes it at the
 * container's {@link Shutdown} if no quit kept one since, so the unsaved files survive the app
 * ending without quitting.
 *
 * <p>Engine (OOP shell): touches the disk; safe from any thread, writes one at a time.
 */
@Singleton
public final class WorkspaceStore {

  private final Path workspaces;
  private final Path unsaved;
  private final AtomicReference<Optional<KeepWorkspace>> remembered =
      new AtomicReference<>(Optional.empty());

  @Inject
  public WorkspaceStore(StudioHome home) {
    this.workspaces = home.workspaces();
    this.unsaved = home.unsaved();
  }

  /** Writes {@code keep}; what was remembered is forgotten, since this is newer. */
  public synchronized void keep(KeepWorkspace keep) throws IOException {
    remembered.set(Optional.empty());
    write(keep);
  }

  /** Holds {@code keep} to write at shutdown, replacing what was held. */
  public void remember(KeepWorkspace keep) {
    remembered.set(Optional.of(keep));
  }

  /** What is held to write at shutdown, if anything. */
  public Optional<KeepWorkspace> remembered() {
    return remembered.get();
  }

  /** Writes what is held, if anything: the container is stopping. */
  void flush(@Observes Shutdown shutdown) throws IOException {
    flush();
  }

  /** Writes what is held, if anything, and forgets it. */
  public synchronized void flush() throws IOException {
    var held = remembered.getAndSet(Optional.empty());
    if (held.isPresent()) {
      write(held.get());
    }
  }

  private void write(KeepWorkspace keep) throws IOException {
    var backup = file(unsaved, keep.root(), ".txt");
    if (keep.unsaved().isEmpty()) {
      Files.deleteIfExists(backup);
    } else {
      atomically(backup, Unsaved.encode(keep.unsaved()));
    }
    var window = file(workspaces, keep.root(), ".workspace");
    if (keep.snapshot().isEmpty()) {
      Files.deleteIfExists(window);
    } else {
      atomically(window, Snapshot.encode(keep.snapshot().get()));
    }
  }

  /** What is kept for {@code root}, with what its files hold now. */
  public Found load(Optional<Path> root, boolean snapshot) throws IOException {
    Optional<Snapshot> window = Optional.empty();
    var files = new HashMap<Path, Contents>();
    var w = file(workspaces, root, ".workspace");
    if (snapshot && Files.isRegularFile(w)) {
      if (Snapshot.decode(Files.readString(w)) instanceof Result.Ok<Snapshot>(var decoded)) {
        var found = decoded.shellsIn(Files::isDirectory);
        window = Optional.of(found);
        for (var t : found.tabs()) {
          read(t.file(), Optional.empty()).ifPresent(c -> files.put(t.file(), c));
        }
      }
    }
    var kept = new ArrayList<Unsaved.KeptOnDisk>();
    var b = file(unsaved, root, ".txt");
    if (Files.isRegularFile(b)) {
      var decoded = Unsaved.decode(Files.readString(b));
      if (decoded instanceof Result.Err<List<Unsaved.Kept>>(var why)) {
        throw new IOException(why);
      }
      for (var k : ((Result.Ok<List<Unsaved.Kept>>) decoded).value()) {
        var charset = Optional.of(k.charset()).filter(c -> !c.equals(Encodings.UTF_8));
        var disk =
            read(k.file(), charset)
                .filter(Contents.Text.class::isInstance)
                .map(Contents.Text.class::cast);
        kept.add(new Unsaved.KeptOnDisk(k, disk));
      }
    }
    return new Found(window, files, kept);
  }

  /** Forgets the unsaved files kept for {@code root}. */
  public synchronized void forget(Optional<Path> root) throws IOException {
    Files.deleteIfExists(file(unsaved, root, ".txt"));
  }

  /** The file kept in {@code folder} for {@code root}. */
  Path file(Path folder, Optional<Path> root, String suffix) {
    var key = root.map(r -> r.toAbsolutePath().normalize().toString()).orElse("");
    try {
      var hash = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
      return folder.resolve(hexOf(hash) + suffix);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String hexOf(byte[] hash) {
    var out = new StringBuilder();
    for (int i = 0; i < 12; i++) {
      out.append(Character.forDigit((hash[i] >> 4) & 0xf, 16))
          .append(Character.forDigit(hash[i] & 0xf, 16));
    }
    return out.toString();
  }

  private static Optional<Contents> read(Path file, Optional<String> charset) {
    if (Untitled.is(file) || !Files.isRegularFile(file)) {
      return Optional.empty();
    }
    try {
      return Optional.of(TextFiles.read(file, charset));
    } catch (IOException e) {
      return Optional.empty();
    }
  }

  private static void atomically(Path file, String text) throws IOException {
    Files.createDirectories(file.getParent());
    var part = file.resolveSibling(file.getFileName() + ".part");
    Files.writeString(part, text);
    Files.move(part, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
  }
}
