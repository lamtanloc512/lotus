package lotus.studio.infrastructure.workspace;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.workspace.ForgetUnsaved;

/**
 * Forgets a folder's kept unsaved files through the {@link WorkspaceStore}. Performs {@link
 * ForgetUnsaved}.
 *
 * <p>Engine (OOP shell): writes the disk; holds nothing of its own.
 */
@Singleton
public final class UnsavedForgetter implements Performer<ForgetUnsaved> {

  private final WorkspaceStore store;

  @Inject
  public UnsavedForgetter(WorkspaceStore store) {
    this.store = store;
  }

  @Override
  public Class<ForgetUnsaved> performs() {
    return ForgetUnsaved.class;
  }

  @Override
  public Boolean perform(ForgetUnsaved request) throws IOException {
    store.forget(request.root());
    return true;
  }
}
