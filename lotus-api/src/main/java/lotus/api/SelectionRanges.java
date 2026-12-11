package lotus.api;

import java.util.List;
import java.util.Objects;

/**
 * The ranges Expand Selection grows through at each caret, as a language server's {@code
 * textDocument/selectionRange} gives them: the program's answer to an editor's {@link Ask}. Value
 * type.
 *
 * <p>An editor that asks waits for the answer to that very question (the same text and the same
 * places); an answer to any other is ignored. A place whose chain is empty grows by the editor's
 * own structural rules instead (words, strings, brackets, lines, indented blocks, the document).
 *
 * @param ask the question this answers
 * @param chains for each place of the question, in its order, the ranges around it from the
 *     innermost out; empty where the server had none
 */
public record SelectionRanges(Ask ask, List<List<TextRange>> chains) {

  /**
   * What an editor asks the program when Expand Selection needs ranges it does not have: those
   * around each of its selections in {@code text}.
   *
   * @param text the text the places are in
   * @param at a place in each selection (where it starts), in the text's order
   */
  public record Ask(Rope text, List<Integer> at) {
    public Ask {
      Objects.requireNonNull(text, "text");
      at = List.copyOf(at);
    }
  }

  public SelectionRanges {
    Objects.requireNonNull(ask, "ask");
    chains = chains.stream().map(List::copyOf).toList();
  }

  /** No ranges for any place of {@code ask}: the editor grows each selection by its own rules. */
  public static SelectionRanges none(Ask ask) {
    return new SelectionRanges(ask, ask.at().stream().map(_ -> List.<TextRange>of()).toList());
  }
}
