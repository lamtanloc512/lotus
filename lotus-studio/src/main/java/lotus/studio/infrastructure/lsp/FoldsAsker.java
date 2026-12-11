package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.List;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.AskFolds;
import lotus.studio.domain.lsp.Lsp;

/**
 * Performs {@link AskFolds}: the lines of the file that fold together, as its server says; none
 * when no server serves it.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class FoldsAsker implements Performer<AskFolds> {

  private final LanguagePort port;

  @Inject
  public FoldsAsker(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<AskFolds> performs() {
    return AskFolds.class;
  }

  @Override
  public List<Lsp.Folding> perform(AskFolds request) throws Exception {
    return port.language(request.file()).isPresent()
        ? port.foldingRanges(request.file())
        : List.of();
  }
}
