package lotus.studio.infrastructure.editor;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.studio.application.Performer;
import lotus.studio.application.editor.WriteFile;
import lotus.studio.domain.encoding.Encodings;

/**
 * Writes a tab's text in its character set, each {@code \n} as the file's own line break ({@link
 * Encodings#encode}), through a file beside it moved over the old one so a crash never leaves half
 * a file; a link is followed and the file's permissions kept. A text the character set cannot hold
 * is not written, and the error names the character. Performs {@link WriteFile}.
 *
 * <p>Engine (OOP shell): writes the disk; holds nothing.
 */
@Singleton
public final class FileWriter implements Performer<WriteFile> {

  @Override
  public Class<WriteFile> performs() {
    return WriteFile.class;
  }

  @Override
  public Rope perform(WriteFile request) throws IOException {
    var encoded = Encodings.encode(request.text(), request.eol(), request.charset());
    if (encoded instanceof Result.Err<byte[]>(var why)) {
      throw new IOException(why);
    }
    var bytes = ((Result.Ok<byte[]>) encoded).value();
    var file = Files.exists(request.file()) ? request.file().toRealPath() : request.file();
    if (file.getParent() != null) {
      Files.createDirectories(file.getParent());
    }
    var temp = file.resolveSibling("." + file.getFileName() + ".studio-save");
    Files.write(temp, bytes);
    if (Files.exists(file) && Files.getFileStore(file).supportsFileAttributeView("posix")) {
      Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(file));
    }
    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    return request.text();
  }
}
