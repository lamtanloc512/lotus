package lotus.studio.application.lsp;

import jakarta.inject.Singleton;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.lsp.CodeRules;
import lotus.studio.domain.lsp.DecorMessage;
import lotus.studio.domain.lsp.Decorations;
import lotus.studio.domain.search.FindRules;

/**
 * The shown file's inlay hints and semantic colours follow its text after every message (ADR 0139):
 * the last ones are carried to the text ({@link Decorations.Entry#moved}), and when they are not
 * for it and nothing is asked for it, its server is asked once the text rests ({@link
 * Decorations#REST}). A file no server serves is not asked, nor any file while both settings are
 * off.
 *
 * <p>Law: a message that changes neither the shown file nor its text leaves the answers as they
 * were.
 */
@Singleton
public final class DecorFollows implements Reaction {

  @Override
  public int priority() {
    return 9165;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var s = next.state();
    var c = s.lsp();
    var d = FindRules.doc(s).filter(x -> CodeRules.served(c, x));
    if (d.isEmpty() || !Decorations.Flags.of(s.inUse().options()).asks()) {
      return next;
    }
    var doc = d.get();
    var file = doc.file();
    var text = doc.text();
    var st = c.decorations();
    var was = st.of(file).orElse(null);
    var e = was == null ? Decorations.Entry.empty(text) : was.moved(text);
    if (e.fresh() || e.asking().filter(a -> a == text || a.equals(text)).isPresent()) {
      return e == was
          ? next
          : Next.of(s.lsp(c.decorations(st.with(file, e, StructureHandler.open(s)))), next.cmd());
    }
    return Next.of(
        s.lsp(c.decorations(st.with(file, e.asking(Optional.of(text)), StructureHandler.open(s)))),
        next.cmd().combine(Cmd.after(Decorations.REST, new DecorMessage.Due(file, text))));
  }
}
