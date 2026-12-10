package lotus.studio.domain.settings;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Result;
import lotus.studio.domain.Message;

/** What happens on the Settings page. Value types. */
public sealed interface SettingsMessage extends Message {

  /** Open the page (⌘,). */
  record Show() implements SettingsMessage {}

  /** Open the page at {@code section}, the search cleared, or show that section if it is open. */
  record ShowAt(Setting.Section section) implements SettingsMessage {
    public ShowAt {
      Objects.requireNonNull(section, "section");
    }
  }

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

  /**
   * Make code one point larger ({@code 1}), smaller ({@code -1}) or its default size ({@code 0});
   * saved at once.
   */
  record Zoom(int step) implements SettingsMessage {}

  /** The settings, written; or why not. */
  record Saved(Result<Settings> settings) implements SettingsMessage {}

  /** Open the user's {@code settings.json} in an editor, written first when there is none. */
  record EditUser() implements SettingsMessage {}

  /**
   * Open the open folder's {@code .lotuspad/settings.json} in an editor, made first when there is
   * none.
   */
  record EditProject() implements SettingsMessage {}

  /**
   * The settings file of the folder {@code root} holds {@code text} ({@code ""} when there is none,
   * or no folder is open): read as the folder opened, or, when {@code edited}, after it changed on
   * disk.
   */
  record ProjectRead(Optional<Path> root, String text, boolean edited) implements SettingsMessage {
    public ProjectRead {
      Objects.requireNonNull(root, "root");
      Objects.requireNonNull(text, "text");
    }
  }

  /** Open every setting at its default, written out again. */
  record ShowDefaults() implements SettingsMessage {}

  /** A settings file is ready to open, or could not be written. */
  record Ready(Result<Path> file) implements SettingsMessage {}

  /** Ask before every setting goes back to its default. */
  record AskReset() implements SettingsMessage {}

  /** The answer to "Reset all settings?": {@code reset} or not. */
  record Reset(boolean reset) implements SettingsMessage {}

  /**
   * The user's {@code settings.json} was changed by someone other than Lotus Studio (saved in an
   * editor) and now holds {@code text}; it sets every setting, one it leaves out going back to its
   * default.
   */
  record Edited(String text) implements SettingsMessage {
    public Edited {
      Objects.requireNonNull(text, "text");
    }
  }
}
