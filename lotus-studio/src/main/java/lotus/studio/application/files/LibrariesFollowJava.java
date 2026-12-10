package lotus.studio.application.files;

import jakarta.inject.Singleton;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.Jdk;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;

/**
 * External Libraries follow the Java server (ADR 0100): the first time it says it is ready for the
 * open folder, {@link PanelMessage.JavaReady} is sent, which asks for its JDK and reads the
 * libraries again with the class path it now knows.
 *
 * <p>Law: any other message, another language's report, a state other than ready, or a JDK already
 * asked for leaves the answer as it was.
 */
@Singleton
public final class LibrariesFollowJava implements Reaction {

  @Override
  public int priority() {
    return 1550;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    if (!(msg instanceof LspMessage.Event(Lsp.Status(var language, var text)))
        || !language.equals("java")
        || Lsp.Status.stateOf(text) != Lsp.ServerState.READY
        || !(next.state().folder().facts().jdk() instanceof Jdk.Known.Unknown)
        || next.state().folder().root().isEmpty()) {
      return next;
    }
    return Next.of(next.state(), next.cmd().combine(Requests.send(new PanelMessage.JavaReady())));
  }
}
