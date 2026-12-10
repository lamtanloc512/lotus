package lotus.studio.infrastructure.workspace;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lotus.studio.application.Performer;
import lotus.studio.application.workspace.KeepWorkspace;
import lotus.studio.application.workspace.RememberWorkspace;

/**
 * Hands the newest window and unsaved files to the {@link WorkspaceStore}, which writes them if the
 * app ends without quitting. Performs {@link RememberWorkspace}.
 *
 * <p>Engine (OOP shell): touches no disk; holds nothing of its own.
 */
@Singleton
public final class WorkspaceRememberer implements Performer<RememberWorkspace> {

  private final WorkspaceStore store;

  @Inject
  public WorkspaceRememberer(WorkspaceStore store) {
    this.store = store;
  }

  @Override
  public Class<RememberWorkspace> performs() {
    return RememberWorkspace.class;
  }

  @Override
  public Boolean perform(RememberWorkspace request) {
    store.remember(new KeepWorkspace(request.root(), request.snapshot(), request.unsaved()));
    return true;
  }
}
