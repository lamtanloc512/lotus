package lotus.studio.domain.lsp;

import java.util.List;
import lotus.api.Result;
import lotus.studio.domain.Message;

/** What happens to the question asked before a project's server settings run a program. */
public sealed interface TrustMessage extends Message {

  /** Ask {@code questions} now: a notification's button, when another dialog was open. */
  record Show(List<Trust.Question> questions) implements TrustMessage {
    public Show {
      questions = List.copyOf(questions);
    }
  }

  /**
   * Ask {@code questions} when no other dialog is open, else behind a notification: the agent's run
   * in a folder whose own agent files are not trusted.
   */
  record Ask(List<Trust.Question> questions) implements TrustMessage {
    public Ask {
      questions = List.copyOf(questions);
    }
  }

  /** Trust the files of {@code questions} as they were read. */
  record Grant(List<Trust.Question> questions) implements TrustMessage {
    public Grant {
      questions = List.copyOf(questions);
    }
  }

  /** Leave the files of {@code questions} untrusted, and ask nothing more about them this run. */
  record NotNow(List<Trust.Question> questions) implements TrustMessage {
    public NotNow {
      questions = List.copyOf(questions);
    }
  }

  /** The record was written with the files of {@code questions} trusted, or could not be. */
  record Granted(List<Trust.Question> questions, Result<Boolean> written) implements TrustMessage {
    public Granted {
      questions = List.copyOf(questions);
    }
  }
}
