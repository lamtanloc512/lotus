package lotus.studio.domain.git;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import lotus.api.Rope;
import lotus.git.Git;

/** What is known of one file's blame, and for which text and HEAD. Value types. */
public sealed interface Blamed {

  /** The text it is about. */
  Rope text();

  /** The commit HEAD was at. */
  String head();

  /** Whether this is about {@code text} at {@code head}. */
  default boolean about(Rope text, String head) {
    return text().equals(text) && head().equals(head);
  }

  /** Asked for, or about to be once the text rests. */
  record Asking(Rope text, String head) implements Blamed {
    public Asking {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(head, "head");
    }
  }

  /** The commit of each line of {@code text}, as git said it {@code at}. */
  record Known(Rope text, String head, List<Git.Commit> lines, Instant at) implements Blamed {
    public Known {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(head, "head");
      lines = List.copyOf(lines);
      Objects.requireNonNull(at, "at");
    }
  }

  /** Git could not say: nothing is shown, and it is asked again when the text or HEAD changes. */
  record Failed(Rope text, String head) implements Blamed {
    public Failed {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(head, "head");
    }
  }

  /** Git's blame of a text, and when it gave it. */
  record Read(List<Git.Commit> lines, Instant at) {
    public Read {
      lines = List.copyOf(lines);
      Objects.requireNonNull(at, "at");
    }
  }
}
