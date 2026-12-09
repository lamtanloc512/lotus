package lotus.studio.infrastructure.editor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import lotus.studio.application.editor.ReadFile;
import lotus.studio.application.editor.WriteFile;
import lotus.studio.domain.editor.Contents;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Reading and writing files for the editor: a text file written back unedited is the same bytes,
 * whatever its line breaks; binary and non-UTF-8 files are not opened as text.
 */
class TextFilesTest {

  @Provide
  Arbitrary<String> texts() {
    var line = Arbitraries.strings().withChars("ab é中\t").ofMaxLength(6);
    var eol = Arbitraries.of("\n", "\r\n", "\r");
    return eol.flatMap(e -> line.list().ofMaxSize(5).map(lines -> String.join(e, lines)));
  }

  /** Law: reading a file and writing what was read gives the same bytes. */
  @Property(tries = 200)
  void writingBackWhatWasReadKeepsTheBytes(@ForAll("texts") String text) throws Exception {
    var dir = Files.createTempDirectory("studio-text");
    var file = dir.resolve("f.txt");
    try {
      Files.writeString(file, text, StandardCharsets.UTF_8);
      var read = (Contents.Text) new TextFiles().perform(new ReadFile(file));
      new FileWriter().perform(new WriteFile(file, read.text(), read.eol()));
      assertThat(Files.readString(file, StandardCharsets.UTF_8)).isEqualTo(text);
    } finally {
      Files.deleteIfExists(file);
      Files.delete(dir);
    }
  }

  @Example
  void binaryAndNonUtf8FilesAreNotText() {
    assertThat(TextFiles.contents(new byte[] {'a', 0, 'b'}))
        .isInstanceOf(Contents.Unreadable.class);
    assertThat(TextFiles.contents(new byte[] {(byte) 0xff, (byte) 0xfe, 'a'}))
        .isInstanceOf(Contents.Unreadable.class);
  }

  @Example
  void aByteOrderMarkIsDropped() {
    var read = TextFiles.contents(new byte[] {(byte) 0xef, (byte) 0xbb, (byte) 0xbf, 'h', 'i'});
    assertThat(((Contents.Text) read).text().toString()).isEqualTo("hi");
  }
}
