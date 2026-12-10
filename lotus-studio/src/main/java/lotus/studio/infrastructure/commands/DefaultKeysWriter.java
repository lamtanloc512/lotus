package lotus.studio.infrastructure.commands;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.studio.application.Performer;
import lotus.studio.application.commands.WriteDefaultKeys;
import lotus.studio.infrastructure.StudioHome;

/**
 * Writes the default key bindings to {@code default-keymap} beside the user's key map file, again
 * each time it is asked. Performs {@link WriteDefaultKeys}.
 *
 * <p>Engine (OOP shell): touches the disk; safe from any thread.
 */
@Singleton
public final class DefaultKeysWriter implements Performer<WriteDefaultKeys> {

  private final StudioHome home;

  @Inject
  public DefaultKeysWriter(StudioHome home) {
    this.home = home;
  }

  @Override
  public Class<WriteDefaultKeys> performs() {
    return WriteDefaultKeys.class;
  }

  @Override
  public Path perform(WriteDefaultKeys request) throws IOException {
    var file = home.keymap().resolveSibling("default-keymap");
    Files.createDirectories(file.getParent());
    Files.writeString(file, request.text());
    return file;
  }
}
