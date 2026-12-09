package lotus.studio.application;

import lotus.api.Next;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;

/**
 * Runs after every message, whoever answered it, lowest {@link #priority} first. Holds no fields
 * and does no I/O.
 *
 * <p>Law: reactions run in priority order whatever order they are given in; {@link Dispatcher}
 * refuses two with one priority.
 */
public interface Reaction {

  /** Where it runs among the reactions: lower runs first. */
  int priority();

  /** {@code next}, the answer so far to {@code msg}, followed by this reaction. Pure. */
  Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next);
}
