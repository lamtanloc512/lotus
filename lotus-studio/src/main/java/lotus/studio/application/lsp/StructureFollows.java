package lotus.studio.application.lsp;

import jakarta.inject.Singleton;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.lsp.CodeRules;
import lotus.studio.domain.lsp.Structure;
import lotus.studio.domain.lsp.StructureMessage;
import lotus.studio.domain.search.FindRules;

/**
 * The shown file's folding ranges follow its text after every message (ADR 0120): the last ones
 * are carried to the text by the lines the edit added ({@link Structure.Entry#moved}), and when
 * they are not for it and nothing is asked for it, its server is asked once the text rests ({@link
 * Structure#REST}). A file no server serves is not asked.
 *
 * <p>Law: a message that changes neither the shown file nor its text leaves the answer as it was.
 */
@Singleton
public final class StructureFollows implements Reaction {

  @Override
  public int priority() {
    return 9160;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var s = next.state();
    var c = s.lsp();
    var d = FindRules.doc(s).filter(x -> CodeRules.served(c, x));
    if (d.isEmpty()) {
      return next;
    }
    var doc = d.get();
    var file = doc.file();
    var text = doc.text();
    var st = c.structure();
    var was = st.of(file).orElse(null);
    var e = was == null ? Structure.Entry.empty(text) : was.moved(text);
    if (e.fresh() || e.asking().filter(a -> a == text || a.equals(text)).isPresent()) {
      return e == was
          ? next
          : Next.of(
              s.lsp(c.structure(st.with(file, e, StructureHandler.open(s)))), next.cmd());
    }
    return Next.of(
        s.lsp(
            c.structure(
                st.with(file, e.asking(Optional.of(text)), StructureHandler.open(s)))),
        next.cmd().combine(Cmd.after(Structure.REST, new StructureMessage.FoldsDue(file, text))));
  }
}
