package lotus.studio.application.lsp;

import jakarta.inject.Singleton;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.lsp.ReferencesMessage;
import lotus.studio.domain.lsp.ResultsTabs;

/**
 * The Problems tab follows the servers: after a message that changed the problems, with the tab
 * open, it looks again once they rest ({@link ResultsTabs#REST}), keeping its folds, filter and
 * place.
 *
 * <p>Law: a message that leaves the problems as they were (the same map) asks nothing.
 */
@Singleton
public final class ProblemsFollow implements Reaction {

  @Override
  public int priority() {
    return 1540;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var s = next.state();
    var problems = s.lsp().problems();
    if (problems == before.lsp().problems() || ResultsTabs.problemsTab(s.editors()).isEmpty()) {
      return next;
    }
    return Next.of(
        s,
        next.cmd()
            .combine(Cmd.after(ResultsTabs.REST, new ReferencesMessage.ProblemsDue(problems))));
  }
}
