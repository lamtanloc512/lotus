package lotus.studio.application.search;

import jakarta.inject.Singleton;
import java.util.Set;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.search.FindMessage;
import lotus.studio.domain.search.FindRules;

/**
 * The find bar over the shown file ({@link FindRules}): it opens with the selected text, finds as
 * typed, steps through the matches, and replaces in the tab's text, which the user may undo; it
 * asks for no I/O. A project search result opened is selected through {@link FindMessage.Reveal}.
 */
@Singleton
public final class FindHandler implements Handler<FindMessage> {

  @Override
  public Class<FindMessage> owns() {
    return FindMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of();
  }

  @Override
  public Next<Studio, Message> update(Studio s, FindMessage msg) {
    return Next.of(
        switch (msg) {
          case FindMessage.Show(var replacing) ->
              FindRules.doc(s).isPresent() ? FindRules.show(s, replacing) : s;
          case FindMessage.Typed(var text) -> FindRules.typed(s, text);
          case FindMessage.ReplaceTyped(var text) -> FindRules.replaceTyped(s, text);
          case FindMessage.Toggle(var option) -> FindRules.toggle(s, option);
          case FindMessage.InSelection() -> FindRules.inSelection(s);
          case FindMessage.Next() -> FindRules.next(s);
          case FindMessage.Previous() -> FindRules.previous(s);
          case FindMessage.ReplaceOne() -> FindRules.replaceOne(s);
          case FindMessage.ReplaceAll() -> FindRules.replaceAll(s);
          case FindMessage.Close() -> FindRules.close(s);
          case FindMessage.Reveal(var file, var range) -> s.find(s.find().reveal(file, range));
        });
  }
}
