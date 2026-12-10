package lotus.studio.infrastructure.workspace;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.workspace.LoadWorkspace;
import lotus.studio.domain.workspace.Found;

/**
 * Reads what was kept for a folder through the {@link WorkspaceStore}. Performs {@link
 * LoadWorkspace}.
 *
 * <p>Engine (OOP shell): reads the disk; holds nothing of its own.
 */
@Singleton
public final class WorkspaceLoader implements Performer<LoadWorkspace> {

  private final WorkspaceStore store;

  @Inject
  public WorkspaceLoader(WorkspaceStore store) {
    this.store = store;
  }

  @Override
  public Class<LoadWorkspace> performs() {
    return LoadWorkspace.class;
  }

  @Override
  public Found perform(LoadWorkspace request) throws IOException {
    return store.load(request.root(), request.snapshot());
  }
}
