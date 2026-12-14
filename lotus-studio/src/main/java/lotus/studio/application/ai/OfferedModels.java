package lotus.studio.application.ai;

import java.util.List;
import java.util.Objects;
import lotus.agent.scope.AgentSettings;
import lotus.studio.application.Request;

/**
 * The models {@code provider} offers, for the composer's menu: answered from what was asked lately,
 * so the menu fills at once when opened again. Value type.
 */
public record OfferedModels(AgentSettings.Provider provider) implements Request<List<String>> {
  public OfferedModels {
    Objects.requireNonNull(provider, "provider");
  }
}
