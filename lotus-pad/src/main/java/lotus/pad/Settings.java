package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;
import lotus.agent.CompactAt;
import lotus.agent.Session;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.scope.AgentOptions;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.agent.scope.Services;
import lotus.api.Cmd;
import lotus.api.Indent;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.kit.Kit;
import lotus.kit.Look;
import lotus.pad.look.ExtensionIndex;
import lotus.pad.look.ExtensionManifest;
import lotus.pad.look.ThemeChoice;
import lotus.pad.terminal.TermPrefs;
import lotus.render.SkiaText;

/**
 * The settings dialog: its sections, the model fields being edited, and the pure update. Look,
 * editor and agent settings apply at once and are saved; the model's provider, key, name and
 * address apply with "Save model", since a half-typed key is no use.
 */
final class Settings {

  private Settings() {}

  /** The dialog's sections. */
  enum Section {
    GENERAL("General"),
    APPEARANCE("Appearance"),
    KEYMAP("Keymap"),
    EDITOR("Editor"),
    SERVERS("Languages & Tools"),
    SEARCH("Search & Files"),
    WINDOW("Window & Layout"),
    PANELS("Panels"),
    TERMINAL("Terminal"),
    GIT("Version Control"),
    MODEL("AI"),
    AGENT("Agent"),
    SETUP("Skills & MCP");

    final String title;

    Section(String title) {
      this.title = title;
    }
  }

  /**
   * The model fields as typed.
   *
   * @param key a new key, or {@code ""} to keep the saved one
   * @param auth how the saved settings authenticate: a key, or the signed-in Console account
   */
  record ModelDraft(
      AgentSettings.Provider provider,
      String key,
      String model,
      String baseUrl,
      AgentSettings.Auth auth) {
    ModelDraft {
      Objects.requireNonNull(auth, "auth");
      Objects.requireNonNull(provider, "provider");
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(model, "model");
      Objects.requireNonNull(baseUrl, "baseUrl");
    }

    static ModelDraft of(AgentSettings s) {
      return new ModelDraft(s.provider(), "", s.model(), s.baseUrl(), s.auth());
    }

    /**
     * The settings this draft makes from {@code saved}: its key unless a new one was typed, and the
     * Console account while signed in, unless a new key was typed.
     */
    AgentSettings apply(AgentSettings saved) {
      var moved =
          saved.withAddress(provider, baseUrl.strip()); // the key kept for this service, if any
      return new AgentSettings(
          provider,
          key.isBlank() ? moved.apiKey() : key.strip(),
          model.strip(),
          baseUrl.strip(),
          saved.effort(),
          key.isBlank() ? auth : AgentSettings.Auth.KEY,
          moved.keys(),
          saved.search());
    }

    /** The host requests go to. */
    String host() {
      return AgentSettings.host(provider, baseUrl);
    }

    ModelDraft model(String m) {
      return new ModelDraft(provider, key, m, baseUrl, auth);
    }

    /** This draft authenticating with {@code a}. */
    ModelDraft auth(AgentSettings.Auth a) {
      return new ModelDraft(provider, key, model, baseUrl, a);
    }
  }

  /**
   * The models a service lists, as far as they are known.
   *
   * @param host the service they are of
   * @param loading whether they are being asked for
   * @param entries the list, in the service's order
   * @param error why it could not be had, or {@code ""}
   */
  record Models(String host, boolean loading, List<Catalog.Entry> entries, String error) {
    Models {
      Objects.requireNonNull(host, "host");
      entries = List.copyOf(entries);
      Objects.requireNonNull(error, "error");
    }

    static final Models NONE = new Models("", false, List.of(), "");

    /** The most rows the list shows at once: typing narrows it. */
    static final int SHOWN = 40;

    /**
     * The entries whose id or name holds every word of {@code filter}, ignoring case, the usable
     * ones first, at most {@link #SHOWN}; all of them (as many) for an empty filter or the exact
     * name of one.
     */
    List<Catalog.Entry> matching(String filter) {
      var words = filter.strip().toLowerCase(Locale.ROOT).split("\\s+");
      boolean exact = entries.stream().anyMatch(e -> e.id().equals(filter.strip()));
      var out = new ArrayList<Catalog.Entry>();
      for (boolean usable : new boolean[] {true, false}) {
        for (var e : entries) {
          if (e.usable() != usable) {
            continue;
          }
          var text = (e.id() + " " + e.name()).toLowerCase(Locale.ROOT);
          boolean all = true;
          for (var w : words) {
            all &= exact || w.isEmpty() || text.contains(w);
          }
          if (all && out.size() < SHOWN) {
            out.add(e);
          }
        }
      }
      return out;
    }
  }

  /**
   * A theme an installed extension offers, read when the shelf was made, so a row can preview it.
   *
   * @param choice the choice that picks it
   * @param extension the extension's name for people
   * @param look the look it gives
   */
  record Offer(ThemeChoice.Installed choice, String extension, Look look) {
    Offer {
      Objects.requireNonNull(choice, "choice");
      Objects.requireNonNull(extension, "extension");
      Objects.requireNonNull(look, "look");
    }
  }

  /**
   * The installed extensions and the themes of those that are on, with what could not be read.
   *
   * @param listed the installed extensions, and the problems of those left out or of their themes
   * @param themes the themes offered, in the extensions' order and then their manifests'
   */
  record Shelf(Extensions.Listed listed, List<Offer> themes) {

    /** Nothing installed, or not listed yet. */
    static final Shelf EMPTY = new Shelf(Extensions.Listed.EMPTY, List.of());

    Shelf {
      Objects.requireNonNull(listed, "listed");
      themes = List.copyOf(themes);
    }

    /** The theme {@code choice} picks, if offered. */
    Optional<Offer> offer(ThemeChoice choice) {
      return themes.stream().filter(o -> o.choice().equals(choice)).findFirst();
    }

    /** What {@code store} holds now, each theme of an extension that is on read once. */
    static Shelf of(Extensions store) throws IOException {
      var listed = store.list();
      var problems = new ArrayList<>(listed.problems());
      var themes = new ArrayList<Offer>();
      for (var i : listed.installed()) {
        if (!i.entry().enabled()) {
          continue;
        }
        for (var t : i.manifest().themes()) {
          try {
            themes.add(
                new Offer(
                    new ThemeChoice.Installed(i.entry().id(), t.label()),
                    i.manifest().name(),
                    store.theme(i.entry().id(), t.label())));
          } catch (IOException | RuntimeException e) {
            problems.add(i.manifest().name() + ", " + t.label() + ": " + e.getMessage());
          }
        }
      }
      return new Shelf(new Extensions.Listed(listed.installed(), problems), themes);
    }
  }

