package lotus.studio.application.agent;

import jakarta.inject.Singleton;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.kit.Kit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.files.CopyText;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Detail;
import lotus.studio.domain.agent.HeaderMessage;
import lotus.studio.domain.agent.Inspect;
import lotus.studio.domain.agent.SessionHeader;
import lotus.studio.domain.agent.Trajectory;

/**
 * The Agent view's header and its tabs (ADR 0124): which tab and which sub-agent each session
 * shows, ⌃Tab and ⌘1 to ⌘9 through the sidebar's sessions (sent on as the sidebar's own row would
 * send them), the session's id copied, and the Trajectory and Statistics tabs' chips, search, marks
 * and folds. A Trajectory row pressed shows its session in Chat. Asks only for the clipboard.
 */
@Singleton
public final class HeaderHandler implements Handler<HeaderMessage> {

  @Override
  public Class<HeaderMessage> owns() {
    return HeaderMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(CopyText.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, HeaderMessage msg) {
    var a = s.agent();
    var i = a.inspect();
    return switch (msg) {
      case HeaderMessage.ShowTab(var id, var tab) -> Next.of(with(s, id, reading(s, id).tab(tab)));
      case HeaderMessage.ShowAgent(var id, var agent) ->
          Next.of(
              a.find(id)
                  .flatMap(x -> x.agent(agent))
                  .map(x ->
                      with(
                          s,
                          id,
                          reading(s, id).agent(Optional.of(agent)).tab(SessionHeader.Tab.CHAT)))
                  .orElse(s));
      case HeaderMessage.ShowRoot(var id) ->
          Next.of(with(s, id, reading(s, id).agent(Optional.empty())));
      case HeaderMessage.Cycle(var by) -> cycle(s, by);
      case HeaderMessage.OpenShown(var index) -> {
        var rows = SessionHeader.order(s);
        yield index < 0 || index >= rows.size()
            ? Next.of(s)
            : Next.of(s, Requests.send(SessionHeader.open(rows.get(index))));
      }
      case HeaderMessage.CopyId(var id) ->
          Next.of(s, Requests.ask(new CopyText(id), r -> new HeaderMessage.Copied(id, r)));
      case HeaderMessage.Copied(var id, var outcome) ->
          outcome.fold(
              copied -> Notify.show(s, Kit.Tone.SUCCESS, "Copied", id),
              error -> Next.of(s.notice(error)));
      case HeaderMessage.Search(var q) -> {
        var t = i.trajectory();
        yield Next.of(
            inspect(s, i.trajectory(new Inspect.Trail(t.shown(), q, t.reveal(), t.token()))));
      }
      case HeaderMessage.Toggle(var kind) -> {
        var t = i.trajectory();
        var shown = EnumSet.noneOf(Trajectory.Kind.class);
        shown.addAll(t.shown());
        if (!shown.remove(kind)) {
          shown.add(kind);
        }
        yield Next.of(
            inspect(s, i.trajectory(new Inspect.Trail(shown, t.query(), t.reveal(), t.token()))));
      }
      case HeaderMessage.Reveal(var key) -> reveal(s, key);
      case HeaderMessage.Revealed(var token) -> {
        var t = i.trajectory();
        yield Next.of(
            token == t.token()
                ? inspect(
                    s,
                    i.trajectory(new Inspect.Trail(t.shown(), t.query(), Optional.empty(), token)))
                : s);
      }
      case HeaderMessage.Open(var session, var item) ->
          Next.of(
              with(
                  inspect(s, i.opened(Optional.of(new Inspect.Opened(session, item)))),
                  session,
                  reading(s, session).tab(SessionHeader.Tab.CHAT)));
      case HeaderMessage.Table(var option, var on) ->
          Next.of(inspect(s, i.statistics(i.statistics().with(option, on))));
      case HeaderMessage.Pick(var session, var key) -> {
        var was = i.picked();
        yield Next.of(
            inspect(
                s,
                i.picked(
                    was.isPresent()
                            && was.get().session().equals(session)
                            && was.get().key().equals(key)
                        ? Optional.empty()
                        : Optional.of(
                            new Detail.Picked(
                                session,
                                key,
                                was.map(Detail.Picked::pane).orElse(Detail.Pane.SUMMARY))))));
      }
      case HeaderMessage.Pane(var pane) ->
          Next.of(
              inspect(
                  s, i.picked(i.picked().map(p -> new Detail.Picked(p.session(), p.key(), pane)))));
      case HeaderMessage.Unpick() -> Next.of(inspect(s, i.picked(Optional.empty())));
      case HeaderMessage.Fold(var session, var turn) -> {
        var f = i.statistics();
        var flipped = new HashSet<>(f.flipped());
        var k = Inspect.Figures.key(session, turn);
        if (!flipped.remove(k)) {
          flipped.add(k);
        }
        yield Next.of(inspect(s, i.statistics(f.folds(flipped, f.all()))));
      }
      case HeaderMessage.ExpandAll(var session, var open) -> {
        var f = i.statistics();
        var flipped = new HashSet<>(f.flipped());
        flipped.removeIf(k -> k.startsWith(session + ":"));
        var all = new HashSet<>(f.all());
        if (open) {
          all.add(session);
        } else {
          all.remove(session);
        }
        yield Next.of(inspect(s, i.statistics(f.folds(flipped, all))));
      }
    };
  }

  /** The session {@code by} rows on from the shown one in the sidebar's order, round the end. */
  private static Next<Studio, Message> cycle(Studio s, int by) {
    var rows = SessionHeader.order(s);
    if (rows.isEmpty()) {
      return Next.of(s);
    }
    var current = s.agent().session().id();
    int at = -1;
    for (int n = 0; n < rows.size(); n++) {
      if (rows.get(n).live() && rows.get(n).id().equals(current)) {
        at = n;
        break;
      }
    }
    var row = rows.get(SessionHeader.step(at, by, rows.size()));
    return Next.of(s, Requests.send(SessionHeader.open(row)));
  }

  /**
   * The Trajectory row keyed {@code key} asked for: every row shown again when a chip or the search
   * hides it; it asks no more a moment later.
   */
  private static Next<Studio, Message> reveal(Studio s, String key) {
    var i = s.agent().inspect();
    var t = i.trajectory();
    var rows = Trajectory.of(s.agent().session());
    boolean hidden =
        Trajectory.filter(rows, t.filter()).stream().noneMatch(r -> r.key().equals(key));
    var next =
        hidden
            ? new Inspect.Trail(Inspect.Trail.EMPTY.shown(), "", Optional.of(key), t.token() + 1)
            : new Inspect.Trail(t.shown(), t.query(), Optional.of(key), t.token() + 1);
    var pane = i.picked().map(Detail.Picked::pane).orElse(Detail.Pane.SUMMARY);
    var picked = new Detail.Picked(s.agent().session().id(), key, pane);
    return Next.of(
        inspect(s, i.trajectory(next).picked(Optional.of(picked))),
        Cmd.<Message>after(HeaderMessage.REVEALING, new HeaderMessage.Revealed(next.token())));
  }

  private static SessionHeader.Reading reading(Studio s, String id) {
    return s.agent().header().of(id);
  }

  private static Studio with(Studio s, String id, SessionHeader.Reading r) {
    var a = s.agent();
    return s.agent(a.header(a.header().with(id, r)));
  }

  private static Studio inspect(Studio s, Inspect i) {
    return s.agent(s.agent().inspect(i));
  }
}
