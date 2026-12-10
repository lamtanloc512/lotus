package lotus.studio.domain.settings;

import java.util.Objects;

/**
 * The Settings page while it is open: the section shown, the search typed, and whether it asks
 * before resetting every setting. Value type.
 *
 * @param section the section shown while nothing is searched
 * @param query the search typed, blank for none
 * @param resetting the page asks "Reset all settings?"
 */
public record SettingsPage(Setting.Section section, String query, boolean resetting) {

  /** The page as it opens: General, nothing searched. */
  public static final SettingsPage OPENED = new SettingsPage(Setting.Section.GENERAL, "");

  public SettingsPage {
    Objects.requireNonNull(section, "section");
    Objects.requireNonNull(query, "query");
  }

  /** {@code section} with {@code query} typed, asking nothing. */
  public SettingsPage(Setting.Section section, String query) {
    this(section, query, false);
  }

  /** This page, asking before resetting or not. */
  public SettingsPage resetting(boolean asking) {
    return new SettingsPage(section, query, asking);
  }

  /** Whether a search is typed, so the page shows what it finds instead of a section. */
  public boolean searching() {
    return !query.isBlank();
  }
}
