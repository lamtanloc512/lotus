package lotus.studio.domain.lsp;

import java.nio.file.Path;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.studio.domain.Message;

/**
 * What happens with the shown text's inlay hints and semantic colours (ADR 0139): asked once the
 * text and the editor's scroll rest, and answered. Value types.
 */
public sealed interface DecorMessage extends Message {

  /**
   * {@code file}'s text rested on {@code text} with its editor's top at line {@code top}: ask, if
   * the text did not change since; wait again if the editor scrolled.
   */
  record Due(Path file, Rope text, int top) implements DecorMessage {}

  /**
   * The server's answers about {@code file} while it held {@code text}: the hints of {@code lines}
   * and, when {@code tokens} were asked, the classed names.
   */
  record Answered(
      Path file,
      Rope text,
      Decorations.Lines lines,
      boolean tokens,
      Result<Decorations.Answer> answer)
      implements DecorMessage {}
}
