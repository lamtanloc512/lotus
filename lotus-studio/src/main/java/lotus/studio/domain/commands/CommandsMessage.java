package lotus.studio.domain.commands;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.api.Keystroke;
import lotus.api.Result;
import lotus.studio.domain.Message;

/** What happens to the key map and the command palette. Value types. */
public sealed interface CommandsMessage extends Message {

  /**
   * The strokes of a key sequence the window now waits for the rest of; none when it stopped
   * waiting. Sent by the runtime.
   */
  record Waiting(List<Keystroke> typed) implements CommandsMessage {
    public Waiting {
      typed = List.copyOf(typed);
    }
  }

  /** The user's key map file {@code file}, read: its text, empty when there is none. */
  record KeysRead(Path file, Result<String> text) implements CommandsMessage {
    public KeysRead {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(text, "text");
    }
  }

  /** Open the palette (⇧⌘P). */
  record Show() implements CommandsMessage {}

  /** The palette's field changed. */
  record Typed(String text) implements CommandsMessage {
    public Typed {
      Objects.requireNonNull(text, "text");
    }
  }

  /** Move the chosen row by {@code delta}, wrapping round. */
  record Move(int delta) implements CommandsMessage {}

  /** Run the command {@code id}, the row that was clicked (not its index: the rows may change). */
  record Pick(Command.Id id) implements CommandsMessage {
    public Pick {
      Objects.requireNonNull(id, "id");
    }
  }

  /** Run the chosen row (Enter). */
  record Confirm() implements CommandsMessage {}

  /** Close the palette and change nothing (Escape, a click outside). */
  record Close() implements CommandsMessage {}

  /** Open the user's key map file in an editor, made from a template first when there is none. */
  record EditKeys() implements CommandsMessage {}

  /** Open the default key bindings, written out again, in an editor. */
  record ShowDefaultKeys() implements CommandsMessage {}

  /** A key map file is ready to open, or could not be made. */
  record KeysFile(Result<Path> file) implements CommandsMessage {}
}
