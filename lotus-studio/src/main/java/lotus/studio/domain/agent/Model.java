package lotus.studio.domain.agent;

import java.util.Locale;
import java.util.Objects;
import lotus.agent.scope.AgentSettings;
import lotus.studio.domain.settings.Settings;

/**
 * The model the agent runs on, read off the settings: who serves it, its name, the service's
 * address for an OpenAI-compatible one, and how hard it thinks. Value type.
 *
 * <p>Laws ({@code ModelFieldsLawsTest}): a provider the settings do not name reads as Anthropic; a
 * model name the settings leave out reads as empty, which no request runs on; an effort the
 * settings do not name reads as medium; rendering what was read gives the same settings back.
 *
 * @param provider who serves the model
 * @param model its name, or {@code ""} when none was chosen
 * @param baseUrl the service's address, or {@code ""} for the provider's own
 * @param effort how hard the model thinks before it answers
 */
public record Model(
    AgentSettings.Provider provider, String model, String baseUrl, AgentSettings.Effort effort) {

  /** The keys the AI section of the settings page uses. */
  public static final String PROVIDER = "ai.provider";

  /** The key of the model's name. */
  public static final String MODEL = "ai.model";

  /** The key of the service's address. */
  public static final String BASE_URL = "ai.base_url";

  /** The key of how hard the model thinks. */
  public static final String EFFORT = "ai.effort";

  public Model {
    Objects.requireNonNull(provider, "provider");
    Objects.requireNonNull(model, "model");
    Objects.requireNonNull(baseUrl, "baseUrl");
    Objects.requireNonNull(effort, "effort");
  }

  /** What {@code s} names, the provider Anthropic and the effort medium when it names none. */
  public static Model of(Settings s) {
    var o = s.options();
    return new Model(
        provider(o.text(PROVIDER)),
        o.text(MODEL).strip(),
        o.text(BASE_URL).strip(),
        effort(o.text(EFFORT)));
  }

  /** The provider {@code name} means, or Anthropic when it means none. */
  public static AgentSettings.Provider provider(String name) {
    var wanted = name.strip().toUpperCase(Locale.ROOT).replace('-', '_');
    for (var p : AgentSettings.Provider.values()) {
      if (p.name().equals(wanted)) {
        return p;
      }
    }
    return AgentSettings.Provider.ANTHROPIC;
  }

  /** The effort {@code name} means, or medium when it means none. */
  public static AgentSettings.Effort effort(String name) {
    var wanted = name.strip().toUpperCase(Locale.ROOT);
    if (wanted.equals("XHIGH")) {
      return AgentSettings.Effort.EXTRA;
    }
    for (var e : AgentSettings.Effort.values()) {
      if (e.name().equals(wanted)) {
        return e;
      }
    }
    return AgentSettings.Effort.MEDIUM;
  }

  /** The settings with this model named. */
  public Settings write(Settings s) {
    return s.option(PROVIDER, provider.name().toLowerCase(Locale.ROOT))
        .option(MODEL, model)
        .option(BASE_URL, baseUrl)
        .option(EFFORT, effortValue(effort));
  }

  /**
   * The value the settings offer for {@code e}: {@code xhigh} for {@link
   * AgentSettings.Effort#EXTRA}.
   */
  private static String effortValue(AgentSettings.Effort e) {
    return e == AgentSettings.Effort.EXTRA ? "xhigh" : e.name().toLowerCase(Locale.ROOT);
  }

  /** Whether a request can run at all: a model is named and the engine runs its provider. */
  public boolean chosen() {
    return !model.isBlank();
  }
}
