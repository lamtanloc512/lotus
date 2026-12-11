package lotus.studio.domain.ai;

import lotus.agent.scope.AgentSettings;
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

  /** Forget the key kept for {@code provider}. */
  record ForgetKey(AgentSettings.Provider provider) implements AiMessage {}

  /** Sign {@code provider} in, in a terminal tab, then ask again how it stands. */
  record SignIn(AgentSettings.Provider provider) implements AiMessage {}

  /** Install {@code provider}'s program in a terminal tab, then ask again how it stands. */
  record Install(AgentSettings.Provider provider) implements AiMessage {}
}
