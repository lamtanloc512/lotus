package lotus.studio.application.bots;

import jakarta.inject.Singleton;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Result;
import lotus.kit.Kit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.agent.MakeWorktree;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.agent.SidebarMessage;
import lotus.studio.domain.agent.WorktreeSession;
import lotus.studio.domain.bots.Bots;
import lotus.studio.domain.bots.BotsMessage;
import lotus.studio.domain.bots.Crew;
import lotus.studio.domain.bots.CrewCall;
import lotus.studio.domain.bots.CrewRules;

/**
 * Answers {@link BotsMessage} (ADR 0076): reads the bots at launch, opens the dialog on a new bot
 * (on the model in use) or on one in the list, changes its fields, and keeps the list when a bot is
 * saved or deleted, and changes a session's own bots (kept with the window, not in the list). A
 * list that could not be read is never written over: its bots change in memory alone, and a
 * notification says why.
 *
 * <p>It also answers the calls agents make through the crew's tools ({@link CrewCall}): the bots
 * listed, a session started with one in a tab of its own (the caller's staying shown, a worktree
 * bot's in a worktree made for it, its first request the bot's instructions and the task), where
 * the sessions a session started are, more told to one, and a bot proposed to the user in the bot's
 * dialog, the waiting call answered with what the user did. Every call is answered exactly once.
 */
@Singleton
public final class BotsHandler implements Handler<BotsMessage> {

  /** What a save says when the list on disk could not be read. */
  public static final String UNREAD =
      "bots.txt could not be read, so it is not written over. Fix it, then open Studio again.";

