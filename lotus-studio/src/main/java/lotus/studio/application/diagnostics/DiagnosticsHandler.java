package lotus.studio.application.diagnostics;

import jakarta.inject.Singleton;
import java.util.Set;
import lotus.api.Next;
import lotus.kit.Kit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.diagnostics.DiagnosticsMessage;

/**
 * Copy Diagnostics: asks for the diagnostics on the clipboard ({@link CopyDiagnostics}) and says
 * how it went in a notification.
 */
@Singleton
public final class DiagnosticsHandler implements Handler<DiagnosticsMessage> {

  @Override
  public Class<DiagnosticsMessage> owns() {
    return DiagnosticsMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(CopyDiagnostics.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, DiagnosticsMessage msg) {
    return switch (msg) {
      case DiagnosticsMessage.CopyAll() ->
          Next.of(s, Requests.ask(new CopyDiagnostics(), DiagnosticsMessage.Copied::new));
      case DiagnosticsMessage.Copied(var outcome) ->
          outcome.fold(
              ok ->
                  Notify.show(
                      s,
                      Kit.Tone.SUCCESS,
                      "Diagnostics copied",
                      "Where the time went and the newest log lines are on the clipboard."),
              err -> Notify.show(s, Kit.Tone.ERROR, "Could not copy diagnostics", err));
    };
  }
}
