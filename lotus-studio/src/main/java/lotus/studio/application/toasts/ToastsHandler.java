package lotus.studio.application.toasts;

import jakarta.inject.Singleton;
import java.util.Set;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.toasts.ToastsMessage;

/**
 * The notifications: a close (its button, or its time ran out) takes one away; a press on its
 * button takes it away and sends the button's message to whichever feature answers it.
 */
@Singleton
public final class ToastsHandler implements Handler<ToastsMessage> {

  @Override
  public Class<ToastsMessage> owns() {
    return ToastsMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of();
  }

  @Override
  public Next<Studio, Message> update(Studio s, ToastsMessage msg) {
    return switch (msg) {
      case ToastsMessage.Close(var id) -> Next.of(s.toasts(s.toasts().close(id)));
      case ToastsMessage.Act(var id, var message) ->
          Next.of(s.toasts(s.toasts().close(id)), Requests.send(message));
    };
  }
}
