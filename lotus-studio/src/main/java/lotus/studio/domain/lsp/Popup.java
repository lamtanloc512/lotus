package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.api.Anchor;

/** What the editor shows over the text, from a language server; one at a time. Value types. */
public sealed interface Popup {

  /** The file whose editor it is over. */
  Path file();

  /** Where it hangs from. */
  Anchor at();

  /**
   * The completion list: what could be typed at {@code from}, narrowed by what was typed since.
   *
   * @param file the file
   * @param from where the word being completed starts
   * @param all what the server offered
   * @param selected the row chosen among those shown
   * @param at where it hangs from: the caret
   */
  record Completions(Path file, int from, List<Lsp.Completion> all, int selected, Anchor at)
      implements Popup {
    public Completions {
      Objects.requireNonNull(file, "file");
      all = List.copyOf(all);
      Objects.requireNonNull(at, "at");
    }

    /** What it shows while {@code typed} is the text from {@link #from} to the caret. */
    public List<Lsp.Completion> shown(String typed) {
      return Lsp.filter(all, typed, LIMIT);
    }

    public Completions selected(int i) {
      return new Completions(file, from, all, i, at);
    }

    /** The most rows the list keeps. */
    public static final int LIMIT = 200;
  }

  /**
   * A hover card: what the thing at {@code index} is, as the server wrote it (Markdown).
   *
   * @param file the file
   * @param index where the pointer rests in the text
   * @param text what the server said
   * @param at where it hangs from: the word under the pointer
   */
  record Hover(Path file, int index, String text, Anchor at) implements Popup {
    public Hover {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(at, "at");
    }
  }

  /**
   * The signature of the call the caret is in.
   *
   * @param file the file
   * @param signature the active signature
   * @param at where it hangs from: the caret
   */
  record Signature(Path file, Lsp.Signature signature, Anchor at) implements Popup {
    public Signature {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(signature, "signature");
      Objects.requireNonNull(at, "at");
    }
  }

  /**
   * What the server offers to do at the caret, quick fixes first.
   *
   * @param file the file
   * @param all the actions
   * @param selected the row chosen
   * @param at where it hangs from: the caret
   */
  record Actions(Path file, List<Lsp.Action> all, int selected, Anchor at) implements Popup {
    public Actions {
      Objects.requireNonNull(file, "file");
      all = List.copyOf(all);
      Objects.requireNonNull(at, "at");
    }

    public Actions selected(int i) {
      return new Actions(file, all, i, at);
    }
  }

  /**
   * A short list of places to go to, when a question found more than one.
   *
   * @param file the file it was asked in
   * @param title what was asked
   * @param places where to go
   * @param selected the row chosen
   * @param at where it hangs from: the caret
   */
  record Places(Path file, String title, List<Lsp.Location> places, int selected, Anchor at)
      implements Popup {
    public Places {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(title, "title");
      places = List.copyOf(places);
      Objects.requireNonNull(at, "at");
    }

    public Places selected(int i) {
      return new Places(file, title, places, i, at);
    }
  }
}
