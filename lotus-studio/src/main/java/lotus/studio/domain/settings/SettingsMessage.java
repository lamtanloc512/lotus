package lotus.studio.domain.settings;

import java.util.Objects;
import lotus.api.Result;
import lotus.studio.domain.Message;

/** What happens on the Settings page. Value types. */
public sealed interface SettingsMessage extends Message {

  /** Open the page (⌘,). */
  record Show() implements SettingsMessage {}

  /** Close it. */
  record Close() implements SettingsMessage {}

  /** Show {@code section}, the search cleared. */
  record Pick(Setting.Section section) implements SettingsMessage {
    public Pick {
      Objects.requireNonNull(section, "section");
    }
  }

  /** The search is now {@code query}. */
  record Search(String query) implements SettingsMessage {
    public Search {
      Objects.requireNonNull(query, "query");
    }
  }

  /** Set the setting {@code key} to {@code value}; saved at once. */
  record Set(String key, String value) implements SettingsMessage {
    public Set {
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(value, "value");
    }
  }

  /** The settings, written; or why not. */
  record Saved(Result<Settings> settings) implements SettingsMessage {}
}
