package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.SyncDocs;
import lotus.studio.domain.lsp.DocSync;
import lotus.studio.domain.lsp.MissingServer;

/**
 * Performs {@link SyncDocs}: each update given to the file's server, in order, and for a file
 * opened that no installed server serves, what is missing. An update the port refuses does not stop
 * the others; the first refusal is the answer when nothing was missing.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe and drops an update
 * older than one it already sent.
 */
@Singleton
public final class DocSyncer implements Performer<SyncDocs> {

  private final LanguagePort port;

  @Inject
  public DocSyncer(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<SyncDocs> performs() {
    return SyncDocs.class;
  }

  @Override
  public List<MissingServer> perform(SyncDocs request) throws Exception {
    return tell(request.root(), request.updates());
  }

  /** Gives {@code updates} to their servers; answers what is missing for the files opened. */
  List<MissingServer> tell(Optional<Path> root, List<DocSync> updates) throws Exception {
    var missing = new LinkedHashMap<String, MissingServer>();
    var errors = new ArrayList<Exception>();
    for (var u : updates) {
      var file = u.file();
      if (port.language(file).isEmpty()) {
        if (u instanceof DocSync.Open) {
          port.missing(file)
              .ifPresent(m ->
                  missing.putIfAbsent(
                      m.language(),
                      new MissingServer(
                          m.language(), m.server(), m.install(), m.managed(), m.auto())));
        }
        continue;
      }
      var folder = root.orElseGet(() -> parent(file));
      try {
        switch (u) {
          case DocSync.Open(var f, var text, var seq) -> port.open(folder, f, text.toString(), seq);
          case DocSync.Change(var f, var text, var seq) -> port.change(folder, f, text, seq);
          case DocSync.Save(var f, var seq) -> port.save(f, seq);
          case DocSync.Close(var f, var seq) -> port.close(f, seq);
        }
      } catch (Exception e) {
        errors.add(e);
      }
    }
    if (!errors.isEmpty() && missing.isEmpty()) {
      throw errors.getFirst();
    }
    return List.copyOf(missing.values());
  }

  private static Path parent(Path file) {
    var p = file.toAbsolutePath().getParent();
    return p == null ? file.toAbsolutePath() : p;
  }
}
