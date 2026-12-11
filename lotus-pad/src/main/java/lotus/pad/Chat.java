package lotus.pad;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import lotus.a2ui.Json;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.api.Image;
import lotus.pad.agent.AgentSetup;
import lotus.pad.agent.FilePreview;

/**
 * What the conversation and its right-hand panel show open, closed or how tall: view state the user
 * sets by pressing, kept in the model and never in a session. Value type: immutable.
 *
 * <p>A part that opens and closes (a tool card, the model's thinking) has a way it shows by
 * default, which follows what it is about (a card is open while its tool runs, waits or failed,
 * closed once it is done); the user's press flips it from that default, so a card the user never
 * touched closes by itself when its tool ends, and one the user opened stays open.
 *
 * @param flipped the parts the user turned from their default, by key ({@link #card}, {@link
 *     #thought}, {@link #steps}, {@link #turn})
 * @param unclipped the parts whose long text the user asked to see whole
 * @param folded the panel's sections closed to their header
 * @param customize how the Customize section shows: its groups the user turned from their default,
 *     and the row the pointer is on
 * @param split where the panel's divider is: the part of its height above the Changes section, in
 *     [{@link #SPLIT_MIN}, {@link #SPLIT_MAX}], or NaN until the user drags it ({@link #placed})
 * @param catalogs the models each provider lists, by host, as far as they were asked for: loading,
 *     failed or listed
 * @param running what runs the model now: its name as the panel shows it (a service's name, Codex,
 *     or a host), its protocol and its address
 * @param took how long each session's last finished turn took, in whole seconds
 * @param previews the files each session has open in the panel ({@link FilePreview}), by session
 *     id; a session with none has no entry
 * @param reviews queued review notes by session id
 * @param overview whether the Editor view's right-hand panel shows the session's overview rather
 *     than its conversation
 * @param setups what the agent may use in each folder ({@link AgentSetup}), as last read
 * @param forms what the user entered on each generated surface ({@link GenUi}), by its key
 * @param pictures the pictures generated surfaces show from the web, by address, as fetched
 * @param asks what the user picked so far on each card of an agent's questions ({@link
 *     QuestionCard}), by {@link #card} of the session and the call that asks; kept only while the
 *     call asks
 * @param signIns how Claude Code's MCP servers stand in each folder, and the sign-ins under way
 *     ({@link McpSignIns}, ADR 0104)
 * @param header what each session shows under the Agent view's header: its tab and the sub-agent
 *     shown in its place ({@link SessionHeader}, ADR 0124)
 * @param inspect what the Trajectory and Statistics tabs keep ({@link Inspect}, ADR 0124)
 */
