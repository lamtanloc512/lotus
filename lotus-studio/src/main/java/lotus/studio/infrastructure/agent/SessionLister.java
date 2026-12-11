package lotus.studio.infrastructure.agent;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.util.List;
import lotus.studio.application.Performer;
import lotus.studio.application.agent.ListSessions;
import lotus.studio.domain.agent.SessionFile;

/**
 * Lists a folder's kept sessions through the {@link SessionStore}. Performs {@link ListSessions}.
 *
 * <p>Engine (OOP shell): reads the disk; holds nothing of its own.
 */
@Singleton
public final class SessionLister implements Performer<ListSessions> {

  private final SessionStore store;

  @Inject
  public SessionLister(SessionStore store) {
    this.store = store;
  }

  @Override
  public Class<ListSessions> performs() {
    return ListSessions.class;
  }

  @Override
  public List<SessionFile> perform(ListSessions request) throws IOException {
    return store.list(request.root());
  }
}
