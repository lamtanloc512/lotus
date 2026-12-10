package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.Optional;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.AskSignature;
import lotus.studio.domain.lsp.Lsp;

/**
 * Performs {@link AskSignature}: the file's server's signature help; nothing for a file no server
 * serves.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class SignatureAsker implements Performer<AskSignature> {

  private final LanguagePort port;

  @Inject
  public SignatureAsker(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<AskSignature> performs() {
    return AskSignature.class;
  }

  @Override
  public Optional<Lsp.Signature> perform(AskSignature r) throws Exception {
    return port.language(r.file()).isEmpty() ? Optional.empty() : port.signature(r.file(), r.at());
  }
}
