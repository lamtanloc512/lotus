package lotus.studio.application.outline;

import jakarta.inject.Singleton;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.search.ProjectSearchMessage;

/**
 * The Outline page gives the sidebar back when another page is shown: the files or the Git page
 * ({@link GitPageMessage.Show}), or the Search page ({@link ProjectSearchMessage.Show}).
 *
 * <p>Law: any other message leaves the page as it was.
 */
@Singleton
public final class OutlineYields implements Reaction {

  @Override
  public int priority() {
    return 7210;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var s = next.state();
    if (!s.outlinePage().shown()
        || !(msg instanceof GitPageMessage.Show || msg instanceof ProjectSearchMessage.Show)) {
      return next;
    }
    return Next.of(s.outlinePage(s.outlinePage().shown(false)), next.cmd());
  }
}
