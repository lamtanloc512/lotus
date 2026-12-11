package lotus.studio.domain.agent;

import java.util.List;
import lotus.agent.scope.AgentSettings;

/**
 * How hard a provider's models may think, and the next of them, for Change Effort. Pure.
 *
 * <p>Laws ({@code EffortsLawsTest}): the next effort is always one the provider takes; going on as
 * many times as it takes efforts comes back to where it began.
 */
public final class Efforts {

  private Efforts() {}

  /** The efforts {@code provider}'s models take, lowest first. */
  public static List<AgentSettings.Effort> supported(AgentSettings.Provider provider) {
    return provider == AgentSettings.Provider.OPENAI
        ? List.of(AgentSettings.Effort.LOW, AgentSettings.Effort.MEDIUM, AgentSettings.Effort.HIGH)
        : List.of(
            AgentSettings.Effort.LOW,
            AgentSettings.Effort.MEDIUM,
            AgentSettings.Effort.HIGH,
            AgentSettings.Effort.EXTRA);
  }

  /**
   * The effort after {@code now} among {@code supported}, wrapping round; one the provider does not
   * take goes to the lowest. {@code now} when {@code supported} is empty.
   */
  public static AgentSettings.Effort next(
      AgentSettings.Effort now, List<AgentSettings.Effort> supported) {
    if (supported.isEmpty()) {
      return now;
    }
    int at = supported.indexOf(now);
    return at < 0 ? supported.getFirst() : supported.get((at + 1) % supported.size());
  }
}
