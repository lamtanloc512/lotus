package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.GrantTrust;
import lotus.studio.infrastructure.StudioHome;

/**
 * Performs {@link GrantTrust}: the texts trusted in the app's {@code trusted.json}, written whole
 * and atomically.
 *
 * <p>Engine (OOP shell): runs on the command's thread.
 */
@Singleton
public final class TrustGranter implements Performer<GrantTrust> {

  private final StudioHome home;

  @Inject
  public TrustGranter(StudioHome home) {
    this.home = home;
  }

  @Override
  public Class<GrantTrust> performs() {
    return GrantTrust.class;
  }

  @Override
  public Boolean perform(GrantTrust request) throws IOException {
    TrustFile.grant(home.root(), request.sources());
    return true;
  }
}
