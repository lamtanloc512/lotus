package lotus.studio.infrastructure.workspace;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.workspace.KeepWorkspace;

/**
 * Writes a folder's window and unsaved files through the {@link WorkspaceStore}. Performs {@link
 * KeepWorkspace}.
 *
 * <p>Engine (OOP shell): writes the disk; holds nothing of its own.
 */
@Singleton
public final class WorkspaceKeeper implements Performer<KeepWorkspace> {

  private final WorkspaceStore store;

  @Inject
  public WorkspaceKeeper(WorkspaceStore store) {
    this.store = store;
  }

  @Override
  public Class<KeepWorkspace> performs() {
    return KeepWorkspace.class;
  }

  @Override
  public Boolean perform(KeepWorkspace request) throws IOException {
    store.keep(request);
    return true;
  }
}
