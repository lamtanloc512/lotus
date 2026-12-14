package lotus.studio.infrastructure.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import lotus.git.Gutter;
import lotus.studio.application.agent.ReadPreview;
import lotus.studio.domain.agent.FilePreview;
import lotus.studio.domain.editor.Contents;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Reading a file for the panel beside the chat: its text and the lines the session changed, and a
 * file not on disk as its own state.
 */
class PreviewReaderTest {

  @TempDir Path dir;

  @Test
  void theTextAndTheLinesChangedSinceBefore() throws IOException {
    var file = Files.writeString(dir.resolve("a.txt"), "one\ntwo\nthree\n");
    var read =
        (FilePreview.Read)
            new PreviewReader().perform(new ReadPreview(file, Optional.of("one\r\nthree\r\n")));

    assertThat(((Contents.Text) read.contents()).text().toString()).isEqualTo("one\ntwo\nthree\n");
    assertThat(read.marks()).hasSize(1);
    assertThat(read.marks().getFirst().kind()).isEqualTo(Gutter.Kind.ADDED);
    assertThat(read.marks().getFirst().from()).isEqualTo(1);
  }

  @Test
  void nothingToCompareMarksNothing() throws IOException {
    var file = Files.writeString(dir.resolve("b.txt"), "x\n");
    var read =
        (FilePreview.Read) new PreviewReader().perform(new ReadPreview(file, Optional.empty()));
    assertThat(read.marks()).isEmpty();
  }

  @Test
  void aMissingFileIsItsOwnState() throws IOException {
    assertThat(
            new PreviewReader()
                .perform(new ReadPreview(dir.resolve("gone.txt"), Optional.of("old\n"))))
        .isEqualTo(new FilePreview.Missing());
  }
}
