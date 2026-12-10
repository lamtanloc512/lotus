package lotus.studio.domain.agent;

import java.util.Objects;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.studio.domain.Message;

/**
 * What the user does to the sessions with the agent. Sealed so the handler's {@code switch} is
 * checked.
 */
public sealed interface AgentMessage extends Message {

  /** A new session, shown. */
  record NewSession() implements AgentMessage {}

  /** The session {@code id} shown. */
  record Select(String id) implements AgentMessage {
    public Select {
      Objects.requireNonNull(id, "id");
    }
  }

  /** {@code text} typed in the session shown. */
  record Draft(String text) implements AgentMessage {
    public Draft {
      Objects.requireNonNull(text, "text");
    }
  }

  /** The session shown closed; the last one is never closed. */
  record Close(String id) implements AgentMessage {
    public Close {
      Objects.requireNonNull(id, "id");
    }
  }

  /** The next request running in {@code mode}. */
  record ModePicked(Session.Mode mode) implements AgentMessage {
    public ModePicked {
      Objects.requireNonNull(mode, "mode");
    }
  }

  /** The next request running on {@code model}, thinking at {@code effort}. */
  record ModelPicked(String model, AgentSettings.Effort effort) implements AgentMessage {
    public ModelPicked {
      Objects.requireNonNull(model, "model");
      Objects.requireNonNull(effort, "effort");
    }
  }

  /** The sessions beside the code in the Editor view, or not. */
  record Show(boolean beside) implements AgentMessage {}
}
