package lotus.studio.application.settings;

import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.settings.Settings;

/** Write {@code settings} for the next launch; answers what was written. Value type. */
public record SaveSettings(Settings settings) implements Request<Settings> {
  public SaveSettings {
    Objects.requireNonNull(settings, "settings");
  }
}
