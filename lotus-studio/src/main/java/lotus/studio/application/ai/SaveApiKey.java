package lotus.studio.application.ai;

import java.util.Objects;
import lotus.agent.scope.AgentSettings;
import lotus.studio.application.Request;
import lotus.studio.domain.ai.Access;

/**
 * Keeping {@code key} as {@code provider}'s key, readable by the user only; answers how the
 * provider stands then. Value type.
 */
public record SaveApiKey(AgentSettings.Provider provider, String key) implements Request<Access> {

  public SaveApiKey {
    Objects.requireNonNull(provider, "provider");
    Objects.requireNonNull(key, "key");
  }

  /** Never the key itself, so a log or a dump of the request does not show it. */
  @Override
  public String toString() {
    return "SaveApiKey[provider=" + provider + ", key=" + Access.masked(key) + "]";
  }
}
