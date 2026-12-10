package lotus.studio.infrastructure.extensions;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.extensions.UninstallExtension;

/**
 * Removes an installed extension from {@link ExtensionStore}. Performs {@link UninstallExtension}.
 *
 * <p>Engine (OOP shell): writes the disk.
 */
@Singleton
public final class ExtensionRemover implements Performer<UninstallExtension> {

  private final ExtensionStore store;

  @Inject
  public ExtensionRemover(ExtensionStore store) {
    this.store = store;
  }

  @Override
  public Class<UninstallExtension> performs() {
    return UninstallExtension.class;
  }

  @Override
  public Boolean perform(UninstallExtension request) throws IOException {
    store.uninstall(request.id());
    return true;
  }
}
