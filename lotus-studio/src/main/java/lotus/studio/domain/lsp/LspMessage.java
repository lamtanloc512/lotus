package lotus.studio.domain.lsp;

import java.util.List;
import lotus.api.Result;
import lotus.studio.domain.Message;

/** What happens with the language servers. Value types. */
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
}
