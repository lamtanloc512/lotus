package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Ui;
import net.jqwik.api.Example;

/**
 * The paste key in an editor that takes files: the clipboard's files go to the program instead of
 * its text.
 */
class PasteFilesTest {

  private static final Ui<Object> UI = Ui.of();

  /** A chat box whose pastes of files are logged; {@code files} says whether it takes them. */
  private static Headless<List<Object>, Object> box(boolean files) {
    Program<List<Object>, Object> program =
        Program.of(
            List.of(),
            Cmd.none(),
            (log, ui) -> {
              var editor = UI.editor("", t -> t).lineNumbers(false).autofocus(true);
              return UI.column((files ? editor.onPasteFiles(f -> (Object) f) : editor).grow(1))
                  .grow(1);
            },
            (log, msg) -> {
              var next = new ArrayList<>(log);
              next.add(msg);
              return Next.of(next);
            });
    return Headless.start(program, Size.of(400, 200), TextMeasurer.monospace(), Platform.MAC)
        .settle();
  }

  private static List<Object> sent(Headless<List<Object>, Object> app, Class<?> kind) {
    return app.state().stream().filter(kind::isInstance).toList();
  }

  @Example
  void filesOnTheClipboardGoToTheProgramAndNoTextIsPasted() {
    var app = box(true);
    var shot = Path.of("/tmp/lotus-paste/Pasted 1.png");
    app.clipboard("Pasted 1.png").clipboardFiles(List.of(shot));
    app.key("mod-v").frame();
    assertThat(sent(app, List.class)).containsExactly(List.of(shot));
    assertThat(sent(app, String.class)).as("no text").isEmpty();
  }

  @Example
  void withNoFilesTheTextIsPastedAsAlways() {
    var app = box(true);
    app.clipboard("hello");
    app.key("mod-v").frame();
    assertThat(sent(app, List.class)).isEmpty();
    assertThat(sent(app, String.class)).isNotEmpty();
  }

  @Example
  void anEditorThatTakesNoFilesPastesTheText() {
    var app = box(false);
    app.clipboard("notes.md").clipboardFiles(List.of(Path.of("/tmp/notes.md")));
    app.key("mod-v").frame();
    assertThat(sent(app, List.class)).isEmpty();
    assertThat(sent(app, String.class)).isNotEmpty();
  }
}
