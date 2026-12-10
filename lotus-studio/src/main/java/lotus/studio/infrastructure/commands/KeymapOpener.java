package lotus.studio.infrastructure.commands;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.studio.application.Performer;
import lotus.studio.application.commands.OpenKeymap;
import lotus.studio.infrastructure.StudioHome;

/**
 * Makes the user's key map file ready to open: written as the template asks when there is none,
 * left as it is otherwise. Performs {@link OpenKeymap}.
 *
 * <p>Engine (OOP shell): touches the disk; safe from any thread.
 */
@Singleton
public final class KeymapOpener implements Performer<OpenKeymap> {

  private final StudioHome home;

  @Inject
  public KeymapOpener(StudioHome home) {
    this.home = home;
  }

  @Override
  public Class<OpenKeymap> performs() {
    return OpenKeymap.class;
  }

  @Override
  public Path perform(OpenKeymap request) throws IOException {
    var file = home.keymap();
    Files.createDirectories(file.getParent());
    if (!Files.exists(file)) {
      Files.writeString(file, request.template());
    }
    return file;
  }
}
