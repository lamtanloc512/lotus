package lotus.studio.domain.settings;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Result;
import lotus.studio.domain.Message;
import lotus.studio.domain.extensions.Installed;
import lotus.studio.domain.extensions.Listing;
import lotus.studio.domain.theme.Shelf;
import lotus.studio.domain.theme.ThemeChoice;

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

  /** {@code text} is typed in setting {@code key}'s field; Return sets it ({@link Commit}). */
  record Typed(String key, String text) implements SettingsMessage {
    public Typed {
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(text, "text");
    }
  }

  /** Set setting {@code key} to what is typed in its field. */
  record Commit(String key) implements SettingsMessage {
    public Commit {
      Objects.requireNonNull(key, "key");
    }
  }

  /** The font families installed, for the font fields; none when they could not be listed. */
  record FontsListed(List<String> families) implements SettingsMessage {
    public FontsListed {
      families = List.copyOf(families);
    }
  }

  /** The colour themes installed, listed for the Appearance section; or why not. */
  record ThemesListed(Result<Shelf> shelf) implements SettingsMessage {}

  /** The extensions installed, listed for the Appearance section; or why not. */
  record ExtensionsListed(Result<List<Installed>> installed) implements SettingsMessage {}

  /** Wear {@code choice} and keep it. */
  record SetTheme(ThemeChoice choice) implements SettingsMessage {
    public SetTheme {
      Objects.requireNonNull(choice, "choice");
    }
  }

  /** Ask for a VS Code theme file to import. */
  record ImportTheme() implements SettingsMessage {}

  /** The theme file the user chose; empty when they cancelled. */
  record ThemeChosen(Result<Optional<Path>> file) implements SettingsMessage {}

  /** Ask for an extension to install: a package file, or a folder when {@code folder}. */
  record InstallExtension(boolean folder) implements SettingsMessage {}

  /** The extension the user chose to install; empty when they cancelled. */
  record ExtensionChosen(Result<Optional<Path>> source) implements SettingsMessage {}

  /** An extension installed from a file or folder, or why not. */
  record ExtensionInstalled(Result<Installed> installed) implements SettingsMessage {}

  /** Ask before the extension {@code id} is removed. */
  record AskRemove(String id) implements SettingsMessage {
    public AskRemove {
      Objects.requireNonNull(id, "id");
    }
  }

  /** The answer to "Remove this extension?": {@code remove} or not. */
  record Remove(boolean remove) implements SettingsMessage {}

  /** The extension {@code id}, removed or not. */
  record ExtensionRemoved(String id, Result<Boolean> removed) implements SettingsMessage {}

  /** Open the registry's search for themes, showing the most downloaded. */
  record BrowseGallery() implements SettingsMessage {}

  /** The registry search's text changed; it runs once typing rests. */
  record BrowseTyped(String query) implements SettingsMessage {
    public BrowseTyped {
      Objects.requireNonNull(query, "query");
    }
  }

  /** Run the registry search {@code attempt}, if it is still the last one typed. */
  record BrowseSearch(int attempt) implements SettingsMessage {}

  /** What the registry search {@code attempt} found. */
  record BrowseFound(int attempt, Result<List<Listing>> found) implements SettingsMessage {}

  /** Fetch {@code listing} from the registry and install it. */
  record InstallListing(Listing listing) implements SettingsMessage {
    public InstallListing {
      Objects.requireNonNull(listing, "listing");
    }
  }

  /** The listing {@code id} fetched and installed, or why not. */
  record ListingInstalled(String id, String title, Result<Installed> installed)
      implements SettingsMessage {}
}
