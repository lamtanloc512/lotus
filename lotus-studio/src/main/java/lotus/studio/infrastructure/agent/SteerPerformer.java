package lotus.studio.infrastructure.agent;

import jakarta.inject.Singleton;
import lotus.studio.application.Performer;
import lotus.studio.application.agent.SteerAgent;

/**
 * Hands a steer to the running turn: the backend says whether it took it, and the run being
 * reported says when the model read it ({@code AgentEvent.Steered}).
 */
@Singleton
public final class SteerPerformer implements Performer<SteerAgent> {

  private final AgentPort port;

  public SteerPerformer(AgentPort port) {
    this.port = port;
  }

  @Override
  public Class<SteerAgent> performs() {
    return SteerAgent.class;
  }

  @Override
  public Object perform(SteerAgent request) {
    return port.steer(request.root(), request.session(), request.id(), request.text());
  }
}