  /**
   * The search of the registry ({@link Gallery}) for themes to install. Each search the user types
   * gets the next {@code attempt}; an answer to an older one is dropped.
   *
   * @param shown whether the search is open
   * @param query what was typed
   * @param attempt the search the answer must belong to
   * @param found what the last search found, or why it failed; empty while it runs
   * @param installing the ids of the listings being fetched and installed
   */
  record Browse(
      boolean shown,
      String query,
      int attempt,
      Optional<Result<List<Gallery.Listing>>> found,
      java.util.Set<String> installing,
      Optional<Detail> detail) {

    /** Not opened yet. */
    static final Browse CLOSED =
        new Browse(false, "", 0, Optional.empty(), java.util.Set.of(), Optional.empty());

    Browse {
      Objects.requireNonNull(query, "query");
      Objects.requireNonNull(found, "found");
      Objects.requireNonNull(detail, "detail");
      installing = java.util.Set.copyOf(installing);
    }

    /** Open, searching for {@code q} as the next attempt, the list shown. */
    Browse search(String q) {
      return new Browse(true, q, attempt + 1, Optional.empty(), installing, Optional.empty());
    }

    /** With the answer {@code r}. */
    Browse found(Result<List<Gallery.Listing>> r) {
      return new Browse(shown, query, attempt, Optional.of(r), installing, detail);
    }

    /** With {@code id} being installed, or done. */
    Browse installing(String id, boolean on) {
      var next = new HashSet<>(installing);
      if (on) {
        next.add(id);
      } else {
        next.remove(id);
      }
      return new Browse(shown, query, attempt, found, next, detail);
    }

    /** Showing {@code d} in place of the list, or the list again. */
    Browse detail(Optional<Detail> d) {
      return new Browse(shown, query, attempt, found, installing, d);
    }

    /** With {@code change} made to the shown detail when it is of {@code id}. */
    Browse detail(String id, UnaryOperator<Detail> change) {
      return detail(detail.map(d -> d.listing().id().equals(id) ? change.apply(d) : d));
    }
  }

  /**
   * One listing of the registry looked at closely: what the registry says of it and each of its
   * themes as it looks, each read in its own command.
   *
   * @param listing the listing
   * @param details what the registry says, or why it could not be read; empty while it is read
   * @param previews its colour themes as they look, or why they could not be read; empty while they
   *     are read
   */
  record Detail(
      Gallery.Listing listing,
      Optional<Result<Gallery.Details>> details,
      Optional<Result<List<Gallery.Preview>>> previews) {
    Detail {
      Objects.requireNonNull(listing, "listing");
      Objects.requireNonNull(details, "details");
      Objects.requireNonNull(previews, "previews");
    }

    Detail details(Result<Gallery.Details> r) {
      return new Detail(listing, Optional.of(r), previews);
    }

    Detail previews(Result<List<Gallery.Preview>> r) {
      return new Detail(listing, details, Optional.of(r));
    }
  }

  /**
   * The open dialog.
   *
   * @param section the shown section
   * @param draft the model fields being edited
   * @param pattern the command pattern being typed in the Agent section
   * @param steps the step limit being typed
   * @param saved the model settings as saved, whose keys the dialog shows masked
   * @param models the models of the draft's service, once asked for
   * @param account what the draft's command line (Codex, Claude Code) says of its sign-in; {@code
   *     ""} until asked
   * @param query what the search field holds: while not blank, the dialog lists the settings it
   *     finds
   * @param drafts what is typed in settings' fields and not set yet (Return sets it), by key
   * @param fonts the font families installed on the machine, for the font fields; empty until
   *     listed
   * @param shelf the installed extensions and their themes; empty until listed
   * @param browse the search of the registry for themes, in Appearance
   */
  record Open(
      Section section,
      ModelDraft draft,
      String pattern,
      String steps,
      AgentSettings saved,
      Models models,
      String account,
      String query,
      Map<String, String> drafts,
      List<String> fonts,
      Shelf shelf,
      Browse browse)
      implements Harness.Dialog {
    Open {
      Objects.requireNonNull(browse, "browse");
      Objects.requireNonNull(shelf, "shelf");
      Objects.requireNonNull(query, "query");
      drafts = Map.copyOf(drafts);
      fonts = List.copyOf(fonts);
      Objects.requireNonNull(section, "section");
      Objects.requireNonNull(draft, "draft");
      Objects.requireNonNull(pattern, "pattern");
      Objects.requireNonNull(steps, "steps");
      Objects.requireNonNull(saved, "saved");
      Objects.requireNonNull(models, "models");
      Objects.requireNonNull(account, "account");
    }

    Open(
        Section section,
        ModelDraft draft,
        String pattern,
        String steps,
        AgentSettings saved,
        Models models) {
      this(
          section,
          draft,
          pattern,
          steps,
          saved,
          models,
          "",
          "",
          Map.of(),
          List.of(),
          Shelf.EMPTY,
          Browse.CLOSED);
    }

    Open(
        Section section,
        ModelDraft draft,
        String pattern,
        String steps,
        AgentSettings saved,
        Models models,
        String account) {
      this(
          section,
          draft,
          pattern,
          steps,
          saved,
          models,
          account,
          "",
          Map.of(),
          List.of(),
          Shelf.EMPTY,
          Browse.CLOSED);
    }

    /** With {@code b} as the search of the registry. */
    Open browse(Browse b) {
      return new Open(
          section, draft, pattern, steps, saved, models, account, query, drafts, fonts, shelf, b);
    }

    /** With {@code s} as the installed extensions. */
    Open shelf(Shelf s) {
      return new Open(
          section, draft, pattern, steps, saved, models, account, query, drafts, fonts, s, browse);
    }

    /**
     * With {@code text} typed in setting {@code key}'s field, not set yet; {@code null} forgets it.
     */
    Open typed(String key, String text) {
      var next = new HashMap<>(drafts);
      if (text == null) {
        next.remove(key);
      } else {
        next.put(key, text);
      }
      return new Open(
          section, draft, pattern, steps, saved, models, account, query, next, fonts, shelf,
          browse);
    }

    /** With {@code families} as the fonts installed on the machine. */
    Open fonts(List<String> families) {
      return new Open(
          section, draft, pattern, steps, saved, models, account, query, drafts, families, shelf,
          browse);
    }

    /** With {@code q} as what the search field holds. */
    Open query(String q) {
      return new Open(
          section, draft, pattern, steps, saved, models, account, q, drafts, fonts, shelf, browse);
    }

    /**
     * Whether the model fields say something the saved settings do not: a new key typed, or another
     * provider, model, address or way to sign in. Only then is there anything to save or discard.
     */
    boolean changed() {
      return !draft.key().isBlank() || !draft.equals(ModelDraft.of(saved));
    }

    /** With the command line's sign-in said to be {@code status}. */
    Open account(String status) {
      return new Open(
          section, draft, pattern, steps, saved, models, status, query, drafts, fonts, shelf,
          browse);
    }

    /**
     * The saved key for the draft's service, masked ({@code sk-ant-…abcd}), or {@code ""} when
     * there is none.
     */
    String savedKey() {
      return masked(saved.keyFor(draft.host()));
    }

    Open section(Section s) {
      return new Open(
          s, draft, pattern, steps, saved, models, account, query, drafts, fonts, shelf, browse);
    }

    /** With {@code d}; the list of models goes when {@code d} is another service. */
    Open draft(ModelDraft d) {
      return new Open(
          section,
          d,
          pattern,
          steps,
          saved,
          d.host().equals(models.host()) ? models : Models.NONE,
          account,
          query,
          drafts,
          fonts,
          shelf,
          browse);
    }

    Open pattern(String p) {
      return new Open(
          section, draft, p, steps, saved, models, account, query, drafts, fonts, shelf, browse);
    }

    Open steps(String s) {
      return new Open(
          section, draft, pattern, s, saved, models, account, query, drafts, fonts, shelf, browse);
    }

    Open saved(AgentSettings s) {
      return new Open(
          section, draft, pattern, steps, s, models, account, query, drafts, fonts, shelf, browse);
    }

    Open models(Models m) {
      return new Open(
          section, draft, pattern, steps, saved, m, account, query, drafts, fonts, shelf, browse);
    }
  }

