package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.util.Objects;
import lotus.api.Rope;

/**
 * One thing a language server is told of a document the editor holds. Each carries a rising {@code
 * seq}: they are sent in commands, on their own threads, so one can arrive late, and the client
 * drops one older than one it already sent. Value types.
 */
public sealed interface DocSync {

  /** The file it is about. */
  Path file();

  /** Where it stands among the updates sent; a later one has a larger number. */
  long seq();

  /** {@code file} opened in a tab with {@code text}. */
  record Open(Path file, Rope text, long seq) implements DocSync {
    public Open {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(text, "text");
    }
  }

  /**
   * {@code file}'s text is now {@code text}, not saved; the client sends only what changed from the
   * text it sent last.
   */
  record Change(Path file, Rope text, long seq) implements DocSync {
    public Change {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(text, "text");
    }
  }

  /** {@code file} was saved. */
  record Save(Path file, long seq) implements DocSync {
    public Save {
      Objects.requireNonNull(file, "file");
    }
  }

  /** {@code file}'s tab closed. */
  record Close(Path file, long seq) implements DocSync {
    public Close {
      Objects.requireNonNull(file, "file");
    }
  }
}
