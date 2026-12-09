package lotus.studio.application.commands;

import jakarta.inject.Singleton;
import lotus.api.Next;
import lotus.api.Result;
import lotus.studio.application.Reaction;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.commands.CommandsRules;
import lotus.studio.domain.editor.EditorMessage;

/**
 * The user's key map applies again as soon as the editor writes its file: the keys are read from
 * the text written, with no other read of the disk.
 *
 * <p>Law: any message but a successful {@link EditorMessage.Written} of the key map file leaves the
 * answer as it was.
 */
@Singleton
public final class KeymapSaved implements Reaction {

  @Override
  public int priority() {
    return 100;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    if (msg instanceof EditorMessage.Written(var file, Result.Ok<?>(var text), var close)
        && CommandsRules.isKeymap(next.state(), file)) {
      return Next.of(CommandsRules.keys(next.state(), file, text.toString()), next.cmd());
    }
    return next;
  }
}
