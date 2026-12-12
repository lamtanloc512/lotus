package lotus.studio.domain.outline;

import java.util.Objects;
import lotus.studio.domain.Message;
import lotus.studio.domain.lsp.Lsp;

/** What happens on the Outline page. Value types. */
public sealed interface OutlineMessage extends Message {

  /** Show the page in the sidebar (Show Outline), in place of the files, Git or Search. */
  record Show() implements OutlineMessage {}

  /** Go to {@code symbol} in its file. */
  record Go(Lsp.Symbol symbol) implements OutlineMessage {
    public Go {
      Objects.requireNonNull(symbol, "symbol");
    }
  }

  /** Fold or unfold the symbol {@code key} names. */
  record Fold(String key) implements OutlineMessage {
    public Fold {
      Objects.requireNonNull(key, "key");
    }
  }

  /** Fold every symbol that holds others ({@code true}), or unfold them all. */
  record FoldAll(boolean fold) implements OutlineMessage {}

  /** The search field typed: filter the page to the symbols holding {@code query}. */
  record Search(String query) implements OutlineMessage {
    public Search {
      Objects.requireNonNull(query, "query");
    }
  }
}
