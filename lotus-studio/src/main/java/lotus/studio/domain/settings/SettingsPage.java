package lotus.studio.domain.settings;

import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import lotus.agent.scope.AgentSettings;
import lotus.api.Result;
import lotus.studio.domain.ai.Access;
import lotus.studio.domain.extensions.Installed;
import lotus.studio.domain.extensions.Listing;
import lotus.studio.domain.theme.Shelf;

/**
 * The Settings page while it is open: the section shown, the search typed, what it asks, the text
 * typed in its fields, and what it lists: the fonts on the machine, the themes and extensions
 * installed, and the registry's search. Value type.
 *
 * @param section the section shown while nothing is searched
 * @param query the search typed, blank for none
 * @param resetting the page asks "Reset all settings?"
 * @param drafts the text typed in a field and not yet set, by the setting's key
 * @param fonts the font families installed, for the font fields
 * @param themes the colour themes installed, from files and extensions
 * @param installed the extensions installed
 * @param browse the registry's search for themes
 * @param removing the extension the page asks "Remove this extension?" of, while it asks
 * @param ai what the AI section knows of the providers and the key typed in it
 */
public record SettingsPage(
    Setting.Section section,
    String query,
    boolean resetting,
    Map<String, String> drafts,
    List<String> fonts,
    Shelf themes,
    List<Installed> installed,
    Browse browse,
    Optional<String> removing,
    AiPage ai) {

  /** The page as it opens: General, nothing searched. */
  public static final SettingsPage OPENED = new SettingsPage(Setting.Section.GENERAL, "");

  public SettingsPage {
    Objects.requireNonNull(section, "section");
    Objects.requireNonNull(query, "query");
    drafts = Collections.unmodifiableMap(new TreeMap<>(drafts));
    fonts = List.copyOf(fonts);
    Objects.requireNonNull(themes, "themes");
    installed = List.copyOf(installed);
    Objects.requireNonNull(browse, "browse");
    Objects.requireNonNull(removing, "removing");
    Objects.requireNonNull(ai, "ai");
  }

  /** {@code section} with {@code query} typed, asking nothing, nothing listed yet. */
  public SettingsPage(Setting.Section section, String query) {
    this(
        section,
        query,
        false,
        Map.of(),
        List.of(),
        Shelf.EMPTY,
        List.of(),
        Browse.CLOSED,
        Optional.empty(),
        AiPage.EMPTY);
  }

  /** This page, asking before resetting or not. */
  public SettingsPage resetting(boolean asking) {
    return new SettingsPage(
        section, query, asking, drafts, fonts, themes, installed, browse, removing, ai);
  }

  /** This page showing {@code s}, the search cleared. */
  public SettingsPage section(Setting.Section s) {
    return new SettingsPage(
        s, "", resetting, drafts, fonts, themes, installed, browse, removing, ai);
  }

  /** This page with {@code q} searched. */
  public SettingsPage query(String q) {
    return new SettingsPage(
        section, q, resetting, drafts, fonts, themes, installed, browse, removing, ai);
  }

  /** This page with {@code text} typed in {@code key}'s field, or its draft dropped for null. */
  public SettingsPage typed(String key, String text) {
    var next = new TreeMap<>(drafts);
    if (text == null) {
      next.remove(key);
    } else {
      next.put(key, text);
    }
    return new SettingsPage(
        section, query, resetting, next, fonts, themes, installed, browse, removing, ai);
  }

  public SettingsPage fonts(List<String> f) {
    return new SettingsPage(
        section, query, resetting, drafts, f, themes, installed, browse, removing, ai);
  }

  public SettingsPage themes(Shelf t) {
    return new SettingsPage(
        section, query, resetting, drafts, fonts, t, installed, browse, removing, ai);
  }

  public SettingsPage installed(List<Installed> i) {
    return new SettingsPage(
        section, query, resetting, drafts, fonts, themes, i, browse, removing, ai);
  }

  public SettingsPage browse(Browse b) {
    return new SettingsPage(
        section, query, resetting, drafts, fonts, themes, installed, b, removing, ai);
  }

  public SettingsPage removing(Optional<String> id) {
    return new SettingsPage(
        section, query, resetting, drafts, fonts, themes, installed, browse, id, ai);
  }

  /** This page with the AI section's {@code a}. */
  public SettingsPage ai(AiPage a) {
    return a.equals(ai)
        ? this
        : new SettingsPage(
            section, query, resetting, drafts, fonts, themes, installed, browse, removing, a);
  }

  /** Whether a search is typed, so the page shows what it finds instead of a section. */
  public boolean searching() {
    return !query.isBlank();
  }

  /** The installed extension {@code id}, if it is installed. */
  public Optional<Installed> extension(String id) {
    return installed.stream().filter(i -> i.id().equals(id)).findFirst();
  }

  /**
   * The search of the registry for themes to install. Each search typed gets the next {@code
   * attempt}; an answer to an older one is dropped. Value type.
   *
   * @param shown whether the search is open
   * @param query what was typed
   * @param attempt the search the answer must belong to
   * @param found what the last search found, or why it failed; empty while it runs
   * @param installing the ids of the listings being fetched and installed
   */
  public record Browse(
      boolean shown,
      String query,
      int attempt,
      Optional<Result<List<Listing>>> found,
      Set<String> installing) {

    /** Not opened yet. */
    public static final Browse CLOSED = new Browse(false, "", 0, Optional.empty(), Set.of());

    public Browse {
      Objects.requireNonNull(query, "query");
      Objects.requireNonNull(found, "found");
      installing = Set.copyOf(installing);
    }

    /** Open, searching for {@code q} as the next attempt, nothing found yet. */
    public Browse search(String q) {
      return new Browse(true, q, attempt + 1, Optional.empty(), installing);
    }

    /** With the answer {@code r}. */
    public Browse found(Result<List<Listing>> r) {
      return new Browse(shown, query, attempt, Optional.of(r), installing);
    }

    /** With {@code id} being installed, or done. */
    public Browse installing(String id, boolean on) {
      var next = new HashSet<>(installing);
      if (on) {
        next.add(id);
      } else {
        next.remove(id);
      }
      return new Browse(shown, query, attempt, found, next);
    }
  }

  /**
   * What the AI section knows: how each provider asked about stands, the providers being asked
   * about, and the key typed and not yet saved. The key typed is never written anywhere but the key
   * store, and is dropped when it is saved or the page closes. Value type.
   *
   * @param access how each provider stands, as last told
   * @param asking the providers asked about and not answered yet
   * @param key the key typed
   */
  public record AiPage(
      Map<AgentSettings.Provider, Access> access,
      Set<AgentSettings.Provider> asking,
      String key,
      Optional<AgentSettings.Provider> connecting) {

    /** Nothing known, nothing typed. */
    public static final AiPage EMPTY = new AiPage(Map.of(), Set.of(), "", Optional.empty());

    public AiPage {
      access = Map.copyOf(access);
      asking = Set.copyOf(asking);
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(connecting, "connecting");
    }

    /** Asking about {@code p}. */
    public AiPage asking(AgentSettings.Provider p) {
      var next = new HashSet<>(asking);
      next.add(p);
      return new AiPage(access, next, key, connecting);
    }

    /** Told {@code a} of its provider, which is no longer being asked about. */
    public AiPage told(Access a) {
      var known = new EnumMap<AgentSettings.Provider, Access>(AgentSettings.Provider.class);
      known.putAll(access);
      known.put(a.provider(), a);
      var next = new HashSet<>(asking);
      next.remove(a.provider());
      return new AiPage(known, next, key, connecting);
    }

    /** With {@code k} typed in the key field. */
    public AiPage key(String k) {
      return new AiPage(access, asking, k, connecting);
    }

    /** The dialog that takes {@code p}'s key open, its field empty. */
    public AiPage connect(AgentSettings.Provider p) {
      return new AiPage(access, asking, "", Optional.of(p));
    }

    /** The key dialog shut, what was typed in it gone. */
    public AiPage shut() {
      return new AiPage(access, asking, "", Optional.empty());
    }

    /** How {@code p} stands, when it was told. */
    public Optional<Access> of(AgentSettings.Provider p) {
      return Optional.ofNullable(access.get(p));
    }

    /** Never the key typed, so a dump of the page does not show it. */
    @Override
    public String toString() {
      return "AiPage[access="
          + access
          + ", asking="
          + asking
          + ", key="
          + Access.masked(key)
          + ", connecting="
          + connecting
          + "]";
    }
  }
}
