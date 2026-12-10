package lotus.studio.infrastructure.lsp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import lotus.studio.domain.lsp.Trust;

/**
 * The {@link Trust} record on disk, {@code ~/.lotus-studio/trusted.json}: read whole, and written
 * beside itself then moved into place in one step, so a reader never sees half a file. Called from
 * commands and the language servers' engine, never on the UI thread; writes are one at a time.
 */
public final class TrustFile {

  private TrustFile() {}

  /** The record's file in the app's folder {@code app} ({@code ~/.lotus-studio}). */
  public static Path of(Path app) {
    return app.resolve(Trust.FILE);
  }

  /** What {@code home}'s record trusts; nothing when there is no file or it cannot be read. */
  public static Trust read(Path home) {
    var file = of(home);
    try {
      return Files.isRegularFile(file) ? Trust.parse(Files.readString(file)) : Trust.NONE;
    } catch (IOException | RuntimeException unreadable) {
      return Trust.NONE;
    }
  }

  /**
   * Adds {@code sources} to {@code home}'s record, read again first so no other grant is lost.
   *
   * @return the record as written
   * @throws IOException when the file cannot be written; the record on disk is then as it was
   */
  public static synchronized Trust grant(Path home, Collection<Trust.Source> sources)
      throws IOException {
    var trust = read(home);
    for (var s : sources) {
      trust = trust.grant(s);
    }
    var file = of(home);
    Files.createDirectories(file.getParent());
    var part = file.resolveSibling(file.getFileName() + ".part");
    Files.writeString(part, trust.render() + "\n");
    Files.move(part, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    return trust;
  }
}
