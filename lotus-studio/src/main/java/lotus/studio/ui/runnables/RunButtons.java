package lotus.studio.ui.runnables;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.GutterButton;
import lotus.kit.Icons;
import lotus.kit.Theme;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.runnables.RunMessage;
import lotus.studio.domain.runnables.Runnables;
import lotus.studio.domain.terminal.TerminalMessage;

/**
 * The run buttons in the editor's gutter: a play button on each line that holds something to run
 * ({@link Runnables#cached}), a stop button while its run goes on in a terminal tab. Pure view.
 *
 * <p>Cost: what a text can run is read once per version of it, so a frame costs a look at the
 * terminal tabs per button.
 */
public final class RunButtons {

  private RunButtons() {}

  /** {@code d}'s run buttons: none for an untitled file or with {@code gutter.runnables} off. */
  public static List<GutterButton<Message>> of(Studio s, Tab.Doc d, Theme theme) {
    if (d.untitled() || !s.inUse().options().bool("gutter.runnables")) {
      return List.of();
    }
    var file = d.file();
    var found = Runnables.cached(file, d.language().name(), d.text());
    if (found.isEmpty()) {
      return List.of();
    }
    var out = new ArrayList<GutterButton<Message>>(found.size());
    int last = -1;
    for (var r : found) {
      if (r.line() == last) {
        continue;
      }
      var title = Runnables.title(file, r);
      var running =
          s.terminals().tabs().stream()
              .filter(t -> !t.shell() && t.running() && t.title().equals(title))
              .findFirst();
      out.add(
          running
              .map(t ->
                  new GutterButton<Message>(
                      r.line(),
                      Icons.SQUARE,
                      Optional.of(theme.destructive()),
                      new TerminalMessage.Stop(t.id())))
              .orElseGet(() ->
                  new GutterButton<>(
                      r.line(),
                      Icons.PLAY,
                      Optional.of(theme.success()),
                      new RunMessage.Run(file, r))));
      last = r.line();
    }
    return out;
  }
}
