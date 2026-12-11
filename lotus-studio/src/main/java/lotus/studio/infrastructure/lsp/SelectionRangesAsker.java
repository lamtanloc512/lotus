package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.List;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.AskSelectionRanges;
import lotus.studio.domain.lsp.Lsp;

/**
 * Performs {@link AskSelectionRanges}: for each place, the ranges around it from the innermost out,
 * in one question to the file's server; none when no server serves it.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class SelectionRangesAsker implements Performer<AskSelectionRanges> {

  private final LanguagePort port;

  @Inject
  public SelectionRangesAsker(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<AskSelectionRanges> performs() {
    return AskSelectionRanges.class;
  }

  @Override
  public List<List<Lsp.Span>> perform(AskSelectionRanges request) throws Exception {
    return port.language(request.file()).isPresent()
        ? port.selectionRanges(request.file(), request.at())
        : List.of();
  }
}
