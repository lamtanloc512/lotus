package lotus.studio.domain.ai;

import java.util.List;
import lotus.agent.scope.AgentSettings;
import lotus.api.Anchor;
import lotus.api.Result;
import lotus.studio.domain.Message;

/** What the AI page of the settings does: a provider asked about, a key saved, a sign-in. */
public sealed interface AiMessage extends Message {

  /** Ask how {@code provider} stands on this machine. */
  record Check(AgentSettings.Provider provider) implements AiMessage {}

  /** How {@code provider} stands, or why that could not be told. */
  record Checked(AgentSettings.Provider provider, Result<Access> access) implements AiMessage {}

  /** {@code text} typed in the key field. */
  record TypeKey(String text) implements AiMessage {
    /** Never the key itself, so a log of the messages does not show it. */
    @Override
    public String toString() {
      return "TypeKey[" + Access.masked(text) + "]";
    }
  }

  /** Keep the key typed as {@code provider}'s. */
  record SaveKey(AgentSettings.Provider provider) implements AiMessage {}

  /** The dialog that takes {@code provider}'s key opened, its field empty. */
  record Connect(AgentSettings.Provider provider) implements AiMessage {}

  /** The key dialog shut without saving, what was typed in it gone. */
  record CloseConnect() implements AiMessage {}

  /** Forget the key kept for {@code provider}. */
  record ForgetKey(AgentSettings.Provider provider) implements AiMessage {}

  /**
   * Sign {@code provider} in: OpenCode through its own server, its page opened in the browser; the
   * other command lines in a terminal tab, then ask again how it stands.
   */
  record SignIn(AgentSettings.Provider provider) implements AiMessage {}

  /** OpenCode's sign-in begun, with the page to finish it in, or why it could not begin. */
  record OpenCodeStarted(Result<lotus.agent.opencode.SignIn.Attempt> attempt)
      implements AiMessage {}

  /** How OpenCode's sign-in ended, or why that could not be told. */
  record OpenCodeEnded(Result<lotus.agent.opencode.SignIn.Status> status) implements AiMessage {}

  /** Give OpenCode a provider's own key, in a terminal tab where OpenCode asks for it. */
  record OpenCodeProviders() implements AiMessage {}

  /** Install {@code provider}'s program in a terminal tab, then ask again how it stands. */
  record Install(AgentSettings.Provider provider) implements AiMessage {}

  /** Open the composer's menu of models at {@code at}, asking the provider for its list. */
  record PickModel(Anchor at) implements AiMessage {}

  /** The models {@code provider} offers, asked for the composer's menu, or why it could not say. */
  record Offered(AgentSettings.Provider provider, Result<List<String>> models)
      implements AiMessage {}
}
