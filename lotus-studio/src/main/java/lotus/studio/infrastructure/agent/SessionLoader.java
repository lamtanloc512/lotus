package lotus.studio.infrastructure.agent;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.agent.SavedSession;
import lotus.studio.application.Performer;
import lotus.studio.application.agent.LoadSession;

/**
 * Reads one kept session through the {@link SessionStore}. Performs {@link LoadSession}.
 *
 * <p>Engine (OOP shell): reads the disk; holds nothing of its own.
 */
@Singleton
public final class SessionLoader implements Performer<LoadSession> {

  private final SessionStore store;

  @Inject
  public SessionLoader(SessionStore store) {
    this.store = store;
  }

  @Override
  public Class<LoadSession> performs() {
    return LoadSession.class;
  }

  @Override
  public SavedSession perform(LoadSession request) throws IOException {
    return store.load(request.root(), request.id());
  }
}
