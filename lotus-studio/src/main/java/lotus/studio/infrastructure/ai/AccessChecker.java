package lotus.studio.infrastructure.ai;

import jakarta.inject.Singleton;
import lotus.studio.application.Performer;
import lotus.studio.application.ai.CheckAccess;
import lotus.studio.domain.ai.Access;
import lotus.studio.infrastructure.agent.AgentPort;

/** Asks how a provider stands on this machine: its program, its account, its key. */
@Singleton
public final class AccessChecker implements Performer<CheckAccess> {

  private final AgentPort port;

  public AccessChecker(AgentPort port) {
    this.port = port;
  }

  @Override
  public Class<CheckAccess> performs() {
    return CheckAccess.class;
  }

  @Override
  public Access perform(CheckAccess request) {
    return port.access(request.provider());
  }
}
