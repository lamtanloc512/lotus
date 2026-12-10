package lotus.studio.infrastructure.lsp;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.MakeServerSettings;

/**
 * Performs {@link MakeServerSettings}: writes the template when the file is not there, leaves one
 * that is alone.
 *
 * <p>Engine (OOP shell): runs on the command's thread.
 */
@Singleton
public final class ServerSettingsMaker implements Performer<MakeServerSettings> {

  @Override
  public Class<MakeServerSettings> performs() {
    return MakeServerSettings.class;
  }

  @Override
  public Path perform(MakeServerSettings r) throws IOException {
    var file = r.file();
    if (!Files.exists(file)) {
      Files.createDirectories(file.getParent());
      Files.writeString(file, MakeServerSettings.TEMPLATE);
    }
    return file;
  }
}
