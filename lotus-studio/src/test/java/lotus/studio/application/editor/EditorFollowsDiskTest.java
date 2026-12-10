package lotus.studio.application.editor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Image;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.studio.Pngs;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/**
 * Open files follow the disk: a change in a folder holding open text files sends the editor those
 * files to read again, and nothing else does.
 */
class EditorFollowsDiskTest {

  private final EditorFollowsDisk reaction = new EditorFollowsDisk();

  private static final Path A = Path.of("/p/a.txt");
  private static final Path B = Path.of("/q/b.txt");
  private static final Path PNG = Path.of("/p/a.png");

  private static Studio open() {
    var handler = new EditorHandler();
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    for (var f : List.of(A, B)) {
      s =
          handler
              .update(
                  s,
                  new EditorMessage.Read(
                      f, Result.ok(new Contents.Text(Rope.of("x"), "\n", "UTF-8"))))
              .state();
    }
    var image = Image.of(Pngs.png(2, 2)).orElseThrow();
    return handler
        .update(s, new EditorMessage.Read(PNG, Result.ok(new Contents.Picture(image, 9))))
        .state();
  }

  private List<Message> sent(Studio s, Message msg) {
    return reaction.react(s, msg, Next.of(s)).cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Send m) {
            out.accept(m.message());
          }
        })
        .toList();
  }

  @Example
  void aChangeInAFolderOfOpenTextFilesSendsThem() {
    assertThat(sent(open(), new FilesMessage.Changed(Set.of(Path.of("/p"), Path.of("/r")))))
        .containsExactly(new EditorMessage.DiskChanged(Set.of(A)));
  }

  @Example
  void aChangeElsewhereOrAnotherMessageSendsNothing() {
    assertThat(sent(open(), new FilesMessage.Changed(Set.of(Path.of("/r"))))).isEmpty();
    assertThat(sent(open(), new EditorMessage.Save())).isEmpty();
  }
}
