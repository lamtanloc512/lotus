package lotus.studio.application.ai;

import jakarta.inject.Singleton;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import lotus.agent.opencode.SignIn;
import lotus.agent.scope.AgentSettings;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Result;
import lotus.kit.Kit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.agent.ModelReady;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.ai.Access;
import lotus.studio.domain.ai.AiMessage;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.settings.SettingsPage;
import lotus.studio.domain.terminal.TerminalMessage;
import lotus.studio.domain.toasts.Toasts;

/**
 * The AI section of the settings: how a provider stands asked of the machine, a key kept or
 * forgotten (each answered with how the provider stands then, and whether a request can run asked
 * again), and a command line installed or signed in in a terminal tab, the page closed so the tab
 * shows; the section asks again when it opens. OpenCode signs in through its own server instead:
 * its page opens in the browser, a notification says so and opens it again, and the end is told
 * whether the page is open or not. Nothing else happens while the page is shut.
 */
@Singleton
public final class AiHandler implements Handler<AiMessage> {

  @Override
  public Class<AiMessage> owns() {
    return AiMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(
        CheckAccess.class,
        SaveApiKey.class,
        ForgetApiKey.class,
        ModelReady.class,
        StartOpenCodeSignIn.class,
        FinishOpenCodeSignIn.class,
        OfferedModels.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, AiMessage msg) {
    return switch (msg) {
      case AiMessage.Check(var p) ->
          onPage(
              s,
              page ->
                  Next.of(
                      with(s, page.ai(page.ai().asking(p))),
                      Requests.ask(new CheckAccess(p), r -> new AiMessage.Checked(p, r))));
      case AiMessage.Checked(var p, var r) ->
          onPage(s, page -> Next.of(with(s, page.ai(page.ai().told(told(p, r)))), readiness()));
      case AiMessage.TypeKey(var text) ->
          onPage(s, page -> Next.of(with(s, page.ai(page.ai().key(text)))));
      case AiMessage.Connect(var p) ->
          onPage(s, page -> Next.of(with(s, page.ai(page.ai().connect(p)))));
      case AiMessage.CloseConnect() ->
          onPage(s, page -> Next.of(with(s, page.ai(page.ai().shut()))));
      case AiMessage.SaveKey(var p) ->
          onPage(
              s,
              page -> {
                var ai = page.ai();
                return ai.key().isBlank()
                    ? Next.of(s)
                    : Next.of(
                        with(s, page.ai(ai.shut().asking(p))),
                        Requests.ask(
                            new SaveApiKey(p, ai.key().strip()), r -> new AiMessage.Checked(p, r)));
              });
      case AiMessage.ForgetKey(var p) ->
          onPage(
              s,
              page ->
                  Next.of(
                      with(s, page.ai(page.ai().asking(p))),
                      Requests.ask(new ForgetApiKey(p), r -> new AiMessage.Checked(p, r))));
      case AiMessage.SignIn(var p) ->
          onPage(
              s,
              page ->
                  p == AgentSettings.Provider.OPENCODE
                      ? Next.of(
                          s,
                          Requests.ask(new StartOpenCodeSignIn(), AiMessage.OpenCodeStarted::new))
                      : Next.of(s, inTerminal("Sign in to " + Access.name(p), Access.signIn(p))));
      case AiMessage.Install(var p) ->
          onPage(s, page -> Next.of(s, inTerminal("Install " + Access.name(p), Access.install(p))));
      case AiMessage.OpenCodeProviders() ->
          onPage(
              s,
              page ->
                  Next.of(
                      s,
                      inTerminal(
                          "Add a provider to OpenCode",
                          Access.signIn(AgentSettings.Provider.OPENCODE))));
      case AiMessage.PickModel(var at) -> {
        var p = Model.of(s.inUse()).provider();
        var menu = new ContextMenu(at, new ContextMenu.ComposerModel(p, Optional.empty()));
        yield Next.of(
            s.menu(Optional.of(menu)),
            Requests.ask(new OfferedModels(p), r -> new AiMessage.Offered(p, r)));
      }
      case AiMessage.Offered(var p, var models) ->
          Next.of(
              s.menu()
                  .filter(
                      m -> m.target() instanceof ContextMenu.ComposerModel c && c.provider() == p)
                  .map(m ->
                      s.menu(
                          Optional.of(
                              new ContextMenu(
                                  m.at(),
                                  new ContextMenu.ComposerModel(
                                      p, Optional.of(models.fold(x -> x, e -> List.of())))))))
                  .orElse(s));
      case AiMessage.OpenCodeStarted(var r) -> started(s, r);
      case AiMessage.OpenCodeEnded(var r) -> ended(s, r);
    };
  }

  /**
   * The page opened in the browser and a notification that opens it again, while the sign-in is
   * waited for; or why it could not begin.
   */
  private static Next<Studio, Message> started(Studio s, Result<SignIn.Attempt> r) {
    return r.fold(
        a -> {
          var open = new LspMessage.OpenLink(a.url());
          var shown =
              Notify.show(
                  s,
                  Kit.Tone.INFO,
                  "Signing in to OpenCode",
                  "Finish in your browser"
                      + (a.instructions().isBlank() ? "." : ": " + a.instructions()),
                  Optional.of(new Toasts.Action("Open page", open)));
          return Next.of(
              shown.state(),
              shown
                  .cmd()
                  .combine(Requests.send(open))
                  .combine(
                      Requests.ask(new FinishOpenCodeSignIn(a), AiMessage.OpenCodeEnded::new)));
        },
        e -> Notify.show(s, Kit.Tone.ERROR, "Could not sign in to OpenCode", e));
  }

  /** How the sign-in ended, told; once signed in, OpenCode asked about again. */
  private static Next<Studio, Message> ended(Studio s, Result<SignIn.Status> r) {
    return r.fold(
        status ->
            switch (status) {
              case COMPLETE -> {
                var shown =
                    Notify.show(
                        s,
                        Kit.Tone.SUCCESS,
                        "OpenCode is ready",
                        "The agent runs on OpenCode with your OpenCode account.");
                yield Next.of(
                    shown.state(),
                    shown
                        .cmd()
                        .combine(
                            Requests.send(new AiMessage.Check(AgentSettings.Provider.OPENCODE)))
                        .combine(readiness()));
              }
              case EXPIRED ->
                  Notify.show(
                      s,
                      Kit.Tone.WARNING,
                      "The OpenCode sign-in expired",
                      "Sign in again to get a new page.");
              case FAILED, PENDING ->
                  Notify.show(
                      s,
                      Kit.Tone.ERROR,
                      "Could not sign in to OpenCode",
                      "OpenCode said the sign-in failed.");
            },
        e -> Notify.show(s, Kit.Tone.ERROR, "Could not sign in to OpenCode", e));
  }

  private static Cmd<Message> readiness() {
    return Requests.ask(
        new ModelReady(), x -> new AgentMessage.Readiness(x.fold(y -> y, e -> false)));
  }

  /** What {@code f} makes of the open page; nothing while it is shut. */
  private static Next<Studio, Message> onPage(
      Studio s, Function<SettingsPage, Next<Studio, Message>> f) {
    return s.settingsPage().map(f).orElseGet(() -> Next.of(s));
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
