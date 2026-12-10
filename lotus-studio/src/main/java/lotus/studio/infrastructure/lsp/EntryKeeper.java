package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Path;
import lotus.studio.application.Performer;
import lotus.studio.application.files.KeepEntry;
import lotus.studio.domain.files.Archives;
import lotus.studio.infrastructure.files.OpenArchives;

/**
 * Performs {@link KeepEntry} (ADR 0100): an entry that names a type ({@link Archives#type}, or
 * {@link Archives#jdkType} in the JDK's sources) opens through the Java server's source of it, a
 * read-only library copy in which hover and definitions work; any other entry of a library's jar,
 * or a type the server does not know, is copied as it is ({@link LanguagePort#keepEntry}).
 *
 * <p>Engine (OOP shell): blocks; the port is thread-safe.
 */
@Singleton
public final class EntryKeeper implements Performer<KeepEntry> {

  private final LanguagePort port;

  @Inject
  public EntryKeeper(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<KeepEntry> performs() {
    return KeepEntry.class;
  }

  @Override
  public Path perform(KeepEntry request) throws Exception {
    var entry = request.entry();
    var type = request.jdk() ? Archives.jdkType(entry) : Archives.type(entry);
    if (type.isPresent()) {
      try {
        var source = port.typeSource(request.root(), type.get());
        if (source.isPresent()) {
          return source.get();
        }
      } catch (InterruptedException e) {
        throw e;
      } catch (Exception e) {
        if (request.jdk()) {
          throw e;
        }
      }
    }
    if (request.jdk()) {
      throw new IOException(
          "the Java server does not know "
              + type.orElse(entry.toString())
              + "; open it again once the server is ready");
    }
    return port.keepEntry(OpenArchives.live(entry));
  }
}
