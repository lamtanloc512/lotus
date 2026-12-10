package lotus.studio.infrastructure.editor;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import lotus.studio.application.Performer;
import lotus.studio.application.editor.ReadFile;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.encoding.Encodings;

/**
 * Reads a file for the editor: a picture, or text in the character set its bytes read in or the one
 * asked for ({@link Encodings#decode}, {@link Encodings#decoded}); a file larger than {@link
 * #LIMIT} is {@link Contents.Unreadable}. Performs {@link ReadFile}.
 *
 * <p>Engine (OOP shell): reads the disk; holds nothing.
 */
@Singleton
public final class TextFiles implements Performer<ReadFile> {

  /** The largest file opened, in bytes. */
  static final long LIMIT = 20L * 1024 * 1024;

  @Override
  public Class<ReadFile> performs() {
    return ReadFile.class;
  }

  @Override
  public Contents perform(ReadFile request) throws IOException {
    return read(request.file(), request.charset());
  }

  /**
   * {@code file} read as the editor shows it, its text in {@code charset} or told from its bytes.
   */
  public static Contents read(Path file, Optional<String> charset) throws IOException {
    long size = Files.size(file);
    if (size > LIMIT) {
      return new Contents.Unreadable(
          "This file is too large to open (" + size / 1024 / 1024 + " MB).");
    }
    var bytes = Files.readAllBytes(file);
    return charset.map(c -> Encodings.decoded(bytes, c)).orElseGet(() -> Encodings.decode(bytes));
  }
}
