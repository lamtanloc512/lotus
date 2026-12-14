package lotus.studio.application.lsp;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.lsp.CodeRules;
import lotus.studio.domain.lsp.DecorMessage;
import lotus.studio.domain.lsp.Decorations;
import lotus.studio.domain.syntax.Languages;

/**
 * The shown text's inlay hints and semantic colours (ADR 0139): asked of its server once the text
 * and the editor's scroll rest ({@link DecorFollows} schedules it), both in one {@link AskDecor}
 * and each only while its setting is on; the hints only of the lines around the editor's top
 * ({@link Decorations#window}), the tokens only when the text's are not known; an answer for a text
 * no longer the one asked about dropped; an empty answer from a server still loading asked again
 * after {@link Decorations#RETRY}; a failed question keeps the last answers.
 */
@Singleton
public final class DecorHandler implements Handler<DecorMessage> {

  private static final Decorations.Answer NOTHING = new Decorations.Answer(List.of(), List.of());

  @Override
  public Class<DecorMessage> owns() {
    return DecorMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(AskDecor.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, DecorMessage msg) {
    var c = s.lsp();
    var st = c.decorations();
    return switch (msg) {
      case DecorMessage.Due(var file, var text, var top) -> {
        var flags = Decorations.Flags.of(s.inUse().options());
        var d = doc(s, file).filter(x -> CodeRules.served(c, x) && x.text().equals(text));
        var e = st.of(file).orElse(null);
        if (!flags.asks()
            || d.isEmpty()
            || e == null
            || e.asking().filter(text::equals).isEmpty()) {
          yield Next.of(s);
        }
        int now = DecorFollows.top(s, file);
        if (now != top) {
          yield Next.of(s, Cmd.after(Decorations.REST, new DecorMessage.Due(file, text, now)));
        }
        var lines = flags.hints() ? Decorations.window(now, text) : Decorations.Lines.NONE;
        boolean tokens = flags.tokens() && !e.fresh();
        if (!flags.hints() && !tokens) {
          yield Next.of(s.lsp(c.decorations(st.with(file, e.settled(), StructureHandler.open(s)))));
        }
        yield Next.of(
            s,
            Requests.ask(
                new AskDecor(file, Decorations.span(lines, text), flags.hints(), tokens),
                r -> new DecorMessage.Answered(file, text, lines, tokens, r)));
      }
      case DecorMessage.Answered(var file, var text, var lines, var tokens, var answer) -> {
        var e = st.of(file).orElse(null);
        if (e == null || e.asking().filter(text::equals).isEmpty()) {
          yield Next.of(s);
        }
        if (!answer.isOk()) {
          yield Next.of(
              s.lsp(c.decorations(st.with(file, e.settled(lines), StructureHandler.open(s)))));
        }
        var given = answer.fold(x -> x, err -> NOTHING);
        var d = doc(s, file);
        if (given.isEmpty() && d.filter(x -> CodeRules.loading(c, x)).isPresent()) {
          yield Next.of(
              s,
              Cmd.after(
                  Decorations.RETRY, new DecorMessage.Due(file, text, DecorFollows.top(s, file))));
        }
        var now = d.map(Tab.Doc::text).orElse(text);
        var keywords = d.map(x -> Languages.keywords(x.language())).orElse(java.util.Set.of());
        var fresh = Decorations.placed(text, given, lines, keywords);
        if (!tokens) {
          fresh = fresh.marks(e.text().equals(text) ? e.marks() : List.of());
        }
        var placed = fresh.moved(now);
        yield Next.of(s.lsp(c.decorations(st.with(file, placed, StructureHandler.open(s)))));
      }
    };
  }

  private static Optional<Tab.Doc> doc(Studio s, Path file) {
    return s.editors().tab(file).filter(Tab.Doc.class::isInstance).map(Tab.Doc.class::cast);
  }
}
