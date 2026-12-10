package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Anchor;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.TextRange;
import lotus.studio.domain.Message;

/** What happens with the language servers and the features they give the editor. Value types. */
public sealed interface LspMessage extends Message {

  /** A server reported something on its own: problems, its state, a notice. */
  record Event(Lsp.Event event) implements LspMessage {}

  /**
   * The servers were told of the documents that opened, changed, were saved or closed; answers the
   * languages of those just opened that no installed server serves.
   */
  record Synced(Result<List<MissingServer>> missing) implements LspMessage {}

  /** Stop every server and start them again with their settings read anew. */
  record Restart() implements LspMessage {}

  /** The servers stopped, and the open documents were given to them again. */
  record Restarted(Result<List<MissingServer>> missing) implements LspMessage {}

  /** Where the shown editor's caret is drawn, which the popups hang from. */
  record CaretAt(Anchor at) implements LspMessage {}

  /** Show the completions at the caret (⌃Space). */
  record Complete() implements LspMessage {}

  /**
   * The server's completions for {@code file} at {@code from}, asked while it held {@code text}.
   */
  record Completed(Path file, int from, Result<List<Lsp.Completion>> items) implements LspMessage {}

  /** The item numbered {@code ref} of {@code file}'s list, filled in by the server. */
  record Resolved(Path file, long ref, Result<Lsp.Completion> item) implements LspMessage {}

  /** Choose the row {@code delta} rows on in the completion list. */
  record Move(int delta) implements LspMessage {}

  /** Type the chosen completion. */
  record Accept() implements LspMessage {}

  /** Type the completion of row {@code index}, pressed. */
  record AcceptAt(int index) implements LspMessage {}

  /** Close the popup over the editor. */
  record Dismiss() implements LspMessage {}

  /**
   * The pointer rested on {@code index} of the shown text, or left it ({@code -1}), or a press or
   * the wheel ended the hover ({@code -2}).
   */
  record Hovered(int index, Anchor at) implements LspMessage {}

  /** While a card is open, the pointer reached {@code index} along the text. */
  record HoverMoved(int index, Anchor at) implements LspMessage {}

  /** The pointer came onto the hover card or left it. */
  record CardOver(boolean over) implements LspMessage {}

  /** The grace after the pointer left for the {@code leaves}th time ended. */
  record HoverGrace(Path file, int leaves) implements LspMessage {}

  /**
   * What the server said of {@code over} of {@code file}, asked for the pointer at {@code index}.
   */
  record HoverShown(Path file, Rope text, TextRange over, int index, Result<Optional<String>> said)
      implements LspMessage {}

  /** A link in a card was pressed. */
  record OpenLink(String target) implements LspMessage {}

  /**
   * Go to the next problem after the caret in the shown file ({@code forward}), or the one before.
   */
  record NextProblem(boolean forward) implements LspMessage {}
}