  @Override
  public Class<BotsMessage> owns() {
    return BotsMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(
        BotsRequest.ReadBots.class,
        BotsRequest.KeepBots.class,
        AnswerCrew.class,
        MakeWorktree.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, BotsMessage msg) {
    var c = s.crew();
    return switch (msg) {
      case BotsMessage.Load() ->
          Next.of(s, Requests.ask(new BotsRequest.ReadBots(), BotsMessage.Read::new));
      case BotsMessage.Read(var read) ->
          read.fold(
              bots -> Next.of(s.crew(c.loaded(bots))),
              why -> Notify.show(s, Kit.Tone.WARNING, "Could not read the bots", why));
      case BotsMessage.New() -> Next.of(s.crew(c.fresh(Model.of(s.inUse()))));
      case BotsMessage.Open(var id) -> Next.of(s.crew(c.edit(id)));
      case BotsMessage.Edit(var bot) -> Next.of(s.crew(c.changed(bot)));
      case BotsMessage.Discard() -> discard(s);
      case BotsMessage.Save() -> save(s);
      case BotsMessage.Delete(var id) -> {
        var told =
            proposal(c)
                .map(p -> answer(p.call(), "The user deleted bot " + id + "."))
                .orElse(Cmd.none());
        var next = kept(s, c.deleted(id));
        yield Next.of(next.state(), next.cmd().combine(told));
      }
      case BotsMessage.Toggle(var session, var bot) -> {
        var o = c.state().override(session, bot);
        yield Next.of(s.crew(c.state(c.state().override(session, bot, o.off(!o.off())))));
      }
      case BotsMessage.Change(var session, var bot, var o) ->
          Next.of(s.crew(c.state(c.state().override(session, bot, o))));
      case BotsMessage.Overrides(var kept) -> {
        var state = c.state();
        for (var e : kept.entrySet()) {
          state = state.overrides(e.getKey(), e.getValue());
        }
        yield Next.of(s.crew(c.state(state)));
      }
      case BotsMessage.Asked(var id, var session, var call) -> asked(s, id, session, call);
      case BotsMessage.TreeMade(var id, var child, var prompt, var made) ->
          treeMade(s, id, child, prompt, made);
      case BotsMessage.Answered(var taken) -> Next.of(s);
      case BotsMessage.Spawns(var spawned, var trees) -> {
        var state = c.state();
        Cmd<Message> sides = Cmd.none();
        for (var e : spawned.entrySet()) {
          state = state.spawned(e.getKey(), e.getValue());
          sides =
              sides.combine(
                  Requests.send(new SidebarMessage.Spawned(e.getKey(), e.getValue().parent())));
        }
        yield Next.of(s.crew(c.state(state).trees(trees)), sides);
      }
      case BotsMessage.Kept(var kept) ->
          kept.fold(
              ok -> Next.of(s),
              why -> Notify.show(s, Kit.Tone.ERROR, "Could not keep the bots", why));
    };
  }

  private static Next<Studio, Message> kept(Studio s, Crew next) {
    var changed = s.crew(next);
    if (!next.read()) {
      return Notify.show(changed, Kit.Tone.WARNING, "The bots are not kept", UNREAD);
    }
    return Next.of(
        changed,
        Requests.ask(new BotsRequest.KeepBots(next.state().bots()), BotsMessage.Kept::new));
  }

  /** The proposal the dialog shows, if an agent's call waits on it. */
  private static Optional<Crew.Proposal> proposal(Crew c) {
    return c.editing().flatMap(Crew.Draft::proposal);
  }

  /** Call {@code id} answered with {@code text}. */
  private static Cmd<Message> answer(long id, String text) {
    return Requests.ask(new AnswerCrew(id, text), BotsMessage.Answered::new);
  }

  /**
   * The dialog shut: an agent that proposed what it showed hears that the bot was kept, or not
   * saved.
   */
  private static Next<Studio, Message> discard(Studio s) {
    var c = s.crew();
    var told =
        c.editing()
            .flatMap(d ->
                d.proposal()
                    .map(p ->
                        answer(
                            p.call(),
                            p.delete()
                                ? "The user kept bot " + d.bot().id() + "."
                                : "The user did not save the bot.")))
            .orElse(Cmd.none());
    return Next.of(s.crew(c.editing(Optional.empty())), told);
  }

  /**
   * The dialog's bot saved, and the agent that proposed it told what was kept; nothing while it
   * proposes a deletion, which only Delete or Keep answers.
   */
  private static Next<Studio, Message> save(Studio s) {
    var c = s.crew();
    if (c.editing().isEmpty() || proposal(c).filter(Crew.Proposal::delete).isPresent()) {
      return Next.of(s);
    }
    var d = c.editing().get();
    var id = d.isNew() ? Bots.id(d.bot().name(), c.state().bots()) : d.bot().id();
    return c.saved()
        .map(next -> {
          var done = kept(s, next);
          var told =
              d.proposal()
                  .flatMap(p ->
                      next.state()
                          .bot(id)
                          .map(b -> answer(p.call(), CrewRules.saved(b, d.isNew()))))
                  .orElse(Cmd.none());
          return Next.of(done.state(), done.cmd().combine(told));
        })
        .orElseGet(() -> Next.of(s));
  }

  /** Call {@code id} that session {@code session}'s agent made, answered or begun. */
  private static Next<Studio, Message> asked(Studio s, long id, String session, CrewCall call) {
    var c = s.crew();
    if (s.agent().find(session).isEmpty() || s.folder().root().isEmpty()) {
      return Next.of(s, answer(id, CrewRules.noSession(session)));
    }
    return switch (call) {
      case CrewCall.ListBots() ->
          Next.of(s, answer(id, CrewRules.list(c.state(), session, Model.of(s.inUse()))));
      case CrewCall.Spawn spawn -> spawn(s, id, session, spawn);
      case CrewCall.Status(var child) ->
          Next.of(s, answer(id, CrewRules.status(c.state(), s.agent(), session, child)));
      case CrewCall.Tell(var child, var text) -> tell(s, id, session, child.strip(), text);
      case CrewCall.SaveBot(var fields) ->
          CrewRules.proposed(c.state(), fields, Model.of(s.inUse()))
              .fold(d -> propose(s, id, session, d, false), why -> Next.of(s, answer(id, why)));
      case CrewCall.DeleteBot(var bot) ->
          c.state()
              .bot(bot.strip())
              .map(b -> propose(s, id, session, new Crew.Draft(b, false), true))
              .orElseGet(() ->
                  Next.of(
                      s,
                      answer(
                          id,
                          "No bot "
                              + bot
                              + ". There are: "
                              + String.join(
                                  ", ", c.state().bots().stream().map(Bots.Bot::id).toList())
                              + ".")));
    };
  }

  /** {@code d} opened in the bot's dialog for the user, call {@code id} waiting on what they do. */
  private static Next<Studio, Message> propose(
      Studio s, long id, String session, Crew.Draft d, boolean delete) {
    var c = s.crew();
    if (c.editing().isPresent()) {
      return Next.of(s, answer(id, CrewRules.BUSY));
    }
    var by = s.agent().find(session).map(x -> x.title()).orElse(session);
    return Next.of(
        s.crew(
            c.editing(
                Optional.of(
                    new Crew.Draft(
                        d.bot(), d.isNew(), Optional.of(new Crew.Proposal(id, by, delete)))))));
  }

  /**
   * A session run by the bot {@code spawn} names, started for session {@code parent} in a tab of
   * its own, the one shown staying shown: it runs in the bot's mode on the bot's model, given the
   * bot's instructions and the task, in a worktree of its own when the bot asks for one. A session
   * a bot runs starts none.
   */
  private static Next<Studio, Message> spawn(
      Studio s, long id, String parent, CrewCall.Spawn spawn) {
    var c = s.crew();
    var state = c.state();
    if (state.spawned().containsKey(parent)) {
      return Next.of(s, answer(id, CrewRules.SPAWNED_DO_NOT_SPAWN));
    }
    var wanted = spawn.bot().strip();
    var bot = state.usable(parent).stream().filter(b -> b.id().equals(wanted)).findFirst();
    if (bot.isEmpty()) {
      return Next.of(s, answer(id, CrewRules.noBot(state, parent, wanted)));
    }
    if (spawn.prompt().isBlank()) {
      return Next.of(
          s, answer(id, "Give the new session a prompt: the work, with all it needs to know."));
    }
    var b = bot.get();
    var a = s.agent();
    var child = "s" + a.made();
    var title = spawn.title().isBlank() ? b.name() : spawn.title().strip().replace('\n', ' ');
    var placed =
        s.agent(a.opened(b.mode(), title))
            .crew(c.state(state.spawned(child, new Bots.Spawned(parent, b.id()))));
    var side = Requests.send(new SidebarMessage.Spawned(child, parent));
    if (b.worktree()) {
      var top = s.git().top();
      if (top.isEmpty()) {
        return Next.of(
            placed,
            side.combine(
                answer(
                    id,
                    "Session "
                        + child
                        + " has no worktree: the folder is not a git repository. Its tab is"
                        + " open but it was given nothing.")));
      }
      return Next.of(
          placed,
          side.combine(
              Requests.ask(
                  new MakeWorktree(top.get()),
                  r -> new BotsMessage.TreeMade(id, child, spawn.prompt(), r))));
    }
    return Next.of(
        placed,
        Cmd.batch(
            side,
            Requests.send(new AgentMessage.Tell(child, CrewRules.task(b, spawn.prompt()))),
            answer(id, CrewRules.started(child, b))));
  }

  /** The worktree of session {@code child} made: it works there on its task; or why not. */
  private static Next<Studio, Message> treeMade(
      Studio s, long id, String child, String prompt, Result<WorktreeSession> made) {
    var c = s.crew();
    var bot =
        Optional.ofNullable(c.state().spawned().get(child)).flatMap(x -> c.state().bot(x.bot()));
    return made.fold(
        w -> {
          var task = bot.map(b -> CrewRules.task(b, prompt)).orElse(prompt.strip());
          var said =
              bot.map(b -> CrewRules.started(child, b)).orElse("Started session " + child + ".")
                  + " It works in "
                  + w.folder()
                  + ", on the branch "
                  + w.branch()
                  + ".";
          return Next.of(
              s.crew(c.tree(child, w.folder())),
              Cmd.batch(Requests.send(new AgentMessage.Tell(child, task)), answer(id, said)));
        },
        why -> Next.of(s, answer(id, "Session " + child + " has no worktree: " + why)));
  }

  /**
   * {@code text} told to session {@code child} that {@code parent} started: into its running turn,
   * or as its next request.
   */
  private static Next<Studio, Message> tell(
      Studio s, long id, String parent, String child, String text) {
    var mine = s.crew().state().children(parent);
    if (!mine.contains(child)) {
      return Next.of(s, answer(id, CrewRules.notYours(child, mine)));
    }
    var session = s.agent().find(child);
    if (session.isEmpty()) {
      return Next.of(s, answer(id, "Session " + child + " is closed."));
    }
    if (text.isBlank()) {
      return Next.of(s, answer(id, "Give the text to tell it."));
    }
    var said =
        session.get().busy()
            ? "Sent to "
                + child
                + ": it reads it at its next step, or as its next request when its turn ends"
                + " first."
            : "Sent to " + child + " as its next request.";
    return Next.of(s, Requests.send(new AgentMessage.Tell(child, text)).combine(answer(id, said)));
  }
}
