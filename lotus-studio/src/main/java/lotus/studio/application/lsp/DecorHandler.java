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

/**
 * The shown text's inlay hints and semantic colours (ADR 0139): asked of its server once the text
 * rests ({@link DecorFollows} schedules it), both in one {@link AskDecor} and each only while its
 * setting is on; an answer for a text no longer the one asked about dropped; an empty answer from a
 * server still loading asked again after {@link Decorations#RETRY}; a failed question keeps the
 * last answers.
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
      case DecorMessage.Due(var file, var text) -> {
        var flags = Decorations.Flags.of(s.inUse().options());
        var d = doc(s, file).filter(x -> CodeRules.served(c, x) && x.text().equals(text));
        var e = st.of(file).orElse(null);
        if (!flags.asks()
            || d.isEmpty()
            || e == null
            || e.asking().filter(text::equals).isEmpty()) {
          yield Next.of(s);
        }
        yield Next.of(
            s,
            Requests.ask(
                new AskDecor(file, Decorations.whole(text), flags.hints(), flags.tokens()),
                r -> new DecorMessage.Answered(file, text, r)));
      }
      case DecorMessage.Answered(var file, var text, var answer) -> {
        var e = st.of(file).orElse(null);
        if (e == null || e.asking().filter(text::equals).isEmpty()) {
          yield Next.of(s);
        }
        if (!answer.isOk()) {
          yield Next.of(s.lsp(c.decorations(st.with(file, e.settled(), StructureHandler.open(s)))));
        }
        var given = answer.fold(x -> x, err -> NOTHING);
        var d = doc(s, file);
        if (given.isEmpty() && d.filter(x -> CodeRules.loading(c, x)).isPresent()) {
          yield Next.of(s, Cmd.after(Decorations.RETRY, new DecorMessage.Due(file, text)));
        }
        var now = d.map(Tab.Doc::text).orElse(text);
        var placed = Decorations.placed(text, given).moved(now);
        yield Next.of(s.lsp(c.decorations(st.with(file, placed, StructureHandler.open(s)))));
      }
    };
  }

  private static Optional<Tab.Doc> doc(Studio s, Path file) {
    return s.editors().tab(file).filter(Tab.Doc.class::isInstance).map(Tab.Doc.class::cast);
  }
}
