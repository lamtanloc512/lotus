package lotus.studio.domain.editor;

import java.nio.file.Path;
import java.util.Objects;
import lotus.api.Rope;

/** A file open in the editor: its text, or why it cannot be shown. Value types. */
public sealed interface Tab {

  /** The file it shows. */
  Path file();

  /**
   * A text file.
   *
   * @param file the file
   * @param text the text as edited, lines split by {@code \n}
   * @param saved the text as last read or written
   * @param eol the line break the file uses on disk, written back on save
   */
  record Doc(Path file, Rope text, Rope saved, String eol) implements Tab {
    public Doc {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(saved, "saved");
      Objects.requireNonNull(eol, "eol");
    }

    /** Whether the text differs from what is on disk. */
    public boolean dirty() {
      return !text.equals(saved);
    }

    public Doc text(Rope t) {
      return new Doc(file, t, saved, eol);
    }

    public Doc saved(Rope s) {
      return new Doc(file, text, s, eol);
    }
  }

  /**
   * A file that is not text the editor can show.
   *
   * @param file the file
   * @param why what it is instead
   */
  record Other(Path file, String why) implements Tab {
    public Other {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(why, "why");
    }
  }

  /** The name shown on its tab. */
  default String name() {
    var name = file().getFileName();
    return name == null ? file().toString() : name.toString();
  }

  /** Whether it has edits not saved. */
  default boolean dirty() {
    return this instanceof Doc d && d.dirty();
  }
}
