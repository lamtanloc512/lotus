package lotus.studio.domain.review;

import java.util.List;
import java.util.Objects;
import lotus.api.Result;
import lotus.git.Patch;
import lotus.studio.domain.Message;

/**
 * What the user does to a session's changes, and what comes back: opens the review of a session,
 * picks a file or a hunk or line in it, chooses the files the commit takes, writes its message, and
 * commits them. Sealed so the handler's {@code switch} is checked.
 */
public sealed interface ReviewMessage extends Message {

  /** The review of session {@code session} opened: the files it changed, the first one read. */
  record Open(String session) implements ReviewMessage {
    public Open {
      Objects.requireNonNull(session, "session");
    }
  }

  /** The review closed. */
  record Close() implements ReviewMessage {}

  /** {@code path} shown: its diff is read again. */
  record Pick(String path) implements ReviewMessage {
    public Pick {
      Objects.requireNonNull(path, "path");
    }
  }

  /**
   * Hunk {@code hunk} of the shown diff picked, or its line {@code line} ({@code -1}: the hunk).
   */
  record ChooseSpot(int hunk, int line) implements ReviewMessage {}

  /** {@code path} in the commit, or out of it. */
  record Toggle(String path) implements ReviewMessage {
    public Toggle {
      Objects.requireNonNull(path, "path");
    }
  }

  /** Every file in the commit, or none when they all are. */
  record ToggleAll() implements ReviewMessage {}

  /** {@code text} written as the commit message. */
  record Typed(String text) implements ReviewMessage {
    public Typed {
      Objects.requireNonNull(text, "text");
    }
  }

  /**
   * {@code text} as the comment on the picked hunk or line of the shown file, replacing what was
   * there; blank takes the comment away.
   */
  record CommentTyped(String text) implements ReviewMessage {
    public CommentTyped {
      Objects.requireNonNull(text, "text");
    }
  }

  /** The files chosen committed with the message written. */
  record Commit() implements ReviewMessage {}

  /** The files git still lists as changed of what the session changed; the others are gone. */
  record Listed(Result<List<String>> outcome) implements ReviewMessage {
    public Listed {
      Objects.requireNonNull(outcome, "outcome");
    }
  }

  /** The shown file's diff, as read from disk. */
  record Read(Result<Patch> outcome) implements ReviewMessage {
    public Read {
      Objects.requireNonNull(outcome, "outcome");
    }
  }

  /** The commit made, and its object id; or why it was not. */
  record Committed(Result<String> outcome) implements ReviewMessage {
    public Committed {
      Objects.requireNonNull(outcome, "outcome");
    }
  }
}
