package lotus.studio.application.lsp;

import jakarta.inject.Singleton;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.lsp.CodeRules;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.Popup;
import lotus.studio.domain.search.FindMessage;
import lotus.studio.domain.search.FindRules;

/**
 * The editor's language popups follow typing and the caret after every message: one character typed
 * marks the next caret move, which asks for completions when the character before the caret starts
 * a word or a member ({@link Lsp#triggers}); a completion list stays while the caret is in the word
 * it completes; any other popup closes when the caret moves or the text changes; another tab shown
 * closes them all.
 *
 * <p>Law: a message that changes no tab and moves no caret leaves the answer as it was.
 */
@Singleton
public final class CodeFollows implements Reaction {

  @Override
  public int priority() {
    return 1501;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    return reveal(follow(before, msg, next));
  }

  /**
   * {@code next} with the place waiting to be shown selected, once its file is the one shown: by
   * {@link FindMessage.Reveal}.
   */
  private static Next<Studio, Message> reveal(Next<Studio, Message> next) {
    var s = next.state();
    var place = s.lsp().reveal();
    if (place.isEmpty()) {
      return next;
    }
    var d = FindRules.doc(s).filter(x -> x.file().equals(place.get().file()));
    if (d.isEmpty()) {
      return next;
    }
    var range = CodeRules.range(d.get().text(), place.get().span());
    return Next.of(
        s.lsp(s.lsp().reveal(Optional.empty())),
        next.cmd().combine(Requests.send(new FindMessage.Reveal(d.get().file(), range))));
  }

  private static Next<Studio, Message> follow(
      Studio before, Message msg, Next<Studio, Message> next) {
    var s = next.state();
    var c = s.lsp();
    if (!before.editors().shown().equals(s.editors().shown())
        && (c.popup().isPresent() || c.highlights().isPresent())) {
      return Next.of(
          s.lsp(c.popup(Optional.empty()).highlights(Optional.empty()).typed(false)), next.cmd());
    }
    return switch (msg) {
      case EditorMessage.Edit(var file, var change) -> {
        var d = FindRules.doc(s).filter(x -> x.file().equals(file));
        if (d.isEmpty()) {
          yield next;
        }
        boolean typed =
            CodeRules.typedOne(change.before(), change.after(), d.get().language().syntax(true));
        var popup = c.popup().filter(p -> p instanceof Popup.Completions);
        yield c.typed() == typed && popup.equals(c.popup())
            ? next
            : Next.of(s.lsp(c.typed(typed).popup(popup)), next.cmd());
      }
      case EditorMessage.Caret(var file, var at) -> {
        var d = FindRules.doc(s).filter(x -> x.file().equals(file));
        if (d.isEmpty()) {
          yield next;
        }
        var doc = d.get();
        int index = at.index();
        var m = c.typed(false);
        var cmd =
            CodeRules.served(c, doc)
                ? next.cmd()
                    .combine(
                        Cmd.after(
                            CodeRules.HIGHLIGHT_REST, new LspMessage.HighlightDue(file, index)))
                : next.cmd();
        char prev = index > 0 && index <= doc.text().length() ? doc.text().charAt(index - 1) : 0;
        if (c.typed()
            && CodeRules.served(c, doc)
            && at.selected() == 0
            && index > 0
            && index <= doc.text().length()
            && s.inUse().options().bool("show_completions_on_input")
            && Lsp.triggers(doc.text().charAt(index - 1))) {
          var list = CodeRules.completions(c).filter(l -> CodeRules.fits(l, doc));
          var asked = LspHandler.complete(s.lsp(m.popup(list.map(l -> (Popup) l))), doc);
          yield Next.of(asked.state(), cmd.combine(asked.cmd()));
        }
        var list = CodeRules.completions(c).filter(l -> CodeRules.fits(l, doc));
        var sig = CodeRules.signature(c);
        if (list.isPresent() && c.typed()) {
          m = m.popup(list.map(l -> (Popup) l));
        } else if (sig.isPresent()) {
          boolean stepped =
              FindRules.doc(before)
                  .filter(x -> x.file().equals(file) && x.text() == doc.text())
                  .filter(x -> x.caret().index() == index - 1)
                  .isPresent();
          boolean closed = prev == ')' && (c.typed() || stepped);
          if (closed
              || doc.text().lineOf(Math.min(index, doc.text().length())) != sig.get().line()) {
            m = m.popup(Optional.empty());
          }
        } else if (c.popup().isPresent()) {
          m = m.popup(Optional.empty());
        }
        if (c.typed()
            && (prev == '(' || prev == ',')
            && CodeRules.served(c, doc)
            && s.inUse().options().bool("auto_signature_help")
            && !(m.popup().orElse(null) instanceof Popup.Completions)) {
          var asked = LspHandler.signature(s.lsp(m), doc, false);
          yield Next.of(asked.state(), cmd.combine(asked.cmd()));
        }
        yield m.typed() == c.typed() && m.popup().equals(c.popup())
            ? Next.of(s, cmd)
            : Next.of(s.lsp(m), cmd);
      }
      default -> next;
    };
  }
}
