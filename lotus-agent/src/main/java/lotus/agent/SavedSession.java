package lotus.agent;

import java.util.Objects;

/**
 * A session as it is kept on disk: the {@link Session}, the folder it works in, and when it was
 * saved. Value type; {@link SessionCodec} turns it into text and back.
 *
 * @param session the conversation
 * @param root the folder the session works in, as the user's system writes it
 * @param saved when it was written, in milliseconds since 1970
 */
public record SavedSession(Session session, String root, long saved) {

  public SavedSession {
    Objects.requireNonNull(session, "session");
    Objects.requireNonNull(root, "root");
  }

  /** What a list of sessions shows of it. */
  public SessionCodec.Summary summary() {
    return new SessionCodec.Summary(
        session.id(),
        session.title(),
        root,
        saved,
        session.items().size(),
        session.changes().size());
  }
}
