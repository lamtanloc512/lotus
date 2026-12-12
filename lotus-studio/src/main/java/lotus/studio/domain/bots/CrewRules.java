package lotus.studio.domain.bots;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.api.Result;
import lotus.studio.domain.agent.Agent;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.ai.Access;

/**
 * What the window answers an agent's crew calls ({@link CrewCall}, ADR 0076), in words for the
 * model: the bots a session may use and what a bot can run on, the first request of a session a bot
 * runs, where the sessions a session started are, and a proposed bot read from the tool's fields.
 * Pure.
 *
 * <p>Laws ({@code CrewRulesLawsTest}): a session hears about the sessions it started and no other;
 * a session a bot runs starts none of its own; a bot's first request holds its instructions and the
 * whole task; every effort and mode reads back from the word the tools document for it; a proposal
 * that names an id no bot has, or no name, is refused with why, never thrown.
 */
public final class CrewRules {

  private CrewRules() {}

  /** What a session a bot runs is told when it would start one. */
  public static final String SPAWNED_DO_NOT_SPAWN =
      "A session a bot runs does not start sessions of its own; the session that started it does.";

  /** What an agent is told when the user has a dialog open already. */
  public static final String BUSY =
      "The user has another dialog open in Lotus Studio; propose it again in a moment.";

  /** What a call that never reaches the window is told: no folder, or no such session. */
  public static String noSession(String session) {
    return "No session " + session + " in this window.";
  }

  /**
   * The bots session {@code session} may start a session with, as it has them, then the providers a
   * bot can run on.
   */
  public static String list(Bots.State state, String session, Model inUse) {
    if (state.spawned().containsKey(session)) {
      return SPAWNED_DO_NOT_SPAWN;
    }
    var usable = state.usable(session);
    var head =
        usable.isEmpty()
            ? "No bots are on for this session. Propose one with save_bot; the user saves it."
            : "Bots you can start a session with (spawn_session):\n"
                + String.join("\n", usable.stream().map(Bots.Bot::described).toList());
    return head + "\n\n" + providers(inUse);
  }

  /**
   * The providers a bot may run on, each with the models known for it, and the efforts and modes.
   */
  public static String providers(Model inUse) {
    var out = new StringBuilder("Providers a bot can run on (save_bot):");
    for (var p : AgentSettings.Provider.values()) {
      var models = new ArrayList<>(Access.suggested(p));
      if (p == inUse.provider() && !inUse.model().isBlank() && !models.contains(inUse.model())) {
        models.addFirst(inUse.model());
      }
      out.append("\n- ")
          .append(Access.name(p))
          .append(models.isEmpty() ? " (its default model)" : ": " + String.join(", ", models));
    }
    return out.append(
            "\nEfforts: low, medium, high, extra, max, ultra. Modes: ask, edits, plan, auto.")
        .toString();
  }

  /** The first request of a session {@code bot} runs: its instructions, then the work. */
  public static String task(Bots.Bot bot, String prompt) {
    return bot.instructions().isBlank()
        ? prompt.strip()
        : "Instructions for this session:\n"
            + bot.instructions().strip()
            + "\n\nTask:\n"
            + prompt.strip();
  }

  /** What the agent is told once session {@code child} started with {@code bot}. */
  public static String started(String child, Bots.Bot bot) {
    return "Started session "
        + child
        + " with bot "
        + bot.id()
        + ", in a tab of its own. It works on its own while you go on: session_status with session "
        + child
        + " reads where it is, message_session tells it more.";
  }

  /** Why bot {@code wanted} does not start a session for {@code session}. */
  public static String noBot(Bots.State state, String session, String wanted) {
    var usable = state.usable(session);
    return "No bot "
        + wanted
        + " for this session. "
        + (usable.isEmpty()
            ? "The user has none on; they add bots from the Agent view's sidebar."
            : "There are: " + String.join(", ", usable.stream().map(Bots.Bot::id).toList()) + ".");
  }

