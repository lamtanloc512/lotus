package lotus.studio.application.workspace;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.workspace.WorkspaceMessage;

/**
 * What the editor's messages mean for leaving the window: an edit has typing rest {@link #REST}
 * later ({@link WorkspaceMessage.Rested}) when Auto save or Keep unsaved files on quit is on; a
 * save, a close or a reload has the unsaved files remembered again; a tab closed forgets its
 * scroll; and anything done in the editor but moving the caret takes back a quit that was asked
 * once.
 *
 * <p>Law: a message that is not the editor's leaves the answer as it was.
 */
@Singleton
public final class WorkbenchFollowsEditor implements Reaction {

  /** How long typing rests before a file is autosaved. */
  public static final Duration REST = Duration.ofSeconds(1);

  @Override
  public int priority() {
    return 430;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    if (!(msg instanceof EditorMessage e) || msg instanceof EditorMessage.Caret) {
      return next;
    }
    var s = next.state();
    var w = s.workbench().quitArmed(false);
    if (s.editors().tabs().size() < before.editors().tabs().size()) {
      var open = new HashSet<Path>();
      for (var t : s.editors().tabs()) {
        open.add(t.file());
      }
      w = w.keep(open);
    }
    if (w != s.workbench()) {
      s = s.workbench(w);
    }
    Cmd<Message> cmd = next.cmd();
    var saving = s.settings().saving();
    if (e instanceof EditorMessage.Edit(var file, var change)
        && (saving.autosave() || saving.hotExit())
        && s.editors().tab(file).orElse(null) instanceof Tab.Doc d) {
      cmd = cmd.combine(Cmd.after(REST, new WorkspaceMessage.Rested(file, d.text())));
    }
    if (e instanceof EditorMessage.Written
        || e instanceof EditorMessage.Answer
        || e instanceof EditorMessage.Resolve) {
      cmd = cmd.combine(WorkspaceHandler.remember(s));
    }
    return s == next.state() && cmd == next.cmd() ? next : Next.of(s, cmd);
  }
}
