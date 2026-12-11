package lotus.studio.application.ai;

import java.util.Objects;
import lotus.agent.scope.AgentSettings;
import lotus.studio.application.Request;
import lotus.studio.domain.ai.Access;

/**
 * Asking how {@code provider} stands on this machine: its program, its account, its key. Value
 * type.
 */
public record CheckAccess(AgentSettings.Provider provider) implements Request<Access> {

  public CheckAccess {
    Objects.requireNonNull(provider, "provider");
  }
}
