package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.api.Anchor;
import lotus.api.Rope;
import lotus.api.TextRange;

/**
 * What the language servers give the window: the problems they found, each server's state, the
 * popup over the editor, the places visited, the rename bar and the symbol picker. Value type.
 *
 * @param problems what the servers found, by file
 * @param status each language's server state, as said ({@code "pyright: ready"})
 * @param seq how many document updates were sent to the servers, so a late one is dropped
 * @param told the languages whose missing server was said once
 * @param reveal a place to select once its file is open (a definition, a problem)
 * @param popup the completion list, hover card, signature, action list or places shown, if any
 * @param caretAt where the shown editor's caret is drawn, which the popups hang from
 * @param typed the last edit typed one character, so the next caret move may ask for completions
 * @param highlights the other uses of the symbol at the caret, when the server said
 * @param back places visited before, the last one last (Go Back)
 * @param forward places gone back from, the next one last (Go Forward)
 * @param link the name underlined while the command key is held over it
 * @param renaming what the rename bar renames, while it is open
 * @param symbols the symbol picker, while it is open
 * @param trust the question asked when a project's server settings name programs to run
 * @param outline the shown file's symbols, as its server last gave them
 * @param installs the servers Lotus Studio fetches itself and the Language servers page
 * @param menu where the status bar's menu of the language servers hangs, while it is open
 * @param structure the folding ranges, Expand Selection's answer and the syntax trees (ADR 0120,
 *     ADR 0122)
 * @param decorations the inlay hints and semantic colours of the open files (ADR 0139)
 */
