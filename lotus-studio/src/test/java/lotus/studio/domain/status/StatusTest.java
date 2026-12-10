package lotus.studio.domain.status;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import lotus.api.Image;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.api.Rope;
import lotus.studio.Pngs;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.encoding.EncodingMessage;
import lotus.studio.domain.encoding.EncodingPicker;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;

/** What the status bar says of a text file and of a picture. */
class StatusTest {

  private static Studio open(Path file, Contents contents) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    return s.editors(EditorRules.opened(s.editors(), file, contents));
  }

  private static String texts(Studio s) {
    return String.join(" | ", Status.facts(s).stream().map(Status.Fact::text).toList());
  }

  @Example
  void aTextFileSaysItsCaretLanguageEncodingLineBreaksAndIndent() {
    var file = Path.of("/p/Main.java");
    var s =
        open(file, new Contents.Text(Rope.of("class A {\n\tint x;\n}\n"), "\r\n", "windows-1252"));
    assertThat(texts(s)).isEqualTo("1:1 | Java | Windows 1252 | CRLF | Tabs");
    var encoding =
        Status.facts(s).stream().filter(f -> f.key().equals("encoding")).findFirst().orElseThrow();
    assertThat(encoding.press()).contains(new EncodingMessage.Show(EncodingPicker.Mode.REOPEN));

    var moved = s.editors(EditorRules.caret(s.editors(), file, new Position(2, 2, 11, 11)));
    assertThat(texts(moved)).startsWith("2 lines, 11 chars | 2:2 | Java");
    var edited = s.editors(EditorRules.edited(s.editors(), file, Rope.of("x")));
    assertThat(
            Status.facts(edited).stream()
                .filter(f -> f.key().equals("encoding"))
                .findFirst()
                .orElseThrow()
                .press())
        .contains(new EncodingMessage.Show(EncodingPicker.Mode.SAVE));
  }

  @Example
  void aUtf8FileWithLfSaysNeither() {
    var s =
        open(Path.of("/p/Main.java"), new Contents.Text(Rope.of("class A {}\n"), "\n", "UTF-8"));
    assertThat(texts(s)).isEqualTo("1:1 | Java | Spaces: 4");
  }

  @Example
  void lineBreaksAreNamed() {
    assertThat(Status.ends("\n")).isEqualTo("LF");
    assertThat(Status.ends("\r\n")).isEqualTo("CRLF");
    assertThat(Status.ends("\r")).isEqualTo("CR");
  }

  @Example
  void aPictureSaysItsPixelsFormatAndSize() {
    var image = Image.of(Pngs.png(40, 30)).orElseThrow();
    var s = open(Path.of("/p/a.png"), new Contents.Picture(image, 2048));
    assertThat(texts(s)).isEqualTo("40 × 30 pixels | PNG | 2.0 KB");
  }

  @Example
  void nothingShownSaysNothing() {
    assertThat(Status.facts(Studio.initial(Settings.DEFAULT, false, Platform.MAC))).isEmpty();
    assertThat(Status.facts(open(Path.of("/p/a.bin"), new Contents.Unreadable("binary"))))
        .isEmpty();
  }

  @Example
  void theShortSelectionFormatDropsTheWords() {
    var file = Path.of("/p/Main.java");
    var s = open(file, new Contents.Text(Rope.of("class A {\n\tint x;\n}\n"), "\n", "UTF-8"));
    var moved = s.editors(EditorRules.caret(s.editors(), file, new Position(2, 2, 11, 11)));
    var doc = (Tab.Doc) moved.editors().current().orElseThrow();
    assertThat(Status.selection(doc, "long")).isEqualTo("2 lines, 11 chars");
    assertThat(Status.selection(doc, "short")).isEqualTo("2, 11");
    var shortly = moved.settings(moved.settings().option("line_indicator_format", "short"));
    assertThat(texts(shortly)).startsWith("2, 11 | 2:2");
  }
}
