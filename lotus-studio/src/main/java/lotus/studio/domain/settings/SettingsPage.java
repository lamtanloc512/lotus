package lotus.studio.domain.settings;

import java.util.Objects;

/**
 * The Settings page while it is open: the section shown and the search typed. Value type.
 *
 * @param section the section shown while nothing is searched
 * @param query the search typed, blank for none
 */
public record SettingsPage(Setting.Section section, String query) {

  /** The page as it opens: General, nothing searched. */
  public static final SettingsPage OPENED = new SettingsPage(Setting.Section.GENERAL, "");

  public SettingsPage {
    Objects.requireNonNull(section, "section");
    Objects.requireNonNull(query, "query");
  }

  /** Whether a search is typed, so the page shows what it finds instead of a section. */
  public boolean searching() {
    return !query.isBlank();
  }
}
