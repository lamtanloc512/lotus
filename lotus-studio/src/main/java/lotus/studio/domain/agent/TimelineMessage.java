package lotus.studio.domain.agent;

import java.util.Objects;
import lotus.studio.domain.Message;

/**
 * What the user does to the Agent view's right-hand panel and the plan's pill over the composer
 * (ADR 0124), for the session shown. Value types.
 */
public sealed interface TimelineMessage extends Message {

  /** The panel's Overview shown. */
  record Overview() implements TimelineMessage {}

  /** The panel's Timeline shown, opening the panel if it is shut. */
  record Show() implements TimelineMessage {}

  /**
   * The panel closed if it shows the Timeline; else opened on the Timeline: what the pill's own
   * button does.
   */
  record Toggle() implements TimelineMessage {}

  /** The Timeline's task {@code key} folded, or opened if it is folded. */
  record Fold(String key) implements TimelineMessage {
    public Fold {
      Objects.requireNonNull(key, "key");
    }
  }
}
