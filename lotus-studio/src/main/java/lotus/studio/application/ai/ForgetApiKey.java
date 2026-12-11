package lotus.studio.application.ai;

import java.util.Objects;
import lotus.agent.scope.AgentSettings;
import lotus.studio.application.Request;
import lotus.studio.domain.ai.Access;

/**
 * Forgetting the key kept for {@code provider}; answers how the provider stands then. Value type.
 */
public record ForgetApiKey(AgentSettings.Provider provider) implements Request<Access> {

  public ForgetApiKey {
    Objects.requireNonNull(provider, "provider");
  }
}
