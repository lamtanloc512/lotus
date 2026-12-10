package lotus.studio.application.goline;

import jakarta.inject.Singleton;
import java.util.Optional;
import java.util.Set;
import lotus.api.Next;
import lotus.api.TextRange;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.text.GoToLine;
import lotus.studio.domain.goline.GoLineMessage;
import lotus.studio.domain.search.FindRules;

/**
 * Go to Line: a bar over the shown text file where a line, or a line and a column, is typed ({@link
 * GoToLine}); Enter puts the caret there and closes it. It opens only over a text file, in place of
 * the find bar. Asks no I/O.
 */
@Singleton
public final class GoLineHandler implements Handler<GoLineMessage> {

  @Override
  public Class<GoLineMessage> owns() {
    return GoLineMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of();
  }

  @Override
  public Next<Studio, Message> update(Studio s, GoLineMessage msg) {
    return Next.of(
        switch (msg) {
          case GoLineMessage.Show() ->
              FindRules.doc(s).isPresent()
                  ? FindRules.close(s).goToLine(Optional.of("")).notice("")
                  : s;
          case GoLineMessage.Typed(var text) ->
              s.goToLine().isPresent() ? s.goToLine(Optional.of(text)) : s;
          case GoLineMessage.Confirm() ->
              s.goToLine()
                  .flatMap(typed ->
                      FindRules.doc(s)
                          .flatMap(d ->
                              GoToLine.target(typed, d.text())
                                  .map(at ->
                                      s.goToLine(Optional.empty())
                                          .find(
                                              s.find()
                                                  .reveal(
                                                      d.file(),
                                                      new TextRange(at.index(), at.index()))))))
                  .orElse(s);
          case GoLineMessage.Close() -> s.goToLine(Optional.empty());
        });
  }
}