record Chat(
    Set<String> flipped,
    Set<String> unclipped,
    Set<Section> folded,
    Customize.Shown customize,
    float split,
    Map<String, Settings.Models> catalogs,
    ModelMenu.Backend running,
    Map<String, Integer> took,
    Map<String, FilePreview> previews,
    Map<String, List<Review.Note>> reviews,
    boolean overview,
    Map<Path, AgentSetup> setups,
    Map<String, Json> forms,
    Map<String, Image> pictures,
    Map<String, QuestionCard> asks,
    McpSignIns signIns,
    SessionHeader.State header,
    Inspect inspect) {

  /** The least and most of the panel's height the sections above Changes take. */
  static final float SPLIT_MIN = 0.15f, SPLIT_MAX = 0.85f;

  Chat {
    flipped = Set.copyOf(flipped);
    unclipped = Set.copyOf(unclipped);
    folded = Set.copyOf(folded);
    Objects.requireNonNull(customize, "customize");
    split = Float.isNaN(split) ? Float.NaN : Math.clamp(split, SPLIT_MIN, SPLIT_MAX);
    catalogs = Map.copyOf(catalogs);
    Objects.requireNonNull(running, "running");
    took = Map.copyOf(took);
    previews = Map.copyOf(previews);
    reviews = Map.copyOf(reviews);
    setups = Map.copyOf(setups);
    forms = Map.copyOf(forms);
    pictures = Map.copyOf(pictures);
    asks = Map.copyOf(asks);
    Objects.requireNonNull(signIns, "signIns");
    Objects.requireNonNull(header, "header");
    Objects.requireNonNull(inspect, "inspect");
  }

  static final Chat EMPTY =
      new Chat(
          Set.of(),
          Set.of(),
          Set.of(),
          Customize.Shown.EMPTY,
          Float.NaN,
          Map.of(),
          new ModelMenu.Backend("", AgentSettings.Provider.OPENAI, ""),
          Map.of(),
          Map.of(),
          Map.of(),
          false,
          Map.of(),
          Map.of(),
          Map.of(),
          Map.of(),
          McpSignIns.EMPTY,
          SessionHeader.State.EMPTY,
          Inspect.EMPTY);

  /** The right-hand panel's sections, top to bottom. */
  enum Section {
    SESSION("Session"),
    WORKTREES("Worktrees"),
    BOTS("Bots"),
    PLAN("Plan"),
    AGENTS("Subagents"),
    COMMANDS("Commands"),
    BACKGROUND("Background"),
    CUSTOMIZE("Customize"),
    CHANGES("Changes");

    final String title;

    Section(String title) {
      this.title = title;
    }
  }

  /** The key of tool call {@code call}'s card in session {@code session}. */
  static String card(String session, String call) {
    return session + ":tool:" + call;
  }

  /**
   * The key of the group of steps whose first tool call is {@code call} in session {@code session}
   * ({@link Steps}).
   */
  static String steps(String session, String call) {
    return session + ":steps:" + call;
  }

  /**
   * The key of the turn whose request is item {@code index} of session {@code session}: closed, the
   * turn's process (its thinking and tool calls) folds away and leaves its answers.
   */
  static String turn(String session, int index) {
    return session + ":turn:" + index;
  }

  /**
   * The key of project {@code project}'s list of sessions in the sidebar: turned, it shows more of
   * them ({@link ProjectSessions}).
   */
  static String sessions(Path project) {
    return "sessions:" + project;
  }

  /** The key of the thinking at item {@code index} of session {@code session}. */
  static String thought(String session, int index) {
    return session + ":thought:" + index;
  }

  /**
   * Whether a tool's card shows its body when the user has not said: while it runs, waits for an
   * answer or failed.
   */
  static boolean openByDefault(Session.Tool tool) {
    return switch (tool.state()) {
      case RUNNING, ASKING, FAILED -> true;
      case DONE, DENIED -> false;
    };
  }

  /**
   * What the settings open by default beyond what a part is about: finished edits ({@code edits}),
   * finished commands ({@code commands}), how thinking shows, and the waiting icon ({@code
   * spinner}, the {@link GitAiSettings#SPINNER} setting's value). Value type.
   */
  record Shows(
      boolean edits,
      boolean commands,
      GitAiSettings.Thinking thinking,
      Optional<String> parent,
      String spinner) {
    static final Shows DEFAULT = new Shows(false, false, GitAiSettings.Thinking.AUTO);

    Shows {
      Objects.requireNonNull(thinking, "thinking");
      Objects.requireNonNull(parent, "parent");
      Objects.requireNonNull(spinner, "spinner");
    }

    /** In a session's own conversation, with the default waiting icon. */
    Shows(boolean edits, boolean commands, GitAiSettings.Thinking thinking) {
      this(edits, commands, thinking, Optional.empty(), GitAiSettings.SPINNER_DEFAULT);
    }

    /** In the conversation of a sub-agent session {@code parent}'s agent started. */
    Shows under(String parent) {
      return new Shows(edits, commands, thinking, Optional.of(parent), spinner);
    }

    static Shows of(Options o) {
      return new Shows(
          o.bool(GitAiSettings.EXPAND_EDITS),
          o.bool(GitAiSettings.EXPAND_COMMANDS),
          o.choice(GitAiSettings.THINKING, GitAiSettings.Thinking.class),
          Optional.empty(),
          o.text(GitAiSettings.SPINNER));
    }

    /**
     * Whether a call shows its detail untouched: {@code byDefault}, or a finished edit or command
     * these open.
     */
    boolean tool(Session.Tool tool, boolean byDefault) {
      return byDefault || tool.state() == Session.ToolState.DONE && wanted(tool);
    }

    /**
     * Whether a group of steps opens untouched: {@code byDefault}, or it holds a finished call
     * these open.
     */
    boolean group(List<Session.Item> items, boolean byDefault) {
      return byDefault
          || items.stream().anyMatch(i -> i instanceof Session.Tool t && tool(t, false));
    }

    /**
     * Whether a thinking block is open untouched, {@code newest} when it is the newest thing a
     * working agent did.
     */
    boolean thought(boolean newest) {
      return switch (thinking) {
        case AUTO -> newest;
        case EXPANDED -> true;
        case COLLAPSED -> false;
      };
    }

    private boolean wanted(Session.Tool tool) {
      return switch (Steps.kind(tool)) {
        case "edit", "write" -> edits;
        case "command" -> commands;
        default -> false;
      };
    }
  }

  /** Whether part {@code key}, shown {@code byDefault} when untouched, is open. */
  boolean open(String key, boolean byDefault) {
    return byDefault != flipped.contains(key);
  }

  /**
   * The key of the text of session {@code session}'s waiting summary, shown in its card when open.
   */
  static String summaryKey(String session) {
    return "summary:" + session;
  }

  /** Part {@code key} turned the other way. */
  Chat flip(String key) {
    var set = new HashSet<>(flipped);
    if (!set.remove(key)) {
      set.add(key);
    }
    return new Chat(
        set, unclipped, folded, customize, split, catalogs, running, took, previews, reviews,
        overview, setups, forms, pictures, asks, signIns, header, inspect);
  }

  /** Part {@code key}'s long text shown whole, or clipped again. */
  Chat unclip(String key) {
    var set = new HashSet<>(unclipped);
    if (!set.remove(key)) {
      set.add(key);
    }
    return new Chat(
        flipped, set, folded, customize, split, catalogs, running, took, previews, reviews,
        overview, setups, forms, pictures, asks, signIns, header, inspect);
  }

  /** Section {@code s} folded to its header, or opened again. */
  Chat fold(Section s) {
    var set = new HashSet<>(folded);
    if (!set.remove(s)) {
      set.add(s);
    }
    return new Chat(
        flipped, unclipped, set, customize, split, catalogs, running, took, previews, reviews,
        overview, setups, forms, pictures, asks, signIns, header, inspect);
  }

  /** This with {@code shown} as how the Customize section shows. */
  Chat customize(Customize.Shown shown) {
    return new Chat(
        flipped, unclipped, folded, shown, split, catalogs, running, took, previews, reviews,
        overview, setups, forms, pictures, asks, signIns, header, inspect);
  }

  /**
   * The part of the panel's height above the Changes section: where the user put the divider, else
   * half.
   */
  @Override
  public float split() {
    return Float.isNaN(split) ? 0.5f : split;
  }

  /** Whether the user has dragged the panel's divider. */
  boolean placed() {
    return !Float.isNaN(split);
  }

  Chat split(float at) {
    return new Chat(
        flipped, unclipped, folded, customize, at, catalogs, running, took, previews, reviews,
        overview, setups, forms, pictures, asks, signIns, header, inspect);
  }

  /** The models {@code host} lists, as far as they were asked for: none for a host nobody asked. */
  Settings.Models models(String host) {
    return catalogs.getOrDefault(host, Settings.Models.NONE);
  }

  /** The models the running provider lists. */
  Settings.Models models() {
    return models(running.host());
  }

  /** These with {@code m} as what its host lists. */
  Chat models(Settings.Models m) {
    var map = new HashMap<>(catalogs);
    map.put(m.host(), m);
    return new Chat(
        flipped, unclipped, folded, customize, split, map, running, took, previews, reviews,
        overview, setups, forms, pictures, asks, signIns, header, inspect);
  }

  /**
   * The lists that came, by host, without those still asked for or failed: what is kept for the
   * next launch.
   */
  Map<String, List<Catalog.Entry>> listed() {
    var out = new TreeMap<String, List<Catalog.Entry>>();
    catalogs.forEach((host, m) -> {
      if (!host.isEmpty() && !m.entries().isEmpty()) {
        out.put(host, m.entries());
      }
    });
    return out;
  }

  /** These with {@code b} as what runs the model. */
  Chat running(ModelMenu.Backend b) {
    return new Chat(
        flipped, unclipped, folded, customize, split, catalogs, b, took, previews, reviews,
        overview, setups, forms, pictures, asks, signIns, header, inspect);
  }

  /** What runs the model, as the panel names it. */
  String backend() {
    return running.name();
  }

  /** The files session {@code id} has open in the panel. */
  FilePreview preview(String id) {
    return previews.getOrDefault(id, FilePreview.EMPTY);
  }

  /** Session {@code id}'s panel as {@code p}; a session with nothing to keep is not kept. */
  Chat preview(String id, FilePreview p) {
    var map = new HashMap<>(previews);
    if (p.idle()) {
      map.remove(id);
    } else {
      map.put(id, p);
    }
    return new Chat(
        flipped, unclipped, folded, customize, split, catalogs, running, took, map, reviews,
        overview, setups, forms, pictures, asks, signIns, header, inspect);
  }

  /** Comments queued for {@code id}. */
  List<Review.Note> review(String id) {
    return reviews.getOrDefault(id, List.of());
  }

  /** Replace the review queue of {@code id}. */
  Chat review(String id, List<Review.Note> notes) {
    if (review(id).equals(notes)) {
      return this;
    }
    var map = new HashMap<>(reviews);
    if (notes.isEmpty()) {
      map.remove(id);
    } else {
      map.put(id, List.copyOf(notes));
    }
    return new Chat(
        flipped, unclipped, folded, customize, split, catalogs, running, took, previews, map,
        overview, setups, forms, pictures, asks, signIns, header, inspect);
  }

  /** Without what session {@code id} had open or picked: the session is gone. */
  Chat forgotten(String id) {
    var map = new HashMap<>(previews);
    map.remove(id);
    return new Chat(
            flipped,
            unclipped,
            folded,
            customize,
            split,
            catalogs,
            running,
            took,
            map,
            reviews,
            overview,
            setups,
            forms,
            pictures,
            asks,
            signIns,
            header.forgotten(id),
            inspect)
        .review(id, List.of())
        .settled(id, Set.of());
  }

  /** The Editor view's panel showing the overview ({@code true}) or the conversation. */
  Chat overview(boolean shown) {
    return new Chat(
        flipped, unclipped, folded, customize, split, catalogs, running, took, previews, reviews,
        shown, setups, forms, pictures, asks, signIns, header, inspect);
  }

  /** Session {@code id}'s last turn took {@code seconds}. */
  Chat took(String id, int seconds) {
    var map = new HashMap<>(took);
    map.put(id, seconds);
    return new Chat(
        flipped, unclipped, folded, customize, split, catalogs, running, map, previews, reviews,
        overview, setups, forms, pictures, asks, signIns, header, inspect);
  }

  /** This with {@code s} as how Claude Code's MCP servers stand and the sign-ins under way. */
  Chat signIns(McpSignIns s) {
    return new Chat(
        flipped, unclipped, folded, customize, split, catalogs, running, took, previews, reviews,
        overview, setups, forms, pictures, asks, s, header, inspect);
  }

  /** What the agent may use in {@code root}, as last read; empty until read. */
  AgentSetup setup(Path root) {
    return setups.getOrDefault(root, AgentSetup.EMPTY);
  }

  /** This with {@code setup} as what the agent may use in {@code root}. */
  Chat setup(Path root, AgentSetup setup) {
    var map = new HashMap<>(setups);
    map.put(root, setup);
    return new Chat(
        flipped, unclipped, folded, customize, split, catalogs, running, took, previews, reviews,
        overview, map, forms, pictures, asks, signIns, header, inspect);
  }

  /** What the user entered on the generated surface {@code key}: its model, if they changed it. */
  Optional<Json> form(String key) {
    return Optional.ofNullable(forms.get(key));
  }

  /** This with {@code model} as what the user entered on the generated surface {@code key}. */
  Chat form(String key, Json model) {
    var map = new HashMap<>(forms);
    map.put(key, model);
    return new Chat(
        flipped, unclipped, folded, customize, split, catalogs, running, took, previews, reviews,
        overview, setups, map, pictures, asks, signIns, header, inspect);
  }

  /**
   * This with {@code picture} fetched from {@code address}, for the generated surfaces that show
   * it.
   */
  Chat picture(String address, Image picture) {
    var map = new HashMap<>(pictures);
    map.put(address, picture);
    return new Chat(
        flipped, unclipped, folded, customize, split, catalogs, running, took, previews, reviews,
        overview, setups, forms, map, asks, signIns, header, inspect);
  }

  /** What the user picked so far on the card of session {@code session}'s call {@code call}. */
  QuestionCard ask(String session, String call) {
    return asks.getOrDefault(card(session, call), QuestionCard.NONE);
  }

  /**
   * This with {@code card} as what the user picked on session {@code session}'s call {@code call};
   * {@link QuestionCard#NONE} forgets it.
   */
  Chat ask(String session, String call, QuestionCard card) {
    if (card.equals(ask(session, call))) {
      return this;
    }
    var map = new HashMap<>(asks);
    if (card.equals(QuestionCard.NONE)) {
      map.remove(card(session, call));
    } else {
      map.put(card(session, call), card);
    }
    return withAsks(map);
  }

  /** This with {@code h} as what each session shows under the header; this when it is the same. */
  Chat header(SessionHeader.State h) {
    return h.equals(header)
        ? this
        : new Chat(
            flipped, unclipped, folded, customize, split, catalogs, running, took, previews,
            reviews, overview, setups, forms, pictures, asks, signIns, h, inspect);
  }

  /** This with {@code i} as what the Trajectory and Statistics tabs keep. */
  Chat inspect(Inspect i) {
    return i.equals(inspect)
        ? this
        : new Chat(
            flipped, unclipped, folded, customize, split, catalogs, running, took, previews,
            reviews, overview, setups, forms, pictures, asks, signIns, header, i);
  }

  private Chat withAsks(Map<String, QuestionCard> map) {
    return new Chat(
        flipped, unclipped, folded, customize, split, catalogs, running, took, previews, reviews,
        overview, setups, forms, pictures, map, signIns, header, inspect);
  }

  /**
   * This keeping of session {@code session}'s picks only those of calls in {@code asking}, the
   * calls still asking.
   */
  Chat settled(String session, Set<String> asking) {
    var prefix = card(session, "");
    var map = new HashMap<>(asks);
    map.keySet()
        .removeIf(k -> k.startsWith(prefix) && !asking.contains(k.substring(prefix.length())));
    return map.size() == asks.size() ? this : withAsks(map);
  }
}
