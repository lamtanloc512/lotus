package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lotus.api.Rope;
import lotus.studio.application.Performer;
import lotus.studio.application.editor.WriteFile;
import lotus.studio.application.lsp.EditFiles;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.encoding.Encodings;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.infrastructure.editor.FileWriter;

/**
 * Performs {@link EditFiles}: each file read as it is now, in the charset its bytes say, the
 * server's edits applied, and written back as the editor saves a file ({@link FileWriter}). A file
 * that is not text or cannot be written is named in the answer and the others are still changed.
 *
 * <p>Engine (OOP shell): reads and writes the disk; holds nothing.
 */
@Singleton
public final class FileEditor implements Performer<EditFiles> {

  private final FileWriter writer;

  @Inject
  public FileEditor(FileWriter writer) {
    this.writer = Objects.requireNonNull(writer, "writer");
  }

  @Override
  public Class<EditFiles> performs() {
    return EditFiles.class;
  }

  @Override
  public List<String> perform(EditFiles request) {
    var failed = new ArrayList<String>();
    for (var e : request.edits().entrySet()) {
      var file = e.getKey();
      try {
        if (!(Encodings.decode(Files.readAllBytes(file))
            instanceof Contents.Text(var text, var eol, var charset))) {
          throw new IOException("not text");
        }
        var edited = Lsp.apply(text.toString(), e.getValue());
        writer.perform(new WriteFile(file, Rope.of(edited), eol, charset));
      } catch (IOException | RuntimeException why) {
        failed.add(file.getFileName() + " (" + why.getMessage() + ")");
      }
    }
    return List.copyOf(failed);
  }
}
