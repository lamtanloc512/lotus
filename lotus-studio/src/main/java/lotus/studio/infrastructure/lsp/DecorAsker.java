package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.List;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.AskDecor;
import lotus.studio.domain.lsp.Decorations;

/**
 * Performs {@link AskDecor}: the file's inlay hints and semantic tokens, as its server says; none
 * when no server serves it.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class DecorAsker implements Performer<AskDecor> {

  private final LanguagePort port;

  @Inject
  public DecorAsker(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<AskDecor> performs() {
    return AskDecor.class;
  }

  @Override
  public Decorations.Answer perform(AskDecor request) throws Exception {
    var file = request.file();
    if (port.language(file).isEmpty()) {
      return new Decorations.Answer(List.of(), List.of());
    }
    return new Decorations.Answer(
        request.hints() ? port.inlayHints(file, request.span()) : List.of(),
        request.tokens() ? port.semanticTokens(file) : List.of());
  }
}
