package lotus.studio.application.lsp;

import jakarta.inject.Singleton;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.lsp.CodeRules;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.Outline;
import lotus.studio.domain.lsp.OutlineRules;
import lotus.studio.domain.search.FindRules;

/**
 * The outline follows the shown file after every message ({@link OutlineRules#follow}): once its
 * text is not the one the outline is about, the outline asks for it when the text rests ({@link
 * OutlineRules#REST}); a file no server serves has none.
 *
 * <p>Law: a message that changes neither the shown file nor its text leaves the answer as it was.
 */
@Singleton
public final class OutlineFollows implements Reaction {

  @Override
  public int priority() {
    return 9150;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var s = next.state();
    var c = s.lsp();
    var o = OutlineRules.follow(c.outline(), FindRules.doc(s).filter(d -> CodeRules.served(c, d)));
    if (o == c.outline()) {
      return next;
    }
    var cmd =
        o instanceof Outline.Asking(var file, var text, var shown)
            ? next.cmd()
                .combine(Cmd.after(OutlineRules.REST, new LspMessage.OutlineDue(file, text)))
            : next.cmd();
    return Next.of(s.lsp(c.outline(o)), cmd);
  }
}
