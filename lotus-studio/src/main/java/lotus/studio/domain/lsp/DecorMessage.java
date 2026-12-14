package lotus.studio.domain.lsp;

import java.nio.file.Path;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.studio.domain.Message;

/**
 * What happens with the shown text's inlay hints and semantic colours (ADR 0139): asked once the
 * text rests and answered. Value types.
 */
public sealed interface DecorMessage extends Message {

  /** {@code file}'s text rested on {@code text}: ask, if nothing changed since. */
  record Due(Path file, Rope text) implements DecorMessage {}

  /** The server's answers about {@code file} while it held {@code text}. */
  record Answered(Path file, Rope text, Result<Decorations.Answer> answer)
      implements DecorMessage {}
}