  /**
   * The line a terminal runs for {@code line} when the Claude Code program Lotuspad found is {@code
   * claude}: the sign-in runs that program itself (quoted when its path has a space), not a bare
   * {@code claude} the terminal's {@code PATH} may not have, though Lotuspad found the program in a
   * folder that PATH lacks. Any other line, and the sign-in with no program found, runs as it was.
   * Pure.
   */
  static String loginLine(String line, Optional<Path> claude) {
    if (!line.equals("claude auth login") || claude.isEmpty()) {
      return line;
    }
    var program = claude.get().toString();
    return (program.contains(" ") ? "\"" + program + "\"" : program) + " auth login";
  }

  /** {@code key} with all but its start and end hidden; {@code ""} for no key. */
  static String masked(String key) {
    if (key.isBlank()) {
      return "";
    }
    return key.length() <= 12
        ? "••••"
        : key.substring(0, 7) + "…" + key.substring(key.length() - 4);
  }

  /** Messages of the settings dialog. */
  sealed interface Msg extends Pad.Msg {}

  /** Open the dialog (⌘,), at {@code section}. */
  record Show(Section section) implements Msg {}

  /**
   * Set the setting {@code key} to {@code value} ({@link SettingsCatalog}). Also a command, with
   * the dialog closed.
   */
  record Set(String key, String value) implements Msg {}

  /** {@code text} is typed in setting {@code key}'s field; Return sets it ({@link Commit}). */
  record Typed(String key, String text) implements Msg {}

  /** Set setting {@code key} to what is typed in its field. */
  record Commit(String key) implements Msg {}

  /** The font families installed on the machine, listed for the font fields. */
  record FontsListed(List<String> families) implements Msg {
    public FontsListed {
      families = List.copyOf(families);
    }
  }

  /**
   * The code size a step larger ({@code 1}), smaller ({@code -1}) or back to its default ({@code
   * 0}), kept as the setting is. Also a command, with the dialog closed.
   */
  record Zoom(int step) implements Msg {}

  /** The search field holds {@code text}. */
  record Search(String text) implements Msg {}

  /**
   * Put every setting the dialog lists back to its default; the project's settings file is left
   * alone.
   */
  record ResetAll() implements Msg {}

  /** Show another section. */
  record Pick(Section section) implements Msg {}

  /** Follow the system or use a fixed look. The syntax colours follow it. */
  record SetTheme(ThemeChoice choice) implements Msg {}

  /** Ask for a VS Code theme file to import. */
  record ImportTheme() implements Msg {}

  /** The files the user chose in the import dialog: none when they cancelled. */
  record ThemeChosen(Result<List<Path>> files) implements Msg {}

  /**
   * A theme file read. {@code chosen}: the user imported it just now, so it becomes the look; else
   * it was read at launch, and applies only if the settings still name that file.
   */
  record ThemeRead(ThemeChoice choice, Result<Look> look, boolean chosen) implements Msg {}

  /** The installed extensions, listed again. */
  record ShelfRead(Result<Shelf> shelf) implements Msg {}

  /** Open the search of the registry for themes, showing the most downloaded. */
  record BrowseGallery() implements Msg {}

  /** The registry search's text changed; it runs once typing rests. */
  record BrowseTyped(String query) implements Msg {}

  /** Run the search {@code attempt}, if it is still the last one typed. */
  record BrowseSearch(int attempt) implements Msg {}

  /** What the search {@code attempt} found. */
  record BrowseFound(int attempt, Result<List<Gallery.Listing>> found) implements Msg {}

  /**
   * Fetch {@code listing} from the registry, install it and put on its theme {@code label}, or its
   * first.
   */
  record InstallListing(Gallery.Listing listing, String label) implements Msg {
    /** Putting on its first theme. */
    InstallListing(Gallery.Listing listing) {
      this(listing, "");
    }
  }

  /**
   * The listing {@code id} was installed, or why not; {@code label} is the theme to put on, or
   * {@code ""}.
   */
  record ListingInstalled(
      String id, String title, String label, Result<Extensions.Installed> installed)
      implements Msg {}

  /** Show {@code listing} closely: what the registry says of it, and its themes as they look. */
  record ShowListing(Gallery.Listing listing) implements Msg {}

  /** What the registry says of the listing {@code id}. */
  record ListingDetails(String id, Result<Gallery.Details> details) implements Msg {}

  /** The themes of the listing {@code id} as they look. */
  record ListingPreviews(String id, Result<List<Gallery.Preview>> previews) implements Msg {}

  /** Back from a listing to the search's results. */
  record CloseListing() implements Msg {}

  /** Ask for an extension package ({@code .vsix} or {@code .lotusext}) to install. */
  record InstallExtension() implements Msg {}

  /** Ask for an extension's folder to install, as one does while making it. */
  record InstallExtensionFolder() implements Msg {}

  /** The packages the user chose: none when they cancelled. */
  record ExtensionChosen(Result<List<Path>> files) implements Msg {}

  /** The folder the user chose: none when they cancelled. */
  record ExtensionFolderChosen(Result<Optional<Path>> folder) implements Msg {}

  /** An extension installed, or why not. */
  record ExtensionInstalled(Result<Extensions.Installed> installed) implements Msg {}

  /** Remove the extension {@code id}. */
  record UninstallExtension(String id) implements Msg {}

  /** The extension {@code id} removed, or why not. */
  record ExtensionRemoved(String id, Result<String> name) implements Msg {}

  /** The workbench's text size. */
  record SetUiSize(int size) implements Msg {}

  /** The workbench's font. */
  record SetUiFont(Prefs.UiFont font) implements Msg {}

  /** The code font size. */
  record SetCodeSize(int size) implements Msg {}

  record SetIndent(Indent indent) implements Msg {}

