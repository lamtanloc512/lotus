package lotus.studio.application.ai;

import java.util.Objects;
import lotus.agent.opencode.SignIn;
import lotus.studio.application.Request;

/**
 * Waiting until {@code attempt} ends in the browser, or its time runs out; answers how it ended.
 * Value type.
 */
public record FinishOpenCodeSignIn(SignIn.Attempt attempt) implements Request<SignIn.Status> {

  public FinishOpenCodeSignIn {
    Objects.requireNonNull(attempt, "attempt");
  }
}
