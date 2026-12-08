package lotus.pad;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.agent.scope.Services;
import lotus.api.Align;
import lotus.api.Anchor;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Motion;
import lotus.kit.Type;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.ModelPicks;
import lotus.pad.commands.Keymap;

/**
 * The composer's model menu, after opencode's: one searchable list of the models of every provider
 * that is set up (Anthropic, each named service with a key, Codex and Claude Code when installed),
 * under a header for each provider that folds. Favourites and the last models picked lead, free
 * models come last, a search reads provider, id and name and marks what it found, and the row the
 * keys or the pointer are on shows its details in a card beside the menu. Picking a model of
 * another provider switches the provider and the model in one step. The effort is not in the list:
 * it has a chip of its own beside the model's (see {@link ShowEffort}). State, update and view are
 * pure; what the keys do is {@link Typed}, {@link Move}, {@link Confirm}, {@link FavouriteActive}
 * and {@link Close}.
 *
 * <p>Laws: a search keeps exactly the models whose provider, id and name hold every word; every
 * model listed is in exactly one section, favourites and recent ones leaving their provider, and
 * only while nothing is typed; the favourites and the recent models are bounded and without
 * repeats; folding a provider hides exactly its rows and never while searching; the chosen row is
 * always one the rows show; the running model is always listed.
 */
final class ModelMenu {

  private ModelMenu() {}

  /** How many models the Recent section keeps. */
  static final int RECENT = 5;

  /** The menu's width, the details card's, and the most of the window's height the menu takes. */
  static final float WIDTH = 360,
      DETAILS_WIDTH = 248,
      WINDOW_SHARE = 0.6f,
      MAX_HEIGHT = 420,
      MIN_HEIGHT = 240;

  // ---- keys and models ---------------------------------------------------------------------

  /**
   * The key of model {@code id} of the provider at {@code host}: what favourites, hidden and recent
   * models are kept by.
   */
  static String key(String host, String id) {
    return host + "|" + id;
  }

  /**
   * A model as the menu lists it. Value type.
   *
   * @param backend where it comes from
   * @param entry what the provider says about it
   */
  record Model(Backend backend, Catalog.Entry entry) {
    Model {
      Objects.requireNonNull(backend, "backend");
      Objects.requireNonNull(entry, "entry");
    }

    String key() {
      return ModelMenu.key(backend.host(), entry.id());
    }

    /** What the menu calls it. */
    String name() {
      return entry.name().isBlank() ? HarnessView.modelName(entry.id()) : entry.name();
    }

    boolean free() {
      return ModelMenu.free(entry);
    }

    /**
     * Whether {@code stored}, a key saved in the settings, is this model: by key, or a bare id from
     * before providers shared a list.
     */
    boolean is(String stored) {
      return stored.equals(key()) || stored.equals(entry.id());
    }
  }

  private static final Pattern FREE = Pattern.compile("(^|[^a-z])free([^a-z]|$)");

  /** Whether the id or the name of {@code e} says it costs nothing. */
  static boolean free(Catalog.Entry e) {
    return FREE.matcher((e.id() + " " + e.name()).toLowerCase(Locale.ROOT)).find();
  }

  // ---- search ------------------------------------------------------------------------------

  /**
   * What was typed, as words: lower case, letters and digits only. A word is found in a model's
   * text when it is in it with the separators taken out, so {@code gpt5} finds {@code gpt-5}. Value
   * type.
   */
  record Query(List<String> words) {
    Query {
      words = List.copyOf(words);
    }

    static Query of(String typed) {
      var out = new ArrayList<String>();
      for (var w : typed.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
        if (!w.isEmpty()) {
          out.add(w);
        }
      }
      return new Query(out);
    }

    boolean blank() {
      return words.isEmpty();
    }

    /** Whether {@code text} holds every word. */
    boolean matches(String text) {
      var compact = compact(text);
      return words.stream().allMatch(compact::contains);
    }

    boolean matches(Model m) {
      return matches(m.backend().name() + " " + m.entry().id() + " " + m.entry().name());
    }
  }

