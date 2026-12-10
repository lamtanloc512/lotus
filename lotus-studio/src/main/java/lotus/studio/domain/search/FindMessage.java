package lotus.studio.domain.search;

import java.nio.file.Path;
import java.util.Objects;
import lotus.api.TextRange;
import lotus.studio.domain.Message;

/** What happens in the find bar over the shown file. Value types. */
public sealed interface FindMessage extends Message {

  /** Open the bar (⌘F), with its replace row when {@code replacing} (⌥⌘F). */
  record Show(boolean replacing) implements FindMessage {}

  /** The find text became {@code text}. */
  record Typed(String text) implements FindMessage {
    public Typed {
      Objects.requireNonNull(text, "text");
    }
  }

  /** The replacement became {@code text}. */
  record ReplaceTyped(String text) implements FindMessage {
    public ReplaceTyped {
      Objects.requireNonNull(text, "text");
    }
  }

  /** Switch {@code option}; the bar opens if it was closed. */
  record Toggle(Search.Option option) implements FindMessage {}

  /** Search only the selection, or the whole file again; the bar opens if it was closed. */
  record InSelection() implements FindMessage {}

  /** Select the next match (⌘G, Enter). */
  record Next() implements FindMessage {}

  /** Select the previous match (⇧⌘G, ⇧Enter). */
  record Previous() implements FindMessage {}

  /** Replace the selected match and select the next. */
  record ReplaceOne() implements FindMessage {}

  /** Replace every match in the shown file. */
  record ReplaceAll() implements FindMessage {}

  /** Close the bar (Escape). */
  record Close() implements FindMessage {}

  /** Ask {@code file}'s editor to select {@code range}: a project search result was opened. */
  record Reveal(Path file, TextRange range) implements FindMessage {
    public Reveal {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(range, "range");
    }
  }
}
