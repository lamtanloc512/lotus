package lotus.parity;

import jakarta.annotation.Priority;
import jakarta.enterprise.inject.Alternative;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import lotus.studio.infrastructure.lsp.LanguagePort;

/**
 * Studio without language servers, as {@code PadParity} starts Lotuspad: both apps then see the
 * same machine, whatever servers this one has installed.
 */
@Singleton
class NoLanguages {

  @Produces
  @Alternative
  @Priority(1)
  @Singleton
  LanguagePort none() {
    return LanguagePort.NONE;
  }
}
