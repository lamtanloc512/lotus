package lotus.studio.infrastructure.ai;

import jakarta.inject.Singleton;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import lotus.agent.scope.AgentSettings;
import lotus.studio.application.Performer;
import lotus.studio.application.ai.OfferedModels;
import lotus.studio.infrastructure.agent.AgentPort;

/**
 * Performs {@link OfferedModels}: asks the provider how it stands and keeps the models it listed
 * for {@link #KEPT}, a list that was empty never kept, so a sign-in shows at the next open.
 *
 * <p>Engine (OOP shell): runs off the UI thread; its memory is guarded by its own lock.
 */
@Singleton
public final class ModelLister implements Performer<OfferedModels> {

  /** How long a provider's list is answered without asking again. */
  static final Duration KEPT = Duration.ofMinutes(5);

  private record Listed(List<String> models, long at) {}

  private final AgentPort port;
  private final Map<AgentSettings.Provider, Listed> kept =
      new EnumMap<>(AgentSettings.Provider.class);

  public ModelLister(AgentPort port) {
    this.port = port;
  }

  @Override
  public Class<OfferedModels> performs() {
    return OfferedModels.class;
  }

  @Override
  public List<String> perform(OfferedModels request) {
    var p = request.provider();
    long now = System.nanoTime();
    synchronized (kept) {
      var k = kept.get(p);
      if (k != null && now - k.at() < KEPT.toNanos()) {
        return k.models();
      }
    }
    var models = port.access(p).models();
    if (!models.isEmpty()) {
      synchronized (kept) {
        kept.put(p, new Listed(models, now));
      }
    }
    return models;
  }
}
