package lotus.studio.application.ai;

import jakarta.inject.Singleton;
import java.util.Optional;
import java.util.Set;
import lotus.agent.scope.AgentSettings;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Result;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.agent.ModelReady;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.ai.Access;
import lotus.studio.domain.ai.AiMessage;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.settings.SettingsPage;
import lotus.studio.domain.terminal.TerminalMessage;

/**
 * The AI section of the settings: how a provider stands asked of the machine, a key kept or
 * forgotten (each answered with how the provider stands then, and whether a request can run asked
 * again), and a command line installed or signed in in a terminal tab, the page closed so the tab
 * shows; the section asks again when it opens. Nothing happens while the page is shut.
 */
@Singleton
public final class AiHandler implements Handler<AiMessage> {

  @Override
  public Class<AiMessage> owns() {
    return AiMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(CheckAccess.class, SaveApiKey.class, ForgetApiKey.class, ModelReady.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, AiMessage msg) {
    var open = s.settingsPage();
    if (open.isEmpty()) {
      return Next.of(s);
    }
    var page = open.get();
    var ai = page.ai();
    return switch (msg) {
      case AiMessage.Check(var p) ->
          Next.of(
              with(s, page.ai(ai.asking(p))),
              Requests.ask(new CheckAccess(p), r -> new AiMessage.Checked(p, r)));
      case AiMessage.Checked(var p, var r) ->
          Next.of(
              with(s, page.ai(ai.told(told(p, r)))),
              Requests.ask(
                  new ModelReady(), x -> new AgentMessage.Readiness(x.fold(y -> y, e -> false))));
      case AiMessage.TypeKey(var text) -> Next.of(with(s, page.ai(ai.key(text))));
      case AiMessage.SaveKey(var p) ->
          ai.key().isBlank()
              ? Next.of(s)
              : Next.of(
                  with(s, page.ai(ai.key("").asking(p))),
                  Requests.ask(
                      new SaveApiKey(p, ai.key().strip()), r -> new AiMessage.Checked(p, r)));
      case AiMessage.ForgetKey(var p) ->
          Next.of(
              with(s, page.ai(ai.asking(p))),
              Requests.ask(new ForgetApiKey(p), r -> new AiMessage.Checked(p, r)));
      case AiMessage.SignIn(var p) ->
          Next.of(s, inTerminal("Sign in to " + Access.name(p), Access.signIn(p)));
      case AiMessage.Install(var p) ->
          Next.of(s, inTerminal("Install " + Access.name(p), Access.install(p)));
    };
  }

  private static Studio with(Studio s, SettingsPage page) {
    return s.settingsPage(Optional.of(page));
  }

  /** What the page shows of {@code p} for the answer {@code r}. */
  private static Access told(AgentSettings.Provider p, Result<Access> r) {
    return r.fold(a -> a, e -> new Access(p, false, "Could not ask: " + e, ""));
  }

  /**
   * A terminal tab titled {@code title} running {@code line}, the page closed so it shows; nothing
   * for no line (a provider reached by a key).
   */
  private static Cmd<Message> inTerminal(String title, String line) {
    return line.isEmpty()
        ? Cmd.none()
        : Requests.send(new SettingsMessage.Close())
            .combine(Requests.send(new TerminalMessage.Run(title, line)));
  }
}
