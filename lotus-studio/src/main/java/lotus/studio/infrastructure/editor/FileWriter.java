package lotus.studio.infrastructure.editor;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import lotus.api.Rope;
import lotus.studio.application.Performer;
import lotus.studio.application.editor.WriteFile;

/**
 * Writes a tab's text: UTF-8, each {@code \n} as the file's own line break, through a file beside
 * it moved over the old one so a crash never leaves half a file; a link is followed and the file's
 * permissions kept. Performs {@link WriteFile}.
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
    var file = Files.exists(request.file()) ? request.file().toRealPath() : request.file();
    var text = request.text().toString();
    var out = request.eol().equals("\n") ? text : text.replace("\n", request.eol());
    var temp = file.resolveSibling("." + file.getFileName() + ".studio-save");
    Files.writeString(temp, out, StandardCharsets.UTF_8);
    if (Files.exists(file) && Files.getFileStore(file).supportsFileAttributeView("posix")) {
      Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(file));
    }
    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    return request.text();
  }
}
