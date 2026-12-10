package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.api.Rope;

/**
 * The outline of the shown file, as its server answers {@code textDocument/documentSymbol}: what
 * the editor's breadcrumbs read the caret's symbols from. It is about one file as its text was; a
 * new text asks again once it rests, and meanwhile the last symbols stay.
 */
public sealed interface Outline {

  /** Nothing asked: no file shown, or one no server serves. */
  record Idle() implements Outline {}

  /**
   * {@code file}'s outline is asked for, as its text is {@code text}; {@code shown} is what the
   * breadcrumbs keep reading meanwhile (the last answer for this file, or nothing).
   */
  record Asking(Path file, Rope text, List<Lsp.Symbol> shown) implements Outline {
    public Asking {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(text, "text");
      shown = List.copyOf(shown);
    }
  }

  /** The server answered {@code symbols} for {@code file} as its text was {@code text}. */
  record Ready(Path file, Rope text, List<Lsp.Symbol> symbols) implements Outline {
    public Ready {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(text, "text");
      symbols = List.copyOf(symbols);
    }
  }

  /** The server could not answer for {@code file} as its text was {@code text}. */
  record Failed(Path file, Rope text, String message) implements Outline {
    public Failed {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(message, "message");
    }
  }

  /** Nothing asked. */
  Outline NONE = new Idle();

  /** Whether it is about {@code file} as its text is {@code text}. */
  default boolean about(Path file, Rope text) {
    return switch (this) {
      case Idle i -> false;
      case Asking a -> a.file().equals(file) && a.text().equals(text);
      case Ready r -> r.file().equals(file) && r.text().equals(text);
      case Failed f -> f.file().equals(file) && f.text().equals(text);
    };
  }

  /** The symbols known for {@code file}: the last answer about it, while a new one comes. */
  default List<Lsp.Symbol> symbols(Path file) {
    return switch (this) {
      case Asking a when a.file().equals(file) -> a.shown();
      case Ready r when r.file().equals(file) -> r.symbols();
      default -> List.of();
    };
  }
}
