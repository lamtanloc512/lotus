package lotus.studio.domain.editor;

import java.util.Objects;
import lotus.api.Rope;

/** What a file read from disk holds. Value types. */
public sealed interface Contents {

  /**
   * Text.
   *
   * @param text the text, lines split by {@code \n}
   * @param eol the line break the file used: {@code \n}, {@code \r\n} or {@code \r}
   */
  record Text(Rope text, String eol) implements Contents {
    public Text {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(eol, "eol");
    }
  }

  /**
   * Something the editor does not show as text.
   *
   * @param why what it is (binary, too large)
   */
  record Unreadable(String why) implements Contents {
    public Unreadable {
      Objects.requireNonNull(why, "why");
    }
  }
}
