package lotus.studio.infrastructure.editor;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.util.Optional;
import lotus.studio.application.Performer;
import lotus.studio.application.editor.RereadFile;
import lotus.studio.domain.editor.Contents;

/**
 * Reads an open file again after a change on disk, as {@link TextFiles} reads it; empty when the
 * file is gone. Performs {@link RereadFile}.
 *
 * <p>Engine (OOP shell): reads the disk; holds nothing.
 */
@Singleton
public final class FileRereader implements Performer<RereadFile> {

  @Override
  public Class<RereadFile> performs() {
    return RereadFile.class;
  }

  @Override
  public Optional<Contents> perform(RereadFile request) throws IOException {
    if (!Files.isRegularFile(request.file())) {
      return Optional.empty();
    }
    try {
      return Optional.of(TextFiles.read(request.file(), request.charset()));
    } catch (NoSuchFileException gone) {
      return Optional.empty();
    }
  }
}
