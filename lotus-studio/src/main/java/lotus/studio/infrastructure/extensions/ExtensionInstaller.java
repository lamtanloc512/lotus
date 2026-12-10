package lotus.studio.infrastructure.extensions;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.extensions.InstallExtension;
import lotus.studio.domain.extensions.ExtensionIndex;
import lotus.studio.domain.extensions.Installed;

/**
 * Installs a package file or folder the user chose into {@link ExtensionStore}. Performs {@link
 * InstallExtension}.
 *
 * <p>Engine (OOP shell): the disk.
 */
@Singleton
public final class ExtensionInstaller implements Performer<InstallExtension> {

  private final ExtensionStore store;

  @Inject
  public ExtensionInstaller(ExtensionStore store) {
    this.store = store;
  }

  @Override
  public Class<InstallExtension> performs() {
    return InstallExtension.class;
  }

  @Override
  public Installed perform(InstallExtension request) throws IOException {
    return store.install(request.source(), ExtensionIndex.Source.FILE);
  }
}
