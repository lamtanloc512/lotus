package lotus.studio.domain.theme;

import java.util.Objects;
import lotus.api.Result;
import lotus.kit.Look;
import lotus.studio.domain.Message;
import lotus.studio.domain.settings.Settings;

/** What happens in Select Color Theme. Value types. */
public sealed interface ThemeMessage extends Message {

  /** Open the picker on the theme worn now. */
  record Show() implements ThemeMessage {}

  /** The themes folder, listed. */
  record Listed(Result<Shelf> shelf) implements ThemeMessage {}

  /** The field's text changed: the first matching row is chosen and worn. */
  record Typed(String text) implements ThemeMessage {}

  /** Move the chosen row by {@code delta}, wrapping round, and wear it. */
  record Move(int delta) implements ThemeMessage {}

  /** Keep the clicked row's theme. */
  record Pick(ThemeChoice choice) implements ThemeMessage {
    public Pick {
      Objects.requireNonNull(choice, "choice");
    }
  }

  /** Keep the chosen row (Enter). */
  record Confirm() implements ThemeMessage {}

  /** Put back what was worn and close (Escape, a click outside). */
  record Close() implements ThemeMessage {}

  /** A theme file, read for {@code choice}. */
  record Read(ThemeChoice choice, Result<Look> look) implements ThemeMessage {}

  /** The settings, written. */
  record Saved(Result<Settings> settings) implements ThemeMessage {}
}
