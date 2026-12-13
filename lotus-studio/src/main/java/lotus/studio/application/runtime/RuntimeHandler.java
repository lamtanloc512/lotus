package lotus.studio.application.runtime;

import jakarta.inject.Singleton;
import java.util.Optional;
import java.util.Set;
import lotus.api.Next;
import lotus.kit.Kit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.settings.WriteProjectSetting;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.runtime.Readiness;
import lotus.studio.domain.runtime.RuntimeMessage;
import lotus.studio.domain.terminal.TerminalMessage;

/**
 * The open folder's runtime (ADR 0132): keeps what {@link ReadRuntimes} read, writes the JDK chosen
 * as the project's {@code java.home} and starts the language servers again so the Java server takes
 * it, and runs a need's fix in a terminal tab.
 *
 * <p>Laws: a read for a folder that is no longer open changes nothing; a failed read keeps what was
 * known; choosing with no folder open writes nothing.
 */
@Singleton
public final class RuntimeHandler implements Handler<RuntimeMessage> {

  @Override
  public Class<RuntimeMessage> owns() {
    return RuntimeMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(ReadRuntimes.class, WriteProjectSetting.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, RuntimeMessage msg) {
    return switch (msg) {
      case RuntimeMessage.Read(var root, var result) -> {
        if (!s.folder().root().equals(Optional.of(root))) {
          yield Next.of(s);
        }
        yield Next.of(
            result.fold(r -> s.folder(s.folder().facts(s.folder().facts().runtimes(r))), e -> s));
      }
      case RuntimeMessage.Choose(var home) ->
          s.folder()
              .root()
              .map(root ->
                  Next.<Studio, Message>of(
                      s,
                      Requests.ask(
                          new WriteProjectSetting(root, Readiness.JAVA_HOME, home.strip()),
                          r -> new RuntimeMessage.Chosen(home.strip(), r))))
              .orElseGet(
                  () -> Next.of(s.notice("Open a folder first: a JDK is chosen per project")));
      case RuntimeMessage.Chosen(var home, var result) ->
          result.fold(
              file ->
                  Next.<Studio, Message>of(
                      s.notice(
                          home.isEmpty()
                              ? "This project uses the default JDK"
                              : "This project uses the JDK at " + home),
                      Requests.send(new LspMessage.Restart())),
              e -> Notify.show(s, Kit.Tone.ERROR, "Could not choose the JDK", e));
      case RuntimeMessage.Fix(var need) -> fix(s, need);
    };
  }

  private static Next<Studio, Message> fix(Studio s, Readiness.Need need) {
    return need.fix()
        .map(line ->
            Next.<Studio, Message>of(
                s, Requests.send(new TerminalMessage.Run(line, line, Optional.of(need.project())))))
        .orElseGet(() -> Next.of(s));
  }
}
