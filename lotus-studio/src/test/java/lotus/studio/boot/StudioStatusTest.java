package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.Pngs;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The status bar, encodings and pictures end to end, headless, on a real folder: a CRLF Windows
 * 1252 file says so in the bar and is saved back in it, a character it cannot hold is refused,
 * Reopen with Encoding reads it again from the bar, a PNG opens as a picture, and every file opens
 * at its top.
 */
@QuarkusTest
class StudioStatusTest {

  private static final Charset LATIN = Charset.forName("windows-1252");

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;

  private Path project;
  private Path latin;

  @BeforeEach
  void make() throws IOException {
    delete(folder.root());
    project = Files.createTempDirectory("studio-status").toRealPath();
    latin = project.resolve("latin.txt");
    Files.write(latin, "café\r\nnaïve\r\n".getBytes(LATIN));
  }

  @AfterEach
  void clean() throws IOException {
    delete(project);
  }

  private static void delete(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private Headless<Studio, Message> opened(Path file) {
    return Headless.start(
            programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
        .settle()
        .send(new FilesMessage.Open(project))
        .settle()
        .send(new FilesMessage.Select(file))
        .settle();
  }

  @Test
  void theIndentInTheBarOpensAMenuAndPickingOneIndentsTheFileSo() {
    var app = opened(latin);
    assertThat(app.dump()).contains("Spaces: 4");
    app.press("Spaces: 4").settle();
    assertThat(app.state().menu()).isPresent();
    assertThat(app.dump()).contains("Indent Using").contains("Spaces: 2").contains("Tabs");
    app.press("Spaces: 2").settle();
    var doc = (lotus.studio.domain.editor.Tab.Doc) app.state().editors().current().orElseThrow();
    assertThat(doc.indent().unit()).isEqualTo("  ");
    assertThat(app.state().menu()).isEmpty();
    assertThat(app.dump()).contains("Spaces: 2");
    app.press("Spaces: 2").settle().press("Tabs").settle();
    doc = (lotus.studio.domain.editor.Tab.Doc) app.state().editors().current().orElseThrow();
    assertThat(doc.indent().tabs()).isTrue();
  }

  @Test
  void aCrlfWindows1252FileSaysSoAndIsSavedBackInIt() throws IOException {
    var app = opened(latin);
    var dump = app.dump();
    assertThat(dump).contains("CRLF").contains("Windows 1252").contains("Plain Text");
    assertThat(dump).contains("1:1");
    app.type("¿").settle();
    assertThat(app.dump()).contains("1:2");
    app.key("mod-s").settle();
    assertThat(Files.readAllBytes(latin)).isEqualTo("¿café\r\nnaïve\r\n".getBytes(LATIN));
    assertThat(app.state().editors().current().orElseThrow().dirty()).isFalse();
  }

  @Test
  void aCharacterTheEncodingCannotHoldIsRefusedAndTheFileKept() throws IOException {
    var before = Files.readAllBytes(latin);
    var app = opened(latin);
    app.type("中").settle().key("mod-s").settle();
    assertThat(Files.readAllBytes(latin)).isEqualTo(before);
    assertThat(app.state().editors().current().orElseThrow().dirty()).isTrue();
    assertThat(app.state().notice()).contains("Windows 1252 has no place for");
    assertThat(app.dump()).contains("Windows 1252 has no place for");
  }

  @Test
  void theEncodingInTheBarReopensTheFileInAnother() {
    var app = opened(latin);
    app.clickOn("Windows 1252").settle();
    assertThat(app.state().encoding()).isPresent();
    app.type("8859-15").settle();
    assertThat(app.state().encoding().orElseThrow().typed()).isEqualTo("8859-15");
    app.key("enter").settle();
    assertThat(app.state().encoding()).isEmpty();
    var doc = (Tab.Doc) app.state().editors().current().orElseThrow();
    assertThat(doc.charset()).isEqualTo("ISO-8859-15");
    assertThat(app.dump()).contains("ISO 8859-15").contains("Reopened in ISO 8859-15");
  }

  @Test
  void aPngOpensAsAPicture() throws IOException {
    var png = project.resolve("a.png");
    Files.write(png, Pngs.png(40, 30));
    var app = opened(png);
    assertThat(app.state().editors().current().orElseThrow()).isInstanceOf(Tab.Picture.class);
    assertThat(app.dump()).contains("40 × 30 pixels").contains("PNG");
    app.clickOn("100%").settle();
    assertThat(((Tab.Picture) app.state().editors().current().orElseThrow()).scale()).isEqualTo(1);
  }

  @Test
  void everyFileOpensAtItsTop() throws IOException {
    var notes = project.resolve("notes.txt");
    Files.writeString(notes, "one\ntwo\n");
    var app = opened(latin);
    app.send(new FilesMessage.Select(notes)).settle();
    app.type("Z").settle().key("mod-s").settle();
    assertThat(Files.readString(notes, StandardCharsets.UTF_8)).isEqualTo("Zone\ntwo\n");
  }
}
