package lotus.studio.domain.agent;

import java.util.Objects;
import java.util.Optional;
import lotus.agent.Context;
import lotus.agent.Session;

/**
 * The dialog that shows what a request of a session carries (Show What a Request Carries), while it
 * is open: the session it is about, and what its backend said it loads once read, or why it could
 * not be read. Value type.
 *
 * <p>Laws ({@code CarriedLawsTest}): what is shown holds every part the backend gave, and the
 * session's own conversation only when the backend counted none, but always what goes with the next
 * request alone; its whole is the backend's count when it counted, never below its parts, else the
 * model's last count, else the sum of its parts.
 *
 * @param session the session's id
 * @param context what the backend loads, once read
 * @param error why it could not be read; empty while it is read or once it was
 */
public record Carried(String session, Optional<Context> context, String error) {

  public Carried {
    Objects.requireNonNull(session, "session");
    Objects.requireNonNull(context, "context");
    Objects.requireNonNull(error, "error");
  }

  /** The dialog about session {@code id}, being read. */
  public static Carried reading(String id) {
    return new Carried(id, Optional.empty(), "");
  }

  /**
   * What session {@code s} carries, from what its backend loads ({@code backend}): the backend's
   * parts, the session's own conversation when the backend counted none (what goes with the next
   * request alone always), and the whole settled to the backend's count when it counted, else to
   * the model's last count of the session.
   */
  public static Context shown(Session s, Context backend) {
    boolean held = backend.parts().stream().anyMatch(p -> p.kind() == Context.Kind.CONVERSATION);
    var own =
        Context.conversation(s, false).stream()
            .filter(p -> !held || p.sent() == Context.Sent.NEXT)
            .toList();
    var c = backend.with(own);
    return backend.counted() > 0
        ? c.settled(Math.max(backend.counted(), c.size()), "The backend's count")
        : c.settled(s.usage().context(), "The model's last count");
  }
}