  /**
   * Where the sessions {@code parent} started are, or session {@code child} with its last reply;
   * nothing about a session {@code parent} did not start.
   */
  public static String status(Bots.State state, Agent agent, String parent, String child) {
    var mine = state.children(parent);
    if (child.isBlank()) {
      if (mine.isEmpty()) {
        return "You have started no session.";
      }
      var lines = new ArrayList<String>();
      for (var id : mine) {
        agent
            .find(id)
            .ifPresent(s -> {
              var reply = lastReply(s);
              lines.add(
                  "- "
                      + id
                      + " \""
                      + s.title()
                      + "\" ("
                      + state.spawned().get(id).bot()
                      + "): "
                      + phase(s)
                      + (reply.isEmpty() ? "" : ". Last reply: " + cut(reply, 240)));
            });
      }
      return lines.isEmpty() ? "The sessions you started are closed." : String.join("\n", lines);
    }
    var id = child.strip();
    if (!mine.contains(id)) {
      return notYours(id, mine);
    }
    var s = agent.find(id);
    if (s.isEmpty()) {
      return "Session " + id + " is closed.";
    }
    var reply = lastReply(s.get());
    return "Session "
        + id
        + " \""
        + s.get().title()
        + "\", bot "
        + state.spawned().get(id).bot()
        + ": "
        + phase(s.get())
        + "."
        + (reply.isEmpty() ? " It has not replied yet." : "\nLast reply:\n" + cut(reply, 6000));
  }

  /** What {@code parent} is told of session {@code child} it did not start. */
  public static String notYours(String child, List<String> mine) {
    return child
        + " is not a session you started."
        + (mine.isEmpty() ? "" : " Yours: " + String.join(", ", mine) + ".");
  }

  /** Where session {@code s} is, in words. */
  static String phase(Session s) {
    return switch (s.phase()) {
      case RUNNING -> "working";
      case ASKING -> "waiting for the user to allow a step";
      case IDLE ->
          s.items().stream().anyMatch(i -> i instanceof Session.User)
              ? "done, idle"
              : "not started";
    };
  }

  /** The text of the last reply of {@code s}, its blocks joined; empty when it has none. */
  public static String lastReply(Session s) {
    var items = s.items();
    String block = null;
    for (int i = items.size() - 1; i >= 0 && block == null; i--) {
      if (items.get(i) instanceof Session.User) {
        return "";
      }
      if (items.get(i) instanceof Session.Reply r) {
        block = r.block();
      }
    }
    if (block == null) {
      return "";
    }
    var out = new StringBuilder();
    for (var i : items) {
      if (i instanceof Session.Reply r && r.block().equals(block)) {
        out.append(r.text());
      }
    }
    return out.toString().strip();
  }

  private static String cut(String text, int most) {
    return text.length() <= most ? text : text.substring(0, most) + "…";
  }

  /** The effort {@code text} names, as the tools write it. */
  public static Optional<AgentSettings.Effort> effort(String text) {
    return switch (text.strip().toLowerCase(Locale.ROOT)) {
      case "low" -> Optional.of(AgentSettings.Effort.LOW);
      case "medium" -> Optional.of(AgentSettings.Effort.MEDIUM);
      case "high" -> Optional.of(AgentSettings.Effort.HIGH);
      case "extra", "xhigh" -> Optional.of(AgentSettings.Effort.EXTRA);
      case "max" -> Optional.of(AgentSettings.Effort.MAX);
      case "ultra" -> Optional.of(AgentSettings.Effort.ULTRA);
      default -> Optional.empty();
    };
  }

  /** The word the tools write for {@code e}. */
  public static String word(AgentSettings.Effort e) {
    return e.name().toLowerCase(Locale.ROOT);
  }

  /** The mode {@code text} names, as the tools write it. */
  public static Optional<Session.Mode> mode(String text) {
    return switch (text.strip().toLowerCase(Locale.ROOT).replace('_', ' ')) {
      case "ask" -> Optional.of(Session.Mode.ASK);
      case "edits", "accept edits", "edit" -> Optional.of(Session.Mode.ACCEPT_EDITS);
      case "plan" -> Optional.of(Session.Mode.PLAN);
      case "auto" -> Optional.of(Session.Mode.AUTO);
      default -> Optional.empty();
    };
  }

