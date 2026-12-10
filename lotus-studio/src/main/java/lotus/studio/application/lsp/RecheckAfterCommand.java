package lotus.studio.application.lsp;

import jakarta.inject.Singleton;
import lotus.api.Next;
import lotus.process.Exit;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.terminal.TermTab;
import lotus.studio.domain.terminal.TerminalMessage;

/**
 * A command run in a terminal tab (an install line, a task) that ends well may have installed a
 * language server: the files no server served are looked at again ({@link LspMessage.Recheck}).
 *
 * <p>Law: only the end of a running command's tab with a successful exit asks; a shell's end, a
 * failure, or any other message leaves the answer as it was.
 */
@Singleton
public final class RecheckAfterCommand implements Reaction {

  @Override
  public int priority() {
    return 1581;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    if (msg instanceof TerminalMessage.Ended(var id, var result)
        && result.fold(Exit::success, why -> false)
        && before
            .terminals()
            .tab(id)
            .filter(TermTab::running)
            .filter(t -> !t.shell())
            .isPresent()) {
      return Next.of(next.state(), next.cmd().combine(Requests.send(new LspMessage.Recheck())));
    }
    return next;
  }
}
