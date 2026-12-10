package lotus.studio.infrastructure.extensions;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.util.List;
import lotus.studio.application.Performer;
import lotus.studio.application.extensions.ListExtensions;
import lotus.studio.domain.extensions.Installed;

/**
 * Lists the installed extensions from {@link ExtensionStore}. Performs {@link ListExtensions}.
 *
 * <p>Engine (OOP shell): reads the disk.
 */
@Singleton
public final class ExtensionLister implements Performer<ListExtensions> {

  private final ExtensionStore store;

  @Inject
  public ExtensionLister(ExtensionStore store) {
    this.store = store;
  }

  @Override
  public Class<ListExtensions> performs() {
    return ListExtensions.class;
  }

  @Override
  public List<Installed> perform(ListExtensions request) throws IOException {
    return store.list();
  }
}
