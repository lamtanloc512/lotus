package lotus.studio.infrastructure.agent;

import jakarta.inject.Singleton;
import lotus.studio.application.Performer;
import lotus.studio.application.agent.ModelReady;

/**
 * Says whether the agent can run right now. Performs {@link ModelReady}.
 *
 * <p>Engine (OOP shell): asks {@link AgentPort}, which reads the settings as they are at this
 * moment.
 */
@Singleton
public final class ReadyPerformer implements Performer<ModelReady> {

  private final AgentPort port;

  public ReadyPerformer(AgentPort port) {
    this.port = port;
  }

  @Override
  public Class<ModelReady> performs() {
    return ModelReady.class;
  }

  @Override
  public Boolean perform(ModelReady request) {
    return port.ready();
  }
}