  /** {@code text} in lower case with everything but letters and digits taken out. */
  static String compact(String text) {
    return text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "");
  }

  /**
   * The models of {@code entries} that Lotuspad can run and {@code query} finds, in their order.
   */
  static List<Catalog.Entry> filter(List<Catalog.Entry> entries, Query query, String provider) {
    return entries.stream()
        .filter(Catalog.Entry::usable)
        .filter(e -> query.matches(provider + " " + e.id() + " " + e.name()))
        .toList();
  }

  /** A run of characters of a text, {@code from} to {@code to} (excluded). */
  record Span(int from, int to) {}

  /**
   * Where the words of {@code query} are first found in {@code text}, ignoring case: sorted, apart,
   * each span holding a word. A word only found across separators ({@code gpt5} in {@code gpt-5})
   * marks nothing.
   */
  static List<Span> marks(String text, Query query) {
    var lower = text.toLowerCase(Locale.ROOT);
    if (lower.length() != text.length()) {
      return List.of(); // a few scripts change length in lower case, and offsets would not line up
    }
    var found = new ArrayList<Span>();
    for (var w : query.words()) {
      int at = lower.indexOf(w);
      if (at >= 0) {
        found.add(new Span(at, at + w.length()));
      }
    }
    found.sort(Comparator.comparingInt(Span::from));
    var out = new ArrayList<Span>();
    for (var s : found) {
      if (!out.isEmpty() && s.from() <= out.getLast().to()) {
        var last = out.removeLast();
        out.add(new Span(last.from(), Math.max(last.to(), s.to())));
      } else {
        out.add(s);
      }
    }
    return List.copyOf(out);
  }

  // ---- sections ----------------------------------------------------------------------------

  /** What a section holds. */
  enum Kind {
    FAVOURITES,
    RECENT,
    PROVIDER,
    FREE
  }

  /**
   * A line under a section's models: a provider that is still asked or could not list its models.
   * {@code detail} is why, or {@code ""} while asking.
   */
  record Note(String text, String detail) {
    boolean failed() {
      return !detail.isEmpty();
    }
  }

  /**
   * What one provider lists now: its usable models, and whether it is still being asked or failed.
   * Value type.
   *
   * @param error why it could not be had, or {@code ""}
   */
  record Listing(Backend backend, List<Catalog.Entry> entries, boolean loading, String error) {
    Listing {
      Objects.requireNonNull(backend, "backend");
      entries = List.copyOf(entries);
      Objects.requireNonNull(error, "error");
    }
  }

  /**
   * A titled run of models.
   *
   * @param id what folds it: the provider's host, or {@code favourites}, {@code recent}, {@code
   *     free}
   * @param models all of its models, in order
   * @param note what to say under them, if anything
   * @param folded whether it shows its header only
   */
  record Section(
      Kind kind, String id, String title, List<Model> models, Optional<Note> note, boolean folded) {
    Section {
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(title, "title");
      models = List.copyOf(models);
    }

    /** The models its rows show: none while folded. */
    List<Model> shown() {
      return folded ? List.of() : models;
    }

    /** Whether pressing its header folds it. */
    boolean foldable() {
      return kind == Kind.PROVIDER || kind == Kind.FREE;
    }
  }

  /**
   * What the menu lists. Nothing typed: the favourites, then the {@code recent} models (at most
   * {@link #RECENT}, none already a favourite), each leaving its provider; then a section for each
   * provider in the order of {@code listings}; then the free models of every provider. Typed: the
   * models {@code query} finds, in their providers (and the free ones in theirs), with neither
   * favourites nor recent. Hidden models are left out, except the {@code running} one; {@code
   * managing} lists them all, in their providers only. A provider that is still asked or failed
   * keeps its section for its note. {@code folded} sections show their header only, unless
   * something is typed.
   */
  static List<Section> sections(
      List<Listing> listings,
      Query query,
      ModelPicks picks,
      List<String> recent,
      String running,
      Set<String> folded,
      boolean managing) {
    boolean blank = query.blank();
    var all = new ArrayList<Model>();
    for (var l : listings) {
      for (var e : l.entries()) {
        var model = new Model(l.backend(), e);
        if (e.usable()
            && (managing || !picks.hidden(model.key()) || model.key().equals(running))
            && query.matches(model)) {
          all.add(model);
        }
      }
    }
    boolean leading = blank && !managing;
    var favourites = new ArrayList<Model>();
    if (leading) {
      for (var key : picks.favourites()) {
        all.stream().filter(m -> m.key().equals(key)).findFirst().ifPresent(favourites::add);
      }
    }
    var recents = new ArrayList<Model>();
    if (leading) {
      all.stream()
          .filter(m -> m.key().equals(running) && !favourites.contains(m))
          .findFirst()
          .ifPresent(recents::add);
      for (var stored : recent) {
        all.stream()
            .filter(m -> m.is(stored) && !favourites.contains(m) && !recents.contains(m))
            .findFirst()
            .ifPresent(recents::add);
      }
    }
    var taken = new HashSet<String>();
    favourites.forEach(m -> taken.add(m.key()));
    var latest = recents.stream().limit(RECENT).toList();
    latest.forEach(m -> taken.add(m.key()));
    var rest = all.stream().filter(m -> !taken.contains(m.key())).toList();

    var out = new ArrayList<Section>();
    if (!favourites.isEmpty()) {
      out.add(
          new Section(
              Kind.FAVOURITES, "favourites", "Favourites", favourites, Optional.empty(), false));
    }
    if (!latest.isEmpty()) {
      out.add(new Section(Kind.RECENT, "recent", "Recent", latest, Optional.empty(), false));
    }
    boolean folds = blank;
    for (var l : listings) {
      var models =
          rest.stream()
              .filter(m -> m.backend().host().equals(l.backend().host()) && (managing || !m.free()))
              .toList();
      var note = blank || managing ? note(l) : Optional.<Note>empty();
      if (!models.isEmpty() || note.isPresent()) {
        out.add(
            new Section(
                Kind.PROVIDER,
                l.backend().host(),
                l.backend().name(),
                models,
                note,
                folds && folded.contains(l.backend().host())));
      }
    }
    var free = managing ? List.<Model>of() : rest.stream().filter(Model::free).toList();
    if (!free.isEmpty()) {
      out.add(
          new Section(
              Kind.FREE, "free", "Free", free, Optional.empty(), folds && folded.contains("free")));
    }
    return List.copyOf(out);
  }

  private static Optional<Note> note(Listing l) {
    if (l.loading()) {
      return Optional.of(new Note("Asking for its models…", ""));
    }
    return l.error().isEmpty()
        ? Optional.empty()
        : Optional.of(new Note("Could not list its models", l.error()));
  }

  /**
   * The models of {@code sections} in the order the rows show them: the ones the keys walk through.
   */
  static List<Model> rows(List<Section> sections) {
    return sections.stream().flatMap(s -> s.shown().stream()).toList();
  }

  /**
   * The row {@code delta} rows from {@code selected} among {@code size}, wrapping round; 0 for
   * none.
   */
  static int move(int selected, int delta, int size) {
    return size == 0 ? 0 : Math.floorMod(selected + delta, size);
  }

  /** The index among {@code rows} of the row for {@code active}, else the first. */
  static int chosen(List<Model> rows, String active) {
    for (int i = 0; i < rows.size(); i++) {
      if (rows.get(i).key().equals(active)) {
        return i;
      }
    }
    return 0;
  }

  /**
   * {@code recent} with {@code key} put first: bounded by {@link #RECENT}, the rest as it was, no
   * repeats.
   */
  static List<String> remember(List<String> recent, String key) {
    var out = new ArrayList<String>();
    out.add(key);
    recent.stream().filter(r -> !r.equals(key)).limit(RECENT - 1).forEach(out::add);
    return List.copyOf(out);
  }

  // ---- efforts -----------------------------------------------------------------------------

  /**
   * The efforts a model of {@code provider} takes when its list does not say: OpenAI's reasoning
   * has no level above high.
   */
  static List<AgentSettings.Effort> efforts(AgentSettings.Provider provider) {
    return provider == AgentSettings.Provider.OPENAI
        ? List.of(AgentSettings.Effort.LOW, AgentSettings.Effort.MEDIUM, AgentSettings.Effort.HIGH)
        : List.of(
            AgentSettings.Effort.LOW,
            AgentSettings.Effort.MEDIUM,
            AgentSettings.Effort.HIGH,
            AgentSettings.Effort.EXTRA);
  }

  /**
   * The efforts {@code entry} takes: what its list says, else what {@code provider}'s models take.
   */
  static List<AgentSettings.Effort> efforts(Catalog.Entry entry, AgentSettings.Provider provider) {
    return entry.efforts().isEmpty() ? efforts(provider) : entry.efforts();
  }

  /**
   * The effort to run among {@code supported}: {@code wanted} if the model takes it, else the
   * highest it takes below it, else its lowest, so a change of model never leaves an effort the
   * model refuses.
   */
  static AgentSettings.Effort fit(
      AgentSettings.Effort wanted, List<AgentSettings.Effort> supported) {
    if (supported.isEmpty() || supported.contains(wanted)) {
      return wanted;
    }
    return supported.stream()
        .filter(e -> e.compareTo(wanted) < 0)
        .max(Comparator.naturalOrder())
        .orElseGet(() -> supported.stream().min(Comparator.naturalOrder()).orElse(wanted));
  }

  /** The efforts the running model takes, as the list of its provider says. */
  static List<AgentSettings.Effort> efforts(Pad.Model m) {
    var chat = m.harness().layout().chat();
    var id = m.harness().model();
    return chat.models().entries().stream()
        .filter(e -> e.id().equals(id))
        .findFirst()
        .map(e -> efforts(e, chat.running().provider()))
        .orElseGet(() -> efforts(chat.running().provider()));
  }

  /** What the effort chip and its menu call {@code e}, in a word. */
  static String effortLabel(AgentSettings.Effort e) {
    return e == AgentSettings.Effort.EXTRA ? "X-High" : e.label();
  }

  /**
   * {@code s} set to run {@code e}: a service that picks the API per model (Zen, OpenAI-compatible,
   * Anthropic) goes by {@link Catalog#use}, what runs the model itself (Codex, any other command
   * line) only changes model.
   */
  static AgentSettings use(AgentSettings s, Catalog.Entry e) {
    return s.provider() == AgentSettings.Provider.ANTHROPIC
            || s.provider() == AgentSettings.Provider.OPENAI
        ? Catalog.use(s, e)
        : s.withModel(e.id());
  }

  // ---- providers ---------------------------------------------------------------------------

  /**
   * Where models come from: a service, Anthropic, Codex, or any address. Value type.
   *
   * @param name what the menu calls it
   * @param provider the protocol it speaks
   * @param address its address, or {@code ""} for the provider's own
   */
  record Backend(String name, AgentSettings.Provider provider, String address) {
    Backend {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(provider, "provider");
      Objects.requireNonNull(address, "address");
    }

    /** What {@code s} sends to now. */
    static Backend of(AgentSettings s) {
      return new Backend(Harness.backend(s), s.provider(), s.baseUrl());
    }

    /** The host its keys and its list of models are kept by. */
    String host() {
      return AgentSettings.host(provider, address);
    }

    /**
     * {@code s} sending to this backend: as it is when it already does, else with this one's
     * address and key.
     */
    AgentSettings apply(AgentSettings s) {
      return host().equals(s.host()) ? s : s.withAddress(provider, address);
    }
  }

  /**
   * The providers the menu lists for settings {@code s}: Anthropic and each named service that has
   * a key, Codex when it can run ({@code codex}), Claude Code when it is installed ({@code
   * claude}), and the one running now, if it is none of those. In a fixed order, one per host.
   */
  static List<Backend> backends(AgentSettings s, boolean codex, boolean claude) {
    var out = new LinkedHashMap<String, Backend>();
    var anthropic = new Backend("Anthropic", AgentSettings.Provider.ANTHROPIC, "");
    if (!s.keyFor(anthropic.host()).isBlank() || s.host().equals(anthropic.host())) {
      out.putIfAbsent(anthropic.host(), anthropic);
    }
    for (var service : Services.COMPATIBLE) {
      if (!s.keyFor(service.host()).isBlank() || s.host().equals(service.host())) {
        out.putIfAbsent(
            service.host(), new Backend(service.name(), service.provider(), service.address()));
      }
    }
    if (codex || s.provider() == AgentSettings.Provider.CODEX) {
      var c = new Backend("Codex", AgentSettings.Provider.CODEX, "");
      out.putIfAbsent(c.host(), c);
    }
    if (claude || s.provider() == AgentSettings.Provider.CLAUDE_CODE) {
      var c = new Backend("Claude Code", AgentSettings.Provider.CLAUDE_CODE, "");
      out.putIfAbsent(c.host(), c);
    }
    out.putIfAbsent(s.host(), Backend.of(s));
    return List.copyOf(out.values());
  }

  /** The backend of {@code all} that {@code s} sends to now. */
  static Backend current(List<Backend> all, AgentSettings s) {
    return all.stream()
        .filter(b -> b.host().equals(s.host()))
        .findFirst()
        .orElseGet(() -> Backend.of(s));
  }

  // ---- state -------------------------------------------------------------------------------

  /**
   * The open menu's own state, the target of {@link Menus.ModelPick}. Value type.
   *
   * @param typed the search field's text
   * @param active the key of the row the keys or the pointer are on; the first row when none of the
   *     rows is it
   * @param backends the providers it lists, read when it opened
   * @param current the provider that runs the model now
   * @param folded the ids of the sections folded to their header
   * @param managing whether the rows choose which models the list shows, instead of picking one
   * @param stepped whether the keys moved the chosen row last, so the list follows it; a menu that
   *     has just opened or been typed in starts at the top, and the pointer moves the row where it
   *     already is
   */
  record Open(
      String typed,
      String active,
      List<Backend> backends,
      Backend current,
      Set<String> folded,
      boolean managing,
      boolean stepped) {
    Open(
        String typed,
        String active,
        List<Backend> backends,
        Backend current,
        Set<String> folded,
        boolean managing) {
      this(typed, active, backends, current, folded, managing, false);
    }

    Open {
      Objects.requireNonNull(typed, "typed");
      Objects.requireNonNull(active, "active");
      backends = List.copyOf(backends);
      Objects.requireNonNull(current, "current");
      folded = Set.copyOf(folded);
    }

    Open typed(String text) {
      return new Open(text, "", backends, current, folded, managing, false);
    }

    Open active(String key) {
      return new Open(typed, key, backends, current, folded, managing, false);
    }

    Open stepTo(String key) {
      return new Open(typed, key, backends, current, folded, managing, true);
    }

    Open fold(String id) {
      var set = new LinkedHashSet<>(folded);
      if (!set.remove(id)) {
        set.add(id);
      }
      return new Open(typed, active, backends, current, set, managing, stepped);
    }

    Open managing(boolean on) {
      return new Open("", active, backends, current, folded, on, false);
    }
  }

  /**
   * What provider {@code b} lists in {@code m}: its models, with what must show for the one running
   * now when the list lacks it.
   */
  static Listing listing(Pad.Model m, Open open, Backend b) {
    var h = m.harness();
    var listed = h.layout().chat().models(b.host());
    var usable = listed.entries().stream().filter(Catalog.Entry::usable).toList();
    boolean asking = listed.loading();
    var error = listed.loading() ? "" : listed.error();
    if (!b.host().equals(open.current().host())) {
      return new Listing(b, usable, asking, error);
    }
    var api =
        open.current().provider() == AgentSettings.Provider.ANTHROPIC
            ? Catalog.Api.MESSAGES
            : Catalog.Api.CHAT;
    if (usable.isEmpty()) {
      var ids =
          h.model().startsWith("claude")
              ? AgentSettings.CLAUDE_MODELS
              : h.model().isEmpty() ? List.<String>of() : List.of(h.model());
      return new Listing(
          b,
          ids.stream()
              .map(id ->
                  new Catalog.Entry(
                      id,
                      HarnessView.modelName(id),
                      id.startsWith("claude") ? HarnessView.contextWindow(id) : 0,
                      api,
                      ""))
              .toList(),
          asking,
          error);
    }
    if (h.model().isEmpty() || usable.stream().anyMatch(e -> e.id().equals(h.model()))) {
      return new Listing(b, usable, asking, error);
    }
    var out = new ArrayList<Catalog.Entry>();
    out.add(new Catalog.Entry(h.model(), HarnessView.modelName(h.model()), 0, api, ""));
    out.addAll(usable);
    return new Listing(b, out, asking, error);
  }

  /** The sections the menu shows now. */
  static List<Section> sections(Pad.Model m, Open open) {
    var listings = open.backends().stream().map(b -> listing(m, open, b)).toList();
    return sections(
        listings,
        Query.of(open.typed()),
        m.prefs().picks(),
        m.prefs().recentModels(),
        key(open.current().host(), m.harness().model()),
        open.folded(),
        open.managing());
  }

  /** The model of the row that is chosen now, if there is a row. */
  static Optional<Model> chosen(Pad.Model m, Open open) {
    var rows = rows(sections(m, open));
    return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(chosen(rows, open.active())));
  }

  // ---- messages and update -----------------------------------------------------------------

  /** Messages of the model menu. */
  sealed interface Msg extends Pad.Msg
      permits Typed,
          Move,
          Confirm,
          Close,
          Pick,
          Activate,
          ToggleFavourite,
          FavouriteActive,
          Fold,
          Manage,
          ToggleHidden,
          ShowEffort,
          SetEffort,
          CycleEffort {}

  /** The search field's text changed. */
  record Typed(String text) implements Msg {}

  /** Move the chosen row by {@code delta}, wrapping round. */
  record Move(int delta) implements Msg {}

  /** Use the chosen row (Enter); while managing, show or hide it. */
  record Confirm() implements Msg {}

  /** Close the menu and change nothing (Escape). */
  record Close() implements Msg {}

  /**
   * Use {@code entry} of {@code backend} from the next request on, the provider switching with it.
   */
  record Pick(Catalog.Entry entry, Backend backend) implements Msg {
    public Pick {
      Objects.requireNonNull(entry, "entry");
      Objects.requireNonNull(backend, "backend");
    }
  }

  /** The pointer came onto the row of model {@code key}: it is the chosen one. */
  record Activate(String key) implements Msg {}

  /** Star or unstar the model {@code key}. */
  record ToggleFavourite(String key) implements Msg {}

  /** Star or unstar the chosen model (⌘F). */
  record FavouriteActive() implements Msg {}

  /** Fold or unfold section {@code id}. */
  record Fold(String id) implements Msg {}

  /** Switch between picking a model and choosing which models the list shows. */
  record Manage() implements Msg {}

  /** Show or hide model {@code key} in the list. */
  record ToggleHidden(String key) implements Msg {}

  /** Open the effort menu at {@code at}: the efforts the running model takes. */
  record ShowEffort(Anchor at) implements Msg {}

  /** Think at {@code effort} from the next request on. */
  record SetEffort(AgentSettings.Effort effort) implements Msg {}

  /** Think at the next effort the running model takes, the lowest after the highest (⇧⌘D). */
  record CycleEffort() implements Msg {}

  /**
   * The effort after {@code now} among {@code supported}, wrapping round; {@code now} when there is
   * none to change to.
   */
  static AgentSettings.Effort next(AgentSettings.Effort now, List<AgentSettings.Effort> supported) {
    if (supported.size() < 2) {
      return now;
    }
    int at = supported.indexOf(now);
    return at < 0 ? fit(now, supported) : supported.get((at + 1) % supported.size());
  }

  /**
   * Whether {@code msg} leaves the open menu open: all but a pick, a close and the effort's own
   * menu.
   */
  static boolean background(Msg msg) {
    return !(msg instanceof Close)
        && !(msg instanceof Pick)
        && !(msg instanceof ShowEffort)
        && !(msg instanceof SetEffort)
        && !(msg instanceof CycleEffort);
  }

  /**
   * The menu for the composer's chip at {@code at}. It reads the lists already asked for (at
   * launch, at a sign-in, when a key is saved, from Settings) and asks for none: a provider not
   * listed yet shows what runs now.
   */
  static Next<Pad.Model, Pad.Msg> open(Pad.Model m, Anchor at, Pad.Env env) {
    var port = env.agent();
    var settings = Harness.settingsOf(m.harness(), port);
    var all = backends(settings, port.canUseCodex(), port.canUseClaudeCode());
    var current = current(all, settings);
    var open =
        new Open("", key(current.host(), m.harness().model()), all, current, Set.of(), false);
    return Menus.update(m, new Menus.ShowMenu(new Menus.ModelPick(open), at), env);
  }

  /** Every provider {@code port} can send to now, as the menu lists them. */
  static List<Backend> backends(AgentPort port) {
    return backends(port.settings(), port.canUseCodex(), port.canUseClaudeCode());
  }

  /**
   * {@code next} asking for the models of each of {@code all}: always when {@code again}, else only
   * those not listed, failed or on their way. The answers come as {@link Harness.ModelsListed},
   * which keeps them for the next launch.
   */
  static Next<Pad.Model, Pad.Msg> fetch(
      Next<Pad.Model, Pad.Msg> next,
      AgentPort port,
      AgentSettings settings,
      List<Backend> all,
      boolean again) {
    var m = next.state();
    var chat = m.harness().layout().chat();
    var cmd = next.cmd();
    for (var b : all) {
      var known = chat.models(b.host());
      if (known.loading() || !again && known.error().isEmpty() && !known.entries().isEmpty()) {
        continue;
      }
      var host = b.host();
      var ask = b.apply(settings);
      chat = chat.models(new Settings.Models(host, true, known.entries(), ""));
      cmd =
          cmd.combine(Cmd.perform(() -> port.models(ask), r -> new Harness.ModelsListed(host, r)));
    }
    var h = m.harness();
    return Next.of(m.harness(h.layout(h.layout().chat(chat))), cmd);
  }

  private static Optional<Open> open(Pad.Model m) {
    return m.menu()
        .map(Menus.Menu::target)
        .filter(Menus.ModelPick.class::isInstance)
        .map(t -> ((Menus.ModelPick) t).open());
  }

  private static Pad.Model with(Pad.Model m, Open open) {
    return m.menu()
        .map(menu -> m.menu(Optional.of(new Menus.Menu(menu.at(), new Menus.ModelPick(open)))))
        .orElse(m);
  }

  /** {@code m} with {@code picks} chosen and saved. */
  private static Next<Pad.Model, Pad.Msg> save(Pad.Model m, ModelPicks picks, Pad.Env env) {
    var prefs = m.prefs().picks(picks);
    return Next.of(
        m.prefs(prefs),
        Cmd.perform(
            () -> {
              env.savePrefs().accept(prefs);
              return true;
            },
            r -> new Harness.Done()));
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var port = env.agent();
    var h = m.harness();
    return switch (msg) {
      case Typed(var raw) -> {
        var text = raw.replace("\n", "").replace("\r", "");
        yield Next.of(
            open(m)
                .filter(o -> !o.typed().equals(text))
                .map(o -> with(m, o.typed(text)))
                .orElse(m));
      }
      case Move(var delta) ->
          Next.of(
              open(m)
                  .map(o -> {
                    var rows = rows(sections(m, o));
                    return rows.isEmpty()
                        ? m
                        : with(
                            m,
                            o.stepTo(
                                rows.get(move(chosen(rows, o.active()), delta, rows.size()))
                                    .key()));
                  })
                  .orElse(m));
      case Activate(var key) ->
          Next.of(
              open(m)
                  .filter(o ->
                      !o.active().equals(key)
                          && rows(sections(m, o)).stream().anyMatch(r -> r.key().equals(key)))
                  .map(o -> with(m, o.active(key)))
                  .orElse(m));
      case Confirm() -> {
        var o = open(m);
        var model = o.flatMap(x -> chosen(m, x));
        if (model.isEmpty()) {
          yield Next.of(m);
        }
        yield o.get().managing()
            ? update(m, new ToggleHidden(model.get().key()), env)
            : update(
                m.menu(Optional.empty()),
                new Pick(model.get().entry(), model.get().backend()),
                env);
      }
      case Close() -> Next.of(m);
      case Pick(var entry, var backend) -> {
        var chosen = backend.apply(Harness.settingsOf(h, port));
        var next =
            use(chosen, entry).withEffort(fit(h.effort(), efforts(entry, chosen.provider())));
        var recent = remember(m.prefs().recentModels(), key(backend.host(), entry.id()));
        var prefs = m.prefs().recentModels(recent);
        var configured = Harness.configure(m.prefs(prefs), port, next);
        yield Next.of(
            configured.state(),
            configured
                .cmd()
                .combine(
                    Cmd.perform(
                        () -> {
                          env.savePrefs().accept(prefs);
                          return true;
                        },
                        r -> new Harness.Done())));
      }
      case ToggleFavourite(var key) -> save(m, m.prefs().picks().toggleFavourite(key), env);
      case FavouriteActive() ->
          open(m)
              .flatMap(o -> chosen(m, o))
              .map(x -> update(m, new ToggleFavourite(x.key()), env))
              .orElse(Next.of(m));
      case Fold(var id) -> Next.of(open(m).map(o -> with(m, o.fold(id))).orElse(m));
      case Manage() -> Next.of(open(m).map(o -> with(m, o.managing(!o.managing()))).orElse(m));
      case ToggleHidden(var key) -> save(m, m.prefs().picks().toggleHidden(key), env);
      case ShowEffort(var at) ->
          Menus.update(m, new Menus.ShowMenu(new Menus.EffortPick(efforts(m)), at), env);
      case CycleEffort() ->
          Harness.configure(
              m,
              port,
              Harness.settingsOf(h, port)
                  .withModel(h.model())
                  .withEffort(next(h.effort(), efforts(m))));
      case SetEffort(var effort) ->
          Harness.configure(
              m, port, Harness.settingsOf(h, port).withModel(h.model()).withEffort(effort));
    };
  }

  // ---- view --------------------------------------------------------------------------------

  /** A line of the list with the height it takes. */
  private record Line(String key, Node.Box<Pad.Msg> node, float height) {}

  /** The menu as a layer over the window. */
  static Node.Box<Pad.Msg> layer(Pad.Model m, Menus.Menu menu, Open open, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var h = m.harness();
    float row = k.metrics(Kit.MENU_SIZE).height();
    float head = k.metrics(Kit.Size.XS).height();
    float pad = t.space(2);
    float gap = t.space(1.5f);
    var query = Query.of(open.typed());
    var sections = sections(m, open);
    var rows = rows(sections);
    var active =
        rows.isEmpty()
            ? Optional.<Model>empty()
            : Optional.of(rows.get(chosen(rows, open.active())));
    var running = key(open.current().host(), h.model());
    var picks = m.prefs().picks();

    var lines = new ArrayList<Line>();
    if (open.managing()) { // what a press does now, and the way back to picking
      lines.add(
          new Line(
              "manage",
              ui.row(
                      k.text("Click a model to show or hide it in the list", Type.XS)
                          .color(t.mutedForeground())
                          .maxLines(1))
                  .align(Align.CENTER)
                  .height(head)
                  .padding(Insets.symmetric(0, k.metrics(Kit.MENU_SIZE).padding())),
              head));
    }
    for (int s = 0; s < sections.size(); s++) {
      var section = sections.get(s);
      float top = s == 0 && !open.managing() ? 0 : t.space(1.5f);
      lines.add(
          new Line(
              "head-" + section.id(), heading(k, section, query.blank(), top, head), head + top));
      for (var model : section.shown()) {
        boolean on = active.filter(a -> a.key().equals(model.key())).isPresent();
        var line =
            model(
                k,
                model,
                section.kind(),
                query,
                on,
                model.key().equals(running),
                picks,
                open.managing());
        // the chosen row asks to be scrolled into view when it appears; its place is in its key, so
        // it appears
        // again, and the list follows it, when it moves (a list that arrives above it, a star, a
        // fold)
        lines.add(
            new Line(
                on && open.stepped()
                    ? "active-" + lines.size() + "-" + model.key()
                    : "model-" + model.key(),
                on && open.stepped() ? line.revealed() : line,
                row));
      }
      if (!section.folded() && section.note().isPresent()) {
        float height = section.note().get().failed() ? row * 1.6f : row;
        lines.add(new Line("note-" + section.id(), note(k, section.note().get(), height), height));
      }
    }
    boolean asking = open.backends().stream().anyMatch(b -> listing(m, open, b).loading());
    if (rows.isEmpty() && (sections.isEmpty() || !query.blank())) {
      var text = query.blank() ? "No models" : asking ? "No model matches yet" : "No model matches";
      lines.add(new Line("none", note(k, new Note(text, ""), row), row));
    }

    float footer = row;
    float search = row;
    float fixed = 2 * pad + search + 1 + footer + 3 * gap;
    float window = menu.at().height();
    float cap =
        Math.max(
            MIN_HEIGHT,
            Math.min(MAX_HEIGHT, Math.min(window * WINDOW_SHARE, menu.at().room(t.space(2)))));
    float natural = (float) lines.stream().mapToDouble(Line::height).sum();
    float list = Math.min(natural, Math.max(row, cap - fixed));
    float total = fixed + list;

    var captures =
        Map.<String, Pad.Msg>of(
            "up",
            new Move(-1),
            "down",
            new Move(1),
            "enter",
            new Confirm(),
            "escape",
            open.managing() ? new Manage() : new Close(),
            "mod-f",
            new FavouriteActive());
    var field =
        Picking.field(k, open.typed(), "Search models…", Typed::new, captures, "model-search")
            .grow(1);
    // the button that went to managing says how to come back, in the same place
    Node<Pad.Msg> manage =
        open.managing()
            ? k.button("Done", new Manage(), Kit.Variant.PRIMARY, Kit.Size.SM)
            : k.iconButton(Icons.SLIDERS_HORIZONTAL, new Manage(), Kit.Size.SM, Kit.Variant.GHOST);
    var body = new ArrayList<Node.Keyed<Pad.Msg>>();
    lines.forEach(line -> body.add(line.node().key(line.key())));

    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    parts.add(ui.row(field, manage).gap(t.space(1)).align(Align.CENTER).key("search"));
    parts.add(ui.column(body).height(list).scrollY().key("list"));
    parts.add(k.separator().key("rule"));
    parts.add(
        k.item(
                Kit.MENU_SIZE,
                false,
                List.of(
                    k.icon(Icons.SETTINGS, 14).color(t.mutedForeground()),
                    k.text("Manage providers and keys…", Type.SM)
                        .color(t.mutedForeground())
                        .maxLines(1)
                        .grow(1),
                    k.icon(Icons.CHEVRON_RIGHT, 12).color(t.mutedForeground())))
            .onPress(new Settings.Show(Settings.Section.MODEL))
            .key("settings"));

    var panel =
        ui.column(parts)
            .gap(gap)
            .width(WIDTH)
            .height(total)
            .padding(Insets.all(pad))
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.card())
            .shadow(k.shadowLg())
            .clip();
    // a scrim under the panel closes the menu; a press on the panel's own blank parts is its own
    // and closes nothing
    float margin = t.space(2);
    var place = menu.at().placement(WIDTH, total, margin);
    var close = new Menus.CloseMenu();
    var grow = Motion.popFrom(place.originX(), place.originY(), place.width(), place.height());
    var card =
        ui.row(panel.passThrough(false)).width(place.width()).enter(grow).exit(Motion.leave(grow));
    var placed =
        ui.column(card).padding(Insets.of(place.top(), 0, 0, place.left())).passThrough(true);
    // the details of the chosen model beside the menu, on the side that has room; an empty box
    // keeps the tree's shape
    float left = place.left() - margin - DETAILS_WIDTH;
    float side = left >= margin ? left : place.left() + place.width() + margin;
    boolean room = side >= margin && side + DETAILS_WIDTH <= menu.at().width() - margin;
    // the empty box lets every press through: on top of the panel it would take them all, and the
    // menu would not
    // answer the pointer (while managing, or with no room beside it for the details)
    Node<Pad.Msg> beside = ui.row().passThrough(true);
    if (active.isPresent() && room && !open.managing()) {
      beside =
          ui.column(
                  details(k, m, active.get(), active.get().key().equals(running))
                      .maxHeight(Math.max(place.height(), 160)))
              .padding(Insets.of(place.top(), 0, 0, side))
              .passThrough(true);
    }
    return ui.stack(ui.row().onPress(close).onContextMenu(a -> close), placed, beside);
  }

  private static Insets sides(Kit<Pad.Msg> k) {
    return Insets.symmetric(0, k.metrics(Kit.MENU_SIZE).padding());
  }

  /** A section's header: a folding provider's has a chevron and takes a press. */
  private static Node.Box<Pad.Msg> heading(
      Kit<Pad.Msg> k, Section s, boolean blank, float top, float height) {
    var t = k.theme();
    var ui = k.ui();
    boolean folds = s.foldable() && blank;
    var parts = new ArrayList<Node<Pad.Msg>>();
    if (folds) {
      parts.add(
          k.icon(s.folded() ? Icons.CHEVRON_RIGHT : Icons.CHEVRON_DOWN, 12)
              .color(t.mutedForeground()));
    }
    parts.add(
        k.text(s.title(), Type.XS)
            .fontWeight(FontWeight.MEDIUM)
            .color(t.mutedForeground())
            .maxLines(1));
    if (s.models().size() > 0 && s.foldable() && blank) {
      parts.add(
          ui.row(
                  k.text(String.valueOf(s.models().size()), Type.XS)
                      .color(t.mutedForeground())
                      .noWrap())
              .padding(Insets.of(0, 0, 0, t.space(1))));
    }
    parts.add(ui.spacer());
    if (s.note().filter(n -> !n.failed()).isPresent()) {
      parts.add(k.spinner(12, t.mutedForeground()));
    }
    var content =
        folds
            ? k.item(Kit.Size.XS, false, parts).onPress(new Fold(s.id()))
            : ui.row(keyed(parts))
                .gap(t.space(1.5f))
                .align(Align.END)
                .height(height)
                .padding(sides(k));
    return ui.column(content).padding(Insets.of(top, 0, 0, 0)).height(height + top);
  }

  private static Node.Box<Pad.Msg> note(Kit<Pad.Msg> k, Note note, float height) {
    var t = k.theme();
    var ui = k.ui();
    var line = k.text(note.text(), Type.SM).color(t.mutedForeground()).maxLines(1);
    var more =
        note.detail().isEmpty()
            ? ui.spacer()
            : k.text(note.detail(), Type.XS).color(t.mutedForeground()).maxLines(1);
    return ui.column(ui.spacer(), line, more, ui.spacer()).height(height).padding(sides(k));
  }

  /**
   * One model: its name with what was typed marked, its provider where the section mixes them,
   * Free, how much it reads at once, a star and a check when it is the one running.
   */
  private static Node.Box<Pad.Msg> model(
      Kit<Pad.Msg> k,
      Model model,
      Kind kind,
      Query query,
      boolean chosen,
      boolean running,
      ModelPicks picks,
      boolean managing) {
    var t = k.theme();
    var ui = k.ui();
    var metrics = k.metrics(Kit.MENU_SIZE);
    boolean hidden = managing && picks.hidden(model.key());
    var label = new ArrayList<Node<Pad.Msg>>();
    label.add(name(k, model.name(), query, hidden ? t.mutedForeground() : t.foreground()));
    if (kind != Kind.PROVIDER && !managing) {
      label.add(k.text(model.backend().name(), Type.XS).color(t.mutedForeground()).maxLines(1));
    }
    if (model.free() && kind != Kind.FREE) {
      label.add(k.badge("Free", Kit.Variant.SECONDARY));
    }
    var parts = new ArrayList<Node<Pad.Msg>>();
    parts.add(ui.row(keyed(label)).gap(t.space(1.5f)).align(Align.CENTER).grow(1).clip());
    if (model.entry().context() > 0) {
      parts.add(
          k.text(HarnessView.tokens(model.entry().context()), Type.XS)
              .color(t.mutedForeground())
              .noWrap());
    }
    float cell = k.metrics(Kit.Size.XS).height();
    if (managing) {
      parts.add(
          k.icon(hidden ? Icons.EYE_OFF : Icons.EYE, metrics.icon())
              .color(hidden ? t.mutedForeground() : t.foreground()));
      return k.item(Kit.MENU_SIZE, chosen, parts)
          .onPress(new ToggleHidden(model.key()))
          .onHoverChange(over -> new Activate(model.key()));
    }
    boolean starred = picks.favourite(model.key());
    parts.add(
        starred || chosen
            ? k.quiet(
                    ui.row(
                            ui.spacer(),
                            k.icon(starred ? Icons.STAR_FILLED : Icons.STAR, 14)
                                .color(starred ? t.warning() : t.mutedForeground()),
                            ui.spacer())
                        .align(Align.CENTER)
                        .width(cell)
                        .height(cell)
                        .radius(k.metrics(Kit.Size.XS).radius()))
                .onPress(new ToggleFavourite(model.key()))
            : ui.row().width(cell));
    parts.add(
        running
            ? k.icon(Icons.CHECK, metrics.icon()).color(t.foreground())
            : ui.row().width(metrics.icon()));
    return k.item(Kit.MENU_SIZE, chosen, parts)
        .onPress(new Pick(model.entry(), model.backend()))
        .onHoverChange(over -> new Activate(model.key()));
  }

  private static List<Node.Keyed<Pad.Msg>> keyed(List<Node<Pad.Msg>> nodes) {
    var out = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (int i = 0; i < nodes.size(); i++) {
      out.add(nodes.get(i).key(i));
    }
    return out;
  }

  /** {@code name} in one line with the spans {@code query} found marked. */
  private static Node<Pad.Msg> name(Kit<Pad.Msg> k, String name, Query query, Color color) {
    var t = k.theme();
    var ui = k.ui();
    float size = k.metrics(Kit.MENU_SIZE).text();
    var spans = marks(name, query);
    if (spans.isEmpty()) {
      return k.text(name, Type.SM).fontSize(size).color(color).maxLines(1);
    }
    var parts = new ArrayList<Node<Pad.Msg>>();
    int at = 0;
    for (var span : spans) {
      if (span.from() > at) {
        parts.add(
            k.text(name.substring(at, span.from()), Type.SM).fontSize(size).color(color).noWrap());
      }
      parts.add(
          ui.row(
                  k.text(name.substring(span.from(), span.to()), Type.SM)
                      .fontSize(size)
                      .fontWeight(FontWeight.MEDIUM)
                      .color(t.foreground())
                      .noWrap())
              .background(t.info().withAlpha(0.28))
              .radius(t.radiusSm()));
      at = span.to();
    }
    if (at < name.length()) {
      parts.add(k.text(name.substring(at), Type.SM).fontSize(size).color(color).noWrap());
    }
    return ui.row(keyed(parts)).clip();
  }

  /** The keys that star the chosen model, as this platform writes them ({@code ⌘F}). */
  static String favouriteKeys() {
    var platform = Platform.current();
    return Keymap.Keys.parse("mod-f").resolve(platform).getFirst().label(platform);
  }

  /**
   * What the provider says about {@code model}: a card beside the menu, with nothing the provider
   * did not report.
   */
  private static Node.Box<Pad.Msg> details(
      Kit<Pad.Msg> k, Pad.Model m, Model model, boolean running) {
    var t = k.theme();
    var ui = k.ui();
    var entry = model.entry();
    var title = new ArrayList<Node<Pad.Msg>>();
    title.add(
        k.text(model.name(), Type.SM)
            .fontWeight(FontWeight.SEMI_BOLD)
            .color(t.foreground())
            .maxLines(2)
            .grow(1));
    if (model.free()) {
      title.add(k.badge("Free", Kit.Variant.SECONDARY));
    }
    var facts = new ArrayList<Node<Pad.Msg>>();
    facts.add(fact(k, "Provider", model.backend().name()));
    if (!entry.id().equals(model.name())) {
      facts.add(fact(k, "Model", entry.id()));
    }
    if (entry.context() > 0) {
      facts.add(fact(k, "Context", String.format(Locale.ROOT, "%,d tokens", entry.context())));
    }
    var efforts = efforts(entry, model.backend().provider());
    if (efforts.size() > 1) {
      facts.add(
          fact(
              k,
              "Effort",
              String.join(", ", efforts.stream().map(ModelMenu::effortLabel).toList())));
    }
    facts.add(fact(k, "Runs on", runsOn(model)));
    if (running) {
      facts.add(fact(k, "Status", "Running now"));
    }
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (int i = 0; i < facts.size(); i++) {
      rows.add(facts.get(i).key(i));
    }
    return ui.column(
            ui.row(keyed(title)).gap(t.space(1.5f)).align(Align.CENTER),
            k.separator(),
            ui.column(rows).gap(t.space(1.5f)),
            k.text(favouriteKeys() + " to star", Type.XS).color(t.mutedForeground()).maxLines(1))
        .gap(t.space(2.5f))
        .width(DETAILS_WIDTH)
        .padding(Insets.all(t.space(3)))
        .radius(t.radiusLg())
        .border(1, t.border())
        .background(t.card())
        .shadow(k.shadowLg())
        .clip()
        .passThrough(false);
  }

  private static Node.Box<Pad.Msg> fact(Kit<Pad.Msg> k, String label, String value) {
    var t = k.theme();
    var ui = k.ui();
    return ui.row(
            k.text(label, Type.XS).color(t.mutedForeground()).noWrap(),
            ui.spacer(),
            ui.row(k.text(value, Type.XS).color(t.foreground()).maxLines(2))
                .maxWidth(DETAILS_WIDTH * 0.74f))
        .gap(t.space(3))
        .align(Align.START);
  }

  /**
   * How {@code model} is reached: by the command line that runs it, or by the API its provider
   * serves it on.
   */
  static String runsOn(Model model) {
    return switch (model.backend().provider()) {
      case CODEX -> "Codex command line";
      case CLAUDE_CODE -> "Claude Code command line";
      case OPENCODE -> "OpenCode's server";
      case ANTHROPIC -> "Anthropic messages API";
      case OPENAI ->
          model.backend().name()
              + (model.entry().api() == Catalog.Api.MESSAGES
                  ? ", messages API"
                  : ", chat completions");
    };
  }
}
