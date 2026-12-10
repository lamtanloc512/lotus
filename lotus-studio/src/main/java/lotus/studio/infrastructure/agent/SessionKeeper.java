package lotus.studio.infrastructure.agent;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.agent.SaveSession;

/**
 * Writes one session's transcript through the {@link SessionStore}. Performs {@link SaveSession}.
 *
 * <p>Engine (OOP shell): writes the disk; holds nothing of its own.
 */
@Singleton
public final class SessionKeeper implements Performer<SaveSession> {

  private final SessionStore store;

  @Inject
  public SessionKeeper(SessionStore store) {
    this.store = store;
  }

  @Override
  public Class<SaveSession> performs() {
    return SaveSession.class;
  }

  @Override
  public Boolean perform(SaveSession request) throws IOException {
    store.save(request.root(), request.id(), request.session());
    return true;
  }
}
