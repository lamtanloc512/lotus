package lotus.studio.infrastructure.agent;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Optional;
import lotus.git.Gutter;
import lotus.studio.application.Performer;
import lotus.studio.application.agent.ReadPreview;
import lotus.studio.domain.agent.FilePreview;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.git.GitRules;
import lotus.studio.infrastructure.editor.TextFiles;

/**
 * Reads a file for the panel beside the chat as the editor reads it ({@link TextFiles#read}), and
 * diffs its text against what the session started from, off the UI thread; a file not on disk is
 * {@link FilePreview.Missing}. Performs {@link ReadPreview}.
 *
 * <p>Engine (OOP shell): reads the disk; holds nothing.
 */
@Singleton
public final class PreviewReader implements Performer<ReadPreview> {

  @Override
  public Class<ReadPreview> performs() {
    return ReadPreview.class;
  }

  @Override
  public FilePreview.Body perform(ReadPreview request) throws IOException {
    if (Files.notExists(request.file())) {
      return new FilePreview.Missing();
    }
    var contents = TextFiles.read(request.file(), Optional.empty());
    var marks =
        contents instanceof Contents.Text text && request.before().isPresent()
            ? GitRules.marks(request.before().get().replace("\r\n", "\n"), text.text())
            : List.<Gutter.Mark>of();
    return new FilePreview.Read(contents, marks);
  }
}
