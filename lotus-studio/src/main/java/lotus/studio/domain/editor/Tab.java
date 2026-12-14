package lotus.studio.domain.editor;

import java.nio.file.Path;
import java.util.Objects;
import lotus.api.Image;
import lotus.api.Indent;
import lotus.api.Position;
import lotus.api.Rope;
import lotus.studio.domain.lsp.References;
import lotus.studio.domain.lsp.ResultsTabs;
import lotus.studio.domain.syntax.Languages;

/** A file open in the editor: its text, a picture, or why it cannot be shown. Value types. */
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
   * @param charset the Java name of the character set it was read in and is written in
   * @param caret where the caret stands, as the editor last said
   * @param onDisk what is known of the file on disk besides {@code saved}: changed while edited, or
   *     gone
   */
  record Doc(
      Path file,
      Rope text,
      Rope saved,
      String eol,
      Indent indent,
      String charset,
      Position caret,
      OnDisk onDisk)
      implements Tab {

    /** New files, and files whose lines say nothing, indent with four spaces. */
    public static final Indent DEFAULT_INDENT = Indent.spaces(4);

    /** The caret at the start of the text, where a file opens. */
    public static final Position START = new Position(1, 1, 0, 0);

    public Doc {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(saved, "saved");
      Objects.requireNonNull(eol, "eol");
      Objects.requireNonNull(indent, "indent");
      Objects.requireNonNull(charset, "charset");
      Objects.requireNonNull(caret, "caret");
      Objects.requireNonNull(onDisk, "onDisk");
    }

    /**
     * {@code text} as read from {@code file} in {@code charset}: nothing edited, indented as its
     * lines say, the caret at its start.
     */
    public static Doc read(Path file, Rope text, String eol, String charset) {
      return read(file, text, eol, charset, DEFAULT_INDENT);
    }

    /**
     * As {@link #read(Path, Rope, String, String)}, lines that say nothing indenting by {@code
     * fallback}.
     */
    public static Doc read(Path file, Rope text, String eol, String charset, Indent fallback) {
      return new Doc(
          file, text, text, eol, Indent.detect(text, fallback), charset, START, OnDisk.SAME);
    }

    /**
     * A new untitled document standing for no file yet ({@link Untitled}): empty, nothing to save,
     * {@code \n} line breaks, UTF-8, indented by default.
     */
    public static Doc untitled(Path file) {
      return untitled(file, DEFAULT_INDENT);
    }

    /** As {@link #untitled(Path)}, indented by {@code indent}. */
    public static Doc untitled(Path file, Indent indent) {
      return untitled(file, indent, "\n");
    }

    /** As {@link #untitled(Path)}, indented by {@code indent}, its lines broken by {@code eol}. */
    public static Doc untitled(Path file, Indent indent, String eol) {
      var empty = Rope.empty();
      return new Doc(file, empty, empty, eol, indent, "UTF-8", START, OnDisk.SAME);
    }

    /** Whether the text differs from what is on disk. */
    public boolean dirty() {
      return !text.equals(saved);
    }

    public Doc text(Rope t) {
      return new Doc(file, t, saved, eol, indent, charset, caret, onDisk);
    }

    public Doc saved(Rope s) {
      return new Doc(file, text, s, eol, indent, charset, caret, onDisk);
    }

    public Doc eol(String e) {
      return new Doc(file, text, saved, e, indent, charset, caret, onDisk);
    }

    public Doc indent(Indent i) {
      return new Doc(file, text, saved, eol, i, charset, caret, onDisk);
    }

    public Doc charset(String c) {
      return new Doc(file, text, saved, eol, indent, c, caret, onDisk);
    }

    public Doc caret(Position c) {
      return new Doc(file, text, saved, eol, indent, charset, c, onDisk);
    }

    public Doc onDisk(OnDisk o) {
      return new Doc(file, text, saved, eol, indent, charset, caret, o);
    }

    /**
     * The file read again as {@code t} with line break {@code e} in charset {@code c}: nothing
     * edited, the disk as the tab holds it, the caret kept as near as the text allows.
     */
    public Doc reread(Rope t, String e, String c) {
      int at = Math.min(caret.index(), t.length());
      int line = t.lineOf(at);
      var kept = new Position(line + 1, at - t.lineStart(line) + 1, at, 0);
      return new Doc(file, t, t, e, indent, c, kept, OnDisk.SAME);
    }
  }

  /**
   * A picture file, shown fitted to its room or zoomed.
   *
   * @param file the file
   * @param image the picture, read once when the file was
   * @param size the file's size in bytes
   * @param scale how large it is drawn: {@code 0} fitted to its room, else a scale of its own size
   */
  record Picture(Path file, Image image, long size, float scale) implements Tab {
    public Picture {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(image, "image");
    }

    public Picture scale(float s) {
      return new Picture(file, image, size, s);
    }
  }

  /**
   * A file that is not text or a picture the editor can show.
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

  /**
   * A results tab: the places a language server answered with, or the problems it found, grouped by
   * file ({@link References}). It names no file: {@code file} is its stand-in ({@link
   * ResultsTabs}).
   *
   * @param file its stand-in path
   * @param view what it shows and how
   * @param preview whether the next search replaces it, until it is pinned or kept
   * @param pinned whether the user pinned it
   */
  record Results(Path file, References.View view, boolean preview, boolean pinned) implements Tab {
    public Results {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(view, "view");
    }

    public Results view(References.View v) {
      return new Results(file, v, preview, pinned);
    }

    /** Pinned or not; either way no longer a preview. */
    public Results pinned(boolean on) {
      return new Results(file, view, false, on);
    }

    /** Kept: no longer replaced by the next search. */
    public Results kept() {
      return new Results(file, view, false, pinned);
    }

    @Override
    public String name() {
      return view.query().tab();
    }
  }

  /**
   * A terminal shown in the editor area: the one of {@code id} in the terminals ({@link
   * lotus.studio.domain.terminal.Terminals#docked}); {@code file} is its stand-in ({@link
   * lotus.studio.domain.terminal.TermPaths}).
   *
   * @param file its stand-in path
   * @param id the terminal's id
   */
  record Term(Path file, int id) implements Tab {
    public Term {
      Objects.requireNonNull(file, "file");
    }

    /** Terminal {@code id}'s tab. */
    public static Term of(int id) {
      return new Term(lotus.studio.domain.terminal.TermPaths.path(id), id);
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

  /** Whether it is an untitled document, naming no file yet ({@link Untitled}). */
  default boolean untitled() {
    return Untitled.is(file());
  }

  /** Whether it has edits not saved. */
  default boolean dirty() {
    return this instanceof Doc d && d.dirty();
  }
}
