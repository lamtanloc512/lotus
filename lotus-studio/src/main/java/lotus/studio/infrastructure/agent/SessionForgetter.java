package lotus.studio.infrastructure.agent;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.agent.DeleteSession;

/**
 * Forgets a closed session: its file through the {@link SessionStore}, and what the engine still
 * remembers of its conversation, so an id given again does not carry the old one on. Performs
 * {@link DeleteSession}.
 *
 * <p>Engine (OOP shell): writes the disk; holds nothing of its own.
 */
@Singleton
public final class SessionForgetter implements Performer<DeleteSession> {

  private final SessionStore store;
  private final AgentPort port;

  @Inject
  public SessionForgetter(SessionStore store, AgentPort port) {
    this.store = store;
    this.port = port;
  }

  @Override
  public Class<DeleteSession> performs() {
    return DeleteSession.class;
  }

  @Override
  public Boolean perform(DeleteSession request) throws IOException {
    store.forget(request.root(), request.id());
    request.root().ifPresent(root -> port.forget(root, request.id()));
    return true;
  }
}