  record ToggleLineNumbers() implements Msg {}

  record ToggleGuides() implements Msg {}

  /** The terminal panel's settings become {@code terminal}. */
  record SetTerminal(TermPrefs terminal) implements Msg {}

  /** Show or hide the code editors' minimap. */
  record ToggleMinimap() implements Msg {}

  /** Wrap the code editors' long lines at their width, or not (task 1.8). */
  record ToggleWrap() implements Msg {}

  record TogglePredict() implements Msg {}

  /** What a save does first. */
  record SetSaving(Prefs.Saving saving) implements Msg {}

  /** Show the caret line's blame, or not. */
  record ToggleBlame() implements Msg {}

  /** Turn closing brackets and quotes on or off. */
  record ToggleAutoClose() implements Msg {}

  record SetDefaultMode(Session.Mode mode) implements Msg {}

  record StepsDraft(String text) implements Msg {}

  /** Sum conversations up at {@code at}: one share for strong models, one for the others. */
  record SetCompactAt(CompactAt at) implements Msg {}

  record PatternDraft(String text) implements Msg {}

  record AddPattern() implements Msg {}

  record RemovePattern(String pattern) implements Msg {}

  record ToggleAgentsMd() implements Msg {}

  record SetProvider(AgentSettings.Provider provider) implements Msg {}

  /** Use a named service: its protocol and address, and the key kept for it. */
  record SetService(Services.Service service) implements Msg {}

  /** Ask the draft's service for its models. */
  record LoadModels() implements Msg {}

  /** What the command line {@code provider} says of its sign-in. */
  record AccountStatus(AgentSettings.Provider provider, Result<String> status) implements Msg {}

  /** Ask the draft's command line again whether it is signed in. */
  record CheckAccount() implements Msg {}

  /**
   * Sign the draft's command line (Claude Code, Codex) out of its account, then show what it says
   * now.
   */
  record SignOut() implements Msg {}

  /**
   * Run {@code line} (Claude Code's sign-in, or its install) in a terminal tab called {@code
   * title}.
   */
  record InTerminal(String title, String line) implements Msg {}

  /** Think this hard from now on. */
  record SetEffort(AgentSettings.Effort effort) implements Msg {}

  /** Search the web with {@code search} from now on. */
  record SetSearch(AgentSettings.Search search) implements Msg {}

  /** The draft the web search key is typed into, among {@link Open#drafts}. */
  static final String SEARCH_KEY = "search.key";

  /** Keep the typed key for the chosen search engine in the secrets store. */
  record SaveSearchKey() implements Msg {}

  /** Use a model from the list, on the API that serves it. */
  record UseModel(Catalog.Entry entry) implements Msg {}

  record KeyDraft(String text) implements Msg {}

  record ModelName(String text) implements Msg {}

  record BaseUrl(String text) implements Msg {}

  record SaveModel() implements Msg {}

  /** Put the model fields back as saved. */
  record DiscardModel() implements Msg {}

  /** Settings were saved: a note for the user, or why not. */
  record Saved(Result<String> note) implements Msg {}

  /** The model names offered for each provider, newest first. */
  static List<String> suggestions(AgentSettings.Provider p) {
    return switch (p) {
      case ANTHROPIC -> List.of("claude-sonnet-5-5", "claude-opus-5-5", "claude-haiku-5-5");
      case OPENAI -> List.of("gpt-5", "gpt-5-mini");
      case CODEX -> List.of(); // Codex's own default unless one is typed
      case OPENCODE -> List.of(); // OpenCode's own default unless one is typed
      case CLAUDE_CODE -> ClaudeCode.ALIASES;
    };
  }

  private static Optional<Open> open(Pad.Model m) {
    return m.harness().dialog().filter(d -> d instanceof Open).map(d -> (Open) d);
  }

  /**
   * {@code m} with an open Settings dialog showing that the model now authenticates with {@code
   * auth}.
   */
  static Pad.Model console(Pad.Model m, AgentSettings.Auth auth) {
    return m.harness()
        .dialog()
        .filter(d -> d instanceof Open)
        .map(d -> (Open) d)
        .map(o -> with(m, o.draft(o.draft().auth(auth))))
        .orElse(m);
  }

  /** {@code m} with an open Settings dialog showing {@code provider} as the one in use. */
  static Pad.Model provider(Pad.Model m, AgentSettings.Provider provider) {
    return m.harness()
        .dialog()
        .filter(d -> d instanceof Open)
        .map(d -> (Open) d)
        .map(o ->
            with(
                m,
                o.draft(
                    new ModelDraft(
                        provider,
                        "",
                        provider.runsItself() ? "" : o.draft().model(),
                        o.draft().baseUrl(),
                        o.draft().auth()))))
        .orElse(m);
  }

  private static Pad.Model with(Pad.Model m, Open o) {
    return m.harness(m.harness().dialog(Optional.of(o)));
  }

