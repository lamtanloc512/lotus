package lotus.studio.infrastructure.extensions;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Comparator;
import lotus.studio.application.Performer;
import lotus.studio.application.extensions.InstallListing;
import lotus.studio.domain.extensions.ExtensionIndex;
import lotus.studio.domain.extensions.Installed;

/**
 * Installs an extension from Open VSX: downloads its package into a fresh temporary folder, checked
 * ({@link OpenVsx}), installs it ({@link ExtensionStore}), and removes the download. Performs
 * {@link InstallListing}.
 *
 * <p>Engine (OOP shell): the network and the disk.
 */
@Singleton
public final class GalleryInstaller implements Performer<InstallListing> {

  private final OpenVsx registry;
  private final ExtensionStore store;

  @Inject
  public GalleryInstaller(OpenVsx registry, ExtensionStore store) {
    this.registry = registry;
    this.store = store;
  }

  @Override
  public Class<InstallListing> performs() {
    return InstallListing.class;
  }

  @Override
  public Installed perform(InstallListing request) throws IOException, InterruptedException {
    var dir = Files.createTempDirectory("lotus-studio-download");
    try {
      return store.install(registry.fetch(request.listing(), dir), ExtensionIndex.Source.OPEN_VSX);
    } finally {
      try (var walk = Files.walk(dir)) {
        for (var f : walk.sorted(Comparator.reverseOrder()).toList()) {
          Files.deleteIfExists(f);
        }
      }
    }
  }
}
