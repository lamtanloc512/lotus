package lotus.studio.application.diagnostics;

import jakarta.inject.Singleton;
import java.util.Set;
import lotus.api.Next;
import lotus.kit.Kit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.files.Copies;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.diagnostics.DiagnosticsMessage;

/**
 * Lotus Studio's own log and diagnostics: Open Log opens the file the container writes ({@code
 * studio.log} in Lotus Studio's folder) in the system's app for it ({@link OpenLog}); Copy
 * Diagnostics asks for the diagnostics, the log's path among them, on the clipboard ({@link
 * CopyDiagnostics}). A failure is said in a notification.
 */
@Singleton
public final class DiagnosticsHandler implements Handler<DiagnosticsMessage> {

  @Override
  public Class<DiagnosticsMessage> owns() {
    return DiagnosticsMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(OpenLog.class, CopyDiagnostics.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, DiagnosticsMessage msg) {
    return switch (msg) {
      case DiagnosticsMessage.OpenLog() ->
          Next.of(s, Requests.ask(new OpenLog(), DiagnosticsMessage.Opened::new));
      case DiagnosticsMessage.Opened(var opened) ->
          opened.fold(
              ok -> Next.of(s),
              err -> Notify.show(s, Kit.Tone.ERROR, "Could not open the log", err));
      case DiagnosticsMessage.CopyAll() ->
          Next.of(s, Requests.ask(new CopyDiagnostics(), DiagnosticsMessage.Gathered::new));
      case DiagnosticsMessage.Gathered(var text) ->
          text.fold(
              t -> Next.<Studio, Message>of(s, Copies.copy(t, DiagnosticsMessage.Copied::new)),
              err -> Notify.show(s, Kit.Tone.ERROR, "Could not copy diagnostics", err));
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