  /** The next state for {@code msg}. */
  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    if (msg instanceof Show(var section)) {
      var saved = env.agent().settings();
      var o =
          new Open(
              section,
              ModelDraft.of(saved),
              "",
              String.valueOf(m.prefs().agent().maxSteps()),
              saved,
              Models.NONE);
      var shown =
          listing(
              Next.of(
                  with(m, o),
                  Cmd.batch(
                      account(env, saved.provider()),
                      shelf(env),
                      Cmd.perform(
                          SkiaText::families,
                          r -> new FontsListed(r.fold(x -> x, e -> List.of()))))),
              env);
      return section == Section.SERVERS ? looked(shown, env) : shown;
    }
    if (msg instanceof Set(var key, var value)) { // also a command, with the dialog closed
      var here = open(m).map(o -> with(m, o.typed(key, null))).orElse(m);
      return SettingsCatalog.find(key)
          .map(setting ->
              keep(here, setting.set(m.prefs(), value), env, setting.key().startsWith("agent.")))
          .orElseGet(() -> Next.of(here));
    }
    if (msg instanceof Zoom(var step)) {
      var size = step == 0 ? Prefs.DEFAULT.codeSize() : m.prefs().codeSize() + Integer.signum(step);
      var next = keep(m, m.prefs().codeSize(size), env, false);
      return Next.of(
          next.state().notice("Code size " + next.state().prefs().codeSize()), next.cmd());
    }
    if (msg instanceof ToggleBlame()) { // also a command in the palette, with the dialog closed
      return keep(m, m.prefs().blame(!m.prefs().blame()), env, false);
    }
    if (msg instanceof ToggleMinimap()) { // the same
      return keep(m, m.prefs().minimap(!m.prefs().minimap()), env, false);
    }
    if (msg instanceof ToggleWrap()) { // the same
      return keep(m, m.prefs().wrap(!m.prefs().wrap()), env, false);
    }
    if (msg instanceof SetTerminal(var t)) { // the same
      return keep(m, m.prefs().terminal(t), env, false);
    }
    if (msg instanceof ThemeRead(var choice, var look, var chosen)) {
      return look.fold(
          l ->
              chosen
                  ? chosen(m, choice, l, env)
                  : Next.<Pad.Model, Pad.Msg>of(
                      m.prefs().theme().equals(choice) ? m.imported(Optional.of(l)) : m),
          e ->
              Toasts.show(m, Kit.Tone.ERROR, "Could not read the theme", named(choice) + ": " + e));
    }
    if (msg instanceof ShelfRead(var shelf)) {
      return shelf.fold(
          sh -> Next.<Pad.Model, Pad.Msg>of(open(m).map(o -> with(m, o.shelf(sh))).orElse(m)),
          e -> Toasts.show(m, Kit.Tone.ERROR, "Could not list the extensions", e));
    }
    if (msg instanceof BrowseGallery()) {
      return open(m).map(o -> search(m, o, o.browse().query(), env)).orElseGet(() -> Next.of(m));
    }
    if (msg instanceof BrowseTyped(var q)) {
      return open(m)
          .map(o -> {
            var b = o.browse().search(q);
            return Next.<Pad.Model, Pad.Msg>of(
                with(m, o.browse(b)),
                Cmd.after(BROWSE_REST, (Pad.Msg) new BrowseSearch(b.attempt())));
          })
          .orElseGet(() -> Next.of(m));
    }
    if (msg instanceof BrowseSearch(var attempt)) {
      return open(m)
          .filter(o -> o.browse().attempt() == attempt)
          .map(o -> {
            var gallery = env.gallery();
            var q = o.browse().query();
            return Next.<Pad.Model, Pad.Msg>of(
                m, Cmd.perform(() -> gallery.search(q), r -> new BrowseFound(attempt, r)));
          })
          .orElseGet(() -> Next.of(m));
    }
    if (msg instanceof BrowseFound(var attempt, var found)) {
      return Next.of(
          open(m)
              .filter(o -> o.browse().attempt() == attempt)
              .map(o -> with(m, o.browse(o.browse().found(found))))
              .orElse(m));
    }
    if (msg instanceof ShowListing(var listing)) {
      var gallery = env.gallery();
      var id = listing.id();
      return open(m)
          .map(o ->
              Next.<Pad.Model, Pad.Msg>of(
                  with(
                      m,
                      o.browse(
                          o.browse()
                              .detail(
                                  Optional.of(
                                      new Detail(listing, Optional.empty(), Optional.empty()))))),
                  Cmd.batch(
                      Cmd.perform(() -> gallery.details(listing), r -> new ListingDetails(id, r)),
                      Cmd.perform(
                          () -> gallery.preview(listing), r -> new ListingPreviews(id, r)))))
          .orElseGet(() -> Next.of(m));
    }
    if (msg instanceof ListingDetails(var id, var details)) {
      return Next.of(
          open(m)
              .map(o -> with(m, o.browse(o.browse().detail(id, d -> d.details(details)))))
              .orElse(m));
    }
    if (msg instanceof ListingPreviews(var id, var previews)) {
      return Next.of(
          open(m)
              .map(o -> with(m, o.browse(o.browse().detail(id, d -> d.previews(previews)))))
              .orElse(m));
    }
    if (msg instanceof CloseListing()) {
      return Next.of(
          open(m).map(o -> with(m, o.browse(o.browse().detail(Optional.empty())))).orElse(m));
    }
    if (msg instanceof InstallListing(var listing, var label)) {
      var gallery = env.gallery();
      var store = env.extensions();
      var here =
          open(m).map(o -> with(m, o.browse(o.browse().installing(listing.id(), true)))).orElse(m);
      return Next.of(
          here,
          Cmd.perform(
              () -> {
                var dir = Files.createTempDirectory("lotuspad-vsix");
                try {
                  return store.install(gallery.fetch(listing, dir), ExtensionIndex.Source.OPEN_VSX);
                } finally {
                  try (var walk = Files.walk(dir)) {
                    for (var f : walk.sorted(Comparator.reverseOrder()).toList()) {
                      Files.deleteIfExists(f);
                    }
                  }
                }
              },
              r -> new ListingInstalled(listing.id(), listing.title(), label, r)));
    }
    if (msg instanceof ListingInstalled(var id, var title, var label, var installed)) {
      var here = open(m).map(o -> with(m, o.browse(o.browse().installing(id, false)))).orElse(m);
      return installed.fold(
          i -> installed(here, i, label, env),
          e -> Toasts.show(here, Kit.Tone.ERROR, "Could not install " + title, e));
    }
    if (msg instanceof InstallExtension()) {
      return Next.of(m, Cmd.perform(() -> env.chooseFiles().call(), ExtensionChosen::new));
    }
    if (msg instanceof InstallExtensionFolder()) {
      return Next.of(m, Cmd.perform(() -> env.chooseFolder().call(), ExtensionFolderChosen::new));
    }
    if (msg instanceof ExtensionChosen(var files)) {
      return files.fold(
          list ->
              list.isEmpty() ? Next.<Pad.Model, Pad.Msg>of(m) : install(m, list.getFirst(), env),
          e -> Toasts.show(m, Kit.Tone.ERROR, "Could not choose an extension", e));
    }
    if (msg instanceof ExtensionFolderChosen(var folder)) {
      return folder.fold(
          f -> f.map(path -> install(m, path, env)).orElseGet(() -> Next.of(m)),
          e -> Toasts.show(m, Kit.Tone.ERROR, "Could not choose an extension", e));
    }
    if (msg instanceof ExtensionInstalled(var installed)) {
      return installed.fold(
          i -> installed(m, i, env),
          e -> Toasts.show(m, Kit.Tone.ERROR, "Could not install the extension", e));
    }
    if (msg instanceof UninstallExtension(var id)) {
      var store = env.extensions();
      return Next.of(
          m,
          Cmd.perform(
              () -> {
                var name = store.list().get(id).map(i -> i.manifest().name()).orElse(id);
                store.uninstall(id);
                return name;
              },
              r -> new ExtensionRemoved(id, r)));
    }
    if (msg instanceof ExtensionRemoved(var id, var name)) {
      return name.fold(
          n -> {
            var current =
                m.prefs().theme() instanceof ThemeChoice.Installed(var ext, var label)
                    && ext.equals(id);
            var after =
                current
                    ? keep(
                        m.imported(Optional.empty()), m.prefs().theme(ThemeChoice.AUTO), env, false)
                    : Next.<Pad.Model, Pad.Msg>of(m);
            return Toasts.also(
                Next.of(after.state(), after.cmd().combine(shelf(env))),
                Kit.Tone.SUCCESS,
                "Removed " + n,
                current ? "The theme follows the system again." : "");
          },
          e -> Toasts.show(m, Kit.Tone.ERROR, "Could not remove the extension", e));
    }
    if (msg instanceof Saved(var note)) {
      return Next.of(
          note.fold(
              n -> n.isEmpty() ? m : m.notice(n), e -> m.notice("Could not save settings: " + e)));
    }
    var dialog = open(m);
    if (dialog.isEmpty()) {
      return Next.of(m);
    }
    var o = dialog.get();
    var p = m.prefs();
    var agent = p.agent();
    return switch (msg) {
      case Show _, Saved _, ToggleBlame _, Set _, Zoom _ -> Next.of(m); // handled above
      case Search(var text) -> Next.of(with(m, o.query(text)));
      case Typed(var key, var text) -> Next.of(with(m, o.typed(key, text)));
      case FontsListed(var families) -> Next.of(with(m, o.fonts(families)));
      case Commit(var key) -> {
        var text = o.drafts().get(key);
        var cleared = with(m, o.typed(key, null));
        yield text == null ? Next.of(cleared) : update(cleared, new Set(key, text), env);
      }
      case ResetAll() -> {
        var next = p;
        for (var setting : SettingsCatalog.ALL) {
          next = setting.set(next, setting.fallback());
        }
        yield keep(m, next, env, true);
      }
      case AccountStatus(var provider, var status) -> {
        if (provider != o.draft().provider()) {
          yield Next.of(m); // gone on
        }
        var said = status.fold(x -> x, e -> "Could not ask " + name(provider) + ": " + e);
        var next = Next.<Pad.Model, Pad.Msg>of(with(m, o.account(said)));
        if (!said.startsWith("Signed in")) {
          yield next;
        }
        // signed in now, or another account: its list may differ from the one kept
        boolean changed = !o.account().isEmpty() && !o.account().equals(said);
        var settings = o.draft().apply(o.saved());
        yield ModelMenu.fetch(
            next, env.agent(), settings, List.of(ModelMenu.Backend.of(settings)), changed);
      }
      case CheckAccount() -> Next.of(with(m, o.account("")), account(env, o.draft().provider()));
      case SignOut() -> {
        var provider = o.draft().provider();
        var port = env.agent();
        yield Next.of(
            with(m, o.account("Signing out…")),
            Cmd.perform(() -> port.signOutOf(provider), r -> new AccountStatus(provider, r)));
      }
      case InTerminal(var title, var line) ->
          Terminals.update(
              m.harness(m.harness().dialog(Optional.empty())),
              new Terminals.Run(
                  title,
                  m.root(),
                  Tasks.command(
                      loginLine(line, env.agent().claudeProgram()),
                      System.getenv(),
                      Platform.current())),
              env);
      case SetSearch(var search) -> {
        var port = env.agent();
        var options = p.agent();
        yield Next.of(
            with(m, o.saved(o.saved().withSearch(search)).typed(SEARCH_KEY, null)),
            Cmd.perform(
                () -> {
                  port.configure(port.settings().withSearch(search), options);
                  return "Web search: " + search.label();
                },
                Saved::new));
      }
      case SaveSearchKey() -> {
        var key = o.drafts().getOrDefault(SEARCH_KEY, "").strip();
        var search = o.saved().search();
        if (key.isEmpty() || !search.keyed()) {
          yield Next.of(m);
        }
        var secrets = env.agent().secrets();
        yield Next.of(
            with(m, o.typed(SEARCH_KEY, null)),
            Cmd.perform(
                () -> {
                  secrets.put(AgentSettings.Search.SECRETS, search.account(), key);
                  return "Kept the " + search.label() + " key in " + secrets.where();
                },
                Saved::new));
      }
      case SetEffort(var effort) ->
          ModelMenu.update(
              with(m, o.saved(o.saved().withEffort(effort))), new ModelMenu.SetEffort(effort), env);
      case SetService(var service) -> {
        var d = o.draft();
        // a model's name belongs to its service: another service starts with none, and its list
        var model = service.host().equals(d.host()) ? d.model() : "";
        var draft =
            new ModelDraft(
                service.provider(), "", model, service.address(), AgentSettings.Auth.KEY);
        yield listing(Next.<Pad.Model, Pad.Msg>of(with(m, o.draft(draft))), env);
      }
      case LoadModels() -> load(m, env);
      case UseModel(var entry) -> {
        if (!entry.usable()) {
          yield Next.of(m);
        }
        var d = o.draft();
        if (d.provider().runsItself()) { // a command line's models stay its own
          yield Next.of(with(m, o.draft(d.model(entry.id()))));
        }
        var run = Catalog.use(d.apply(o.saved()), entry);
        var models = o.models();
        yield Next.of(
            with(
                m,
                o.draft(
                        new ModelDraft(
                            run.provider(), d.key(), run.model(), run.baseUrl(), d.auth()))
                    .models(models)));
      }
      case Pick(var section) ->
          section == Section.SERVERS
              ? looked(Next.of(with(m, o.section(section).query(""))), env)
              : section == Section.SETUP
                  ? Next.of(
                      with(m, o.section(section).query("")),
                      Customize.read(with(m, o.section(section).query("")), env))
                  : Next.of(with(m, o.section(section).query("")));
      case SetTheme(var choice) -> {
        var prefs = choice instanceof ThemeChoice.Auto ? p.appearance(Prefs.Appearance.SYSTEM) : p;
        var shown =
            o.shelf().offer(choice).map(offer -> m.imported(Optional.of(offer.look()))).orElse(m);
        yield keep(shown.syntax(Optional.empty()), prefs.theme(choice), env, false);
      }
      case ImportTheme() ->
          Next.of(m, Cmd.perform(() -> env.chooseFiles().call(), ThemeChosen::new));
      case ThemeChosen(var files) ->
          files.fold(
              list ->
                  list.isEmpty()
                      ? Next.<Pad.Model, Pad.Msg>of(m)
                      : Next.<Pad.Model, Pad.Msg>of(
                          m,
                          Cmd.perform(
                              () -> Themes.read(list.getFirst()),
                              r ->
                                  new ThemeRead(
                                      new ThemeChoice.Imported(
                                          list.getFirst().toAbsolutePath().normalize()),
                                      r,
                                      true))),
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not choose a theme", e));
      case ThemeRead x -> Next.of(m); // answered above, whether or not the dialog is open
      case ShelfRead x -> Next.of(m);
      case InstallExtension x -> Next.of(m);
      case BrowseGallery x -> Next.of(m);
      case BrowseTyped x -> Next.of(m);
      case BrowseSearch x -> Next.of(m);
      case BrowseFound x -> Next.of(m);
      case InstallListing x -> Next.of(m);
      case ListingInstalled x -> Next.of(m);
      case ShowListing x -> Next.of(m);
      case ListingDetails x -> Next.of(m);
      case ListingPreviews x -> Next.of(m);
      case CloseListing x -> Next.of(m);
      case InstallExtensionFolder x -> Next.of(m);
      case ExtensionChosen x -> Next.of(m);
      case ExtensionFolderChosen x -> Next.of(m);
      case ExtensionInstalled x -> Next.of(m);
      case UninstallExtension x -> Next.of(m);
      case ExtensionRemoved x -> Next.of(m);
      case SetCodeSize(var size) -> keep(m, p.codeSize(size), env, false);
      case SetUiSize(var size) -> keep(m, p.uiSize(size), env, false);
      case SetUiFont(var font) -> keep(m, p.uiFont(font), env, false);
      case SetIndent(var indent) -> keep(m, p.indent(indent), env, false);
      case ToggleLineNumbers() -> keep(m, p.lineNumbers(!p.lineNumbers()), env, false);
      case ToggleGuides() -> keep(m, p.guides(!p.guides()), env, false);
      case ToggleMinimap() -> keep(m, p.minimap(!p.minimap()), env, false); // answered above
      case SetTerminal(var t) -> keep(m, p.terminal(t), env, false); // answered above
      case ToggleWrap() -> keep(m, p.wrap(!p.wrap()), env, false); // answered above
      case ToggleAutoClose() -> keep(m, p.autoClose(!p.autoClose()), env, false);
      case TogglePredict() -> keep(m, p.predict(!p.predict()), env, false);
      case SetSaving(var s) -> keep(m, p.saving(s), env, false);
      case SetDefaultMode(var mode) -> keep(m, p.defaultMode(mode), env, false);
      case SetCompactAt(var at) -> keep(m, p.agent(agent.compactAt(at)), env, false);
      case StepsDraft(var text) -> {
        var next = with(m, o.steps(text));
        try {
          int steps = Integer.parseInt(text.strip());
          if (steps >= 1 && steps <= 500) {
            yield keep(
                next,
                p.agent(
                    new AgentOptions(
                        steps, agent.allowedCommands(), agent.readAgentsMd(), agent.compactAt())),
                env,
                true);
          }
        } catch (NumberFormatException e) {
          // not a number yet: keep the text, apply nothing
        }
        yield Next.of(next);
      }
      case PatternDraft(var text) -> Next.of(with(m, o.pattern(text)));
      case AddPattern() -> {
        var pattern = o.pattern().strip();
        if (pattern.isEmpty() || agent.allowedCommands().contains(pattern)) {
          yield Next.of(with(m, o.pattern("")));
        }
        var list = new ArrayList<>(agent.allowedCommands());
        list.add(pattern);
        yield keep(
            with(m, o.pattern("")),
            p.agent(
                new AgentOptions(agent.maxSteps(), list, agent.readAgentsMd(), agent.compactAt())),
            env,
            true);
      }
      case RemovePattern(var pattern) -> {
        var list = new ArrayList<>(agent.allowedCommands());
        list.remove(pattern);
        yield keep(
            m,
            p.agent(
                new AgentOptions(agent.maxSteps(), list, agent.readAgentsMd(), agent.compactAt())),
            env,
            true);
      }
      case ToggleAgentsMd() ->
          keep(
              m,
              p.agent(
                  new AgentOptions(
                      agent.maxSteps(),
                      agent.allowedCommands(),
                      !agent.readAgentsMd(),
                      agent.compactAt())),
              env,
              true);
      case SetProvider(var provider) -> {
        var d = o.draft();
        var names = suggestions(provider);
        var name =
            provider.runsItself()
                ? "" // the command line's own default
                : suggestions(d.provider()).contains(d.model()) || d.model().isBlank()
                    ? (names.isEmpty() ? "" : names.getFirst())
                    : d.model();
        // a named service's address belongs to it: Anthropic or OpenAI's own then, else keep the
        // proxy
        var address = Services.of(d.provider(), d.baseUrl()).isPresent() ? "" : d.baseUrl();
        var next =
            with(
                m, o.draft(new ModelDraft(provider, d.key(), name, address, d.auth())).account(""));
        yield listing(Next.of(next, account(env, provider)), env);
      }
      case KeyDraft(var text) ->
          Next.of(
              with(
                  m,
                  o.draft(
                      new ModelDraft(
                          o.draft().provider(),
                          text,
                          o.draft().model(),
                          o.draft().baseUrl(),
                          o.draft().auth()))));
      case DiscardModel() -> Next.of(with(m, o.draft(ModelDraft.of(o.saved()))));
      case ModelName(var text) ->
          Next.of(
              with(
                  m,
                  o.draft(
                      new ModelDraft(
                          o.draft().provider(),
                          o.draft().key(),
                          text,
                          o.draft().baseUrl(),
                          o.draft().auth()))));
      case BaseUrl(var text) ->
          Next.of(
              with(
                  m,
                  o.draft(
                      new ModelDraft(
                          o.draft().provider(),
                          o.draft().key(),
                          o.draft().model(),
                          text,
                          o.draft().auth()))));
      case SaveModel() -> {
        var port = env.agent();
        var settings = o.draft().apply(port.settings());
        if (settings.model().isBlank() && !settings.provider().runsItself()) {
          yield Next.of(m.notice("Choose a model"));
        }
        var options = p.agent();
        var setUp = m.harness().setUp(settings.model());
        var h =
            setUp.layout(
                setUp.layout().chat(setUp.layout().chat().running(ModelMenu.Backend.of(settings))));
        var ready =
            settings.ready()
                ? h
                : new Harness.State(
                    h.view(),
                    h.sessions(),
                    h.current(),
                    h.drafts(),
                    h.dialog(),
                    false,
                    h.keyDraft(),
                    settings.model(),
                    h.made(),
                    h.effort(),
                    h.layout(),
                    h.library(),
                    h.suggest(),
                    h.drop());
        var next =
            m.harness(ready.dialog(Optional.of(o.draft(ModelDraft.of(settings)).saved(settings))));
        var listed =
            ModelMenu.fetch(
                Next.of(next),
                port,
                settings,
                List.of(ModelMenu.Backend.of(settings)),
                true); // a new key may list other models
        yield Next.of(
            listed.state(),
            listed
                .cmd()
                .combine(
                    Cmd.perform(
                        () -> {
                          port.configure(settings, options);
                          return "Model: " + settings.model();
                        },
                        Saved::new)));
      }
    };
  }

