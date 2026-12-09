package lotus.studio.application;

import java.util.Set;
import lotus.api.Next;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;

/**
 * Answers one family of messages: the next state, and the requests for I/O it asks ({@link
 * Requests#ask}). Holds no fields and does no I/O ({@code ArchitectureTest}).
 *
 * <p>Law: a message has at most one handler; {@link Dispatcher} refuses two.
 *
 * @param <M> the family: a sealed message interface or one message record
 */
public interface Handler<M extends Message> {

  /** The messages it answers: every record under this type. */
  Class<M> owns();

  /** The kinds of request it may ask, so the dispatcher can check each has a performer. */
  Set<Class<? extends Request<?>>> asks();

  /** The next state for {@code msg}, and what it asks. Pure. */
  Next<Studio, Message> update(Studio s, M msg);
}
