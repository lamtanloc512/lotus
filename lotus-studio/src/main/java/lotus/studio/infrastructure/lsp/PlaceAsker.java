package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.List;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.AskPlaces;
import lotus.studio.domain.lsp.References;

/**
 * Performs {@link AskPlaces}: asks the file's server for the references or the calls, then reads
 * the files' lines as {@link PlaceLoader} does.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class PlaceAsker implements Performer<AskPlaces> {

  private final LanguagePort port;

  @Inject
  public PlaceAsker(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<AskPlaces> performs() {
    return AskPlaces.class;
  }

  @Override
  public References.Loaded perform(AskPlaces r) throws Exception {
    return PlaceLoader.load(ask(r.query()), r.query(), r.root(), r.open());
  }

  private List<References.Hit> ask(References.Query q) throws Exception {
    if (port.language(q.file()).isEmpty()) {
      return List.of();
    }
    return switch (q.kind()) {
      case REFERENCES -> References.hits(port.references(q.file(), q.at()));
      case INCOMING -> References.calls(port.incomingCalls(q.file(), q.at()));
      case OUTGOING -> References.calls(port.outgoingCalls(q.file(), q.at()));
      case PLACES, PROBLEMS -> List.of();
    };
  }
}
