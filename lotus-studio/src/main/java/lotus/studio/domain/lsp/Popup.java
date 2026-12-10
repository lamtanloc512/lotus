package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Anchor;
import lotus.api.TextRange;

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
   * A hover card: problems at the word under the pointer, then what the server says of it
   * (Markdown). It stays while the pointer is on the word ({@code over}) or on the card, and closes
   * {@link CodeRules#HOVER_GRACE} after the pointer left both.
   *
   * @param file the file
   * @param text the server's Markdown, once it arrived
   * @param problems the problems at the word
   * @param at where the pointer rested: the card opens beside that line
   * @param over the text indices it is for, both ends included
   * @param ready the server answered (or there was no need to ask): until then nothing is drawn
   * @param away the pointer is on neither the word nor the card, and the grace numbered {@code
   *     leaves} closes the card unless it comes back
   * @param leaves how many times the pointer has left, so a timer from an earlier time does nothing
   * @param name the word is a name in a file a server serves: tinted from the moment the pointer
   *     rests on it, before the server answers
   */
  record Hover(
      Path file,
      String text,
      List<Lsp.Diagnostic> problems,
      Anchor at,
      TextRange over,
      boolean ready,
      boolean away,
      int leaves,
      boolean name)
      implements Popup {
    public Hover {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(text, "text");
      problems = List.copyOf(problems);
      Objects.requireNonNull(at, "at");
      Objects.requireNonNull(over, "over");
    }

    /** Whether the pointer at {@code index} of {@code in} is on what this card is for. */
    public boolean covers(Path in, int index) {
      return in.equals(file) && index >= over.start() && index <= over.end();
    }

    public Hover withAnswer(String said) {
      return new Hover(file, said, problems, at, over, true, away, leaves, name);
    }

    /** There is something to draw as a card: text from the server, or problems. */
    public boolean visible() {
      return ready && (!text.isEmpty() || !problems.isEmpty());
    }

    /** The span to tint: the name under the pointer, from its rest until the pointer leaves it. */
    public Optional<TextRange> tinted() {
      return name && !away ? Optional.of(over) : Optional.empty();
    }

    /** The pointer left the word and the card. */
    public Hover leaving() {
      return new Hover(file, text, problems, at, over, ready, true, leaves + 1, name);
    }

    /** The pointer is back on the word or the card. */
    public Hover staying() {
      return new Hover(file, text, problems, at, over, ready, false, leaves, name);
    }
  }

  /**
   * The signature of the call the caret is in.
   *
   * @param file the file
   * @param signature the active signature
   * @param line the line of the call, from 0: the card closes when the caret leaves it
   * @param at where it hangs from: the caret
   */
  record Signature(Path file, Lsp.Signature signature, int line, Anchor at) implements Popup {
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
   * A short choice of places at the caret (several definitions), or every use of a symbol (the
   * usages popup), with a filter typed in it.
   *
   * @param file the file it was asked in
   * @param choice the places, what is typed and the row chosen
   * @param at where it hangs from: the caret
   */
  record Choose(Path file, References.Choice choice, Anchor at) implements Popup {
    public Choose {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(choice, "choice");
      Objects.requireNonNull(at, "at");
    }

    public Choose choice(References.Choice c) {
      return new Choose(file, c, at);
    }
  }
}
