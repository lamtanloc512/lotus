package lotus.studio.application.files;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import lotus.api.Cmd;
import lotus.api.Result;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;

/**
 * Text put on the system clipboard through the window's own clipboard ({@link Cmd#copy}), which
 * needs no program installed (ADR 0141), then {@code then} of its outcome, as a {@link CopyText}
 * request's answer would be. Pure.
 */
public final class Copies {

  private Copies() {}

  /** The texts {@code cmd} puts on the clipboard, in order. */
  public static List<String> texts(Cmd<?> cmd) {
    var out = new ArrayList<String>();
    for (var leaf : cmd.leaves()) {
      if (leaf instanceof Cmd.Copy<?>(var text)) {
        out.add(text);
      }
    }
    return List.copyOf(out);
  }

  /** {@code text} copied, then the message {@code then} makes of the copy's outcome. */
  public static Cmd<Message> copy(String text, Function<Result<Boolean>, ? extends Message> then) {
    return Cmd.<Message>copy(text).combine(Requests.send(then.apply(Result.ok(true))));
  }
}