  /** The word the tools write for {@code m}. */
  public static String word(Session.Mode m) {
    return m == Session.Mode.ACCEPT_EDITS ? "edits" : m.name().toLowerCase(Locale.ROOT);
  }

  /** The provider {@code text} names: its name as people write it, or its constant's. */
  public static Optional<AgentSettings.Provider> provider(String text) {
    var wanted = text.strip().toLowerCase(Locale.ROOT).replace('_', ' ').replace('-', ' ');
    for (var p : AgentSettings.Provider.values()) {
      if (Access.name(p).toLowerCase(Locale.ROOT).equals(wanted)
          || p.name().toLowerCase(Locale.ROOT).replace('_', ' ').equals(wanted)) {
        return Optional.of(p);
      }
    }
    return Optional.empty();
  }

  /**
   * The bot {@code fields} propose: the bot whose id they name changed, or a new one on {@code
   * inUse}; or why they do not read. A new bot's id is chosen when the user saves it.
   */
  public static Result<Crew.Draft> proposed(
      Bots.State state, Map<String, String> fields, Model inUse) {
    var id = fields.getOrDefault("id", "").strip();
    var existing = id.isEmpty() ? Optional.<Bots.Bot>empty() : state.bot(id);
    if (!id.isEmpty() && existing.isEmpty()) {
      return Result.err("No bot " + id + " to change. Leave id empty for a new bot.");
    }
    var name =
        fields
            .getOrDefault("name", existing.map(Bots.Bot::name).orElse(""))
            .strip()
            .replace('\n', ' ');
    if (name.isEmpty()) {
      return Result.err("Give the bot a name.");
    }
    var bot =
        existing
            .orElseGet(() ->
                new Bots.Bot(
                    Bots.id(name, state.bots()),
                    name,
                    "",
                    "",
                    inUse.provider(),
                    inUse.baseUrl(),
                    inUse.model(),
                    inUse.effort(),
                    Session.Mode.ACCEPT_EDITS,
                    false))
            .named(name);
    if (fields.containsKey("role")) {
      bot = bot.role(fields.get("role").strip().replace('\n', ' '));
    }
    if (fields.containsKey("instructions")) {
      bot = bot.instructions(fields.get("instructions").strip());
    }
    if (fields.containsKey("provider")) {
      var p = provider(fields.get("provider"));
      if (p.isEmpty()) {
        var names = new ArrayList<String>();
        for (var x : AgentSettings.Provider.values()) {
          names.add(Access.name(x));
        }
        return Result.err(
            "No provider " + fields.get("provider") + ". There are: " + String.join(", ", names));
      }
      if (p.get() != bot.provider()) {
        bot = bot.on(p.get(), p.get() == inUse.provider() ? inUse.baseUrl() : "", "");
      }
    }
    if (fields.containsKey("model")) {
      bot = bot.on(bot.provider(), bot.address(), fields.get("model").strip().replace('\n', ' '));
    }
    if (fields.containsKey("effort")) {
      var e = effort(fields.get("effort"));
      if (e.isEmpty()) {
        return Result.err(
            "No effort " + fields.get("effort") + ": low, medium, high, extra, max or ultra.");
      }
      bot = bot.effort(e.get());
    }
    if (fields.containsKey("mode")) {
      var m = mode(fields.get("mode"));
      if (m.isEmpty()) {
        return Result.err("No mode " + fields.get("mode") + ": ask, edits, plan or auto.");
      }
      bot = bot.mode(m.get());
    }
    if (fields.containsKey("worktree")) {
      bot = bot.worktree(fields.get("worktree").strip().equalsIgnoreCase("true"));
    }
    return Result.ok(new Crew.Draft(bot, existing.isEmpty()));
  }

  /** What the agent that proposed {@code kept} is told once the user saved it. */
  public static String saved(Bots.Bot kept, boolean isNew) {
    return "The user saved bot "
        + kept.id()
        + (isNew ? "" : " (changed)")
        + ":\n"
        + kept.described();
  }
}
