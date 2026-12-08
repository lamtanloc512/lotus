package lotus.pad;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.api.Align;
import lotus.api.Anchor;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.pad.agent.Bots;
import lotus.pad.agent.CrewDesk;

/**
 * Sessions an agent starts with the user's bots ({@link Bots}): the window's side of {@link
 * lotus.agent.Crew}. An agent's call comes as {@link Harness.Asked}-like {@link Asked} and is
 * answered from the window's state: the bots a session may use, a new session started in a tab of
 * its own (the shown one stays shown), where a started session is, a message into it. And the bots'
 * panel under Projects, the dialog that edits one, and each session's section that turns bots off
 * or gives one another model or effort for that session.
 */
final class Crews {

  private Crews() {}

  /** Messages of the crew and the bots. */
  sealed interface Msg extends Pad.Msg
      permits BotsRead,
          BotsKept,
          Asked,
          TreeMade,
          NewBot,
          EditBot,
          Edit,
          SaveBot,
          DeleteBot,
          Discard,
          Choose,
          Toggle,
          Override,
          ClearOverride {}

  /** Close the bot's dialog without keeping it; an agent that proposed it is told. */
  record Discard() implements Msg {}

  /** The bots kept from earlier launches were read. */
  record BotsRead(Result<List<Bots.Bot>> bots) implements Msg {}

  /** The bots were written, or why not. */
  record BotsKept(Result<Boolean> kept) implements Msg {}

  /** An agent asked the crew {@code request}. */
  record Asked(CrewDesk.Request request) implements Msg {}

  /**
   * The worktree for session {@code child}, which {@code request} started, was made, or why not.
   */
  record TreeMade(CrewDesk.Spawn request, String child, String bot, Result<Path> folder)
      implements Msg {}

  /** Make a bot on the settings in use, and open it in the dialog. */
  record NewBot() implements Msg {}

  /** Open bot {@code id} in the dialog. */
  record EditBot(String id) implements Msg {}

  /** The bot in the dialog, changed. */
  record Edit(Bots.Bot bot) implements Msg {}

  /** Keep the bot in the dialog and close it. */
  record SaveBot() implements Msg {}

  /** Remove bot {@code id}. */
  record DeleteBot(String id) implements Msg {}

  /** Open a select's menu at {@code at}: its header and choices. */
  record Choose(Anchor at, Menus.Pick pick) implements Msg {}

  /** Turn bot {@code bot} off, or back on, in session {@code session}. */
  record Toggle(String session, String bot) implements Msg {}

  /** Give bot {@code bot} another model or effort in session {@code session} alone. */
  record Override(String session, String bot, Bots.Override override) implements Msg {}

  /** Session {@code session} has bot {@code bot} as it is again. */
  record ClearOverride(String session, String bot) implements Msg {}

  /**
   * The bot being edited.
   *
   * @param bot as it is now
   * @param isNew it is not in the list yet
   */
  record Editing(
      Bots.Bot bot, boolean isNew, List<ModelMenu.Backend> backends, Optional<Proposal> proposal)
      implements Harness.Dialog {
    Editing {
      Objects.requireNonNull(bot, "bot");
      backends = List.copyOf(backends);
      Objects.requireNonNull(proposal, "proposal");
    }

    Editing(Bots.Bot bot, boolean isNew, List<ModelMenu.Backend> backends) {
      this(bot, isNew, backends, Optional.empty());
    }

    Editing bot(Bots.Bot b) {
      return new Editing(b, isNew, backends, proposal);
    }
  }

  /**
   * What an agent proposed in the dialog: to save the bot shown, or to delete it, and where the
   * answer goes.
   *
   * @param request the call, answered with what the user did
   * @param by the title of the session whose agent proposed it
   * @param delete it proposes to delete the bot, not to save it
   */
  record Proposal(CrewDesk.Request request, String by, boolean delete) {
    Proposal {
      Objects.requireNonNull(request, "request");
      Objects.requireNonNull(by, "by");
    }
  }

  /**
   * {@code next}, the dialog {@code was} having closed: an agent that proposed what it showed is
   * told it was not kept.
   */
  static Next<Pad.Model, Pad.Msg> discarded(
      Next<Pad.Model, Pad.Msg> next, Optional<Harness.Dialog> was) {
    if (was.orElse(null) instanceof Editing e && e.proposal().isPresent()) {
      var p = e.proposal().get();
      return Next.of(
          next.state(),
          next.cmd()
              .combine(
                  answer(
                      p.request(),
                      p.delete()
                          ? "The user kept bot " + e.bot().id() + "."
                          : "The user did not save the bot.")));
    }
    return next;
  }

  static boolean background(Msg msg) {
    return msg instanceof BotsRead
        || msg instanceof BotsKept
        || msg instanceof Asked
        || msg instanceof TreeMade;
  }

  /**
   * At launch: the bots read, and the agents' calls taken for the window's life when the port has a
   * desk.
   */
  static Cmd<Pad.Msg> start(Pad.Env env) {
    var agent = env.agent();
    Cmd<Pad.Msg> read = Cmd.perform(agent::bots, BotsRead::new);
    var desk = agent.crew();
    if (desk == CrewDesk.NONE) {
      return read;
    }
    return read.combine(
        Cmd.stream(emit -> desk.serve(r -> emit.accept(new Asked(r))), r -> new Harness.Done()));
  }

