package lotus.studio.application.editor;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.HashSet;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FilesMessage;

/**
 * Open files follow the disk: when the watcher reports a change in folders holding open text files,
 * {@link EditorMessage.DiskChanged} is sent for those files, which the editor reads again.
 *
 * <p>Law: any other message, or a change in folders holding no open text file, leaves the answer as
 * it was.
 */
@Singleton
public final class EditorFollowsDisk implements Reaction {

  @Override
  public int priority() {
    return 210;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    if (!(msg instanceof FilesMessage.Changed(var folders))) {
      return next;
    }
    var files = new HashSet<Path>();
    for (var tab : next.state().editors().tabs()) {
      var parent = tab.file().getParent();
      if (tab instanceof Tab.Doc && parent != null && folders.contains(parent)) {
        files.add(tab.file());
      }
    }
    return files.isEmpty()
        ? next
        : Next.of(
            next.state(), next.cmd().combine(Requests.send(new EditorMessage.DiskChanged(files))));
  }
}
