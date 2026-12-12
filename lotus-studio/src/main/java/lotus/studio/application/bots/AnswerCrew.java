package lotus.studio.application.bots;

import java.util.Objects;
import lotus.studio.application.Request;

/**
 * Agent call {@code call} answered with {@code text} (ADR 0076): the call waiting on it returns the
 * text to its model. Answers whether a call still waited for it. Value type.
 */
public record AnswerCrew(long call, String text) implements Request<Boolean> {

  public AnswerCrew {
    Objects.requireNonNull(text, "text");
  }
}
