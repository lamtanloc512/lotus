package lotus.studio.application.diagnostics;

import jakarta.inject.Singleton;
import java.util.Set;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.diagnostics.DiagnosticsMessage;

/**
 * Lotus Studio's own log: Open Log opens the file the container writes ({@code studio.log} in Lotus
 * Studio's folder) in the system's app for it; a failure is said in the status bar.
 */
@Singleton
public final class DiagnosticsHandler implements Handler<DiagnosticsMessage> {

  @Override
  public Class<DiagnosticsMessage> owns() {
    return DiagnosticsMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(OpenLog.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, DiagnosticsMessage msg) {
    return switch (msg) {
      case DiagnosticsMessage.OpenLog() ->
          Next.of(s, Requests.ask(new OpenLog(), DiagnosticsMessage.Opened::new));
      case DiagnosticsMessage.Opened(var opened) ->
          Next.of(opened.fold(ok -> s, err -> s.notice("Could not open the log: " + err)));
    };
  }
}
