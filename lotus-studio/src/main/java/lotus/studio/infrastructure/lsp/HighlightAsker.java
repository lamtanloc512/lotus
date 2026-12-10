package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.List;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.AskHighlights;
import lotus.studio.domain.lsp.Lsp;

/**
 * Performs {@link AskHighlights}: the file's server's document highlights; nothing for a file no
 * server serves.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class HighlightAsker implements Performer<AskHighlights> {

  private final LanguagePort port;

  @Inject
  public HighlightAsker(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<AskHighlights> performs() {
    return AskHighlights.class;
  }

  @Override
  public List<Lsp.Span> perform(AskHighlights r) throws Exception {
    return port.language(r.file()).isEmpty() ? List.of() : port.highlights(r.file(), r.at());
  }
}
