package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.List;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.FindPlaces;
import lotus.studio.domain.lsp.Lsp;

/**
 * Performs {@link FindPlaces}: definitions, declarations, implementations, type definitions or
 * references, as the file's server finds them.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class PlaceFinder implements Performer<FindPlaces> {

  private final LanguagePort port;

  @Inject
  public PlaceFinder(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<FindPlaces> performs() {
    return FindPlaces.class;
  }

  @Override
  public List<Lsp.Location> perform(FindPlaces request) throws Exception {
    var file = request.file();
    var at = request.at();
    if (port.language(file).isEmpty()) {
      return List.of();
    }
    return switch (request.goal()) {
      case DEFINITION -> port.definition(file, at);
      case DECLARATION -> port.declaration(file, at);
      case IMPLEMENTATION -> port.implementation(file, at);
      case TYPE_DEFINITION -> port.typeDefinition(file, at);
      case REFERENCES -> port.references(file, at);
    };
  }
}
