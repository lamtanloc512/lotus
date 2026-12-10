package lotus.studio.infrastructure.commands;

import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.Startup;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.api.Result;
import lotus.studio.domain.Message;
import lotus.studio.domain.commands.CommandsMessage;
import lotus.studio.infrastructure.StudioHome;

/**
 * The user's key map file, {@code keymap} in Lotus Studio's folder: read once at the container's
 * {@link Startup} and fired as {@link CommandsMessage.KeysRead} (empty text when there is no file),
 * which the {@code Inbox} hands to the program. A later save of the file in the editor applies it
 * again without reading the disk.
 *
 * <p>Engine (OOP shell): touches the disk once, on the thread that starts the container.
 */
@Singleton
public final class KeymapFile {

  private final Path file;
  private final Event<Message> events;

  @Inject
  public KeymapFile(StudioHome home, Event<Message> events) {
    this.file = home.keymap();
    this.events = events;
  }

  void start(@Observes Startup startup) {
    events.fire(new CommandsMessage.KeysRead(file, read(file)));
  }

  /** The text of {@code file}: empty when there is none, the reason when it cannot be read. */
  static Result<String> read(Path file) {
    if (!Files.exists(file)) {
      return Result.ok("");
    }
    try {
      return Result.ok(Files.readString(file));
    } catch (IOException e) {
      return Result.err(String.valueOf(e.getMessage()));
    }
  }
}
