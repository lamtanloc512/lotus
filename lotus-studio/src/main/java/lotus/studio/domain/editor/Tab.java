package lotus.studio.domain.editor;

import java.nio.file.Path;
import java.util.Objects;
import lotus.api.Indent;
import lotus.api.Rope;
import lotus.studio.domain.syntax.Languages;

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
   * @param indent how its lines indent, as read from them when it opened
   */
  record Doc(Path file, Rope text, Rope saved, String eol, Indent indent) implements Tab {

    /** New files, and files whose lines say nothing, indent with four spaces. */
    public static final Indent DEFAULT_INDENT = Indent.spaces(4);

    public Doc {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(saved, "saved");
      Objects.requireNonNull(eol, "eol");
      Objects.requireNonNull(indent, "indent");
    }

    /** {@code text} as read from {@code file}: nothing edited, indented as its lines say. */
    public static Doc read(Path file, Rope text, String eol) {
      return new Doc(file, text, text, eol, Indent.detect(text, DEFAULT_INDENT));
    }

    /** Whether the text differs from what is on disk. */
    public boolean dirty() {
      return !text.equals(saved);
    }

    public Doc text(Rope t) {
      return new Doc(file, t, saved, eol, indent);
    }

    public Doc saved(Rope s) {
      return new Doc(file, text, s, eol, indent);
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

  /**
   * Its language, from its file name alone ({@link Languages#of}): what colours it, which pairs
   * close as typed and how it comments.
   */
  default Languages.Language language() {
    return Languages.of(name());
  }

  /** Whether it has edits not saved. */
  default boolean dirty() {
    return this instanceof Doc d && d.dirty();
  }
}
