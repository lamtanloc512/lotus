package lotus.studio.application.terminal;

import jakarta.inject.Singleton;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.terminal.Docking;
import lotus.studio.domain.terminal.TerminalMessage;

/**
 * Keeps the terminals shown in the editor area in line with the editor's tabs after every message
 * ({@link Docking#kept}): a terminal whose editor tab was closed stops, as closing its panel tab
 * would, and a terminal tab whose program ended and went is closed. Runs before the panes follow
 * the editor, so a tab it closes leaves its pane too.
 *
 * <p>Law: a message that changes neither the terminals nor the editor's tabs adds nothing.
 */
@Singleton
public final class TerminalsFollowTabs implements Reaction {

  @Override
  public int priority() {
    return 45;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var s = next.state();
    if (s.terminals() == before.terminals() && s.editors().tabs() == before.editors().tabs()) {
      return next;
    }
    var kept = Docking.kept(s);
    if (kept.state() == s) {
      return next;
    }
    Cmd<Message> stops = Cmd.none();
    for (var id : kept.closed()) {
      stops = stops.combine(Requests.send(new TerminalMessage.Close(id)));
    }
    return Next.of(kept.state(), next.cmd().combine(stops));
  }
}
