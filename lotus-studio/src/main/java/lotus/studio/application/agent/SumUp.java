package lotus.studio.application.agent;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/**
 * Asking the model, once and without tools, to sum up session {@code session}'s conversation in
 * {@code root}: {@code prompt} holds the conversation and how to sum it up. Answers the summary.
 * Value type.
 */
public record SumUp(Path root, String session, String prompt) implements Request<String> {

  public SumUp {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(session, "session");
    Objects.requireNonNull(prompt, "prompt");
  }

  @Override
  public String toString() {
    return "SumUp[root="
        + root
        + ", session="
        + session
        + ", prompt="
        + prompt.length()
        + " chars]";
  }
}