  private static Bots.State bots(Pad.Model m) {
    return m.harness().layout().bots();
  }

  private static Pad.Model with(Pad.Model m, Bots.State b) {
    var h = m.harness();
    return m.harness(h.layout(h.layout().bots(b)));
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var h = m.harness();
    var port = env.agent();
    return switch (msg) {
      case BotsRead(var read) ->
          read.fold(
              list -> Next.<Pad.Model, Pad.Msg>of(with(m, bots(m).bots(list))),
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not read your bots", e));
      case BotsKept(var kept) ->
          kept.fold(
              ok -> Next.<Pad.Model, Pad.Msg>of(m),
              e -> Toasts.show(m, Kit.Tone.ERROR, "Could not keep your bots", e));
      case Asked(var request) -> asked(m, request, env);
      case TreeMade(var request, var child, var bot, var folder) ->
          folder.fold(
              path -> {
                var placed = m.harness(h.layout(h.layout().moved(child, path)));
                var b = bots(m).bot(bot).orElse(null);
                var sent =
                    Harness.send(
                        placed,
                        child,
                        b == null ? request.prompt() : task(b, request.prompt()),
                        env);
                return Next.of(
                    sent.state(),
                    sent.cmd()
                        .combine(
                            answer(
                                request,
                                started(child, request, b)
                                    + " It works in "
                                    + path
                                    + ", on a branch of its own.")));
              },
              e -> Next.of(m, answer(request, "Session " + child + " has no worktree: " + e)));
      case NewBot() -> {
        var b = Bots.Bot.of(Bots.id("bot", bots(m).bots()), "New bot", port.settings());
        yield Next.of(m.harness(h.dialog(Optional.of(new Editing(b, true, backends(env))))));
      }
      case EditBot(var id) ->
          Next.of(
              bots(m)
                  .bot(id)
                  .map(b -> m.harness(h.dialog(Optional.of(new Editing(b, false, backends(env))))))
                  .orElse(m));
      case Edit(var bot) ->
          h.dialog().orElse(null) instanceof Editing e
              ? Next.of(m.harness(h.dialog(Optional.of(e.bot(bot)))))
              : Next.of(m);
      case Discard() -> discarded(Next.of(m.harness(h.dialog(Optional.empty()))), h.dialog());
      case SaveBot() -> {
        if (!(h.dialog().orElse(null) instanceof Editing(var bot, var isNew, var _, var proposal))
            || bot.name().isBlank()
            || proposal.filter(Proposal::delete).isPresent()) {
          yield Next.of(m);
        }
        var id = isNew ? Bots.id(bot.name(), bots(m).bots()) : bot.id();
        var origin = proposal.map(Proposal::by).orElse(bot.origin());
        var kept =
            new Bots.Bot(
                id,
                bot.name().strip(),
                bot.role().strip(),
                bot.instructions().strip(),
                bot.provider(),
                bot.address(),
                bot.model(),
                bot.effort(),
                bot.mode(),
                bot.worktree(),
                origin);
        var next = bots(m).put(kept);
        Cmd<Pad.Msg> told =
            proposal
                .map(p ->
                    answer(
                        p.request(),
                        "The user saved bot "
                            + id
                            + (isNew ? "" : " (changed)")
                            + ":\n"
                            + kept.described()))
                .orElse(Cmd.none());
        yield Next.of(
            with(m.harness(h.dialog(Optional.empty())), next),
            keep(next.bots(), env).combine(told));
      }
      case DeleteBot(var id) -> {
        var next = bots(m).without(id);
        var open =
            h.dialog().orElse(null) instanceof Editing e
                ? Optional.of(e)
                : Optional.<Editing>empty();
        var closed = open.isPresent() ? m.harness(h.dialog(Optional.empty())) : m;
        Cmd<Pad.Msg> told =
            open.flatMap(Editing::proposal)
                .map(p -> answer(p.request(), "The user deleted bot " + id + "."))
                .orElse(Cmd.none());
        yield Next.of(with(closed, next), keep(next.bots(), env).combine(told));
      }
      case Choose(var at, var pick) -> Menus.update(m, new Menus.ShowMenu(pick, at), env);
      case Toggle(var session, var bot) -> {
        var o = bots(m).override(session, bot);
        yield Next.of(kept(with(m, bots(m).override(session, bot, o.off(!o.off()))), session, env));
      }
      case Override(var session, var bot, var o) ->
          Next.of(kept(with(m, bots(m).override(session, bot, o)), session, env));
      case ClearOverride(var session, var bot) ->
          Next.of(kept(with(m, bots(m).override(session, bot, Bots.Override.NONE)), session, env));
    };
  }

  /** {@code m}, a session's overrides having changed: the window's workspace keeps them. */
  private static Pad.Model kept(Pad.Model m, String session, Pad.Env env) {
    return m;
  }

  private static Cmd<Pad.Msg> keep(List<Bots.Bot> list, Pad.Env env) {
    var port = env.agent();
    return Cmd.perform(
        () -> {
          port.keepBots(list);
          return true;
        },
        BotsKept::new);
  }

  /** {@code r} answered with {@code text}: the waiting call returns it. */
  private static Cmd<Pad.Msg> answer(CrewDesk.Request r, String text) {
    return Cmd.perform(
        () -> {
          r.answer().complete(text);
          return true;
        },
        x -> new Harness.Done());
  }

  // ---- the agents' calls
  // -----------------------------------------------------------------------------

  private static Next<Pad.Model, Pad.Msg> asked(Pad.Model m, CrewDesk.Request r, Pad.Env env) {
    var h = m.harness();
    var b = bots(m);
    var session = r.session();
    if (h.byId(session).isEmpty()) {
      return Next.of(m, answer(r, "No session " + session + " in this window."));
    }
    return switch (r) {
      case CrewDesk.ListBots _ -> {
        if (b.spawned().containsKey(session)) {
          yield Next.of(m, answer(r, SPAWNED_DO_NOT_SPAWN));
        }
        var usable = b.usable(session);
        yield Next.of(
            m,
            answer(
                r,
                (usable.isEmpty()
                        ? "No bots are on for this session. Propose one with save_bot; the user"
                            + " saves it."
                        : "Bots you can start a session with (spawn_session):\n"
                            + String.join("\n", usable.stream().map(Bots.Bot::described).toList()))
                    + "\n\n"
                    + providers(m, env)));
      }
      case CrewDesk.Spawn s -> spawn(m, s, env);
      case CrewDesk.SaveBot s -> propose(m, s, env);
      case CrewDesk.DeleteBot d -> {
        var bot = b.bot(d.id().strip());
        if (bot.isEmpty()) {
          yield Next.of(
              m,
              answer(
                  r,
                  "No bot "
                      + d.id()
                      + ". There are: "
                      + String.join(", ", b.bots().stream().map(Bots.Bot::id).toList())
                      + "."));
        }
        if (h.dialog().isPresent()) {
          yield Next.of(m, answer(r, BUSY));
        }
        var by = h.byId(session).map(Session::title).orElse(session);
        yield Next.of(
            m.harness(
                h.dialog(
                    Optional.of(
                        new Editing(
                            bot.get(),
                            false,
                            backends(env),
                            Optional.of(new Proposal(r, by, true)))))));
      }
      case CrewDesk.Status(var parent, var child, var _) ->
          Next.of(m, answer(r, status(m, parent, child.strip())));
      case CrewDesk.Message(var parent, var child, var text, var _) ->
          message(m, r, parent, child.strip(), text, env);
    };
  }

  static final String BUSY =
      "The user has another window open in Lotuspad; propose it again in a moment.";

  /**
   * The providers a bot may run on, each with the models Lotuspad has a list of, for an agent to
   * choose from.
   */
  static String providers(Pad.Model m, Pad.Env env) {
    var out = new StringBuilder("Providers a bot can run on (save_bot):");
    for (var be : backends(env)) {
      var models = models(m, be).stream().map(Catalog.Entry::id).limit(20).toList();
      out.append("\n- ")
          .append(be.name())
          .append(models.isEmpty() ? " (its default model)" : ": " + String.join(", ", models));
    }
    return out.append("\nEfforts: low, medium, high, extra. Modes: ask, edits, plan, auto.")
        .toString();
  }

  /**
   * Opens what an agent proposed to save in the bot's dialog, filled in, for the user to save,
   * change or not; fields that do not read are answered at once with why.
   */
  private static Next<Pad.Model, Pad.Msg> propose(Pad.Model m, CrewDesk.SaveBot r, Pad.Env env) {
    var h = m.harness();
    var b = bots(m);
    var f = r.fields();
    var id = f.getOrDefault("id", "").strip();
    var existing = id.isEmpty() ? Optional.<Bots.Bot>empty() : b.bot(id);
    if (!id.isEmpty() && existing.isEmpty()) {
      return Next.of(m, answer(r, "No bot " + id + " to change. Leave id empty for a new bot."));
    }
    var name =
        f.getOrDefault("name", existing.map(Bots.Bot::name).orElse("")).strip().replace('\n', ' ');
    if (name.isEmpty()) {
      return Next.of(m, answer(r, "Give the bot a name."));
    }
    var bot =
        existing
            .orElseGet(() -> Bots.Bot.of(Bots.id(name, b.bots()), name, env.agent().settings()))
            .named(name);
    if (f.containsKey("role")) {
      bot = bot.role(f.get("role").strip().replace('\n', ' '));
    }
    if (f.containsKey("instructions")) {
      bot = bot.instructions(f.get("instructions").strip());
    }
    var all = backends(env);
    if (f.containsKey("provider")) {
      var wanted = f.get("provider").strip().toLowerCase(Locale.ROOT).replace('_', ' ');
      var be =
          all.stream()
              .filter(x ->
                  x.name().toLowerCase(Locale.ROOT).equals(wanted)
                      || x.provider()
                          .name()
                          .toLowerCase(Locale.ROOT)
                          .replace('_', ' ')
                          .equals(wanted))
              .findFirst();
      if (be.isEmpty()) {
        return Next.of(
            m,
            answer(
                r,
                "No provider "
                    + f.get("provider")
                    + ". There are: "
                    + String.join(", ", all.stream().map(ModelMenu.Backend::name).toList())
                    + "."));
      }
      bot = bot.on(be.get().provider(), be.get().address(), "");
    }
    if (f.containsKey("model")) {
      bot = bot.on(bot.provider(), bot.address(), f.get("model").strip().replace('\n', ' '));
    }
    if (f.containsKey("effort")) {
      var e = effort(f.get("effort"));
      if (e.isEmpty()) {
        return Next.of(
            m, answer(r, "No effort " + f.get("effort") + ": low, medium, high or extra."));
      }
      bot = bot.effort(e.get());
    }
    if (f.containsKey("mode")) {
      var mode = mode(f.get("mode"));
      if (mode.isEmpty()) {
        return Next.of(m, answer(r, "No mode " + f.get("mode") + ": ask, edits, plan or auto."));
      }
      bot = bot.mode(mode.get());
    }
    if (f.containsKey("worktree")) {
      bot = bot.worktree(f.get("worktree").strip().equalsIgnoreCase("true"));
    }
    if (h.dialog().isPresent()) {
      return Next.of(m, answer(r, BUSY));
    }
    var by = h.byId(r.session()).map(Session::title).orElse(r.session());
    return Next.of(
        m.harness(
            h.dialog(
                Optional.of(
                    new Editing(
                        bot, existing.isEmpty(), all, Optional.of(new Proposal(r, by, false)))))));
  }

  static Optional<AgentSettings.Effort> effort(String text) {
    return switch (text.strip().toLowerCase(Locale.ROOT)) {
      case "low" -> Optional.of(AgentSettings.Effort.LOW);
      case "medium" -> Optional.of(AgentSettings.Effort.MEDIUM);
      case "high" -> Optional.of(AgentSettings.Effort.HIGH);
      case "extra", "xhigh", "max" -> Optional.of(AgentSettings.Effort.EXTRA);
      default -> Optional.empty();
    };
  }

  static Optional<Session.Mode> mode(String text) {
    return switch (text.strip().toLowerCase(Locale.ROOT).replace('_', ' ')) {
      case "ask" -> Optional.of(Session.Mode.ASK);
      case "edits", "accept edits", "edit" -> Optional.of(Session.Mode.ACCEPT_EDITS);
      case "plan" -> Optional.of(Session.Mode.PLAN);
      case "auto" -> Optional.of(Session.Mode.AUTO);
      default -> Optional.empty();
    };
  }

  static final String SPAWNED_DO_NOT_SPAWN =
      "A session a bot runs does not start sessions of its own; the session"
          + " that started it does.";

  private static Next<Pad.Model, Pad.Msg> spawn(Pad.Model m, CrewDesk.Spawn r, Pad.Env env) {
    var h = m.harness();
    var b = bots(m);
    var parent = r.session();
    if (b.spawned().containsKey(parent)) {
      return Next.of(m, answer(r, SPAWNED_DO_NOT_SPAWN));
    }
    var usable = b.usable(parent);
    var bot = usable.stream().filter(x -> x.id().equals(r.bot().strip())).findFirst();
    if (bot.isEmpty()) {
      return Next.of(
          m,
          answer(
              r,
              "No bot "
                  + r.bot()
                  + " for this session. "
                  + (usable.isEmpty()
                      ? "The user has none on; they add bots in the Agent view's Bots panel."
                      : "There are: "
                          + String.join(", ", usable.stream().map(Bots.Bot::id).toList())
                          + ".")));
    }
    if (r.prompt().isBlank()) {
      return Next.of(
          m, answer(r, "Give the new session a prompt: the work, with all it needs to know."));
    }
    var shown = h.session().id();
    var right = h.layout().right();
    var chat = h.layout().chat();
    var made = h.fresh(bot.get().mode());
    var child = made.session().id();
    var title = r.title().isBlank() ? bot.get().name() : r.title().strip().replace('\n', ' ');
    made = made.put(made.session().titled(title));
    for (int i = 0; i < made.sessions().size(); i++) {
      if (made.sessions().get(i).id().equals(shown)) {
        made = made.current(i).suggest(h.suggest()); // the agent's own session stays shown
      }
    }
    var root = h.layout().root(parent, m.root());
    var settings = bot.get().settings(env.agent().settings());
    made =
        made.layout(
            made.layout()
                .right(right)
                .chat(chat)
                .rooted(child, root)
                .pick(child, settings)
                .bots(b.spawned(child, new Bots.Spawned(parent, bot.get().id()))));
    var placed = m.harness(made);
    if (bot.get().worktree()) {
      var shell = env.shell();
      var id = bot.get().id();
      return Next.of(
          placed,
          Cmd.perform(
              () -> {
                var stamp =
                    LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                        + "-"
                        + child;
                var place = Harness.worktree(root, stamp);
                shell
                    .git(root, "worktree", "add", "-b", place.getValue(), place.getKey().toString())
                    .orElseThrow(() ->
                        new IOException(
                            "git could not make a worktree: the folder must be"
                                + " a git repository with a commit"));
                return place.getKey();
              },
              x -> new TreeMade(r, child, id, x)));
    }
    var sent = Harness.send(placed, child, task(bot.get(), r.prompt()), env);
    return Next.of(sent.state(), sent.cmd().combine(answer(r, started(child, r, bot.get()))));
  }

  /** What the agent is told once session {@code child} started. */
  private static String started(String child, CrewDesk.Spawn r, Bots.Bot bot) {
    return "Started session "
        + child
        + (bot == null ? "" : " with bot " + bot.id())
        + ", in a tab of its own. It"
        + " works on its own while you go on: session_status with session "
        + child
        + " reads where it is,"
        + " message_session tells it more.";
  }

  /** The first request of a session {@code bot} runs: its instructions, then the work. */
  static String task(Bots.Bot bot, String prompt) {
    return bot.instructions().isBlank()
        ? prompt.strip()
        : "Instructions for this session:\n"
            + bot.instructions().strip()
            + "\n\nTask:\n"
            + prompt.strip();
  }

  /**
   * Where the sessions {@code parent} started are, or session {@code child} with its last reply.
   */
  static String status(Pad.Model m, String parent, String child) {
    var h = m.harness();
    var b = bots(m);
    var mine = b.children(parent);
    if (child.isEmpty()) {
      if (mine.isEmpty()) {
        return "You have started no session.";
      }
      var lines = new ArrayList<String>();
      for (var id : mine) {
        h.byId(id)
            .ifPresent(s -> {
              var reply = lastReply(s);
              lines.add(
                  "- "
                      + id
                      + " \""
                      + s.title()
                      + "\" ("
                      + b.spawned().get(id).bot()
                      + "): "
                      + phase(s)
                      + (reply.isEmpty() ? "" : ". Last reply: " + cut(reply, 240)));
            });
      }
      return lines.isEmpty() ? "The sessions you started are closed." : String.join("\n", lines);
    }
    if (!mine.contains(child)) {
      return child
          + " is not a session you started."
          + (mine.isEmpty() ? "" : " Yours: " + String.join(", ", mine) + ".");
    }
    var s = h.byId(child);
    if (s.isEmpty()) {
      return "Session " + child + " is closed.";
    }
    var reply = lastReply(s.get());
    return "Session "
        + child
        + " \""
        + s.get().title()
        + "\", bot "
        + b.spawned().get(child).bot()
        + ": "
        + phase(s.get())
        + "."
        + (reply.isEmpty() ? " It has not replied yet." : "\nLast reply:\n" + cut(reply, 6000));
  }

  private static String phase(Session s) {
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
  static String lastReply(Session s) {
    var items = s.items();
    int last = -1;
    for (int i = items.size() - 1; i >= 0; i--) {
      if (items.get(i) instanceof Session.User) {
        break;
      }
      if (items.get(i) instanceof Session.Reply) {
        last = i;
        break;
      }
    }
    if (last < 0) {
      return "";
    }
    var block = ((Session.Reply) items.get(last)).block();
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

  private static Next<Pad.Model, Pad.Msg> message(
      Pad.Model m, CrewDesk.Request r, String parent, String child, String text, Pad.Env env) {
    var h = m.harness();
    var mine = bots(m).children(parent);
    if (!mine.contains(child)) {
      return Next.of(m, answer(r, child + " is not a session you started."));
    }
    var s = h.byId(child);
    if (s.isEmpty()) {
      return Next.of(m, answer(r, "Session " + child + " is closed."));
    }
    if (text.isBlank()) {
      return Next.of(m, answer(r, "Give the text to tell it."));
    }
    if (h.layout().gone(child)) {
      return Next.of(
          m,
          answer(
              r,
              "Session "
                  + child
                  + " cannot take it: its worktree was removed, so it is"
                  + " read-only."));
    }
    if (s.get().busy()) {
      var steers = new ArrayList<>(h.layout().steers(child));
      steers.add(text);
      var next =
          Harness.release(
              Next.of(m.harness(h.layout(h.layout().steers(child, steers)))), child, env);
      return Next.of(
          next.state(),
          next.cmd()
              .combine(
                  answer(
                      r,
                      "Sent to "
                          + child
                          + ": it reads it at its next step, or as its next request when its turn"
                          + " ends first.")));
    }
    var sent = Harness.send(m, child, text, env);
    return Next.of(
        sent.state(), sent.cmd().combine(answer(r, "Sent to " + child + " as its next request.")));
  }

  // ---- views
  // -----------------------------------------------------------------------------------------

  /**
   * The Bots panel under Projects: each bot, its model and effort; + makes one, a press edits one.
   */
  static List<Node.Keyed<Pad.Msg>> panel(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var out = new ArrayList<Node.Keyed<Pad.Msg>>();
    var list = bots(m).bots();
    if (list.isEmpty()) {
      out.add(
          ui.row(
                  k.text("Bots run the sessions an agent starts. Add one with +.", Type.XS)
                      .color(t.mutedForeground())
                      .grow(1)
                      .width(0))
              .padding(Insets.of(t.space(1), t.space(3), t.space(2), t.space(3)))
              .key("none"));
      return out;
    }
    for (var b : list) {
      out.add(
          k.item(
                  Kit.Size.DEFAULT,
                  false,
                  List.of(
                      k.slot(k.icon(Icons.BOT, 14).color(t.mutedForeground())),
                      k.text(b.name(), Type.SM).color(t.foreground()).maxLines(1).grow(1).giveUp(1),
                      b.origin().isEmpty()
                          ? ui.row()
                          : k.icon(Icons.SPARKLES, 12).color(t.mutedForeground()),
                      k.text(short_(b), Type.XS)
                          .color(t.mutedForeground())
                          .fontFamily(t.fonts().mono())
                          .maxLines(1)
                          .noWrap()))
              .onPress(new EditBot(b.id()))
              .tooltip(
                  (b.role().isBlank() ? b.name() : b.role())
                      + (b.origin().isEmpty() ? "" : " · made by the agent in " + b.origin()))
              .key("bot:" + b.id()));
    }
    return out;
  }

  private static String short_(Bots.Bot b) {
    var model = b.model().isBlank() ? providerName(b.provider()) : b.model();
    return model + " · " + ModelMenu.effortLabel(b.effort());
  }

  static String providerName(AgentSettings.Provider p) {
    return switch (p) {
      case ANTHROPIC -> "Anthropic";
      case OPENAI -> "OpenAI API";
      case CODEX -> "Codex";
      case CLAUDE_CODE -> "Claude Code";
      case OPENCODE -> "OpenCode";
    };
  }

  /** A select: what is chosen and a chevron; a press opens {@code pick}'s menu under it. */
  static Node.Box<Pad.Msg> select(Kit<Pad.Msg> k, String shown, Menus.Pick pick) {
    var t = k.theme();
    return k.item(
            Kit.Size.SM,
            false,
            List.of(
                k.text(shown, Type.SM).color(t.foreground()).maxLines(1).grow(1).giveUp(1),
                k.icon(Icons.CHEVRON_DOWN, 12).color(t.mutedForeground())))
        .border(1, t.border())
        .radius(t.radiusMd())
        .onPressAt(at -> new Choose(at, pick));
  }

  /** The backends a bot may run on, as the model menu lists them. */
  private static List<ModelMenu.Backend> backends(Pad.Env env) {
    return ModelMenu.backends(env.agent());
  }

  /** The models of backend {@code b} the window has a list of; empty when it has none. */
  static List<Catalog.Entry> models(Pad.Model m, ModelMenu.Backend b) {
    return m.harness().layout().chat().listed().getOrDefault(b.host(), List.of());
  }

  /** The choices of a bot's provider: each backend, the one it runs on checked. */
  static Menus.Pick providerPick(Bots.Bot bot, List<ModelMenu.Backend> all) {
    var host = AgentSettings.host(bot.provider(), bot.address());
    return new Menus.Pick(
        "Provider",
        all.stream()
            .map(b ->
                new Menus.Choice(
                    b.name(),
                    "",
                    new Edit(bot.on(b.provider(), b.address(), "")),
                    b.host().equals(host)))
            .toList());
  }

  /**
   * The choices of a model on {@code bot}'s provider: its default, then each model listed, {@code
   * to} given it.
   */
  static Menus.Pick modelPick(
      Pad.Model m, Bots.Bot bot, String current, Function<String, Pad.Msg> to) {
    var b = new ModelMenu.Backend(providerName(bot.provider()), bot.provider(), bot.address());
    var choices = new ArrayList<Menus.Choice>();
    choices.add(new Menus.Choice("Default", "the provider's", to.apply(""), current.isBlank()));
    for (var e : models(m, b)) {
      choices.add(
          new Menus.Choice(
              e.name().isBlank() ? e.id() : e.name(),
              e.id(),
              to.apply(e.id()),
              e.id().equals(current)));
    }
    if (!current.isBlank() && choices.stream().noneMatch(Menus.Choice::checked)) {
      choices.add(new Menus.Choice(current, "", to.apply(current), true));
    }
    return new Menus.Pick("Model", choices);
  }

  /** The efforts {@code bot}'s provider takes, {@code to} given the one chosen. */
  static Menus.Pick effortPick(
      Bots.Bot bot, AgentSettings.Effort current, Function<AgentSettings.Effort, Pad.Msg> to) {
    return new Menus.Pick(
        "Effort",
        ModelMenu.efforts(bot.provider()).stream()
            .map(e -> new Menus.Choice(ModelMenu.effortLabel(e), "", to.apply(e), e == current))
            .toList());
  }

  static Menus.Pick modePick(Bots.Bot bot) {
    return new Menus.Pick(
        "Mode",
        List.of(Session.Mode.ASK, Session.Mode.ACCEPT_EDITS, Session.Mode.AUTO, Session.Mode.PLAN)
            .stream()
            .map(x ->
                new Menus.Choice(modeName(x), Bots.mode(x), new Edit(bot.mode(x)), x == bot.mode()))
            .toList());
  }

  static String modeName(Session.Mode x) {
    return switch (x) {
      case ASK -> "Ask";
      case ACCEPT_EDITS -> "Edits";
      case PLAN -> "Plan";
      case AUTO -> "Auto";
    };
  }

  /**
   * The dialog that edits a bot: name, role, instructions, and selects for provider, model, effort
   * and mode.
   */
  static Node<Pad.Msg> dialog(Pad.Model m, Editing e, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var b = e.bot();
    var cancel = new Discard();
    var deleting = e.proposal().filter(Proposal::delete).isPresent();
    Pad.Msg save = deleting ? new DeleteBot(b.id()) : new SaveBot();
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    parts.add(
        ui.row(
                k.icon(Icons.BOT, 18).color(t.mutedForeground()),
                k.text(deleting ? "Delete Bot?" : e.isNew() ? "New Bot" : "Edit Bot", Type.LG)
                    .fontWeight(FontWeight.SEMI_BOLD))
            .gap(t.space(2))
            .align(Align.CENTER)
            .key("title"));
    e.proposal()
        .ifPresent(p ->
            parts.add(
                ui.row(
                        k.icon(Icons.SPARKLES, 14).color(t.primary()),
                        k.text(
                                "The agent in "
                                    + p.by()
                                    + (p.delete()
                                        ? " proposes to delete this bot."
                                        : e.isNew()
                                            ? " proposes this bot. Change what you like, then save"
                                                + " it."
                                            : " proposes these changes. Change what you like, then"
                                                + " save them."),
                                Type.SM)
                            .color(t.foreground())
                            .grow(1)
                            .width(0))
                    .gap(t.space(2))
                    .align(Align.CENTER)
                    .padding(Insets.symmetric(t.space(2), t.space(3)))
                    .radius(t.radiusMd())
                    .background(t.muted())
                    .key("proposal")));
    parts.add(
        field(
                k,
                "Name",
                k.input(b.name(), "reviewer", x -> new Edit(b.named(x)), true, Kit.Size.SM))
            .key("name"));
    parts.add(
        field(
                k,
                "What it is for",
                k.input(
                    b.role(),
                    "Reads a diff and points out mistakes",
                    x -> new Edit(b.role(x)),
                    false,
                    Kit.Size.SM))
            .key("role"));
    float size = t.size(Type.SM);
    int lines = Math.clamp(b.instructions().split("\n", -1).length, 3, 10);
    var instructions =
        ui.editor(b.instructions(), x -> new Edit(b.instructions(x)))
            .lineNumbers(false)
            .style(
                Style.empty()
                    .fontSize(size)
                    .lineHeight(1.5f)
                    .color(t.foreground())
                    .height(lines * size * 1.5f + 2))
            .key("instructions-editor");
    parts.add(
        field(
                k,
                "Instructions, given with each task",
                ui.column(instructions)
                    .padding(Insets.symmetric(t.space(1.5f), t.space(2)))
                    .radius(t.radiusMd())
                    .border(1, t.border())
                    .background(t.fieldBackground()))
            .key("instructions"));
    var host = AgentSettings.host(b.provider(), b.address());
    var provider =
        select(
            k,
            e.backends().stream()
                .filter(x -> x.host().equals(host))
                .map(ModelMenu.Backend::name)
                .findFirst()
                .orElse(providerName(b.provider())),
            providerPick(b, e.backends()));
    var model =
        select(
            k,
            b.model().isBlank() ? "Default" : b.model(),
            modelPick(m, b, b.model(), x -> new Edit(b.on(b.provider(), b.address(), x))));
    var effort =
        select(
            k,
            ModelMenu.effortLabel(b.effort()),
            effortPick(b, b.effort(), x -> new Edit(b.effort(x))));
    var mode = select(k, modeName(b.mode()), modePick(b));
    parts.add(
        ui.row(
                field(k, "Provider", provider).width(0).grow(1),
                field(k, "Model", model).width(0).grow(1))
            .gap(t.space(3))
            .key("where"));
    parts.add(
        ui.row(field(k, "Effort", effort).width(0).grow(1), field(k, "Mode", mode).width(0).grow(1))
            .gap(t.space(3))
            .key("how"));
    parts.add(
        ui.row(
                k.toggle(b.worktree(), new Edit(b.worktree(!b.worktree()))),
                ui.column(
                        k.text("Its own worktree", Type.SM).color(t.foreground()),
                        k.text(
                                "Each session it runs works on a branch of its own, beside the"
                                    + " folder.",
                                Type.XS)
                            .color(t.mutedForeground()))
                    .grow(1)
                    .width(0))
            .gap(t.space(3))
            .align(Align.CENTER)
            .key("worktree"));
    var go =
        deleting
            ? k.button("Delete", save, Kit.Variant.DESTRUCTIVE, Kit.Size.SM)
            : k.button(
                e.isNew() ? "Add" : "Save",
                save,
                b.name().isBlank() ? Kit.Variant.SECONDARY : Kit.Variant.PRIMARY,
                Kit.Size.SM);
    parts.add(
        ui.row(
                e.isNew() || deleting || e.proposal().isPresent()
                    ? ui.row()
                    : k.button(
                        "Delete",
                        new Alerts.Ask(
                            new Alerts.Alert(
                                "Delete the bot " + b.name() + "?",
                                "Sessions it ran stay; it starts no more.",
                                "Delete",
                                new DeleteBot(b.id()))),
                        Kit.Variant.DESTRUCTIVE,
                        Kit.Size.SM),
                ui.spacer(),
                k.button(
                    deleting ? "Keep" : e.proposal().isPresent() ? "Discard" : "Cancel",
                    cancel,
                    Kit.Variant.GHOST,
                    Kit.Size.SM),
                go)
            .gap(t.space(2))
            .align(Align.CENTER)
            .key("buttons"));
    var panel =
        ui.column(parts)
            .gap(t.space(4))
            .padding(t.space(6))
            .width(t.space(140))
            .shrinkTo(0)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .onKey("escape", cancel)
            .onKey("mod-enter", save);
    var scrim = ui.row().background(Color.rgba(0, 0, 0, t.darkMode() ? 150 : 90)).onPress(cancel);
    return k.modal(scrim, panel);
  }

  private static Node.Box<Pad.Msg> field(Kit<Pad.Msg> k, String label, Node<Pad.Msg> control) {
    var t = k.theme();
    return k.ui()
        .column(
            k.text(label, Type.XS).fontWeight(FontWeight.MEDIUM).color(t.mutedForeground()),
            control)
        .gap(t.space(1.5f));
  }

  /**
   * The session's Bots section: each bot on a card with a switch that turns it off for this
   * session, and its model and effort here, which a select changes for this session alone; a
   * session a bot runs says which bot and who started it.
   */
  static Optional<Node<Pad.Msg>> section(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var h = m.harness();
    var b = bots(m);
    var id = h.session().id();
    var by = Optional.ofNullable(b.spawned().get(id));
    if (by.isPresent()) {
      var parent = h.byId(by.get().parent()).map(Session::title).orElse(by.get().parent());
      return Optional.of(
          ui.column(
                  k.text("Run by bot " + by.get().bot() + ", started by " + parent + ".", Type.XS)
                      .color(t.mutedForeground()))
              .padding(Insets.symmetric(t.space(1), t.space(1))));
    }
    if (b.bots().isEmpty()) {
      return Optional.empty();
    }
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var bot : b.bots()) {
      var o = b.override(id, bot.id());
      var here = o.applied(bot);
      var model =
          select(
              k,
              here.model().isBlank() ? "Default" : here.model(),
              modelPick(
                  m,
                  bot,
                  here.model(),
                  x ->
                      new Override(
                          id,
                          bot.id(),
                          o.model(x.equals(bot.model()) ? Optional.empty() : Optional.of(x)))));
      var effort =
          select(
              k,
              ModelMenu.effortLabel(here.effort()),
              effortPick(
                  bot,
                  here.effort(),
                  x ->
                      new Override(
                          id,
                          bot.id(),
                          o.effort(x == bot.effort() ? Optional.empty() : Optional.of(x)))));
      var name =
          k.text(bot.name(), Type.SM)
              .color(o.off() ? t.mutedForeground() : t.foreground())
              .maxLines(1)
              .grow(1)
              .giveUp(1);
      var reset =
          o.model().isPresent() || o.effort().isPresent()
              ? k.iconButton(Icons.UNDO, new ClearOverride(id, bot.id()), Kit.Size.XS)
              : ui.row();
      var role =
          bot.role().isBlank()
              ? ui.row()
              : k.text(bot.role(), Type.XS).color(t.mutedForeground()).maxLines(2);
      rows.add(
          ui.column(
                  ui.row(k.toggle(!o.off(), new Toggle(id, bot.id())), name, reset)
                      .gap(t.space(2))
                      .align(Align.CENTER),
                  role,
                  o.off()
                      ? ui.row()
                      : ui.row(model.width(0).grow(2), effort.width(0).grow(1)).gap(t.space(2)))
              .gap(t.space(1.5f))
              .padding(Insets.all(t.space(3)))
              .radius(t.radiusMd())
              .border(1, t.border())
              .background(t.card())
              .key("bot:" + bot.id()));
    }
    return Optional.of(ui.column(rows).gap(t.space(2)));
  }

  /** The count the Bots section's header shows: how many bots this session may use, of all. */
  static String count(Pad.Model m) {
    var b = bots(m);
    var id = m.harness().session().id();
    if (b.spawned().containsKey(id)) {
      return b.spawned().get(id).bot();
    }
    int on = b.usable(id).size();
    return on == b.bots().size() ? String.valueOf(on) : on + " of " + b.bots().size();
  }

  /** Whether the session's Bots section shows: there are bots, or a bot runs it. */
  static boolean shows(Pad.Model m) {
    var b = bots(m);
    return !b.bots().isEmpty() || b.spawned().containsKey(m.harness().session().id());
  }

  /**
   * Session overrides, as the workspace writes them: {@code bot off model|- effort|-} per bot
   * changed.
   */
  static Map<String, Bots.Override> overrides(Pad.Model m, String session) {
    return bots(m).overrides().getOrDefault(session, Map.of());
  }
}
