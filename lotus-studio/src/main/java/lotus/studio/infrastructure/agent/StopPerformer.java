package lotus.studio.infrastructure.agent;

import jakarta.inject.Singleton;
import lotus.studio.application.Performer;
import lotus.studio.application.agent.StopAgent;

/** Stops a session's run. The run itself reports that it ended, so nothing is said here. */
@Singleton
public final class StopPerformer implements Performer<StopAgent> {

  private final AgentPort port;

  public StopPerformer(AgentPort port) {
    this.port = port;
  }

  @Override
  public Class<StopAgent> performs() {
    return StopAgent.class;
  }

  @Override
  public Object perform(StopAgent request) {
    port.stop(request.session());
    return null;
  }
}