  /**
   * {@code shown} and a look at the installed language servers, which the Language servers page
   * lists.
   */
  private static Next<Pad.Model, Pad.Msg> looked(Next<Pad.Model, Pad.Msg> shown, Pad.Env env) {
    var look = Servers.update(shown.state(), new Servers.Scan(), env);
    return Next.of(look.state(), shown.cmd().combine(look.cmd()));
  }

  /**
   * Asks the command line {@code provider} runs on whether it is signed in; nothing for the others.
   */
  private static Cmd<Pad.Msg> account(Pad.Env env, AgentSettings.Provider provider) {
    var port = env.agent();
    return switch (provider) {
      case CODEX -> Cmd.perform(port::codexStatus, r -> new AccountStatus(provider, r));
      case CLAUDE_CODE -> Cmd.perform(port::claudeCodeStatus, r -> new AccountStatus(provider, r));
      case OPENCODE -> Cmd.perform(port::openCodeStatus, r -> new AccountStatus(provider, r));
      case ANTHROPIC, OPENAI -> Cmd.none();
    };
  }

  /** How the provider is named in messages. */
  static String name(AgentSettings.Provider provider) {
    return switch (provider) {
      case ANTHROPIC -> "Anthropic";
      case OPENAI -> "the service";
      case CODEX -> "Codex";
      case CLAUDE_CODE -> "Claude Code";
      case OPENCODE -> "OpenCode";
    };
  }

