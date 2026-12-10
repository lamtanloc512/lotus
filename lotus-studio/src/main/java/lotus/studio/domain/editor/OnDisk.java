package lotus.studio.domain.editor;

import java.util.Objects;
import lotus.api.Rope;

/**
 * What a text tab knows of its file on disk, besides the text it last read or wrote there. Value
 * types.
 */
public sealed interface OnDisk {

  /** The file holds the tab's saved text, as far as the editor knows. */
  OnDisk SAME = new Same();

  /** The file holds the tab's saved text, as far as the editor knows. */
  record Same() implements OnDisk {}

  /**
   * The file changed on disk to {@code text} while the tab had edits: the user is asked whether to
   * take it or keep theirs.
   *
   * @param text what the file holds now, lines split by {@code \n}
   * @param eol the line break it uses now
   */
  record Changed(Rope text, String eol) implements OnDisk {
    public Changed {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(eol, "eol");
    }
  }

  /** The file is gone from the disk; the tab keeps its text, and saving writes the file again. */
  record Gone() implements OnDisk {}
}
