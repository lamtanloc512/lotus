package lotus.studio.application.agent;

import java.util.Objects;
import lotus.studio.application.Request;

/**
 * Moving the command session {@code session} runs to the background, where it goes on running and
 * the agent reads or stops it; {@code false} when none runs or its provider cannot. Value type.
 */
public record BackgroundCommand(String session) implements Request<Boolean> {

  public BackgroundCommand {
    Objects.requireNonNull(session, "session");
  }
}