  /** Load models: the draft's provider asked for its list again, whatever is kept of it. */
  private static Next<Pad.Model, Pad.Msg> load(Pad.Model m, Pad.Env env) {
    return listing(Next.of(m), env, true);
  }

  /**
   * {@code next} with the dialog showing the list kept for its draft's provider, asked for when
   * there is none.
   */
  private static Next<Pad.Model, Pad.Msg> listing(Next<Pad.Model, Pad.Msg> next, Pad.Env env) {
    return listing(next, env, false);
  }

  private static Next<Pad.Model, Pad.Msg> listing(
      Next<Pad.Model, Pad.Msg> next, Pad.Env env, boolean again) {
    var m = next.state();
    var o = open(m);
    if (o.isEmpty()) {
      return next;
    }
    var d = o.get().draft();
    var settings = d.apply(o.get().saved());
    var shown = with(m, o.get().models(m.harness().layout().chat().models(d.host())));
    var asked =
        ModelMenu.fetch(
            Next.of(shown, next.cmd()),
            env.agent(),
            settings,
            List.of(ModelMenu.Backend.of(settings)),
            again);
    return Next.of(
        listed(asked.state(), asked.state().harness().layout().chat().models(d.host())),
        asked.cmd());
  }

  /**
   * {@code m} with an open dialog showing {@code list} when it is the list of its draft's provider.
   */
  static Pad.Model listed(Pad.Model m, Models list) {
    return open(m)
        .filter(o -> o.draft().host().equals(list.host()))
        .map(o -> with(m, o.models(list)))
        .orElse(m);
  }

