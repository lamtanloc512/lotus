package lotus.studio.application.bots;

import jakarta.inject.Singleton;
import java.util.Optional;
import java.util.Set;
import lotus.api.Next;
import lotus.kit.Kit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.bots.BotsMessage;
import lotus.studio.domain.bots.Crew;

/**
 * Answers {@link BotsMessage} (ADR 0076): reads the bots at launch, opens the dialog on a new bot
 * (on the model in use) or on one in the list, changes its fields, and keeps the list when a bot is
 * saved or deleted, and changes a session's own bots (kept with the window, not in the list). A
 * list that could not be read is never written over: its bots change in memory alone, and a
 * notification says why.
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
    return Set.of(BotsRequest.ReadBots.class, BotsRequest.KeepBots.class);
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
      case BotsMessage.Discard() -> Next.of(s.crew(c.editing(Optional.empty())));
      case BotsMessage.Save() -> c.saved().map(next -> kept(s, next)).orElseGet(() -> Next.of(s));
      case BotsMessage.Delete(var id) -> kept(s, c.deleted(id));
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
}
