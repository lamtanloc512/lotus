package lotus.studio.application.syntax;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.search.FindRules;
import lotus.studio.domain.syntax.Trees;
import lotus.studio.domain.syntax.TreesMessage;

/**
 * After every message (ADR 0122): when the shown file's language has a grammar, the {@code
 * tree_sitter} setting is on and its tree is not of its text, it is read again from its last tree,
 * one read at a time per file ({@link ReadTree}), and the text is said to rest after {@link
 * Trees#REST}. Its folds move with each edit meanwhile. Once the libraries were found missing,
 * nothing is read again.
 *
 * <p>Law: a message that changes neither the shown file nor its text leaves the answer as it was.
 */
@Singleton
public final class TreesFollow implements Reaction {

  @Override
  public int priority() {
    return 9170;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var s = next.state();
    var t = s.lsp().structure().trees();
    if (t.missing()) {
      return next;
    }
    var d = FindRules.doc(s).orElse(null);
    if (d == null) {
      return next;
    }
    var g = Trees.grammar(s.inUse().options(), d.language());
    if (g.isEmpty()) {
      return next;
    }
    var text = d.text();
    var file = d.file();
    var was = t.of(file);
    var e = was.movedTo(text);
    boolean fresh = e.tree().filter(x -> x.text() == text).isPresent();
    if (fresh || e.asking().isPresent()) {
      return e == was ? next : Next.of(with(s, t.with(file, e, open(s))), next.cmd());
    }
    return Next.of(
        with(s, t.with(file, e.asking(text), open(s))),
        next.cmd()
            .combine(
                Requests.ask(
                    new ReadTree(e.tree(), g.get(), text),
                    r -> new TreesMessage.Read(file, text, r)))
            .combine(Cmd.after(Trees.REST, new TreesMessage.Rested(file, text))));
  }

  static Studio with(Studio s, Trees t) {
    var c = s.lsp();
    return s.lsp(c.structure(c.structure().trees(t)));
  }

  static Set<Path> open(Studio s) {
    var out = new HashSet<Path>();
    for (var tab : s.editors().tabs()) {
      out.add(tab.file());
    }
    return out;
  }
}
