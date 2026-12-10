package lotus.studio.application.files;

import jakarta.inject.Singleton;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.PanelMessage;

/**
 * The project tree learns as folders are listed (ADR 0091): each folder the panel listed is sent on
 * as {@link PanelMessage.Listed}, which looks into it for the build and, for the project's own
 * folder, reads its libraries.
 *
 * <p>Law: any other message, a failed listing, or a listing the panel did not keep, leaves the
 * answer as it was.
 */
@Singleton
public final class TreeFollowsListing implements Reaction {

  @Override
  public int priority() {
    return 205;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    if (!(msg instanceof FilesMessage.Listed(var dir, var entries))) {
      return next;
    }
    var kept = next.state().folder().listed().get(dir);
    return entries.fold(
        list ->
            kept == null
                ? next
                : Next.of(
                    next.state(),
                    next.cmd().combine(Requests.send(new PanelMessage.Listed(dir, list)))),
        e -> next);
  }
}
