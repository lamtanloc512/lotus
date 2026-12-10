package lotus.studio.application.lsp;

import jakarta.inject.Singleton;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.LspRules;

/**
 * The language servers follow the open files after every message: a file opened is opened on its
 * server, an edit sends the new text, a save says so, a tab closed closes it ({@link
 * LspRules#sync}), all in one request.
 *
 * <p>Law: a message that changes no tab asks nothing. A keystroke costs a look at each tab.
 */
@Singleton
public final class LspFollows implements Reaction {

  @Override
  public int priority() {
    return 1500;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var s = next.state();
    var sync = LspRules.sync(before.editors().tabs(), s.editors().tabs(), s.lsp().seq());
    if (sync.updates().isEmpty()) {
      return next;
    }
    return Next.of(
        s.lsp(s.lsp().seq(sync.seq())),
        next.cmd()
            .combine(
                Requests.ask(
                    new SyncDocs(s.folder().root(), sync.updates()), LspMessage.Synced::new)));
  }
}
