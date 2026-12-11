package lotus.studio.application.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.agent.opencode.SignIn;
import lotus.agent.scope.AgentSettings.Provider;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.kit.Kit;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.agent.ModelReady;
import lotus.studio.application.settings.SettingsHandler;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.ai.Access;
import lotus.studio.domain.ai.AiMessage;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.terminal.TerminalMessage;
import net.jqwik.api.Example;

/**
 * The AI section: it asks how the provider stands when it comes into view, keeps a typed key only
 * until it is saved, signs a command line in in a terminal and OpenCode in the browser through its
 * server, and does nothing else while the page is shut.
 */
class AiHandlerTest {

  private final AiHandler handler = new AiHandler();
  private final AiFollowsPage follows = new AiFollowsPage();
  private final Studio start = Studio.initial(Settings.DEFAULT, false, Platform.MAC);

  private static List<Request<?>> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Request<?>>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  private static List<Message> sent(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Send s) {
            out.accept(s.message());
          }
        })
        .toList();
  }

  private Studio aiSection(Studio s) {
    var settings = new SettingsHandler();
    var open = settings.update(s, new SettingsMessage.Show()).state();
    return settings.update(open, new SettingsMessage.Pick(Setting.Section.MODEL)).state();
  }

  @Example
  void nothingHappensWhileThePageIsShut() {
    var next = handler.update(start, new AiMessage.Check(Provider.ANTHROPIC));
    assertThat(next.state()).isEqualTo(start);
    assertThat(next.cmd().leaves()).isEmpty();
  }

  @Example
  void theSectionAsksAboutTheProviderAsItComesIntoViewAndOnlyThen() {
    var shown = aiSection(start);
    var reacted =
        follows.react(start, new SettingsMessage.Pick(Setting.Section.MODEL), Next.of(shown));
    assertThat(sent(reacted)).containsExactly(new AiMessage.Check(Provider.ANTHROPIC));
    var again = follows.react(shown, new AiMessage.TypeKey("x"), Next.of(shown));
    assertThat(sent(again)).isEmpty();
  }

  @Example
  void aCheckAsksOnceAndItsAnswerIsShownAndReadinessAskedAgain() {
    var shown = aiSection(start);
    var asking = handler.update(shown, new AiMessage.Check(Provider.CODEX));
    assertThat(asked(asking)).containsExactly(new CheckAccess(Provider.CODEX));
    var page = asking.state().settingsPage().orElseThrow().ai();
    assertThat(page.asking()).containsExactly(Provider.CODEX);
    var a = new Access(Provider.CODEX, true, "Signed in with ChatGPT", "");
    var told = handler.update(asking.state(), new AiMessage.Checked(Provider.CODEX, Result.ok(a)));
    assertThat(told.state().settingsPage().orElseThrow().ai().of(Provider.CODEX)).contains(a);
    assertThat(told.state().settingsPage().orElseThrow().ai().asking()).isEmpty();
    assertThat(asked(told)).containsExactly(new ModelReady());
  }

  @Example
  void connectOpensTheKeyDialogEmptyAndContinueOrEscapeShutsIt() {
    var shown = aiSection(start);
    var open = handler.update(shown, new AiMessage.Connect(Provider.ANTHROPIC)).state();
    assertThat(open.settingsPage().orElseThrow().ai().connecting()).contains(Provider.ANTHROPIC);
    var typed = handler.update(open, new AiMessage.TypeKey("sk-ant-secret-key")).state();
    var shut = handler.update(typed, new AiMessage.CloseConnect());
    assertThat(asked(shut)).isEmpty();
    assertThat(shut.state().settingsPage().orElseThrow().ai().connecting()).isEmpty();
    assertThat(shut.state().settingsPage().orElseThrow().ai().key()).isEmpty();
    var saved = handler.update(typed, new AiMessage.SaveKey(Provider.ANTHROPIC));
    assertThat(asked(saved))
        .containsExactly(new SaveApiKey(Provider.ANTHROPIC, "sk-ant-secret-key"));
    assertThat(saved.state().settingsPage().orElseThrow().ai().connecting()).isEmpty();
  }

  @Example
  void aTypedKeyIsSavedOnceAndThenForgottenByThePage() {
    var shown = aiSection(start);
    var typed = handler.update(shown, new AiMessage.TypeKey(" sk-ant-secret-key ")).state();
    var saved = handler.update(typed, new AiMessage.SaveKey(Provider.ANTHROPIC));
    assertThat(asked(saved))
        .containsExactly(new SaveApiKey(Provider.ANTHROPIC, "sk-ant-secret-key"));
    assertThat(saved.state().settingsPage().orElseThrow().ai().key()).isEmpty();
    assertThat(saved.state().toString()).doesNotContain("sk-ant-secret-key");
    var blank = handler.update(shown, new AiMessage.SaveKey(Provider.ANTHROPIC));
    assertThat(asked(blank)).isEmpty();
  }

  @Example
  void aCommandLineSignsInInATerminalWithThePageClosed() {
    var shown = aiSection(start);
    var next = handler.update(shown, new AiMessage.SignIn(Provider.CLAUDE_CODE));
    assertThat(sent(next))
        .containsExactly(
            new SettingsMessage.Close(),
            new TerminalMessage.Run("Sign in to Claude Code", "claude auth login"));
    assertThat(sent(handler.update(shown, new AiMessage.SignIn(Provider.OPENAI)))).isEmpty();
  }

  @Example
  void openCodeSignsInThroughItsServerAndAProvidersKeyInATerminal() {
    var shown = aiSection(start);
    var next = handler.update(shown, new AiMessage.SignIn(Provider.OPENCODE));
    assertThat(asked(next)).containsExactly(new StartOpenCodeSignIn());
    assertThat(sent(next)).isEmpty();
    assertThat(sent(handler.update(shown, new AiMessage.OpenCodeProviders())))
        .containsExactly(
            new SettingsMessage.Close(),
            new TerminalMessage.Run("Add a provider to OpenCode", "opencode auth login"));
  }

  @Example
  void anOpenCodeSignInOpensItsPageAndWaitsForItEvenWithThePageShut() {
    var attempt = new SignIn.Attempt("a1", "https://opencode.ai/auth/device", "Code ABCD");
    var next = handler.update(start, new AiMessage.OpenCodeStarted(Result.ok(attempt)));
    assertThat(sent(next)).contains(new LspMessage.OpenLink(attempt.url()));
    assertThat(asked(next)).containsExactly(new FinishOpenCodeSignIn(attempt));
    var toast = next.state().toasts().shown().getLast();
    assertThat(toast.title()).isEqualTo("Signing in to OpenCode");
    assertThat(toast.message()).contains("Code ABCD");
    var failed = handler.update(start, new AiMessage.OpenCodeStarted(Result.err("no page")));
    assertThat(asked(failed)).isEmpty();
    assertThat(failed.state().toasts().shown().getLast().tone()).isEqualTo(Kit.Tone.ERROR);
  }

  @Example
  void theSignInsEndIsToldAndOnceSignedInOpenCodeIsAskedAgain() {
    var done =
        handler.update(start, new AiMessage.OpenCodeEnded(Result.ok(SignIn.Status.COMPLETE)));
    assertThat(done.state().toasts().shown().getLast().tone()).isEqualTo(Kit.Tone.SUCCESS);
    assertThat(sent(done)).contains(new AiMessage.Check(Provider.OPENCODE));
    assertThat(asked(done)).contains(new ModelReady());
    var expired =
        handler.update(start, new AiMessage.OpenCodeEnded(Result.ok(SignIn.Status.EXPIRED)));
    assertThat(expired.state().toasts().shown().getLast().tone()).isEqualTo(Kit.Tone.WARNING);
    assertThat(asked(expired)).isEmpty();
    var failed =
        handler.update(start, new AiMessage.OpenCodeEnded(Result.ok(SignIn.Status.FAILED)));
    assertThat(failed.state().toasts().shown().getLast().tone()).isEqualTo(Kit.Tone.ERROR);
  }

  @Example
  void theProviderReadIsTheOneTheSettingsName() {
    var codex = Settings.DEFAULT.option(Model.PROVIDER, "codex");
    assertThat(Model.of(codex).provider()).isEqualTo(Provider.CODEX);
  }
}