  /**
   * The look {@code choice} read, now the user's choice: kept, with the syntax colours it brings.
   */
  private static Next<Pad.Model, Pad.Msg> chosen(
      Pad.Model m, ThemeChoice choice, Look look, Pad.Env env) {
    return keep(
        m.imported(Optional.of(look)).syntax(Optional.empty()),
        m.prefs().theme(choice),
        env,
        false);
  }

  /** How a theme read from disk is named in a message: its file's name, or its label. */
  private static String named(ThemeChoice choice) {
    return switch (choice) {
      case ThemeChoice.Imported(var file) -> String.valueOf(file.getFileName());
      case ThemeChoice.Installed(var extension, var label) -> label;
      case ThemeChoice.Auto a -> "the system's theme";
      case ThemeChoice.Bundled(var id) -> id;
    };
  }

  /**
   * The command that reads the theme the settings name at launch, when it is one read from disk.
   */
  static Cmd<Pad.Msg> loadTheme(Prefs prefs, Pad.Env env) {
    return switch (prefs.theme()) {
      case ThemeChoice.Imported(var file) ->
          Cmd.perform(() -> Themes.read(file), r -> new ThemeRead(prefs.theme(), r, false));
      case ThemeChoice.Installed(var id, var label) -> {
        var store = env.extensions();
        yield Cmd.perform(
            () -> store.theme(id, label), r -> new ThemeRead(prefs.theme(), r, false));
      }
      case ThemeChoice.Auto a -> Cmd.none();
      case ThemeChoice.Bundled b -> Cmd.none();
    };
  }

  /** How long typing in the registry search rests before it runs. */
  static final Duration BROWSE_REST = Duration.ofMillis(350);

  /** Opens the registry search and runs {@code q} at once. */
  private static Next<Pad.Model, Pad.Msg> search(Pad.Model m, Open o, String q, Pad.Env env) {
    var b = o.browse().search(q);
    var gallery = env.gallery();
    return Next.of(
        with(m, o.browse(b)),
        Cmd.perform(() -> gallery.search(q), r -> new BrowseFound(b.attempt(), r)));
  }

  /** The command that lists the installed extensions again, for the open dialog. */
  static Cmd<Pad.Msg> shelf(Pad.Env env) {
    var store = env.extensions();
    return Cmd.perform(() -> Shelf.of(store), ShelfRead::new);
  }

  /** Installs the extension at {@code source} in a command. */
  private static Next<Pad.Model, Pad.Msg> install(Pad.Model m, Path source, Pad.Env env) {
    var store = env.extensions();
    return Next.of(
        m,
        Cmd.perform(
            () -> store.install(source, ExtensionIndex.Source.FILE), ExtensionInstalled::new));
  }

  /**
   * An extension just installed: said, the list made again, and its first theme, if it has one, put
   * on.
   */
  static Next<Pad.Model, Pad.Msg> installed(Pad.Model m, Extensions.Installed i, Pad.Env env) {
    return installed(m, i, "", env);
  }

  /**
   * As {@link #installed(Pad.Model, Extensions.Installed, Pad.Env)}, putting on its theme {@code
   * label} if it has it.
   */
  static Next<Pad.Model, Pad.Msg> installed(
      Pad.Model m, Extensions.Installed i, String label, Pad.Env env) {
    var store = env.extensions();
    var themes = i.manifest().themes();
    var cmd = shelf(env);
    var on =
        themes.stream()
            .filter(t -> t.label().equals(label))
            .findFirst()
            .or(() -> themes.stream().findFirst())
            .map(ExtensionManifest.Theme::label);
    if (on.isPresent()) {
      var choice = new ThemeChoice.Installed(i.entry().id(), on.get());
      cmd =
          cmd.combine(
              Cmd.perform(
                  () -> store.theme(choice.extension(), choice.label()),
                  r -> new ThemeRead(choice, r, true)));
    }
    var about =
        on.isEmpty()
            ? "Version " + i.entry().version()
            : themes.size() == 1
                ? "Its theme is on."
                : "Its theme "
                    + on.get()
                    + " is on; "
                    + (themes.size() - 1)
                    + " more in Appearance.";
    return Toasts.also(
        Next.of(m, cmd), Kit.Tone.SUCCESS, "Installed " + i.manifest().name(), about);
  }

  /** {@code m} with {@code prefs}, saved, and given to the agent when its options changed. */
  static Next<Pad.Model, Pad.Msg> keep(
      Pad.Model m, Prefs prefs, Pad.Env env, boolean agentChanged) {
    var port = env.agent();
    return Next.of(
        m.prefs(prefs),
        Cmd.perform(
            () -> {
              env.savePrefs().accept(prefs);
              if (agentChanged) {
                port.configure(port.settings(), GitAiSettings.agent(prefs));
              }
              return "";
            },
            Saved::new));
  }
}