public record LspState(
    Map<Path, List<Lsp.Diagnostic>> problems,
    Map<String, String> status,
    long seq,
    Set<String> told,
    Optional<Lsp.Location> reveal,
    Optional<Popup> popup,
    Optional<Anchor> caretAt,
    boolean typed,
    Optional<Highlights> highlights,
    List<Lsp.Location> back,
    List<Lsp.Location> forward,
    Optional<Link> link,
    Optional<Renaming> renaming,
    Optional<SymbolPicker> symbols,
    Trusting trust,
    Outline outline,
    Installs installs,
    Optional<Anchor> menu,
    Structure structure,
    Decorations decorations) {

  /** Nothing known yet. */
  public static final LspState NONE =
      new LspState(
          Map.of(),
          Map.of(),
          0,
          Set.of(),
          Optional.empty(),
          Optional.empty(),
          Optional.empty(),
          false,
          Optional.empty(),
          List.of(),
          List.of(),
          Optional.empty(),
          Optional.empty(),
          Optional.empty(),
          Trusting.NONE,
          Outline.NONE,
          Installs.NONE,
          Optional.empty(),
          Structure.NONE,
          Decorations.NONE);

  public LspState {
    problems = Map.copyOf(problems);
    status = Map.copyOf(status);
    told = Set.copyOf(told);
    Objects.requireNonNull(reveal, "reveal");
    Objects.requireNonNull(popup, "popup");
    Objects.requireNonNull(caretAt, "caretAt");
    Objects.requireNonNull(highlights, "highlights");
    back = List.copyOf(back);
    forward = List.copyOf(forward);
    Objects.requireNonNull(link, "link");
    Objects.requireNonNull(renaming, "renaming");
    Objects.requireNonNull(symbols, "symbols");
    Objects.requireNonNull(trust, "trust");
    Objects.requireNonNull(outline, "outline");
    Objects.requireNonNull(installs, "installs");
    Objects.requireNonNull(menu, "menu");
    Objects.requireNonNull(structure, "structure");
    Objects.requireNonNull(decorations, "decorations");
  }

  /**
   * The uses of the symbol at the caret of {@code file} while it held {@code text}.
   *
   * @param file the file
   * @param text its text when they were found; they are shown only while it still holds it
   * @param ranges where they are
   */
  public record Highlights(Path file, Rope text, List<TextRange> ranges) {
    public Highlights {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(text, "text");
      ranges = List.copyOf(ranges);
    }
  }

  /**
   * A name the command key is held over, underlined as a link while its file holds {@code text}.
   *
   * @param file the file
   * @param text its text when the pointer came
   * @param range the name
   */
  public record Link(Path file, Rope text, TextRange range) {
    public Link {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(range, "range");
    }
  }

  /**
   * The rename bar: the symbol at {@code at} of {@code file} renamed to {@code name} when
   * confirmed.
   *
   * @param file the file it was asked in
   * @param text its text then; a rename asked of another text is not sent
   * @param at where the symbol is
   * @param name the new name as typed
   */
  public record Renaming(Path file, Rope text, Lsp.Pos at, String name) {
    public Renaming {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(at, "at");
      Objects.requireNonNull(name, "name");
    }

    public Renaming name(String n) {
      return new Renaming(file, text, at, n);
    }
  }

  /**
   * The symbol picker: a file's symbols (⇧⌘O) or the project's (⌘T), narrowed by {@code query}.
   *
   * @param project whether it lists the project's symbols, which the servers match, not the file's
   * @param query what was typed
   * @param all what the servers gave; for a file, every symbol, matched here
   * @param selected the row chosen
   * @param generation counts the queries, so a late answer to an older one is dropped
   * @param waiting whether an answer is awaited
   */
  public record SymbolPicker(
      boolean project,
      String query,
      List<Lsp.Symbol> all,
      int selected,
      long generation,
      boolean waiting) {
    public SymbolPicker {
      Objects.requireNonNull(query, "query");
      all = List.copyOf(all);
    }

    /** The most rows shown. */
    public static final int LIMIT = 100;

    /** The rows shown: matched by the query for a file's symbols, as given for the project's. */
    public List<Lsp.Symbol> shown() {
      return project ? all.stream().limit(LIMIT).toList() : SymbolMatch.symbols(all, query, LIMIT);
    }

    public SymbolPicker selected(int i) {
      return new SymbolPicker(project, query, all, i, generation, waiting);
    }
  }

  public LspState problems(Map<Path, List<Lsp.Diagnostic>> p) {
    return new LspState(
        p,
        status,
        seq,
        told,
        reveal,
        popup,
        caretAt,
        typed,
        highlights,
        back,
        forward,
        link,
        renaming,
        symbols,
        trust,
        outline,
        installs,
        menu,
        structure,
        decorations);
  }

  public LspState status(Map<String, String> st) {
    return new LspState(
        problems,
        st,
        seq,
        told,
        reveal,
        popup,
        caretAt,
        typed,
        highlights,
        back,
        forward,
        link,
        renaming,
        symbols,
        trust,
        outline,
        installs,
        menu,
        structure,
        decorations);
  }

  public LspState seq(long n) {
    return new LspState(
        problems,
        status,
        n,
        told,
        reveal,
        popup,
        caretAt,
        typed,
        highlights,
        back,
        forward,
        link,
        renaming,
        symbols,
        trust,
        outline,
        installs,
        menu,
        structure,
        decorations);
  }

  public LspState told(Set<String> t) {
    return new LspState(
        problems,
        status,
        seq,
        t,
        reveal,
        popup,
        caretAt,
        typed,
        highlights,
        back,
        forward,
        link,
        renaming,
        symbols,
        trust,
        outline,
        installs,
        menu,
        structure,
        decorations);
  }

  public LspState reveal(Optional<Lsp.Location> r) {
    return new LspState(
        problems,
        status,
        seq,
        told,
        r,
        popup,
        caretAt,
        typed,
        highlights,
        back,
        forward,
        link,
        renaming,
        symbols,
        trust,
        outline,
        installs,
        menu,
        structure,
        decorations);
  }

  public LspState popup(Optional<Popup> p) {
    return new LspState(
        problems,
        status,
        seq,
        told,
        reveal,
        p,
        caretAt,
        typed,
        highlights,
        back,
        forward,
        link,
        renaming,
        symbols,
        trust,
        outline,
        installs,
        menu,
        structure,
        decorations);
  }

  public LspState caretAt(Optional<Anchor> a) {
    return new LspState(
        problems,
        status,
        seq,
        told,
        reveal,
        popup,
        a,
        typed,
        highlights,
        back,
        forward,
        link,
        renaming,
        symbols,
        trust,
        outline,
        installs,
        menu,
        structure,
        decorations);
  }

  public LspState typed(boolean t) {
    return new LspState(
        problems,
        status,
        seq,
        told,
        reveal,
        popup,
        caretAt,
        t,
        highlights,
        back,
        forward,
        link,
        renaming,
        symbols,
        trust,
        outline,
        installs,
        menu,
        structure,
        decorations);
  }

  public LspState highlights(Optional<Highlights> h) {
    return new LspState(
        problems,
        status,
        seq,
        told,
        reveal,
        popup,
        caretAt,
        typed,
        h,
        back,
        forward,
        link,
        renaming,
        symbols,
        trust,
        outline,
        installs,
        menu,
        structure,
        decorations);
  }

  public LspState history(List<Lsp.Location> b, List<Lsp.Location> f) {
    return new LspState(
        problems,
        status,
        seq,
        told,
        reveal,
        popup,
        caretAt,
        typed,
        highlights,
        b,
        f,
        link,
        renaming,
        symbols,
        trust,
        outline,
        installs,
        menu,
        structure,
        decorations);
  }

  public LspState link(Optional<Link> l) {
    return new LspState(
        problems,
        status,
        seq,
        told,
        reveal,
        popup,
        caretAt,
        typed,
        highlights,
        back,
        forward,
        l,
        renaming,
        symbols,
        trust,
        outline,
        installs,
        menu,
        structure,
        decorations);
  }

  public LspState renaming(Optional<Renaming> r) {
    return new LspState(
        problems,
        status,
        seq,
        told,
        reveal,
        popup,
        caretAt,
        typed,
        highlights,
        back,
        forward,
        link,
        r,
        symbols,
        trust,
        outline,
        installs,
        menu,
        structure,
        decorations);
  }

  public LspState symbols(Optional<SymbolPicker> p) {
    return new LspState(
        problems,
        status,
        seq,
        told,
        reveal,
        popup,
        caretAt,
        typed,
        highlights,
        back,
        forward,
        link,
        renaming,
        p,
        trust,
        outline,
        installs,
        menu,
        structure,
        decorations);
  }

  public LspState trust(Trusting q) {
    return new LspState(
        problems,
        status,
        seq,
        told,
        reveal,
        popup,
        caretAt,
        typed,
        highlights,
        back,
        forward,
        link,
        renaming,
        symbols,
        q,
        outline,
        installs,
        menu,
        structure,
        decorations);
  }

  public LspState outline(Outline o) {
    return new LspState(
        problems,
        status,
        seq,
        told,
        reveal,
        popup,
        caretAt,
        typed,
        highlights,
        back,
        forward,
        link,
        renaming,
        symbols,
        trust,
        o,
        installs,
        menu,
        structure,
        decorations);
  }

  public LspState installs(Installs i) {
    return new LspState(
        problems,
        status,
        seq,
        told,
        reveal,
        popup,
        caretAt,
        typed,
        highlights,
        back,
        forward,
        link,
        renaming,
        symbols,
        trust,
        outline,
        i,
        menu,
        structure,
        decorations);
  }

  public LspState menu(Optional<Anchor> at) {
    return new LspState(
        problems,
        status,
        seq,
        told,
        reveal,
        popup,
        caretAt,
        typed,
        highlights,
        back,
        forward,
        link,
        renaming,
        symbols,
        trust,
        outline,
        installs,
        at,
        structure,
        decorations);
  }

  public LspState structure(Structure x) {
    return new LspState(
        problems,
        status,
        seq,
        told,
        reveal,
        popup,
        caretAt,
        typed,
        highlights,
        back,
        forward,
        link,
        renaming,
        symbols,
        trust,
        outline,
        installs,
        menu,
        x,
        decorations);
  }

  public LspState decorations(Decorations x) {
    return new LspState(
        problems,
        status,
        seq,
        told,
        reveal,
        popup,
        caretAt,
        typed,
        highlights,
        back,
        forward,
        link,
        renaming,
        symbols,
        trust,
        outline,
        installs,
        menu,
        structure,
        x);
  }

  /** The problems the servers found in {@code file}; none when they said none. */
  public List<Lsp.Diagnostic> of(Path file) {
    return problems.getOrDefault(file, List.of());
  }
}
