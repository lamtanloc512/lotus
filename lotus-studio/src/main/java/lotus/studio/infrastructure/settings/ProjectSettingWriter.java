package lotus.studio.infrastructure.settings;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import lotus.studio.application.Performer;
import lotus.studio.application.settings.WriteProjectSetting;
import lotus.studio.domain.settings.SettingsJson;

/**
 * Sets one key of a folder's {@code .lotuspad/settings.json} ({@link SettingsJson#with}), written
 * whole through a file beside it; the file's watcher then reads it as the project's layer. Performs
 * {@link WriteProjectSetting}.
 *
 * <p>Engine (OOP shell): touches the disk; one write at a time.
 */
@Singleton
public final class ProjectSettingWriter implements Performer<WriteProjectSetting> {

  @Override
  public Class<WriteProjectSetting> performs() {
    return WriteProjectSetting.class;
  }

  @Override
  public synchronized Path perform(WriteProjectSetting request) throws IOException {
    var file = ProjectSettingsFile.file(request.root());
    Files.createDirectories(file.getParent());
    var text = Files.isRegularFile(file) ? Files.readString(file) : "";
    var temp = file.resolveSibling(file.getFileName() + ".tmp");
    Files.writeString(temp, SettingsJson.with(text, request.key(), request.value()));
    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    return file;
  }
}
