package lotus.studio.domain.runtime;

import java.nio.file.Path;
import java.util.Objects;
import lotus.api.Result;
import lotus.studio.domain.Message;
import lotus.studio.domain.files.Runtimes;

/** What happens to the open folder's runtime and readiness (ADR 0132). Value types. */
public sealed interface RuntimeMessage extends Message {

  /** The JDKs and what the builds of the folder {@code root} require, as read. */
  record Read(Path root, Result<Runtimes> runtimes) implements RuntimeMessage {
    public Read {
      Objects.requireNonNull(root, "root");
      Objects.requireNonNull(runtimes, "runtimes");
    }
  }

  /** Make {@code home} the project's JDK ({@code java.home}); empty for the default. */
  record Choose(String home) implements RuntimeMessage {
    public Choose {
      Objects.requireNonNull(home, "home");
    }
  }

  /** {@code java.home} was written to the project's settings file, or could not be. */
  record Chosen(String home, Result<Path> file) implements RuntimeMessage {
    public Chosen {
      Objects.requireNonNull(home, "home");
      Objects.requireNonNull(file, "file");
    }
  }

  /** Run what sets {@code need} right in a terminal tab. */
  record Fix(Readiness.Need need) implements RuntimeMessage {
    public Fix {
      Objects.requireNonNull(need, "need");
    }
  }
}
