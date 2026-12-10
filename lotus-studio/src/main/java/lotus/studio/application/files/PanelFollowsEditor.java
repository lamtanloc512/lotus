package lotus.studio.application.files;

import jakarta.inject.Singleton;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.PanelRules;

/**
 * With {@code project_panel.auto_reveal_entries} on, the folder panel follows the shown file:
 * whenever, after any message, another file is shown than before, the folders between the root and
 * it are unfolded, and those not listed yet are listed.
 *
 * <p>Laws: with the setting off, or the shown file the same, the answer is left as it was; it only
 * unfolds, never folds.
 */
@Singleton
public final class PanelFollowsEditor implements Reaction {

  @Override
  public int priority() {
    return 1160;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var s = next.state();
    var file = s.editors().current().map(Tab::file);
    if (file.isEmpty()
        || file.equals(before.editors().current().map(Tab::file))
        || !s.inUse().options().bool("project_panel.auto_reveal_entries")) {
      return next;
    }
    var f = s.folder();
    var after = PanelRules.unfolded(f, file.get());
    if (after == f) {
      return next;
    }
    Cmd<Message> lists = Cmd.none();
    for (var dir : PanelRules.unlisted(f, file.get())) {
      lists =
          lists.combine(Requests.ask(new ListFolder(dir), r -> new FilesMessage.Listed(dir, r)));
    }
    return Next.of(s.folder(after), next.cmd().combine(lists));
  }
}
