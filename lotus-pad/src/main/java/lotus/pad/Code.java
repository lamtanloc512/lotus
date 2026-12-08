package lotus.pad;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.regex.Pattern;
import lotus.api.Align;
import lotus.api.Anchor;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Ghost;
import lotus.api.Highlighter;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Keystroke;
import lotus.api.Modifier;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.Squiggle;
import lotus.api.Style;
import lotus.api.Syntax;
import lotus.api.TextRange;
import lotus.api.Tint;
import lotus.git.Git;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Motion;
import lotus.kit.SymbolIcons;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.pad.commands.Keymap;
import lotus.pad.files.Archives;
import lotus.pad.files.Disk;
import lotus.pad.lsp.ImportPaths;
import lotus.pad.lsp.JdkSources;
import lotus.pad.lsp.LanguagePort;
import lotus.pad.lsp.Library;
import lotus.pad.lsp.Lsp;
import lotus.pad.lsp.LspPolicy;
import lotus.pad.lsp.ServerConfig;
import lotus.pad.lsp.ServerSources;
import lotus.pad.markdown.Markdown;
import lotus.pad.syntax.Languages;
import lotus.pad.text.Chars;
import lotus.pad.text.SelectedLines;
import lotus.pad.text.Tabstops;

/**
 * Language features in the editor, from language servers: problems, completion as you type, hover
 * cards, go to definition and formatting. The state and its update are pure; the servers are behind
 * {@link LanguagePort}, called in commands.
 */
final class Code {

  private Code() {}

  /** How many completions the list shows. */
  static final int SHOWN = 10;

  /** How wide the card of a chosen completion's documentation is, beside the list. */
  static final float DOC_WIDTH = 340;

  /** How tall that card may grow before it scrolls. */
  static final float DOC_HEIGHT = 240;

  /**
   * The language features' state.
   *
   * @param problems what the servers found, by file
   * @param popup the completion list or hover card shown, if any
   * @param caretAt where the shown editor's caret is drawn, for the completion list
   * @param status each language's server state ({@code "pyright: ready"})
   * @param typed the last edit typed one character: the next caret move may ask for completions
   * @param reveal a place to select once its file is open (go to definition, a problem)
   * @param seq counts the documents' updates sent to the servers, so a late one is dropped
   * @param refs what the list bar shows: a file's commits
   * @param back places visited before, the last one last (Go Back)
   * @param forward places gone back from, the next one last (Go Forward)
   * @param highlights the other uses of the symbol at the caret, when the servers said (document
   *     highlight)
   * @param renaming what the rename bar is renaming, while it is open
   * @param symbols the symbol picker: what it lists and which row is chosen
   * @param links the names the command key is held over: the one shown as a link, the one being
   *     asked about
   * @param palette the command palette: whether it is open and the commands run from it
   * @param servers the language servers Lotuspad installs itself: what is installed, and fetches
   *     under way
   * @param decor the servers' inlay hints and classed names of each open document ({@link Decor})
   * @param tabstops the snippet a completion typed, while Tab walks its places
   */
  record State(
      Map<Path, List<Lsp.Diagnostic>> problems,
      Optional<Popup> popup,
      Optional<Anchor> caretAt,
      Map<String, String> status,
      boolean typed,
      Optional<Lsp.Location> reveal,
      long seq,
      Listing refs,
      List<Lsp.Location> back,
      List<Lsp.Location> forward,
      Optional<Highlights> highlights,
      Optional<Renaming> renaming,
      Symbols.Picker symbols,
      Links links,
      Palette.State palette,
      Optional<InlineEdit.Pending> inline,
      Optional<Predict.Shown> predict,
      Servers.State servers,
      Decor.State decor,
      Optional<Tabstops> tabstops) {

    State {
      Objects.requireNonNull(links, "links");
      problems = Map.copyOf(problems);
      Objects.requireNonNull(popup, "popup");
      Objects.requireNonNull(caretAt, "caretAt");
      status = Map.copyOf(status);
      Objects.requireNonNull(reveal, "reveal");
      Objects.requireNonNull(refs, "refs");
      back = List.copyOf(back);
      forward = List.copyOf(forward);
      Objects.requireNonNull(renaming, "renaming");
      Objects.requireNonNull(symbols, "symbols");
      Objects.requireNonNull(palette, "palette");
      Objects.requireNonNull(inline, "inline");
      Objects.requireNonNull(predict, "predict");
      Objects.requireNonNull(servers, "servers");
      Objects.requireNonNull(decor, "decor");
      Objects.requireNonNull(tabstops, "tabstops");
    }

    /** With the servers' inlay hints and classed names {@code d}. */
    State decor(Decor.State d) {
      return new State(
          problems,
          popup,
          caretAt,
          status,
          typed,
          reveal,
          seq,
          refs,
          back,
          forward,
          highlights,
          renaming,
          symbols,
          links,
          palette,
          inline,
          predict,
          servers,
          d,
          tabstops);
    }

    /** With the language servers' installs {@code s}. */
    State servers(Servers.State s) {
      return new State(
          problems,
          popup,
          caretAt,
          status,
          typed,
          reveal,
          seq,
          refs,
          back,
          forward,
          highlights,
          renaming,
          symbols,
          links,
          palette,
          inline,
          predict,
          s,
          decor,
          tabstops);
    }

    /** With the predicted rest of the line {@code p}, or none. */
    State predict(Optional<Predict.Shown> p) {
      return new State(
          problems,
          popup,
          caretAt,
          status,
          typed,
          reveal,
          seq,
          refs,
          back,
          forward,
          highlights,
          renaming,
          symbols,
          links,
          palette,
          inline,
          p,
          servers,
          decor,
          tabstops);
    }

    /** With the inline assist {@code i} under way, or none. */
    State inline(Optional<InlineEdit.Pending> i) {
      return new State(
          problems,
          popup,
          caretAt,
          status,
          typed,
          reveal,
          seq,
          refs,
          back,
          forward,
          highlights,
          renaming,
          symbols,
          links,
          palette,
          i,
          predict,
          servers,
          decor,
          tabstops);
    }

    static final State EMPTY =
        new State(
            Map.of(),
            Optional.empty(),
            Optional.empty(),
            Map.of(),
            false,
            Optional.empty(),
            0,
            Nothing.NONE,
            List.of(),
            List.of(),
            Optional.empty(),
            Optional.empty(),
            Symbols.Picker.IDLE,
            Links.NONE,
            Palette.State.CLOSED,
            Optional.empty(),
            Optional.empty(),
            Servers.State.EMPTY,
            Decor.State.EMPTY,
            Optional.empty());

    State refs(Listing r) {
      return new State(
          problems,
          popup,
          caretAt,
          status,
          typed,
          reveal,
          seq,
          r,
          back,
          forward,
          highlights,
          renaming,
          symbols,
          links,
          palette,
          inline,
          predict,
          servers,
          decor,
          tabstops);
    }

    State history(List<Lsp.Location> b, List<Lsp.Location> f) {
      return new State(
          problems,
          popup,
          caretAt,
          status,
          typed,
          reveal,
          seq,
          refs,
          b,
          f,
          highlights,
          renaming,
          symbols,
          links,
          palette,
          inline,
          predict,
          servers,
          decor,
          tabstops);
    }

    State seq(long s) {
      return new State(
          problems,
          popup,
          caretAt,
          status,
          typed,
          reveal,
          s,
          refs,
          back,
          forward,
          highlights,
          renaming,
          symbols,
          links,
          palette,
          inline,
          predict,
          servers,
          decor,
          tabstops);
    }

    /** The snippet being filled in, if one is. */
    State tabstops(Optional<Tabstops> t) {
      return new State(
          problems,
          popup,
          caretAt,
          status,
          typed,
          reveal,
          seq,
          refs,
          back,
          forward,
          highlights,
          renaming,
          symbols,
          links,
          palette,
          inline,
          predict,
          servers,
          decor,
          t);
    }

    State popup(Optional<Popup> p) {
      return new State(
          problems,
          p,
          caretAt,
          status,
          typed,
          reveal,
          seq,
          refs,
          back,
          forward,
          highlights,
          renaming,
          symbols,
          links,
          palette,
          inline,
          predict,
          servers,
          decor,
          tabstops);
    }

    State caretAt(Anchor a) {
      return new State(
          problems,
          popup,
          Optional.of(a),
          status,
          typed,
          reveal,
          seq,
          refs,
          back,
          forward,
          highlights,
          renaming,
          symbols,
          links,
          palette,
          inline,
          predict,
          servers,
          decor,
          tabstops);
    }

    State typed(boolean t) {
      return new State(
          problems,
          popup,
          caretAt,
          status,
          t,
          reveal,
          seq,
          refs,
          back,
          forward,
          highlights,
          renaming,
          symbols,
          links,
          palette,
          inline,
          predict,
          servers,
          decor,
          tabstops);
    }

    State highlights(Optional<Highlights> h) {
      return new State(
          problems, popup, caretAt, status, typed, reveal, seq, refs, back, forward, h, renaming,
          symbols, links, palette, inline, predict, servers, decor, tabstops);
    }

    State symbols(Symbols.Picker p) {
      return new State(
          problems,
          popup,
          caretAt,
          status,
          typed,
          reveal,
          seq,
          refs,
          back,
          forward,
          highlights,
          renaming,
          p,
          links,
          palette,
          inline,
          predict,
          servers,
          decor,
          tabstops);
    }

    State palette(Palette.State p) {
      return new State(
          problems,
          popup,
          caretAt,
          status,
          typed,
          reveal,
          seq,
          refs,
          back,
          forward,
          highlights,
          renaming,
          symbols,
          links,
          p,
          inline,
          predict,
          servers,
          decor,
          tabstops);
    }

    State renaming(Optional<Renaming> r) {
      return new State(
          problems,
          popup,
          caretAt,
          status,
          typed,
          reveal,
          seq,
          refs,
          back,
          forward,
          highlights,
          r,
          symbols,
          links,
          palette,
          inline,
          predict,
          servers,
          decor,
          tabstops);
    }

    State reveal(Optional<Lsp.Location> r) {
      return new State(
          problems,
          popup,
          caretAt,
          status,
          typed,
          r,
          seq,
          refs,
          back,
          forward,
          highlights,
          renaming,
          symbols,
          links,
          palette,
          inline,
          predict,
          servers,
          decor,
          tabstops);
    }

    State problems(Path file, List<Lsp.Diagnostic> found) {
      var map = new HashMap<>(problems);
      if (found.isEmpty()) {
        map.remove(file);
      } else {
        map.put(file, found);
      }
      return new State(
          map,
          popup,
          caretAt,
          status,
          typed,
          reveal,
          seq,
          refs,
          back,
          forward,
          highlights,
          renaming,
          symbols,
          links,
          palette,
          inline,
          predict,
          servers,
          decor,
          tabstops);
    }

    State statuses(Map<String, String> all) {
      return new State(
          problems,
          popup,
          caretAt,
          all,
          typed,
          reveal,
          seq,
          refs,
          back,
          forward,
          highlights,
          renaming,
          symbols,
          links,
          palette,
          inline,
          predict,
          servers,
          decor,
          tabstops);
    }

    /** With no problems listed: the servers that found them are gone. */
    State problemsCleared() {
      return new State(
          Map.of(),
          popup,
          caretAt,
          status,
          typed,
          reveal,
          seq,
          refs,
          back,
          forward,
          highlights,
          renaming,
          symbols,
          links,
          palette,
          inline,
          predict,
          servers,
          decor,
          tabstops);
    }

    State status(String language, String text) {
      var map = new HashMap<>(status);
      map.put(language, text);
      return new State(
          problems,
          popup,
          caretAt,
          map,
          typed,
          reveal,
          seq,
          refs,
          back,
          forward,
          highlights,
          renaming,
          symbols,
          links,
          palette,
          inline,
          predict,
          servers,
          decor,
          tabstops);
    }

    State links(Links l) {
      return new State(
          problems,
          popup,
          caretAt,
          status,
          typed,
          reveal,
          seq,
          refs,
          back,
          forward,
          highlights,
          renaming,
          symbols,
          l,
          palette,
          inline,
          predict,
          servers,
          decor,
          tabstops);
    }

    /** The name shown as a link: one a server has said has a definition. */
    Optional<Link> link() {
      return links.shown();
    }

    /** The problems of {@code file}, worst first, then in order. */
    List<Lsp.Diagnostic> of(Optional<Path> file) {
      return file.map(f -> problems.getOrDefault(f, List.of())).orElse(List.of());
    }
  }

  /**
   * A name shown as a link: the pointer is over it with the command key held, in a document a
   * server serves.
   *
   * @param doc the document's id
   * @param range the name
   */
  record Link(int doc, TextRange range) {}

  /**
   * What holding the command key over names has found. A name is a link only once the server has
   * said it has a definition: {@code asking} is the name whose answer is awaited, {@code known}
   * what servers said already.
   *
   * @param shown the name shown as a link, if the server said it has a definition
   * @param asking the name the pointer is on while its answer is awaited
   * @param known the answers for the document's current text
   */
  record Links(Optional<Link> shown, Optional<Link> asking, Answers known) {
    static final Links NONE = new Links(Optional.empty(), Optional.empty(), Answers.NONE);

    Links {
      Objects.requireNonNull(shown, "shown");
      Objects.requireNonNull(asking, "asking");
      Objects.requireNonNull(known, "known");
    }

    /** These links with the answers {@code a}. */
    Links known(Answers a) {
      return new Links(shown, asking, a);
    }
  }

  /**
   * What a server said of one version of one document: for the start of each name whether it has a
   * definition, and the hover text of each word the pointer rested on (empty when the server had
   * nothing), so moving back onto a word shows its card at once. The version is the text's
   * identity, so any edit forgets them. Each holds at most {@link #LIMIT}.
   *
   * @param doc the document's id
   * @param text the text the answers are about
   * @param found for each name's start, whether a definition was found
   * @param hovers for each hovered span, what the server's hover said
   */
  record Answers(int doc, Rope text, Map<Integer, Boolean> found, Map<TextRange, String> hovers) {
    static final int LIMIT = 256;
    static final Answers NONE = new Answers(-1, Rope.empty(), Map.of(), Map.of());

    Answers {
      found = Map.copyOf(found);
      hovers = Map.copyOf(hovers);
    }

    private boolean about(Pad.Doc d) {
      return doc == d.id() && text == d.text();
    }

    /**
     * What was said of the name starting at {@code start} in {@code d}'s current text, if anything.
     */
    Optional<Boolean> of(Pad.Doc d, int start) {
      return about(d) ? Optional.ofNullable(found.get(start)) : Optional.empty();
    }

    /**
     * What the hover said of {@code span} in {@code d}'s current text (empty text: nothing to
     * show), if it was asked.
     */
    Optional<String> hover(Pad.Doc d, TextRange span) {
      return about(d) ? Optional.ofNullable(hovers.get(span)) : Optional.empty();
    }

    /**
     * These answers with {@code has} for the name at {@code start} of {@code d}, dropping all if
     * the text is another.
     */
    Answers with(Pad.Doc d, int start, boolean has) {
      var map =
          new HashMap<Integer, Boolean>(
              about(d) && found.size() < LIMIT ? found : Map.<Integer, Boolean>of());
      map.put(start, has);
      return new Answers(d.id(), d.text(), map, about(d) ? hovers : Map.of());
    }

    /**
     * These answers with the hover text {@code said} for {@code span} of {@code d}, dropping all if
     * the text is another.
     */
    Answers withHover(Pad.Doc d, TextRange span, String said) {
      var map =
          new HashMap<TextRange, String>(
              about(d) && hovers.size() < LIMIT ? hovers : Map.<TextRange, String>of());
      map.put(span, said);
      return new Answers(d.id(), d.text(), about(d) ? found : Map.of(), map);
    }
  }

  /**
   * How long the pointer rests on a name, key held, before the server is asked whether it has a
   * definition.
   */
  static final Duration LINK_REST = Duration.ofMillis(120);

  /**
   * {@link #LINK_REST} passed on {@code link} of the document with {@code text}: ask, if the
   * pointer is still on it.
   */
  record LinkDue(Link link, Rope text) implements Msg {}

  /**
   * The server answered whether {@code link} of the document with {@code text} has a definition; a
   * failure is no answer.
   */
  record LinkProbed(Link link, Rope text, Result<Boolean> defined) implements Msg {}

  /** What the list bar ({@link Pad.Panel#REFERENCES}) shows: a file's history. */
  sealed interface Listing permits Nothing, Commits {}

  /** The bar shows nothing. */
  record Nothing() implements Listing {
    static final Nothing NONE = new Nothing();
  }

  /**
   * The commits that changed a file, newest first: View File History.
   *
   * @param root the repository's top folder, as the git port knows it
   * @param file the file
   * @param path the file's path in the repository, with {@code /}
   * @param commits the commits
   */
  record Commits(Path root, Path file, String path, List<Git.Commit> commits) implements Listing {
    Commits {
      Objects.requireNonNull(root, "root");
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(path, "path");
      commits = List.copyOf(commits);
    }
  }

  /**
   * The other uses of the symbol at the caret, in the document they were asked in.
   *
   * @param doc the document's id
   * @param ranges where they are
   */
  record Highlights(int doc, List<TextRange> ranges) {
    Highlights {
      ranges = List.copyOf(ranges);
    }
  }

  /** How many places Go Back remembers. */
  static final int HISTORY = 50;

  /** What floats over the editor. */
  sealed interface Popup permits Completions, Hover, Signature, Actions {}

  /**
   * The completion list.
   *
   * @param doc the document it completes
   * @param from where the word being completed starts
   * @param all what the server offered for it
   * @param selected the chosen row of the filtered list
   * @param at where the caret was drawn when it opened
   */
  record Completions(int doc, int from, List<Lsp.Completion> all, int selected, Anchor at)
      implements Popup {
    Completions {
      all = List.copyOf(all);
    }

    /** What matches the word typed so far in {@code text}, with the caret at {@code caret}. */
    List<Lsp.Completion> shown(CharSequence text, int caret) {
      var typed = caret >= from && caret <= text.length() ? Chars.substring(text, from, caret) : "";
      return Lsp.filter(all, typed, 200);
    }

    /** The row chosen among those {@link #shown}, if any is. */
    Optional<Lsp.Completion> chosen(CharSequence text, int caret) {
      var shown = shown(text, caret);
      return selected >= 0 && selected < shown.size()
          ? Optional.of(shown.get(selected))
          : Optional.empty();
    }

    /**
     * This list with item {@code ref} as the server filled it in; the same list when it holds no
     * such item.
     */
    Completions resolved(long ref, Lsp.Completion item) {
      var out = new ArrayList<Lsp.Completion>(all.size());
      boolean found = false;
      for (var c : all) {
        found |= c.ref() == ref;
        out.add(c.ref() == ref ? item : c);
      }
      return found ? new Completions(doc, from, out, selected, at) : this;
    }
  }

  /**
   * A hover card: what the thing under the pointer is, and problems there. It stays while the
   * pointer is over {@code over} (the word or problem it was opened for) or over the card, and
   * closes {@link #HOVER_GRACE} after the pointer has left both.
   *
   * @param doc the document it was opened in: it closes when another is shown
   * @param text the server's Markdown, once it arrived
   * @param at where the pointer rested: the card opens beside that line
   * @param over the text indices it is for, both ends included
   * @param ready the server answered (or there was no need to ask): until then nothing is drawn
   * @param away the pointer is on neither the word nor the card, and {@link HoverGrace} number
   *     {@code leaves} closes the card unless it comes back
   * @param leaves how many times the pointer has left, so a timer from an earlier time does nothing
   * @param name the word is a name (not a keyword, string, comment or literal) in a document a
   *     server serves: it is tinted from the moment the pointer rests on it, before the server
   *     answers
   */
  record Hover(
      int doc,
      String text,
      List<Lsp.Diagnostic> problems,
      Anchor at,
      TextRange over,
      boolean ready,
      boolean away,
      int leaves,
      boolean name)
      implements Popup {
    Hover {
      problems = List.copyOf(problems);
    }

    /**
     * Whether the pointer at text index {@code index} of document {@code in} is on what this card
     * is for.
     */
    boolean covers(int in, int index) {
      return in == doc && index >= over.start() && index <= over.end();
    }

    Hover withAnswer(String said) {
      return new Hover(doc, said, problems, at, over, true, away, leaves, name);
    }

    /** There is something to draw as a card: text from the server, or problems. */
    boolean visible() {
      return ready && (!text.isEmpty() || !problems.isEmpty());
    }

    /** The span to tint: the name under the pointer, from its rest until the pointer leaves it. */
    Optional<TextRange> tinted() {
      return name && !away ? Optional.of(over) : Optional.empty();
    }

    /** The pointer left the word and the card. */
    Hover leaving() {
      return new Hover(doc, text, problems, at, over, ready, true, leaves + 1, name);
    }

    /** The pointer is back on the word or the card. */
    Hover staying() {
      return new Hover(doc, text, problems, at, over, ready, false, leaves, name);
    }
  }

  /** How long the pointer may be off both the word and its hover card before the card closes. */
  static final Duration HOVER_GRACE = Duration.ofMillis(300);

  /** The card's width, at most. */
  private static final float CARD_WIDTH = 520;

  /** The card's height, at most: a taller one scrolls. */
  private static final float CARD_HEIGHT = 360;

  /**
   * The signature of the call the caret is in, a card above the caret.
   *
   * @param sig the active signature the server gave
   * @param line the caret's line when it was asked: the card closes when the caret leaves it
   * @param at where the caret was drawn
   */
  record Signature(Lsp.Signature sig, int line, Anchor at) implements Popup {}

  /** Messages of the language features. */
  sealed interface Msg extends Pad.Msg
      permits Event,
          EventsEnded,
          Synced,
          CaretAt,
          Complete,
          Completed,
          Resolved,
          Imports,
          NextStop,
          PreviousStop,
          Move,
          Accept,
          AcceptAt,
          Dismiss,
          Hovered,
          HoverMoved,
          CardOver,
          HoverGrace,
          OpenLink,
          LibraryLinkOpened,
          HoverShown,
          Define,
          Defined,
          Declare,
          Declared,
          Implement,
          Implemented,
          TypeDefine,
          TypeDefined,
          AskSignature,
          Signed,
          Format,
          FormatSelection,
          Formatted,
          ShowProblems,
          GoTo,
          FindReferences,
          ShowUsages,
          ShowCalls,
          Back,
          Forward,
          HighlightDue,
          Highlighted,
          RenameSymbol,
          RenamePrepared,
          RenameText,
          RenameConfirm,
          QuickFix,
          ActionsFound,
          ActionMove,
          ActionPick,
          ActionPickAt,
          ActionResolved,
          Edited,
          EditWritten,
          Commanded,
          CancelAsk,
          LinkOver,
          CommandClicked,
          ClickDefined,
          ImportFollowed,
          LinkDue,
          LinkProbed,
          InstallServer,
          Recheck,
          RestartServers,
          Restarted,
          EditServerSettings,
          ServerSettingsReady,
          JdkFound,
          RevealPackage,
          PackageFound,
          OpenJdkFile,
          EntryKept,
          JdkFileOpened {}

  /**
   * The JDK the Java server compiles the project against, asked of it: its sources, when it has
   * them.
   */
  record JdkFound(Result<Optional<JdkSources.Root>> root) implements Msg {}

  /**
   * Show the package {@code name} in the folder panel: its folder in the project, else in the JDK's
   * sources.
   */
  record RevealPackage(String name) implements Msg {}

  /** The folder of the package {@code name} in the JDK's sources, looked for. */
  record PackageFound(String name, Result<Optional<Path>> folder) implements Msg {}

  /** Open the file {@code entry} of the JDK's sources: its type, as the Java server shows it. */
  record OpenJdkFile(Path entry, boolean keep) implements Msg {}

  /** A read-only copy of {@code entry} of a library's archive was kept, or could not be. */
  record EntryKept(Path entry, boolean keep, Result<Path> copy) implements Msg {}

  /** The source of the type of {@code entry}, as the Java server gave it. */
  record JdkFileOpened(Path entry, boolean keep, Result<Optional<Path>> source) implements Msg {}

  /** Install the missing server for {@code language} with {@code line}, in a terminal tab. */
  record InstallServer(String language, String line) implements Msg {}

  /**
   * A command ended well (an install, say): open the documents of languages that had no server
   * where one is found now.
   */
  record Recheck() implements Msg {}

  /**
   * Stop the language servers and start them again, with their settings read anew (the palette).
   */
  record RestartServers() implements Msg {}

  /** The servers stopped for a restart, or failed to. */
  record Restarted(Result<Boolean> result) implements Msg {}

  /**
   * Open the project's {@code .lotuspad/servers.json}, writing a template first when there is none.
   */
  record EditServerSettings() implements Msg {}

  /** The project's server settings file is there to open, or could not be made. */
  record ServerSettingsReady(Result<Path> file) implements Msg {}

  /**
   * What a new {@code servers.json} holds: an example, inert until the user writes their own
   * entries.
   */
  static final String SERVER_SETTINGS_TEMPLATE =
      """
      {
        "languageServers": {
        }
      }
      """;

  /**
   * After a save of {@code file}: when it is a {@code servers.json} in a {@code .lotuspad} folder,
   * the servers start again with it.
   */
  static Next<Pad.Model, Pad.Msg> saved(Next<Pad.Model, Pad.Msg> next, Path file, Pad.Env env) {
    var parent = file.toAbsolutePath().normalize().getParent();
    if (!file.getFileName().toString().equals(ServerConfig.FILE)
        || parent == null
        || parent.getFileName() == null
        || !parent.getFileName().toString().equals(".lotuspad")) {
      return next;
    }
    var restarted = update(next.state(), new RestartServers(), env);
    return Next.of(restarted.state(), next.cmd().combine(restarted.cmd()));
  }

  /** How long the caret rests before the servers are asked for the other uses of what it is on. */
  static final Duration HIGHLIGHT_REST = Duration.ofMillis(150);

  /** A server reported something on its own. */
  record Event(Lsp.Event event) implements Msg {}

  /** The servers' event stream ended (it only does when it fails). */
  record EventsEnded(Result<Void> end) implements Msg {}

  /** A document went to the servers, or not. */
  record Synced(Result<Boolean> result) implements Msg {}

  /** Where the shown editor's caret is drawn. */
  record CaretAt(Anchor at) implements Msg {}

  /** Ask for completions at the caret (Control-Space). */
  record Complete() implements Msg {}

  /** Completions arrived for document {@code doc}, word starting at {@code from}. */
  record Completed(int doc, int from, Result<List<Lsp.Completion>> items) implements Msg {}

  /** The server filled in completion {@code ref} of the list shown in document {@code doc}. */
  record Resolved(int doc, long ref, Result<Lsp.Completion> item) implements Msg {}

  /**
   * The server filled in a completion accepted in document {@code doc} before it said what goes
   * with it: its edits before {@code start}, where the word began, are made if the text up to there
   * is still as {@code accepted} has it. The caret goes after the word ({@code caret}, moved by
   * them) while nothing was typed since; else it stays where the typing left it, moved by them.
   */
  record Imports(int doc, int start, int caret, Rope accepted, Result<Lsp.Completion> item)
      implements Msg {}

  /**
   * Go to the next place of the snippet being filled in (Tab); past the final one, the snippet is
   * done.
   */
  record NextStop() implements Msg {}

  /** Go back to the place before (Shift-Tab). */
  record PreviousStop() implements Msg {}

  /** Move the completion list's choice by {@code delta}. */
  record Move(int delta) implements Msg {}

  /** Type the chosen completion. */
  record Accept() implements Msg {}

  /** Type completion {@code index} of the list (a click). */
  record AcceptAt(int index) implements Msg {}

  /** Close the completion list or hover card. */
  record Dismiss() implements Msg {}

  /**
   * The pointer rests on text index {@code index}, or the hover ended: {@code index} is {@link
   * lotus.api.Node.Editor.Assist#HOVER_LEFT} when the pointer went off the text (and not onto the
   * card), {@link lotus.api.Node.Editor.Assist#HOVER_ENDED} when a press or the wheel ended it.
   */
  record Hovered(int index, Anchor at) implements Msg {}

  /** With a hover open, the pointer moved along the text to index {@code index}. */
  record HoverMoved(int index, Anchor at) implements Msg {}

  /** The pointer came onto the hover card ({@code true}) or left it. */
  record CardOver(boolean over) implements Msg {}

  /**
   * {@link #HOVER_GRACE} after the pointer's {@code leaves}th leaving of document {@code doc}'s
   * hover card: close it if it is still away.
   */
  record HoverGrace(int doc, int leaves) implements Msg {}

  /** A documentation link was clicked. File and library source links open in the editor. */
  record OpenLink(String target) implements Msg {}

  /** The source for a library link selected in document {@code doc}. */
  record LibraryLinkOpened(int doc, Lsp.Span span, Result<Path> source) implements Msg {}

  /** The server's hover text arrived. */
  record HoverShown(
      int doc, Rope version, TextRange span, int index, Anchor at, Result<Optional<String>> text)
      implements Msg {}

  /**
   * With the command key held, the pointer is over character {@code index} of the text, or no
   * longer over a character ({@link lotus.api.Node.Editor.Links#LINK_OFF}).
   */
  record LinkOver(int index, Anchor at) implements Msg {}

  /**
   * A command-click on character {@code index}: the caret is already there, and Go to Definition
   * follows if it is a name.
   */
  record CommandClicked(int index, Anchor at) implements Msg {}

  /**
   * A place a command-click's definition request gave, and whether it is in the file clicked in
   * (the same file however its path is written: the server may name it through a link).
   */
  record Placed(Lsp.Location place, boolean here) {
    Placed {
      Objects.requireNonNull(place, "place");
    }
  }

  /** The definition of what was command-clicked at {@code at} came back: see {@link #click}. */
  record ClickDefined(Lsp.Pos at, String symbol, Result<List<Placed>> places) implements Msg {}

  /**
   * Where a command-clicked import path at {@code at} leads: its definitions, else the address the
   * server links the path to.
   */
  record Followed(List<Placed> places, Optional<String> link, Optional<Path> missing) {
    Followed {
      places = List.copyOf(places);
      Objects.requireNonNull(link, "link");
      Objects.requireNonNull(missing, "missing");
    }
  }

  /** A command-clicked import path's {@link Followed} came back. */
  record ImportFollowed(Lsp.Pos at, String symbol, Result<Followed> found) implements Msg {}

  /** What a command-click does, once the server said where the name is defined. */
  sealed interface Click permits Jump, Choose, Uses {}

  /** One definition elsewhere: go there. */
  record Jump(Lsp.Location to) implements Click {}

  /**
   * Several definitions (overloads, a declaration and its implementations): list them to choose
   * from.
   */
  record Choose(List<Lsp.Location> places) implements Click {
    Choose {
      places = List.copyOf(places);
    }
  }

  /**
   * The click was on the definition itself: what is there to go to is its uses, as Find All
   * References lists them.
   */
  record Uses() implements Click {}

  /**
   * What a command-click at {@code at} does given {@code placed}, as VS Code does: on a definition
   * itself (a place in this file whose span holds the click) its references; one place elsewhere, a
   * jump; several, a list. The same place given twice counts once. Nothing for no place. Pure.
   */
  static Optional<Click> click(Lsp.Pos at, List<Placed> placed) {
    var places = new ArrayList<Lsp.Location>();
    for (var p : placed) {
      if (p.here()
          && p.place().span().start().compareTo(at) <= 0
          && at.compareTo(p.place().span().end()) <= 0) {
        return Optional.of(new Uses());
      }
      if (!places.contains(p.place())) {
        places.add(p.place());
      }
    }
    return switch (places.size()) {
      case 0 -> Optional.empty();
      case 1 -> Optional.of(new Jump(places.getFirst()));
      default -> Optional.of(new Choose(places));
    };
  }

  /** Go to where the thing at the caret is defined (F12). */
  record Define() implements Msg {}

  /** Where it is defined. */
  record Defined(Result<List<Lsp.Location>> places) implements Msg {}

  /** Go to where the thing at the caret is declared. */
  record Declare() implements Msg {}

  /** Where it is declared. */
  record Declared(Result<List<Lsp.Location>> places) implements Msg {}

  /** Go to where the thing at the caret is implemented (Command-F12). */
  record Implement() implements Msg {}

  /** Where it is implemented. */
  record Implemented(Result<List<Lsp.Location>> places) implements Msg {}

  /** Go to the definition of the thing at the caret's type (Option-F12). */
  record TypeDefine() implements Msg {}

  /** Where its type is defined. */
  record TypeDefined(Result<List<Lsp.Location>> places) implements Msg {}

  /**
   * The caret came to index {@code caret} of document {@code doc} {@link #HIGHLIGHT_REST} ago: if
   * it is still there, ask for the other uses of what it is on.
   */
  record HighlightDue(int doc, int caret) implements Msg {}

  /**
   * The other uses of the symbol at the caret came back, for document {@code doc} as it was asked:
   * text and caret.
   */
  record Highlighted(int doc, Rope text, int caret, Result<List<Lsp.Span>> spans) implements Msg {}

  /** Show the signature of the call the caret is in (Shift-Command-Space). */
  record AskSignature() implements Msg {}

  /**
   * The signature for document {@code doc} as it was when asked: text and caret. {@code byHand}
   * when the user asked with the key: only then is a failure said, not after every bracket typed.
   */
  record Signed(int doc, Rope text, int caret, boolean byHand, Result<Optional<Lsp.Signature>> sig)
      implements Msg {}

  /** Format the file (Shift-Option-F). */
  record Format() implements Msg {}

  /** Format the lines the selection touches. */
  record FormatSelection() implements Msg {}

  /** The formatting edits for document {@code doc}, computed for {@code before}. */
  record Formatted(int doc, Rope before, Result<List<Lsp.Edit>> edits) implements Msg {}

  /** Show the problems list. */
  record ShowProblems() implements Msg {}

  /** Show {@code file} with {@code span} selected. */
  record GoTo(Path file, Lsp.Span span) implements Msg {}

  /** List every place the thing at the caret is used (Shift-F12). */
  record FindReferences() implements Msg {}

  /**
   * Show the uses of the symbol at the caret in a popup there, grouped by file; its header opens
   * them as a results tab ({@link References.Where#USAGES}).
   */
  record ShowUsages() implements Msg {}

  /**
   * List the functions that call the thing at the caret ({@code incoming}), or that it calls
   * (Option-Shift-H).
   */
  record ShowCalls(boolean incoming) implements Msg {}

  /** Go back to the place before the last jump (Control-minus). */
  record Back() implements Msg {}

  /** Go forward again (Control-Shift-minus). */
  record Forward() implements Msg {}

  // ---- rename and code actions: state and messages ---------------------------------------------

  /**
   * What the rename bar renames: the place it was opened at, in the document as it was then (the
   * bar's answer is dropped when the text has changed since), and the name the place had.
   */
  record Renaming(int doc, Rope text, Lsp.Pos at, String name) {}

  /**
   * The code action list, a popup at the caret.
   *
   * @param doc the document it was asked for
   * @param asked the text of every open file when it was asked: an edit that comes of it applies
   *     only to files still as they were
   * @param all what the server offered, quick fixes first
   * @param selected the chosen row
   * @param at where the caret was drawn when it opened
   */
  record Actions(int doc, Map<Path, String> asked, List<Lsp.Action> all, int selected, Anchor at)
      implements Popup {
    Actions {
      asked = Map.copyOf(asked);
      all = List.copyOf(all);
    }
  }

  /**
   * A command to send to the server of {@code file}, once the edit of the action has been applied.
   *
   * @param touched the open files the server must have the text of before it gets the command
   */
  record Run(Path file, Lsp.Action action, List<Path> touched) {
    Run {
      touched = List.copyOf(touched);
    }
  }

  /** What changing files on disk did. */
  record Disked(int places, int files, List<String> failed) {
    Disked {
      failed = List.copyOf(failed);
    }
  }

  /** Rename the symbol at the caret (Shift-F6): ask where its name is, then show the rename bar. */
  record RenameSymbol() implements Msg {}

  /**
   * The server's answer about renaming at the caret of document {@code doc}, asked for {@code
   * text}.
   */
  record RenamePrepared(int doc, Rope text, int caret, Result<Lsp.Preparation> answer)
      implements Msg {}

  /** The rename bar's text changed. */
  record RenameText(String text) implements Msg {}

  /** Rename with the bar's name (Enter). */
  record RenameConfirm() implements Msg {}

  /** Ask for the code actions at the caret or over the selection (Option-Enter). */
  record QuickFix() implements Msg {}

  /**
   * The actions for document {@code doc} as it was asked: text and caret; {@code asked} is every
   * open file's text.
   */
  record ActionsFound(
      int doc, Rope text, int caret, Map<Path, String> asked, Result<List<Lsp.Action>> actions)
      implements Msg {}

  /** Move the code action list's choice by {@code delta}. */
  record ActionMove(int delta) implements Msg {}

  /** Run the chosen code action. */
  record ActionPick() implements Msg {}

  /** Run code action {@code index} of the list (a click). */
  record ActionPickAt(int index) implements Msg {}

  /** An action came back with what the listing left out. */
  record ActionResolved(Path file, Map<Path, String> asked, Result<Lsp.Action> action)
      implements Msg {}

  /**
   * An edit from a server arrived, for {@code what} (a rename, an action's title). {@code asked} is
   * every open file's text when the request was made: the edit applies only if the files it touches
   * are still as they were.
   */
  record Edited(
      String what, Map<Path, String> asked, Result<Lsp.WorkspaceEdit> edit, Optional<Run> then)
      implements Msg {}

  /**
   * The files that are not open were changed on disk (or not); {@code places} and {@code files} so
   * far.
   */
  record EditWritten(String what, int places, int files, Result<Disked> disk, Optional<Run> then)
      implements Msg {}

  /** The server ran a command (or failed to). */
  record Commanded(String title, Result<Boolean> result) implements Msg {}

  /** Escape while a question the user asked for waits: cancel it (see {@link LspPolicy}). */
  record CancelAsk() implements Msg {}

  // ---- update ------------------------------------------------------------------------------

  /** Where the shown document's caret is, as the servers count. */
  private static Lsp.Pos caret(Pad.Doc d) {
    return Lsp.pos(d.text(), d.caret().index());
  }

  /** The name of the symbol the caret is in or at the end of, or {@code ""}. */
  private static String symbolAt(Pad.Doc d) {
    int caret = Math.clamp(d.caret().index(), 0, d.text().length());
    return Chars.substring(d.text(), Lsp.wordStart(d.text(), caret), Lsp.wordEnd(d.text(), caret));
  }

  /**
   * {@code what}, then {@code preposition} and {@code symbol} when there is one: {@code Incoming
   * calls to greet}.
   */
  static String titled(String what, String preposition, String symbol) {
    return symbol.isEmpty() ? what : what + " " + preposition + " " + symbol;
  }

  static boolean served(Pad.Doc d, Pad.Env env) {
    return d.path().flatMap(env.languages()::language).isPresent();
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var c = m.code();
    var port = env.languages();
    return switch (msg) {
      case Event(Lsp.Diagnostics(var file, var found)) ->
          Problems.follow(m.code(c.problems(file, found)));
      case Event(Lsp.Status(var language, var text)) -> {
        var next = m.code(c.status(language, text));
        if (language.equals("java")
            && Lsp.Status.stateOf(text) == Lsp.ServerState.READY
            && c.servers().jdk() instanceof JdkSources.Known.Unknown) {
          var root = m.root();
          Cmd<Pad.Msg> cmd = Cmd.perform(() -> findJdk(port, root), JdkFound::new);
          for (var project : PadView.folders(m)) {
            cmd = cmd.combine(Tree.libraries(project, port));
          }
          yield Next.of(
              next.code(next.code().servers(c.servers().jdk(new JdkSources.Known.Asking()))), cmd);
        }
        if (text.startsWith("No ")) { // a server is missing: say how to get one, once
          yield Toasts.show(
              next,
              Kit.Tone.INFO,
              "No language server for " + language,
              text.substring(text.indexOf('(') + 1).replace(")", ""));
        }
        yield text.contains("failed")
            ? Toasts.show(next, Kit.Tone.ERROR, "Language server failed", text)
            : Next.of(next);
      }
      case Event(Lsp.Notice(var title, var text)) -> Toasts.show(m, Kit.Tone.WARNING, title, text);
      case Event(Lsp.Untrusted(var question)) -> Trusting.ask(m, question);
      case Event(Lsp.ApplyEdit(var label, var edit, var sent)) -> {
        var asked = snapshot(m); // the texts the server had win: it made its edit for those
        asked.putAll(sent);
        yield applyEdit(m, label, asked, edit, Optional.empty(), env);
      }
      case EventsEnded _, Synced _ -> Next.of(m);
      case InstallServer(var language, var line) -> {
        var kept = m.code(c.status(language, "Installing a " + language + " server…"));
        yield Terminals.update(
            kept,
            new Terminals.Run(
                "Install " + language + " server",
                m.root(),
                Tasks.command(line, System.getenv(), Platform.current())),
            env);
      }
      case Recheck() -> {
        port.rescan();
        var waiting = new HashMap<String, String>();
        c.status()
            .forEach((language, text) -> {
              if (Lsp.Status.stateOf(text) == Lsp.ServerState.MISSING
                  || text.startsWith("Installing ")) {
                waiting.put(language, text); // missing, or being installed
              }
            });
        if (waiting.isEmpty()) {
          yield Next.of(m);
        }
        var unserved = new HashMap<>(byPath(m));
        unserved
            .entrySet()
            .removeIf(e -> port.language(e.getKey()).filter(waiting::containsKey).isEmpty());
        if (unserved.isEmpty()) {
          yield Next.of(m);
        }
        var status = new HashMap<>(c.status());
        status.keySet().removeAll(waiting.keySet());
        var cleared = m.code(c.statuses(status));
        yield sync(Map.of(), unserved, cleared, env);
      }
      case EditServerSettings() -> {
        var file = m.root().resolve(".lotuspad").resolve(ServerConfig.FILE);
        yield Next.of(
            m,
            Cmd.<Path, Pad.Msg>perform(
                () -> {
                  if (!Files.exists(file)) {
                    Files.createDirectories(file.getParent());
                    Files.writeString(file, SERVER_SETTINGS_TEMPLATE);
                  }
                  return file;
                },
                ServerSettingsReady::new));
      }
      case ServerSettingsReady(var file) ->
          file.fold(
              f -> Pad.update(m, new Pad.Open(f, true), env),
              err ->
                  Toasts.show(m, Kit.Tone.ERROR, "Could not make the server settings file", err));
      case JdkFound(var found) ->
          Next.of(
              m.code(
                  c.servers(
                      c.servers()
                          .jdk(
                              found.fold( // a failure asks again at the next ready
                                  r ->
                                      r.<JdkSources.Known>map(JdkSources.Known.Found::new)
                                          .orElse(new JdkSources.Known.None()),
                                  e -> JdkSources.UNKNOWN)))));
      case RevealPackage(var name) -> {
        var mine = JdkSources.projectFolder(m.index(), name);
        if (mine.isPresent()) {
          yield Pad.update(m, new Menus.RevealInPanel(mine.get(), true), env);
        }
        var jdk = c.servers().jdk().found();
        if (jdk.isEmpty()) {
          yield Toasts.show(
              m,
              Kit.Tone.INFO,
              "No folder for " + name,
              "The JDK's sources show under External Libraries once the Java server is ready.");
        }
        yield Next.of(
            m,
            Cmd.perform(() -> JdkSources.folder(jdk.get(), name), r -> new PackageFound(name, r)));
      }
      case PackageFound(var name, var folder) ->
          folder.fold(
              f ->
                  f.map(p -> Pad.update(m, new Menus.RevealInPanel(p, true), env))
                      .orElseGet(() ->
                          Toasts.show(
                              m,
                              Kit.Tone.INFO,
                              "No folder for " + name,
                              "Neither the project nor the JDK's sources hold the package "
                                  + name
                                  + ".")),
              e -> failed(m, "Could not look for " + name, e));
      case OpenJdkFile(var entry, var keep) -> {
        boolean jdk = jdkEntry(m, entry);
        var type = jdk ? JdkSources.type(entry) : Archives.type(entry);
        if (type.isEmpty()) {
          yield jdk ? Next.of(m) : readEntry(m, entry, keep, port);
        }
        var root = m.root();
        yield Next.of(
            m.notice("Opening " + type.get() + "…"),
            Cmd.perform(
                () -> port.typeSource(root, type.get()), r -> new JdkFileOpened(entry, keep, r)));
      }
      case JdkFileOpened(var entry, var keep, var source) ->
          source.fold(
              f ->
                  f.map(file -> Pad.update(m.notice(""), new Pad.Open(file, keep), env))
                      .orElseGet(() ->
                          !jdkEntry(m, entry)
                              ? readEntry(m.notice(""), entry, keep, port)
                              : Toasts.show(
                                  m.notice(""),
                                  Kit.Tone.INFO,
                                  "The Java server does not know "
                                      + JdkSources.type(entry).orElse(entry.toString()),
                                  "Open it again once the server is ready.")),
              e ->
                  !jdkEntry(m, entry)
                      ? readEntry(m.notice(""), entry, keep, port)
                      : failed(m.notice(""), "Could not open " + entry.getFileName(), e));
      case EntryKept(var entry, var keep, var copy) ->
          copy.fold(
              file -> Pad.update(m.notice(""), new Pad.Open(file, keep), env),
              e -> failed(m.notice(""), "Could not open " + entry.getFileName(), e));
      case RestartServers() ->
          port == LanguagePort.NONE
              ? Next.of(m)
              : Next.of(
                  m,
                  Cmd.perform(
                      () -> {
                        port.restart();
                        return true;
                      },
                      Restarted::new));
      case Restarted(var result) ->
          result.fold(
              ok -> {
                var cleared = m.code(c.statuses(Map.of()).problemsCleared());
                var shown =
                    Toasts.show(
                        cleared,
                        Kit.Tone.INFO,
                        "Language servers restarted",
                        "They start again for the open files, with their settings read anew.");
                var synced = sync(Map.of(), byPath(cleared), shown.state(), env);
                return Next.of(synced.state(), shown.cmd().combine(synced.cmd()));
              },
              e -> Toasts.show(m, Kit.Tone.ERROR, "Language servers did not restart", e));
      case CaretAt(var at) -> Next.of(m.code(c.caretAt(at)));
      case Complete() ->
          m.doc().filter(d -> served(d, env)).map(d -> complete(m, d, env)).orElse(Next.of(m));
      case Completed(var doc, var from, var items) -> {
        var d = m.doc().filter(x -> x.id() == doc);
        if (d.isEmpty() || items.fold(List::isEmpty, e -> true)) {
          yield Next.of(m.code(c.popup(Optional.empty())));
        }
        var list =
            new Completions(
                doc,
                from,
                items.fold(x -> x, e -> List.of()),
                0,
                c.caretAt().orElse(new Anchor(0, 0, 0, 0)));
        boolean any = !list.shown(d.get().text(), d.get().caret().index()).isEmpty();
        var shown = m.code(c.popup(any ? Optional.of(list) : Optional.empty()));
        yield Next.of(shown, resolveChosen(shown, env));
      }
      case Resolved(var doc, var ref, var item) -> {
        if (!(c.popup().orElse(null) instanceof Completions list) || list.doc() != doc) {
          yield Next.of(m);
        }
        var settled =
            item.fold(
                x -> x,
                e ->
                    list.all().stream()
                        .filter(x -> x.ref() == ref)
                        .findFirst()
                        .map(x -> Lsp.resolved(x, x))
                        .orElse(null));
        yield settled == null
            ? Next.of(m)
            : Next.of(m.code(c.popup(Optional.of(list.resolved(ref, settled)))));
      }
      case Move(var delta) -> {
        var moved =
            c.popup()
                .filter(p -> p instanceof Completions)
                .map(p -> {
                  var list = (Completions) p;
                  var d = m.doc().orElseThrow();
                  int n = Math.min(SHOWN, list.shown(d.text(), d.caret().index()).size());
                  int next = n == 0 ? 0 : Math.floorMod(list.selected() + delta, n);
                  return m.code(
                      c.popup(
                          Optional.of(
                              new Completions(
                                  list.doc(), list.from(), list.all(), next, list.at()))));
                })
                .orElse(m);
        yield Next.of(moved, resolveChosen(moved, env));
      }
      case Accept() ->
          c.popup()
              .filter(p -> p instanceof Completions)
              .map(p -> accept(m, (Completions) p, ((Completions) p).selected(), env))
              .orElse(Next.of(m));
      case AcceptAt(var i) ->
          c.popup()
              .filter(p -> p instanceof Completions)
              .map(p -> accept(m, (Completions) p, i, env))
              .orElse(Next.of(m));
      case Imports(var doc, var start, var caret, var accepted, var item) ->
          imports(m, doc, start, caret, accepted, item);
      case Dismiss() ->
          Next.of(
              m.code(
                  c.popup().isPresent()
                      ? c.popup(Optional.empty())
                      : c.tabstops(Optional.empty())));
      case NextStop() ->
          c.tabstops()
              .map(t ->
                  t.next()
                      .map(n -> visit(m, n))
                      .orElseGet(() ->
                          Next.of(
                              m.code(c.tabstops(Optional.empty()))
                                  .found(
                                      Optional.of(
                                          new TextRange(t.current().end(), t.current().end()))))))
              .orElse(Next.of(m));
      case PreviousStop() -> c.tabstops().map(t -> visit(m, t.previous())).orElse(Next.of(m));
      case Hovered(var index, var at) -> hovered(m, index, at, env);
      case HoverMoved(var index, var _) -> {
        var h = hover(c);
        if (h.isEmpty()) {
          yield Next.of(m);
        }
        boolean on = m.doc().filter(d -> h.get().covers(d.id(), index)).isPresent();
        yield on ? Next.of(m.code(c.popup(Optional.of(h.get().staying())))) : leave(m);
      }
      case CardOver(var over) -> {
        var h = hover(c);
        yield over && h.isPresent()
            ? Next.of(m.code(c.popup(Optional.of(h.get().staying()))))
            : over ? Next.of(m) : leave(m);
      }
      case HoverGrace(var doc, var leaves) ->
          Next.of(
              hover(c)
                  .filter(h -> h.doc() == doc && h.away() && h.leaves() == leaves)
                  .map(_ -> m.code(c.popup(Optional.empty())))
                  .orElse(m));
      case OpenLink(var target) -> openLink(m, target, env);
      case LibraryLinkOpened(var doc, var span, var source) ->
          m.doc()
              .filter(d -> d.id() == doc)
              .map(_ ->
                  source.fold(
                      file -> update(m, new GoTo(file, span), env),
                      why -> failed(m, "Could not open library source", why)))
              .orElse(Next.of(m));
      case HoverShown(var doc, var version, var span, var index, var _, var text) -> {
        var shown = m.doc().filter(x -> x.id() == doc);
        var said = text.fold(t -> t.map(String::strip).orElse(""), e -> "");
        var kept =
            shown
                .filter(x -> x.text() == version && text.isOk()) // a failure is no answer
                .map(x ->
                    m.code(c.links(c.links().known(c.links().known().withHover(x, span, said)))))
                .orElse(m);
        var h = hover(kept.code()).filter(x -> !x.ready() && x.covers(doc, index));
        if (h.isEmpty() || shown.isEmpty()) {
          yield Next.of(kept); // the pointer moved on, or the card closed, while the server thought
        }
        var answered = h.get().withAnswer(said);
        yield Next.of(
            !answered.visible() && !answered.name()
                ? kept.code(kept.code().popup(Optional.empty()))
                : kept.code(kept.code().popup(Optional.of(answered))));
      }
      case LinkOver(var index, var _) -> linked(m, index, env);
      case LinkDue(var link, var text) -> probe(m, link, text, env);
      case LinkProbed(var link, var text, var defined) -> probed(m, link, text, defined);
      case CommandClicked(var index, var _) -> commandClicked(m, index, env);
      case ClickDefined(var at, var symbol, var places) ->
          places.fold(
              list -> clicked(m, at, symbol, list, env),
              e -> failed(m, "Go to definition failed", e));
      case ImportFollowed(var at, var symbol, var found) ->
          found.fold(
              f ->
                  f.missing().isPresent()
                      ? Toasts.show(
                          m.notice(""),
                          Kit.Tone.INFO,
                          "Nothing at " + shown(m, f.missing().get()),
                          "The import names a file that is not on the disk, such as built output"
                              + " not built yet.")
                      : !f.places().isEmpty() || f.link().isEmpty()
                          ? clicked(m, at, symbol, f.places(), env)
                          : openLink(m.notice(""), f.link().get(), env),
              e -> failed(m, "Go to definition failed", e));
      case Define() -> lookFor(m, "definition", port::definition, Defined::new, env);
      case Defined(var places) -> jumpTo(m, "definition", places, env);
      case Declare() -> lookFor(m, "declaration", port::declaration, Declared::new, env);
      case Declared(var places) -> jumpTo(m, "declaration", places, env);
      case Implement() -> lookFor(m, "implementation", port::implementation, Implemented::new, env);
      case Implemented(var places) -> jumpTo(m, "implementation", places, env);
      case TypeDefine() ->
          lookFor(m, "type definition", port::typeDefinition, TypeDefined::new, env);
      case TypeDefined(var places) -> jumpTo(m, "type definition", places, env);
      case HighlightDue(var doc, var caret) ->
          m.doc()
              .filter(d -> d.id() == doc && d.caret().index() == caret && served(d, env))
              .map(d -> askHighlights(m, d, env))
              .orElse(Next.of(m)); // the caret moved on: a later one asks
      case Highlighted(var doc, var text, var caret, var spans) -> {
        var d =
            m.doc()
                .filter(x -> x.id() == doc && x.text().equals(text) && x.caret().index() == caret);
        if (d.isEmpty()) {
          yield Next.of(m); // the text or the caret moved on: this answer is for something else
        }
        // nobody asked for this by hand, so a failure only clears the marks: no notification per
        // caret move
        var ranges = Lsp.ranges(text, spans.fold(x -> x, e -> List.<Lsp.Span>of()));
        yield Next.of(
            m.code(
                c.highlights(
                    ranges.isEmpty()
                        ? Optional.empty()
                        : Optional.of(new Highlights(doc, ranges)))));
      }
      case AskSignature() ->
          m.doc()
              .filter(d -> served(d, env))
              .map(d -> askSignature(m, d, true, env))
              .orElse(noServer(m));
      case Signed(var doc, var text, var caret, var byHand, var sig) -> {
        // the caret is there, or is about to be: a completion just typed put it there and the
        // editor has not
        // said so yet
        var d =
            m.doc()
                .filter(x ->
                    x.id() == doc
                        && x.text().equals(text)
                        && (x.caret().index() == caret
                            || m.found().filter(f -> f.end() == caret).isPresent()));
        if (d.isEmpty()
            || c.popup()
                .filter(p -> p instanceof Completions || p instanceof Actions)
                .isPresent()) {
          yield Next.of(m); // stale, or a list has the keys: it wins
        }
        if (sig.fold(x -> false, e -> !e.equals(LspPolicy.CANCELLED)) && byHand) {
          yield Toasts.show(
              closeSignature(m),
              Kit.Tone.ERROR,
              "Signature help failed",
              sig.fold(x -> "", e -> e));
        }
        var found = sig.fold(x -> x, e -> Optional.<Lsp.Signature>empty());
        if (found.isEmpty()) {
          yield Next.of(closeSignature(m));
        }
        var at = c.caretAt().orElse(new Anchor(0, 0, 0, 0));
        yield Next.of(
            m.code(
                c.popup(Optional.of(new Signature(found.get(), Lsp.pos(text, caret).line(), at)))));
      }
      case Format() when Pad.readOnly(m) -> Pad.refuse(m);
      case Format() ->
          m.doc()
              .filter(d -> served(d, env))
              .map(d -> {
                var file = d.path().get();
                var text = d.text();
                var indent = d.indent();
                return Next.<Pad.Model, Pad.Msg>of(
                    m,
                    Cmd.perform(
                        () -> port.format(file, indent.columns(), !indent.tabs()),
                        r -> new Formatted(d.id(), text, r)));
              })
              .orElse(noServer(m));
      case FormatSelection() when Pad.readOnly(m) -> Pad.refuse(m);
      case FormatSelection() ->
          m.doc()
              .filter(d -> served(d, env))
              .map(d -> {
                if (d.caret().selected() == 0) {
                  return Next.<Pad.Model, Pad.Msg>of(
                      m.notice("Select some lines first to format them"));
                }
                var file = d.path().get();
                var text = d.text();
                var indent = d.indent();
                var range = SelectedLines.of(text, d.caret().start(), d.caret().end()).span(text);
                return Next.<Pad.Model, Pad.Msg>of(
                    m,
                    Cmd.perform(
                        () -> port.formatRange(file, range, indent.columns(), !indent.tabs()),
                        r -> new Formatted(d.id(), text, r)));
              })
              .orElse(noServer(m));
      case Formatted(var doc, var before, var edits) ->
          edits.fold(
              list -> {
                var d = m.doc().filter(x -> x.id() == doc && x.text().equals(before));
                if (d.isEmpty() || list.isEmpty()) {
                  return Next.<Pad.Model, Pad.Msg>of(
                      m.notice(list.isEmpty() ? "Already formatted" : ""));
                }
                return Next.<Pad.Model, Pad.Msg>of(
                    m.doc(d.get().text(Lsp.apply(before.toString(), Lsp.forDocument(list))))
                        .notice("Formatted"));
              },
              e -> failed(m, "Could not format", e));
      case ShowProblems() -> Problems.show(m);
      case FindReferences() -> askReferences(m, References.Where.TAB, env);
      case ShowUsages() -> askReferences(m, References.Where.USAGES, env);
      case ShowCalls(var incoming) ->
          m.doc()
              .filter(d -> served(d, env))
              .map(d -> {
                var file = d.path().get();
                var pos = caret(d);
                var q =
                    new References.Query(
                        incoming ? References.Kind.INCOMING : References.Kind.OUTGOING,
                        incoming ? "incoming call" : "outgoing call",
                        incoming ? "Incoming calls" : "Outgoing calls",
                        symbolAt(d),
                        file,
                        pos);
                var open = References.openTexts(m);
                var root = m.root();
                int origin = d.id();
                return Next.<Pad.Model, Pad.Msg>of(
                    m.notice(LspPolicy.Kind.CALLS.progress()),
                    Cmd.perform(
                        () ->
                            References.loadCalls(
                                incoming
                                    ? port.incomingCalls(file, pos)
                                    : port.outgoingCalls(file, pos),
                                q,
                                root,
                                open),
                        r -> new References.Found(q, origin, References.Where.TAB, r)));
              })
              .orElse(noServer(m));
      case Back() -> {
        if (c.back().isEmpty() || here(m).isEmpty()) {
          yield Next.of(m);
        }
        var back = new ArrayList<>(c.back());
        var to = back.removeLast();
        var forward = new ArrayList<>(c.forward());
        forward.add(here(m).get());
        yield show(m.code(c.history(back, forward)), to, env);
      }
      case Forward() -> {
        if (c.forward().isEmpty() || here(m).isEmpty()) {
          yield Next.of(m);
        }
        var forward = new ArrayList<>(c.forward());
        var to = forward.removeLast();
        var back = new ArrayList<>(c.back());
        back.add(here(m).get());
        yield show(m.code(c.history(back, forward)), to, env);
      }
      case GoTo(var file, var span) -> { // a jump: remember where it came from
        var back = new ArrayList<>(c.back());
        here(m).ifPresent(back::add);
        while (back.size() > HISTORY) {
          back.removeFirst();
        }
        yield show(m.code(c.history(back, List.of())), new Lsp.Location(file, span), env);
      }
      case RenameSymbol() when Pad.readOnly(m) -> Pad.refuse(m);
      case RenameSymbol() ->
          m.doc().filter(d -> served(d, env)).map(d -> askRename(m, d, env)).orElse(noServer(m));
      case RenamePrepared(var doc, var text, var caret, var answer) ->
          prepared(m, doc, text, caret, answer);
      case RenameText(var text) ->
          Next.of(
              m.texts(
                  m.find(),
                  m.replace(),
                  text.replace("\n", "").replace("\r", ""),
                  m.saveAs())); // a name is one line, pasted or not
      case RenameConfirm() -> confirmRename(m, env);
      case QuickFix() when Pad.readOnly(m) -> Pad.refuse(m);
      case QuickFix() ->
          m.doc().filter(d -> served(d, env)).map(d -> askActions(m, d, env)).orElse(noServer(m));
      case ActionsFound(var doc, var text, var caret, var asked, var found) -> {
        var d =
            m.doc()
                .filter(x -> x.id() == doc && x.text().equals(text) && x.caret().index() == caret);
        if (d.isEmpty()) {
          yield Next.of(
              m.notice("")); // the text or the caret moved on: this answer is for something else
        }
        yield found.fold(
            list ->
                list.isEmpty()
                    ? Toasts.show(m.notice(""), Kit.Tone.INFO, "No quick fixes here", "")
                    : Next.<Pad.Model, Pad.Msg>of(
                        m.notice("")
                            .code(
                                c.popup(
                                    Optional.of(
                                        new Actions(
                                            doc,
                                            asked,
                                            Lsp.quickFixesFirst(list),
                                            0,
                                            c.caretAt().orElse(new Anchor(0, 0, 0, 0))))))),
            e -> failed(m, "Quick fix failed", e));
      }
      case ActionMove(var delta) ->
          Next.of(
              c.popup()
                  .filter(p -> p instanceof Actions)
                  .map(p -> {
                    var list = (Actions) p;
                    int next = Math.floorMod(list.selected() + delta, list.all().size());
                    return m.code(
                        c.popup(
                            Optional.of(
                                new Actions(
                                    list.doc(), list.asked(), list.all(), next, list.at()))));
                  })
                  .orElse(m));
      case ActionPick() ->
          c.popup()
              .filter(p -> p instanceof Actions)
              .map(p -> pick(m, (Actions) p, ((Actions) p).selected(), env))
              .orElse(Next.of(m));
      case ActionPickAt(var i) ->
          c.popup()
              .filter(p -> p instanceof Actions)
              .map(p -> pick(m, (Actions) p, i, env))
              .orElse(Next.of(m));
      case ActionResolved(var file, var asked, var action) ->
          action.fold(
              a -> runAction(m.notice(""), file, asked, a, true, env),
              e -> failed(m, "Quick fix failed", e));
      case Edited(var what, var asked, var edit, var then) ->
          edit.fold(
              e -> applyEdit(m, what, asked, e, then, env),
              err -> failed(m, what + " failed", err));
      case EditWritten(var what, var places, var files, var disk, var then) ->
          disk.fold(
              d -> finished(m, what, places + d.places(), files + d.files(), d.failed(), then, env),
              err ->
                  finished(
                      m,
                      what,
                      places,
                      files,
                      List.of("the files that are not open (" + err + ")"),
                      then,
                      env));
      case Commanded(var title, var result) ->
          result.fold(
              ok -> Next.<Pad.Model, Pad.Msg>of(m.notice("")),
              e -> failed(m, title + " failed", e));
      case CancelAsk() ->
          Next.of(
              m.notice(""),
              Cmd.perform(
                  () -> {
                    port.cancel();
                    return true;
                  },
                  Synced::new));
    };
  }

  /**
   * A question the user asked for got no answer: say why, unless it was cancelled (Escape, or asked
   * again), which needs no notification. Either way the status bar stops saying it waits.
   */
  static Next<Pad.Model, Pad.Msg> failed(Pad.Model m, String title, String why) {
    return LspPolicy.CANCELLED.equals(why)
        ? Next.of(m.notice(""))
        : Toasts.show(m.notice(""), Kit.Tone.ERROR, title, why);
  }

  private static Optional<Hover> hover(State c) {
    return c.popup().filter(p -> p instanceof Hover).map(p -> (Hover) p);
  }

  /**
   * The pointer is on neither the word nor the card: close the card after {@link #HOVER_GRACE}
   * unless it comes back.
   */
  private static Next<Pad.Model, Pad.Msg> leave(Pad.Model m) {
    var h = hover(m.code());
    if (h.isEmpty() || h.get().away()) {
      return Next.of(m);
    }
    var gone = h.get().leaving();
    return Next.of(
        m.code(m.code().popup(Optional.of(gone))),
        Cmd.after(HOVER_GRACE, new HoverGrace(gone.doc(), gone.leaves())));
  }

  /** The pointer rested on text index {@code index}, or the hover ended there. */
  private static Next<Pad.Model, Pad.Msg> hovered(Pad.Model m, int index, Anchor at, Pad.Env env) {
    var c = m.code();
    if (index == Node.Editor.Assist.HOVER_LEFT) {
      return leave(m);
    }
    if (index < 0) { // a press or the wheel: gone at once
      return Next.of(hover(c).isPresent() ? m.code(c.popup(Optional.empty())) : m);
    }
    if (m.doc().isEmpty()
        || c.popup().filter(p -> p instanceof Completions || p instanceof Actions).isPresent()) {
      return Next.of(m);
    }
    var d = m.doc().get();
    var open = hover(c).filter(h -> h.covers(d.id(), index));
    if (open.isPresent()) { // still on what the card is for: nothing to ask
      return Next.of(m.code(c.popup(Optional.of(open.get().staying()))));
    }
    var here = problemsAt(c, d, index);
    var over = overAt(d.text(), index, here, d);
    if (!served(d, env)) {
      return Next.of(
          here.isEmpty()
              ? m
              : m.code(
                  c.popup(
                      Optional.of(new Hover(d.id(), "", here, at, over, true, false, 0, false)))));
    }
    boolean name = nameAt(d, index, env).isPresent(); // tinted at once, before the server answers
    if (!name) { // a keyword, a literal, a string, a comment, a space: nothing to ask, nothing to
      // tint
      return Next.of(
          here.isEmpty()
              ? m
              : m.code(
                  c.popup(
                      Optional.of(new Hover(d.id(), "", here, at, over, true, false, 0, false)))));
    }
    var cached = c.links().known().hover(d, over);
    if (cached.isPresent()) { // asked about this word in this version of the text: no request
      var card = new Hover(d.id(), cached.get(), here, at, over, true, false, 0, name);
      return Next.of(card.visible() || name ? m.code(c.popup(Optional.of(card))) : m);
    }
    var file = d.path().get();
    var pos = Lsp.pos(d.text(), index);
    var port = env.languages();
    var version = d.text();
    return Next.of(
        m.code(c.popup(Optional.of(new Hover(d.id(), "", here, at, over, false, false, 0, name)))),
        Cmd.perform(
            () -> port.hover(file, pos), r -> new HoverShown(d.id(), version, over, index, at, r)));
  }

  /** The word at {@code index} and the problems there, as the text indices a hover is for. */
  private static TextRange overAt(
      CharSequence text, int index, List<Lsp.Diagnostic> problems, Pad.Doc d) {
    int at = Math.clamp(index, 0, text.length());
    int from = Lsp.wordStart(text, at);
    int to = at;
    while (to < text.length() && Lsp.isWord(text.charAt(to))) {
      to++;
    }
    for (var p : problems) {
      int start = Lsp.index(text, p.span().start());
      from = Math.min(from, start);
      to = Math.max(to, Math.max(start + 1, Lsp.index(text, p.span().end())));
    }
    return new TextRange(from, to);
  }

  /** What a click on a link in a card does: see {@link OpenLink}. Anything else does nothing. */
  private static Next<Pad.Model, Pad.Msg> openLink(Pad.Model m, String target, Pad.Env env) {
    URI uri;
    try {
      uri = new URI(target.strip());
    } catch (URISyntaxException e) {
      return Next.of(m);
    }
    var scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
    switch (scheme) {
      case "http", "https" -> {
        return Next.of(
            m.code(m.code().popup(Optional.empty())),
            Cmd.perform(
                () -> {
                  env.shell().browse(uri.toString());
                  return true;
                },
                r -> new Commanded("Open " + uri, r)));
      }
      case "file" -> {
        Path file;
        try { // Path.of refuses an address with a fragment
          file = Path.of(new URI("file", uri.getAuthority(), uri.getPath(), null));
        } catch (URISyntaxException | RuntimeException e) {
          return Next.of(m);
        }
        return update(m, new GoTo(file, linkSpan(uri)), env);
      }
      case "jdt" -> {
        if (!"contents".equals(uri.getHost())) {
          return Next.of(m);
        }
        var address = uri.getScheme() + ":" + uri.getRawSchemeSpecificPart();
        var span = linkSpan(uri);
        return m.doc()
            .flatMap(d ->
                d.path()
                    .map(from ->
                        Next.of(
                            m.code(m.code().popup(Optional.empty())),
                            Cmd.<Path, Pad.Msg>perform(
                                () -> env.languages().librarySource(from, address),
                                source -> new LibraryLinkOpened(d.id(), span, source)))))
            .orElse(Next.of(m));
      }
      default -> {
        return Next.of(m);
      }
    }
  }

  /**
   * The line a link's fragment names: {@code 15} (jdtls) or {@code L15}, maybe with a column or
   * range after.
   */
  private static final Pattern LINE = Pattern.compile("^L?(\\d{1,9})");

  private static Lsp.Span linkSpan(URI uri) {
    var line = LINE.matcher(Objects.toString(uri.getFragment(), ""));
    var at = new Lsp.Pos(line.find() ? Math.max(0, Integer.parseInt(line.group(1)) - 1) : 0, 0);
    return new Lsp.Span(at, at);
  }

  /** A question the servers answer with places, asked at a position of a file. */
  @FunctionalInterface
  interface Query {
    List<Lsp.Location> run(Path file, Lsp.Pos at) throws Exception;
  }

  /**
   * The name at character {@code index} of the shown document, if it is one a server could have a
   * definition for: a word that the language's lexer does not take for a keyword, a comment, a
   * string, a number or another literal (the lexer's own scopes decide, see {@link
   * Languages#names}), in a file a server serves.
   */
  private static Optional<Link> nameAt(Pad.Doc d, int index, Pad.Env env) {
    if (!served(d, env)) {
      return Optional.empty();
    }
    return Lsp.wordAt(d.text(), index)
        .filter(w -> Languages.names(Languages.of(d.name()), d.text(), w.start()))
        .map(w -> new Link(d.id(), w));
  }

  /** What a command-click's {@code places} lead to: a jump, a list, or the references. */
  private static Next<Pad.Model, Pad.Msg> clicked(
      Pad.Model m, Lsp.Pos at, String symbol, List<Placed> places, Pad.Env env) {
    return switch (click(at, places).orElse(null)) {
      case null -> Toasts.show(m.notice(""), Kit.Tone.INFO, "No definition found", "");
      case Jump(var to) -> update(m.notice(""), new GoTo(to.file(), to.span()), env);
      case Choose(var all) -> list(m.notice(""), "definition", symbol, all);
      case Uses() -> update(m.notice(""), new FindReferences(), env);
    };
  }

  /**
   * The whole import path at character {@code index} of the shown document ({@link ImportPaths}),
   * in a file a server serves.
   */
  private static Optional<Link> importAt(Pad.Doc d, int index, Pad.Env env) {
    if (!served(d, env)) {
      return Optional.empty();
    }
    var name = d.path().map(p -> p.getFileName().toString()).orElse(d.name());
    return ImportPaths.at(name, d.text(), index).map(r -> new Link(d.id(), r));
  }

  /**
   * The pointer, with the command key held, is over character {@code index}, or off the text. An
   * import path is a link at once, the whole path underlined (a click follows it). A package's name
   * on a Java {@code package} or {@code import} line is a link at once (a click reveals its
   * folder); another name becomes a link only when a server has said it has a definition: a name
   * not asked about yet is asked about after {@link #LINK_REST} (the answer is kept for the text it
   * was about), and nothing is shown meanwhile.
   */
  private static Next<Pad.Model, Pad.Msg> linked(Pad.Model m, int index, Pad.Env env) {
    var c = m.code();
    var doc = m.doc();
    var path = doc.flatMap(d -> importAt(d, index, env));
    if (path.isPresent()) {
      return path.equals(c.links().shown()) && c.links().asking().isEmpty()
          ? Next.of(m)
          : Next.of(m.code(c.links(new Links(path, Optional.empty(), c.links().known()))));
    }
    var name = doc.flatMap(d -> nameAt(d, index, env));
    if (name.isEmpty()) {
      return Next.of(
          c.links().shown().isEmpty() && c.links().asking().isEmpty()
              ? m
              : m.code(c.links(new Links(Optional.empty(), Optional.empty(), c.links().known()))));
    }
    var link = name.get();
    if (packageClicked(doc.get(), link.range().start()).isPresent()) {
      return name.equals(c.links().shown()) && c.links().asking().isEmpty()
          ? Next.of(m)
          : Next.of(m.code(c.links(new Links(name, Optional.empty(), c.links().known()))));
    }
    var said = c.links().known().of(doc.get(), link.range().start());
    if (said.isPresent()) {
      var shown = said.get() ? name : Optional.<Link>empty();
      return shown.equals(c.links().shown()) && c.links().asking().isEmpty()
          ? Next.of(m)
          : Next.of(m.code(c.links(new Links(shown, Optional.empty(), c.links().known()))));
    }
    if (c.links().asking().equals(name)) {
      return Next.of(m);
    }
    return Next.of(
        m.code(c.links(new Links(Optional.empty(), name, c.links().known()))),
        Cmd.after(LINK_REST, new LinkDue(link, doc.get().text())));
  }

  /**
   * {@link #LINK_REST} passed: ask the server for the definition of {@code link}, if the pointer is
   * still on it and the text is the same.
   */
  private static Next<Pad.Model, Pad.Msg> probe(Pad.Model m, Link link, Rope text, Pad.Env env) {
    var d = m.doc().filter(x -> x.id() == link.doc() && x.text() == text && served(x, env));
    if (d.isEmpty() || !m.code().links().asking().equals(Optional.of(link))) {
      return Next.of(m);
    }
    var file = d.get().path().get();
    var at = Lsp.pos(text, link.range().start());
    return Next.of(
        m,
        Cmd.perform(() -> env.languages().defines(file, at), r -> new LinkProbed(link, text, r)));
  }

  /**
   * The server said whether {@code link} has a definition: remember it, and show the link if the
   * pointer is still there.
   */
  private static Next<Pad.Model, Pad.Msg> probed(
      Pad.Model m, Link link, Rope text, Result<Boolean> defined) {
    var d = m.doc().filter(x -> x.id() == link.doc() && x.text() == text);
    var c = m.code();
    if (d.isEmpty()) {
      return Next.of(m);
    }
    boolean waiting = c.links().asking().equals(Optional.of(link));
    var answer = defined.fold(Optional::of, _ -> Optional.<Boolean>empty());
    if (answer
        .isEmpty()) { // no answer is not "no definition": the name is asked about again next time
      return Next.of(
          waiting
              ? m.code(c.links(new Links(c.links().shown(), Optional.empty(), c.links().known())))
              : m);
    }
    boolean has = answer.get();
    var known = c.links().known().with(d.get(), link.range().start(), has);
    var shown = waiting ? (has ? Optional.of(link) : Optional.<Link>empty()) : c.links().shown();
    return Next.of(
        m.code(c.links(new Links(shown, waiting ? Optional.empty() : c.links().asking(), known))));
  }

  /** Whether {@code entry} is a file of the JDK's sources, not of a library's archive. */
  private static boolean jdkEntry(Pad.Model m, Path entry) {
    return m.code()
        .servers()
        .jdk()
        .found()
        .filter(j -> j.zip().getFileSystem() == entry.getFileSystem())
        .isPresent();
  }

  /**
   * {@code entry} of a library's archive read as it is, into a read-only tab: a file that holds no
   * type, or one the Java server does not know.
   */
  private static Next<Pad.Model, Pad.Msg> readEntry(
      Pad.Model m, Path entry, boolean keep, LanguagePort port) {
    return Next.of(
        m.notice("Opening " + entry.getFileName() + "…"),
        Cmd.perform(
            () -> port.keepEntry(Archives.live(entry)), r -> new EntryKept(entry, keep, r)));
  }

  /**
   * The JDK the Java server of {@code root} compiles against: where the source of {@code
   * java.lang.Object} it gives came from, and that JDK's sources.
   */
  static Optional<JdkSources.Root> findJdk(LanguagePort port, Path root) throws Exception {
    var object = port.typeSource(root, "java.lang.Object");
    if (object.isEmpty()) {
      return Optional.empty();
    }
    var origin = object.get().resolveSibling(Library.ORIGIN);
    if (!Files.isRegularFile(origin)) {
      return Optional.empty();
    }
    var home = JdkSources.home(Files.readString(origin).strip());
    return home.isEmpty() ? Optional.empty() : JdkSources.open(home.get());
  }

  /**
   * The package a command-click on {@code index} of a Java file's {@code package} or {@code import}
   * line names.
   */
  static Optional<String> packageClicked(Pad.Doc d, int index) {
    if (!d.path().map(p -> p.getFileName().toString()).orElse(d.name()).endsWith(".java")) {
      return Optional.empty();
    }
    var text = d.text();
    if (index < 0 || index > text.length()) {
      return Optional.empty();
    }
    int start = index;
    while (start > 0 && text.charAt(start - 1) != '\n') {
      start--;
    }
    int end = index;
    while (end < text.length() && text.charAt(end) != '\n') {
      end++;
    }
    return JdkSources.packageAt(text.subSequence(start, end).toString(), index - start);
  }

  /**
   * A command-click: on a name in a file a server serves it asks for the definition at the caret,
   * and {@link #click} decides what follows (a jump, a list, or on the definition itself its
   * references); on a package of a {@code package} or {@code import} line, its folder in the panel;
   * anywhere else nothing more.
   */
  private static Next<Pad.Model, Pad.Msg> commandClicked(Pad.Model m, int index, Pad.Env env) {
    var d = m.doc();
    var named = d.flatMap(x -> packageClicked(x, index));
    if (named.isPresent()) {
      return update(m, new RevealPackage(named.get()), env);
    }
    var path = d.flatMap(x -> importAt(x, index, env));
    if (path.isPresent()) {
      return followImport(m, d.get(), index, path.get(), env);
    }
    if (d.isEmpty() || nameAt(d.get(), index, env).isEmpty() || !served(d.get(), env)) {
      return Next.of(m);
    }
    var file = d.get().path().get();
    var pos = caret(d.get());
    var symbol = symbolAt(d.get());
    var port = env.languages();
    return Next.of(
        m.notice("Looking for the definition…"),
        Cmd.perform(
            () -> {
              List<Placed> out = new ArrayList<>();
              for (var place : port.definition(file, pos)) {
                out.add(new Placed(place, same(place.file(), file)));
              }
              return out;
            },
            r -> new ClickDefined(pos, symbol, r)));
  }

  /**
   * A command-click on the import path {@code path}: the definition at the place clicked, a
   * library's kept as a read-only copy; when the server gives none, the address its document links
   * give the path, opened as a card's link is ({@link #openLink}).
   */
  private static Next<Pad.Model, Pad.Msg> followImport(
      Pad.Model m, Pad.Doc d, int index, Link path, Pad.Env env) {
    var file = d.path().get();
    var text = d.text();
    var pos = Lsp.pos(text, index);
    var symbol = text.subSequence(path.range().start(), path.range().end()).toString();
    var port = env.languages();
    return Next.of(
        m.notice("Looking for the definition…"),
        Cmd.perform(
            () -> {
              var places = new ArrayList<Placed>();
              for (var place : port.definition(file, pos)) {
                places.add(new Placed(place, same(place.file(), file)));
              }
              if (!places.isEmpty()) {
                var all = new ArrayList<Lsp.Location>();
                places.forEach(x -> all.add(x.place()));
                var one = ImportPaths.entry(all, symbol).orElseThrow();
                if (!Library.holds(one.file()) && !Files.exists(one.file())) {
                  return onDisk(one.file().toUri().toString());
                }
                return new Followed(
                    List.of(new Placed(one, same(one.file(), file))),
                    Optional.empty(),
                    Optional.empty());
              }
              for (var link : port.links(file)) {
                if (link.holds(pos)) {
                  return onDisk(link.target());
                }
              }
              return new Followed(List.of(), Optional.empty(), Optional.empty());
            },
            r -> new ImportFollowed(pos, symbol, r)));
  }

  /** {@code file} as the project names it: from its root when it is inside, else whole. */
  private static String shown(Pad.Model m, Path file) {
    return file.startsWith(m.root()) ? m.root().relativize(file).toString() : file.toString();
  }

  /**
   * Where a document link to {@code target} leads: a {@code file:} address to the first of the
   * files it may mean that is on the disk ({@link ImportPaths#files}), or nothing when none is
   * (built output not built yet); any other address as it is.
   */
  private static Followed onDisk(String target) {
    Path path;
    try {
      var uri = new URI(target.strip());
      if (!"file".equalsIgnoreCase(uri.getScheme())) {
        return new Followed(List.of(), Optional.of(target), Optional.empty());
      }
      path = Path.of(new URI("file", uri.getAuthority(), uri.getPath(), null));
    } catch (URISyntaxException | RuntimeException e) {
      return new Followed(List.of(), Optional.of(target), Optional.empty());
    }
    if (Files.isDirectory(path)) {
      for (var f : ImportPaths.files(path)) {
        if (Files.isRegularFile(f)) {
          return new Followed(List.of(), Optional.of(f.toUri().toString()), Optional.empty());
        }
      }
      return new Followed(List.of(), Optional.of(target), Optional.empty());
    }
    for (var f : ImportPaths.files(path)) {
      if (Files.isRegularFile(f)) {
        return new Followed(
            List.of(),
            Optional.of(f.equals(path) ? target : f.toUri().toString()),
            Optional.empty());
      }
    }
    return new Followed(List.of(), Optional.empty(), Optional.of(path));
  }

  /**
   * Whether {@code a} and {@code b} name one file, as the disk says (a link, {@code /var} and
   * {@code /private/var}).
   */
  private static boolean same(Path a, Path b) {
    if (a.toAbsolutePath().normalize().equals(b.toAbsolutePath().normalize())) {
      return true;
    }
    try {
      return Files.exists(a) && Files.exists(b) && Files.isSameFile(a, b);
    } catch (IOException e) {
      return false;
    }
  }

  /**
   * {@code places} of {@code noun} for {@code symbol}, their lines read in a command (open files as
   * edited): a few open as a popup at the caret to choose from, more as a results tab.
   */
  private static Next<Pad.Model, Pad.Msg> list(
      Pad.Model m, String noun, String symbol, List<Lsp.Location> places) {
    var d = m.doc();
    var file = d.flatMap(Pad.Doc::path).orElse(m.root());
    var at = d.map(Code::caret).orElse(new Lsp.Pos(0, 0));
    var plural = References.plural(noun);
    var q =
        new References.Query(
            References.Kind.PLACES,
            noun,
            Character.toUpperCase(plural.charAt(0)) + plural.substring(1),
            symbol,
            file,
            at);
    var open = References.openTexts(m);
    var root = m.root();
    int origin = d.map(Pad.Doc::id).orElse(-1);
    return Next.of(
        m,
        Cmd.perform(
            () -> References.loadPlaces(places, q, root, open),
            r -> new References.Found(q, origin, References.Where.CHOICE, r)));
  }

  /**
   * Asks {@code query} where the caret's thing is, in a command; no server for the file: say so.
   */
  private static Next<Pad.Model, Pad.Msg> lookFor(
      Pad.Model m,
      String what,
      Query query,
      Function<Result<List<Lsp.Location>>, Pad.Msg> reply,
      Pad.Env env) {
    return m.doc()
        .filter(d -> served(d, env))
        .map(d -> {
          var file = d.path().get();
          var pos = caret(d);
          return Next.<Pad.Model, Pad.Msg>of(
              m.notice("Looking for the " + what + "…"),
              Cmd.perform(() -> query.run(file, pos), reply));
        })
        .orElse(noServer(m));
  }

  /**
   * Goes to the one place of {@code places}; several (the same place twice counts once): lists them
   * in the references bar to choose from; none: say so; a failure: say what failed.
   */
  private static Next<Pad.Model, Pad.Msg> jumpTo(
      Pad.Model m, String what, Result<List<Lsp.Location>> places, Pad.Env env) {
    return places.fold(
        list -> {
          var distinct = list.stream().distinct().toList();
          if (distinct.isEmpty()) {
            return Toasts.show(m.notice(""), Kit.Tone.INFO, "No " + what + " found", "");
          }
          if (distinct.size() == 1) {
            return update(
                m.notice(""),
                new GoTo(distinct.getFirst().file(), distinct.getFirst().span()),
                env);
          }
          return list(m.notice(""), what, m.doc().map(Code::symbolAt).orElse(""), distinct);
        },
        e -> failed(m, "Go to " + what + " failed", e));
  }

  /** Asks the servers for the signature at the caret, in a command. */
  private static Next<Pad.Model, Pad.Msg> askSignature(
      Pad.Model m, Pad.Doc d, boolean byHand, Pad.Env env) {
    var file = d.path().get();
    var text = d.text();
    int caret = d.caret().index();
    var pos = Lsp.pos(text, caret);
    return Next.of(
        m,
        Cmd.perform(
            () -> env.languages().signature(file, pos),
            r -> new Signed(d.id(), text, caret, byHand, r)));
  }

  /** Asks the servers for the other uses of the symbol at the caret, in a command. */
  private static Next<Pad.Model, Pad.Msg> askHighlights(Pad.Model m, Pad.Doc d, Pad.Env env) {
    var file = d.path().get();
    var text = d.text();
    int caret = d.caret().index();
    var pos = Lsp.pos(text, caret);
    return Next.of(
        m,
        Cmd.perform(
            () -> env.languages().highlights(file, pos),
            r -> new Highlighted(d.id(), text, caret, r)));
  }

  /**
   * The marks of the other uses of the symbol at the caret, in {@code d}; none for another
   * document.
   */
  static List<TextRange> highlightMarks(Pad.Model m, Pad.Doc d) {
    return m.code()
        .highlights()
        .filter(h -> h.doc() == d.id())
        .map(Highlights::ranges)
        .orElse(List.of());
  }

  private static Pad.Model closeSignature(Pad.Model m) {
    return m.code().popup().filter(p -> p instanceof Signature).isPresent()
        ? m.code(m.code().popup(Optional.empty()))
        : m;
  }

  /** The shown document's caret as a place, if the document has a file. */
  private static Optional<Lsp.Location> here(Pad.Model m) {
    return m.doc()
        .flatMap(d ->
            d.path()
                .map(p -> {
                  var pos = caret(d);
                  return new Lsp.Location(p, new Lsp.Span(pos, pos));
                }));
  }

  /** Shows {@code place}: its file opened (if need be), its span selected. */
  private static Next<Pad.Model, Pad.Msg> show(Pad.Model m, Lsp.Location place, Pad.Env env) {
    {
      var c = m.code();
      var opened =
          Pad.update(
              m.code(c.reveal(Optional.of(place)).popup(Optional.empty())),
              new Pad.Open(place.file(), true),
              env);
      return Next.of(reveal(opened.state()), opened.cmd());
    }
  }

  // ---- rename and code actions -------------------------------------------------------------

  /**
   * The text of every open file that has a path: what the servers were last told, as a request is
   * made.
   */
  static Map<Path, String> snapshot(Pad.Model m) {
    var out = new HashMap<Path, String>();
    for (var d : m.texts()) {
      d.path().ifPresent(p -> out.put(p, d.text().toString()));
    }
    return out;
  }

  /** {@code file} as the user knows it: relative to the folder when it is in it. */
  private static String label(Path root, Path file) {
    return file.startsWith(root) ? root.relativize(file).toString() : file.toString();
  }

  /** Asks whether the thing at the caret can be renamed, and by what name it goes. */
  private static Next<Pad.Model, Pad.Msg> askRename(Pad.Model m, Pad.Doc d, Pad.Env env) {
    var file = d.path().get();
    var text = d.text();
    int caret = d.caret().index();
    var pos = Lsp.pos(text, caret);
    return Next.of(
        m.notice("Looking for the name to rename\u2026"),
        Cmd.perform(
            () -> env.languages().prepareRename(file, pos),
            r -> new RenamePrepared(d.id(), text, caret, r)));
  }

  /**
   * The server's answer about the caret's place: say it cannot be renamed, or open the rename bar
   * on its name.
   */
  private static Next<Pad.Model, Pad.Msg> prepared(
      Pad.Model m, int doc, Rope text, int caret, Result<Lsp.Preparation> answer) {
    var quiet = m.notice("");
    var d =
        m.doc().filter(x -> x.id() == doc && x.text().equals(text) && x.caret().index() == caret);
    if (d.isEmpty()) {
      return Next.of(quiet); // the text or the caret moved on
    }
    return answer.fold(
        found ->
            switch (found) {
              case Lsp.Unrenamable _ ->
                  nothingToRename(quiet, "The language server says this cannot be renamed.");
              case Lsp.Unprepared _ ->
                  renameBar(
                      quiet,
                      d.get(),
                      Chars.substring(text, Lsp.wordStart(text, caret), Lsp.wordEnd(text, caret)));
              case Lsp.Renamable(var span, var name) -> {
                int from = Lsp.index(text, span.start());
                int to = Math.max(from, Lsp.index(text, span.end()));
                yield renameBar(
                    quiet, d.get(), name.isEmpty() ? Chars.substring(text, from, to) : name);
              }
            },
        e -> failed(quiet, "Rename failed", e));
  }

  private static Next<Pad.Model, Pad.Msg> nothingToRename(Pad.Model m, String why) {
    return Toasts.show(m, Kit.Tone.INFO, "Nothing to rename here", why);
  }

  /** The rename bar, open on {@code name}, for the place of {@code d}'s caret. */
  private static Next<Pad.Model, Pad.Msg> renameBar(Pad.Model m, Pad.Doc d, String name) {
    if (name.isBlank() || name.indexOf('\n') >= 0 || name.indexOf('\r') >= 0) {
      return nothingToRename(m, "Put the caret on a name.");
    }
    var renaming = new Renaming(d.id(), d.text(), Lsp.pos(d.text(), d.caret().index()), name);
    return Next.of(
        m.panel(Pad.Panel.RENAME_SYMBOL)
            .texts(m.find(), m.replace(), name, m.saveAs())
            .harness(m.harness().view(Harness.View.EDITOR))
            .code(m.code().renaming(Optional.of(renaming))));
  }

  /** Renames with the bar's name: nothing when it is empty or the old one, else asks the server. */
  private static Next<Pad.Model, Pad.Msg> confirmRename(Pad.Model m, Pad.Env env) {
    var renaming = m.code().renaming();
    if (m.panel() != Pad.Panel.RENAME_SYMBOL || renaming.isEmpty()) {
      return Next.of(m);
    }
    var r = renaming.get();
    var closed = m.panel(Pad.Panel.NONE).code(m.code().renaming(Optional.empty()));
    var name = m.query().strip();
    if (name.isEmpty() || name.equals(r.name())) {
      return Next.of(closed);
    }
    var d =
        m.doc().filter(x -> x.id() == r.doc() && x.text().equals(r.text()) && x.path().isPresent());
    if (d.isEmpty()) {
      return Toasts.show(
          closed,
          Kit.Tone.INFO,
          "Rename cancelled",
          "The text changed since the bar opened. Start again.");
    }
    var file = d.get().path().get();
    var asked = snapshot(m);
    return Next.of(
        closed.notice("Renaming " + r.name() + " to " + name + "\u2026"),
        Cmd.perform(
            () -> env.languages().rename(file, r.at(), name),
            res -> new Edited("Rename", asked, res, Optional.empty())));
  }

  /**
   * Asks for the code actions at the caret, or over the selection, with the problems that touch it.
   */
  private static Next<Pad.Model, Pad.Msg> askActions(Pad.Model m, Pad.Doc d, Pad.Env env) {
    var file = d.path().get();
    var text = d.text();
    int caret = d.caret().index();
    var span = new Lsp.Span(Lsp.pos(text, d.caret().start()), Lsp.pos(text, d.caret().end()));
    var problems = Lsp.touching(m.code().of(d.path()), span);
    var asked = snapshot(m);
    return Next.of(
        m.notice("Looking for quick fixes\u2026"),
        Cmd.perform(
            () -> env.languages().codeActions(file, span, problems),
            r -> new ActionsFound(d.id(), text, caret, asked, r)));
  }

  /** Runs row {@code i} of the list, which closes. */
  private static Next<Pad.Model, Pad.Msg> pick(Pad.Model m, Actions list, int i, Pad.Env env) {
    var closed = m.code(m.code().popup(Optional.empty()));
    var d = m.doc().filter(x -> x.id() == list.doc() && x.path().isPresent());
    if (d.isEmpty() || i < 0 || i >= list.all().size()) {
      return Next.of(closed);
    }
    return runAction(closed, d.get().path().get(), list.asked(), list.all().get(i), false, env);
  }

  /**
   * Does what {@code action} says: its edit, then its command; one with neither is asked for what
   * the listing left out first ({@code resolved}: that was done, so nothing more to ask).
   */
  private static Next<Pad.Model, Pad.Msg> runAction(
      Pad.Model m,
      Path file,
      Map<Path, String> asked,
      Lsp.Action action,
      boolean resolved,
      Pad.Env env) {
    if (action.edit().isEmpty() && !action.command()) {
      if (resolved) {
        return Toasts.show(
            m, Kit.Tone.INFO, action.title(), "The server offered nothing to do for it.");
      }
      return Next.of(
          m.notice("Preparing " + action.title() + "\u2026"),
          Cmd.perform(
              () -> env.languages().resolve(file, action),
              r -> new ActionResolved(file, asked, r)));
    }
    var touched = new ArrayList<Path>(List.of(file));
    action.edit().ifPresent(e -> touched.addAll(e.files().keySet()));
    var then =
        action.command() ? Optional.of(new Run(file, action, touched)) : Optional.<Run>empty();
    return action.edit().isPresent()
        ? applyEdit(m, action.title(), asked, action.edit().get(), then, env)
        : sendCommand(m, then.orElseThrow(), env);
  }

  /**
   * Sends the command to the server in one command of its own that first sends the texts of the
   * open files the edit touched (with sequence numbers taken here, so the follow-up sync of the
   * same texts is dropped or repeated harmlessly): the server has the new text before the command,
   * whatever order the other commands run in.
   */
  private static Next<Pad.Model, Pad.Msg> sendCommand(Pad.Model m, Run run, Pad.Env env) {
    var port = env.languages();
    var root = m.root();
    var open = byPath(m);
    var told = new ArrayList<Menus.Work>();
    long seq = m.code().seq();
    for (var file : run.touched()) {
      var d = open.get(file);
      if (d != null && port.language(file).isPresent()) {
        long n = ++seq;
        var text = d.text();
        told.add(() -> port.change(root, file, text, n));
      }
    }
    return Next.of(
        m.code(m.code().seq(seq)),
        Cmd.perform(
            () -> {
              for (var w : told) {
                w.run();
              }
              port.execute(run.file(), run.action());
              return true;
            },
            r -> new Commanded(run.action().title(), r)));
  }

  /**
   * Applies a server's edit: files open as documents change in memory, as Format changes one (they
   * are edited, not saved); the others are read, changed and written in a command. Nothing is
   * applied when the edit asks for file operations or overlaps itself, or when an open file it
   * touches is not as it was in {@code asked}, the text of every open file when the request went
   * out (a server's own applyEdit has no request: the texts now), or when it touches a read-only
   * file ({@link Pad#readOnly(Pad.Model, Path)}). When it is, one notification says how many places
   * in how many files changed. {@code then}, a command, goes to the server once the edit has been
   * applied, so the server has the new text first.
   */
  static Next<Pad.Model, Pad.Msg> applyEdit(
      Pad.Model m,
      String what,
      Map<Path, String> asked,
      Lsp.WorkspaceEdit edit,
      Optional<Run> then,
      Pad.Env env) {
    var quiet = m.notice("");
    var refusal = Lsp.refusal(edit);
    if (refusal.isPresent()) {
      return Toasts.show(quiet, Kit.Tone.ERROR, what + " refused", refusal.get());
    }
    if (edit.isEmpty()) {
      return then.map(run -> sendCommand(quiet, run, env))
          .orElseGet(() -> Toasts.show(quiet, Kit.Tone.INFO, what + ": nothing to change", ""));
    }
    var locked = new ArrayList<String>();
    for (var file : edit.files().keySet()) {
      if (Pad.readOnly(m, file)) {
        locked.add(label(m.root(), file));
      }
    }
    if (!locked.isEmpty()) {
      return Toasts.show(
          quiet,
          Kit.Tone.WARNING,
          what + " refused",
          String.join(", ", locked) + " is a library's source and read-only.");
    }
    var now = snapshot(m);
    var changed = new ArrayList<String>();
    for (var file : edit.files().keySet()) {
      if (!Optional.ofNullable(now.get(file)).equals(Optional.ofNullable(asked.get(file)))) {
        changed.add(label(m.root(), file));
      }
    }
    if (!changed.isEmpty()) {
      return Toasts.show(
          quiet,
          Kit.Tone.WARNING,
          what + " dropped",
          String.join(", ", changed) + " changed while the server was answering. Try again.");
    }
    var docs = new ArrayList<>(m.docs());
    var onDisk = new TreeMap<Path, List<Lsp.Edit>>();
    int places = 0;
    int files = 0;
    Optional<TextRange> caret = Optional.empty();
    for (var entry : edit.files().entrySet()) {
      int at = -1;
      for (int i = 0; i < docs.size(); i++) {
        if (docs.get(i).path().equals(Optional.of(entry.getKey()))
            && docs.get(i).asText().isPresent()) {
          at = i;
        }
      }
      if (at < 0) {
        onDisk.put(entry.getKey(), entry.getValue());
        continue;
      }
      var d = docs.get(at).asText().orElseThrow();
      var plain = Lsp.forDocument(entry.getValue());
      docs.set(at, d.text(Lsp.apply(d.text().toString(), plain)));
      if (at == m.active()) { // the caret keeps its place in the text, not its index
        int i = Lsp.mapIndex(d.text(), plain, d.caret().index());
        caret = Optional.of(new TextRange(i, i));
      }
      places += entry.getValue().size();
      files++;
    }
    var after = m.docs(docs, m.active()).notice("");
    if (caret.isPresent()) {
      after = after.found(caret);
    }
    if (onDisk.isEmpty()) {
      return finished(after, what, places, files, List.of(), then, env);
    }
    int openPlaces = places;
    int openFiles = files;
    var root = m.root();
    return Next.of(
        after.notice("Changing files\u2026"),
        Cmd.perform(
            () -> writeFiles(root, onDisk, env.languages()),
            r -> new EditWritten(what, openPlaces, openFiles, r, then)));
  }

  /**
   * Changes each file on disk; one that cannot be read or written is named, and the others still
   * change.
   */
  static final ReentrantLock DISK = new ReentrantLock();

  static Disked writeFiles(Path root, Map<Path, List<Lsp.Edit>> edits, LanguagePort port) {
    DISK.lock(); // one apply at a time: each reads, changes and writes a file whole
    try {
      int places = 0;
      int files = 0;
      var failed = new ArrayList<String>();
      var written = new ArrayList<Path>();
      for (var entry : edits.entrySet()) {
        try {
          Disk.edit(entry.getKey(), entry.getValue());
          places += entry.getValue().size();
          files++;
          written.add(entry.getKey());
        } catch (IOException | RuntimeException e) {
          failed.add(
              label(root, entry.getKey())
                  + " ("
                  + (e instanceof NoSuchFileException
                      ? "no such file"
                      : e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName())
                  + ")");
        }
      }
      try {
        port.changedOnDisk(written); // before the next apply: a server must know of this one first
      } catch (Exception e) {
        // the files are changed; a server that cannot be told learns of them when it next reads
        // them
      }
      return new Disked(places, files, failed);
    } finally {
      DISK.unlock();
    }
  }

  /**
   * The one notification of an applied edit, in numbers, and the command that goes with it if all
   * went well.
   */
  private static Next<Pad.Model, Pad.Msg> finished(
      Pad.Model m,
      String what,
      int places,
      int files,
      List<String> failed,
      Optional<Run> then,
      Pad.Env env) {
    var done = m.notice("");
    var counted =
        what
            + ": "
            + places
            + (places == 1 ? " place" : " places")
            + " in "
            + files
            + (files == 1 ? " file" : " files");
    if (!failed.isEmpty()) {
      return places == 0
          ? Toasts.show(
              done,
              Kit.Tone.ERROR,
              what + " failed",
              "Could not change " + String.join(", ", failed))
          : Toasts.show(
              done, Kit.Tone.WARNING, counted, "Could not change " + String.join(", ", failed));
    }
    var shown = Toasts.show(done, Kit.Tone.SUCCESS, counted, "");
    if (then.isEmpty()) {
      return shown;
    }
    var sent = sendCommand(shown.state(), then.get(), env);
    return Next.of(sent.state(), shown.cmd().combine(sent.cmd()));
  }

  static Next<Pad.Model, Pad.Msg> noServer(Pad.Model m) {
    if (m.textless()) { // a picture, or a file Lotuspad cannot show: no code to ask about
      return Next.of(m);
    }
    var name = m.doc().map(d -> Languages.of(d.name()).name()).orElse("this file");
    return Toasts.show(
        m,
        Kit.Tone.INFO,
        "No language server for " + name,
        "Install one and open the file again; see the README for the servers Lotuspad uses.");
  }

  private static List<Lsp.Diagnostic> problemsAt(State c, Pad.Doc d, int index) {
    var out = new ArrayList<Lsp.Diagnostic>();
    for (var p : c.of(d.path())) {
      int from = Lsp.index(d.text(), p.span().start());
      int to = Math.max(from + 1, Lsp.index(d.text(), p.span().end()));
      if (index >= from && index <= to) {
        out.add(p);
      }
    }
    return out;
  }

  private static Next<Pad.Model, Pad.Msg> complete(Pad.Model m, Pad.Doc d, Pad.Env env) {
    var file = d.path().get();
    int from = Lsp.wordStart(d.text(), d.caret().index());
    var pos = caret(d);
    return Next.of(
        m,
        Cmd.perform(
            () -> env.languages().complete(file, pos), r -> new Completed(d.id(), from, r)));
  }

  /**
   * Asks the server to fill in the completion chosen in the list {@code m} shows, when it can say
   * more of it: its documentation and detail, beside the list, and the edits that go with it.
   */
  private static Cmd<Pad.Msg> resolveChosen(Pad.Model m, Pad.Env env) {
    if (!(m.code().popup().orElse(null) instanceof Completions list)) {
      return Cmd.none();
    }
    var d = m.doc().filter(x -> x.id() == list.doc() && x.path().isPresent());
    var chosen =
        d.flatMap(x -> list.chosen(x.text(), x.caret().index())).filter(Lsp.Completion::unresolved);
    if (chosen.isEmpty()) {
      return Cmd.none();
    }
    var file = d.get().path().get();
    var item = chosen.get();
    return Cmd.perform(
        () -> env.languages().resolve(file, item), r -> new Resolved(list.doc(), item.ref(), r));
  }

  /**
   * Types completion {@code i} of the list shown. One the server has not yet said everything of
   * (the import a Java class needs comes only when it is resolved) is typed at once and resolved
   * after, its edits made by {@link Imports}.
   */
  private static Next<Pad.Model, Pad.Msg> accept(
      Pad.Model m, Completions list, int i, Pad.Env env) {
    var d = m.doc().filter(x -> x.id() == list.doc());
    if (d.isEmpty()) {
      return Next.of(m.code(m.code().popup(Optional.empty())));
    }
    var shown = list.shown(d.get().text(), d.get().caret().index());
    if (i < 0 || i >= shown.size()) {
      return Next.of(m.code(m.code().popup(Optional.empty())));
    }
    var item = shown.get(i);
    var done = Lsp.accept(d.get().text().toString(), list.from(), d.get().caret().index(), item);
    var text = Rope.of(done.text());
    int start = done.caret() - item.insert().length();
    var stops = Tabstops.of(list.doc(), start, item.stops());
    var selected = stops.map(Tabstops::current).orElse(new TextRange(done.caret(), done.caret()));
    var typed =
        m.doc(d.get().text(text))
            .code(m.code().popup(Optional.empty()).typed(false).tabstops(stops))
            .found(Optional.of(selected));
    var then = followUp(typed, typed.doc().orElseThrow(), selected.end(), item, env);
    if (!item.unresolved() || !item.also().isEmpty() || d.get().path().isEmpty()) {
      return then;
    }
    var file = d.get().path().get();
    return Next.of(
        then.state(),
        then.cmd()
            .combine(
                Cmd.perform(
                    () -> env.languages().resolve(file, item),
                    r -> new Imports(list.doc(), start, done.caret(), text, r))));
  }

  /**
   * What a completion's command asks of the editor once it is typed, with the caret at {@code
   * caret}: the signature of the call it opened, or completions again; nothing else (a command for
   * the server alone is not run).
   */
  private static Next<Pad.Model, Pad.Msg> followUp(
      Pad.Model m, Pad.Doc d, int caret, Lsp.Completion item, Pad.Env env) {
    if (d.path().isEmpty() || !served(d, env)) {
      return Next.of(m);
    }
    var file = d.path().get();
    var text = d.text();
    var pos = Lsp.pos(text, caret);
    if (item.asksSignature() && m.prefs().options().bool("auto_signature_help")) {
      return Next.of(
          m,
          Cmd.perform(
              () -> env.languages().signature(file, pos),
              r -> new Signed(d.id(), text, caret, false, r)));
    }
    if (item.asksCompletions()) {
      int from = Lsp.wordStart(text, caret);
      return Next.of(
          m,
          Cmd.perform(
              () -> env.languages().complete(file, pos), r -> new Completed(d.id(), from, r)));
    }
    return Next.of(m);
  }

  /** Makes the edits a late answer gives for a completion already typed (see {@link Imports}). */
  private static Next<Pad.Model, Pad.Msg> imports(
      Pad.Model m, int doc, int start, int caret, Rope accepted, Result<Lsp.Completion> item) {
    var d = m.doc().filter(x -> x.id() == doc);
    var also = item.fold(Lsp.Completion::also, e -> List.<Lsp.Edit>of());
    if (d.isEmpty()
        || also.isEmpty()
        || start > d.get().text().length()
        || d.get().text().commonPrefix(accepted) < start) {
      return Next.of(m);
    }
    int at = d.get().text().equals(accepted) ? caret : d.get().caret().index();
    var done = Lsp.late(d.get().text().toString(), start, at, also);
    if (done.text().length() == d.get().text().length()
        && done.text().contentEquals(d.get().text())) {
      return Next.of(m);
    }
    int by = done.text().length() - d.get().text().length();
    var stops = m.code().tabstops().filter(t -> t.doc() == doc).map(t -> t.shifted(by));
    var shown = m.doc(d.get().text(Rope.of(done.text())));
    if (stops.isPresent()) { // the snippet keeps its place selected
      return Next.of(
          shown.code(m.code().tabstops(stops)).found(Optional.of(stops.get().current())));
    }
    return Next.of(shown.found(Optional.of(new TextRange(done.caret(), done.caret()))));
  }

  /** Selects place {@code t.current()} of the snippet being filled in. */
  private static Next<Pad.Model, Pad.Msg> visit(Pad.Model m, Tabstops t) {
    if (m.doc().filter(d -> d.id() == t.doc()).isEmpty()) {
      return Next.of(m.code(m.code().tabstops(Optional.empty())));
    }
    return Next.of(m.code(m.code().tabstops(Optional.of(t))).found(Optional.of(t.current())));
  }

  /** Selects a place waiting for its file, once that file is shown. */
  static Pad.Model reveal(Pad.Model m) {
    var c = m.code();
    if (c.reveal().isEmpty()
        || m.doc()
            .flatMap(Pad.Doc::path)
            .filter(p -> p.equals(c.reveal().get().file()))
            .isEmpty()) {
      return m;
    }
    var d = m.doc().get();
    var span = c.reveal().get().span();
    int from = Lsp.index(d.text(), span.start());
    int to = Math.max(from, Lsp.index(d.text(), span.end()));
    return m.code(c.reveal(Optional.empty())).found(Optional.of(new TextRange(from, to)));
  }

  // ---- following the editor ----------------------------------------------------------------

  /**
   * What the language features do after the editor handled {@code msg}: keep the servers' copies of
   * the documents in step (open, change, save, close), ask for completions after a typed character,
   * close popups the user moved away from, and select a place waiting for its file.
   */
  static Next<Pad.Model, Pad.Msg> follow(
      Pad.Model before, Pad.Msg msg, Next<Pad.Model, Pad.Msg> next, Pad.Env env) {
    var synced = sync(before, Symbols.settle(reveal(next.state())), env);
    var m = synced.state();
    Cmd<Pad.Msg> cmd = next.cmd().combine(synced.cmd());
    var c = m.code();
    switch (msg) {
      case Pad.Edit(var change) -> {
        var was = before.doc().map(Pad.Doc::text).orElse(Rope.empty());
        var text = change.after();
        var pairs =
            before
                .doc()
                .filter(_ -> before.prefs().autoClose())
                .map(d -> Languages.of(d.name()).syntax())
                .orElse(Syntax.NONE);
        m =
            m.code(
                c.typed(typedOne(was, text, pairs))
                    .highlights(Optional.empty()) // the old uses are stale
                    .tabstops(
                        c.tabstops()
                            .filter(t -> before.doc().filter(d -> d.id() == t.doc()).isPresent())
                            .map(t -> t.through(change.delta()))));
        m =
            hover(m.code()).isPresent()
                ? m.code(m.code().popup(Optional.empty()))
                : m; // typing closes a hover card
      }
      case Pad.Caret(var at) -> {
        var d = m.doc();
        boolean typed = c.typed();
        m =
            m.code(
                c.typed(false)
                    .tabstops(
                        c.tabstops()
                            .filter(t ->
                                d.filter(x -> x.id() == t.doc()).isPresent()
                                    && t.holds(at.index()))));
        if (d.isPresent()
            && served(d.get(), env)) { // the other uses of what the caret is on, once it rests
          cmd =
              cmd.combine(
                  Cmd.after(
                      HIGHLIGHT_REST, new HighlightDue(d.get().id(), d.get().caret().index())));
        }
        if (d.isPresent()
            && typed
            && at.index() > 0
            && at.index() <= d.get().text().length()
            && m.prefs().options().bool("show_completions_on_input")
            && Lsp.triggers(d.get().text().charAt(at.index() - 1))
            && served(d.get(), env)) {
          var asked = complete(m, d.get(), env);
          return Next.of(asked.state(), cmd.combine(asked.cmd()));
        }
        var text = d.map(Pad.Doc::text).orElse(Rope.empty());
        int index = Math.clamp(at.index(), 0, text.length());
        char prev = index > 0 ? text.charAt(index - 1) : '\0';
        if (c.popup().filter(p -> p instanceof Signature).isPresent()) {
          var shown = (Signature) c.popup().get();
          boolean closed = prev == ')' && (typed || steppedOver(before.doc(), d, at));
          if (Lsp.pos(text, index).line() != shown.line() || closed) {
            m = closeSignature(m); // the caret left the call's line, or the call closed
          }
        } else if (c.popup().isPresent() && !(typed && c.popup().get() instanceof Completions)) {
          m = m.code(m.code().popup(Optional.empty())); // the caret moved on its own: close
        }
        if (typed
            && m.code().popup().orElse(null)
                instanceof Completions) { // another row may be chosen now
          cmd = cmd.combine(resolveChosen(m, env));
        }
        if (d.isPresent()
            && typed
            && (prev == '(' || prev == ',')
            && served(d.get(), env)
            && m.prefs().options().bool("auto_signature_help")
            && !(m.code().popup().orElse(null) instanceof Completions)) {
          var asked = askSignature(m, d.get(), false, env);
          return Next.of(asked.state(), cmd.combine(asked.cmd()));
        }
      }
      case Pad.Show _,
          Pad.Cycle _,
          Pad.Close _,
          Pad.CloseActive _,
          Pad.Save _,
          Harness.ShowView _ ->
          m = m.code(c.popup(Optional.empty()).highlights(Optional.empty()));
      default -> {}
    }
    var shown = m.doc().map(Pad.Doc::id).orElse(-1);
    if (hover(m.code())
        .filter(h -> h.doc() != shown)
        .isPresent()) { // another tab: its card does not follow
      m = m.code(m.code().popup(Optional.empty()));
    }
    return Next.of(m, cmd);
  }

  /**
   * Whether the caret moved one character forward over a {@code )} in the same text: what typing
   * the {@code )} does when auto-close already put one there, so no edit is sent for it.
   */
  private static boolean steppedOver(Optional<Pad.Doc> was, Optional<Pad.Doc> now, Position at) {
    if (was.isEmpty()
        || now.isEmpty()
        || was.get().id() != now.get().id()
        || !was.get().text().equals(now.get().text())
        || at.selected() != 0) {
      return false;
    }
    int from = was.get().caret().index();
    return at.index() == from + 1
        && from >= 0
        && from < was.get().text().length()
        && was.get().text().charAt(from) == ')';
  }

  /**
   * Whether {@code now} is {@code was} with one character typed: one character longer, or two
   * longer when the two are an opener and the closer typing added with it, or a quote and its twin.
   */
  static boolean typedOne(CharSequence was, CharSequence now, Syntax pairs) {
    if (now.length() == was.length() + 1) {
      return true;
    }
    if (now.length() != was.length() + 2) {
      return false;
    }
    var w = Chars.rope(was);
    var n = Chars.rope(now);
    int common = w.commonPrefix(n);
    for (int at = Math.max(0, common - 1); at <= common; at++) {
      char c = n.charAt(at);
      if ((pairs.isOpener(c) || pairs.isQuote(c))
          && n.charAt(at + 1) == pairs.closerOf(c)
          && n.slice(0, at).concat(n.slice(at + 2, n.length())).equals(w)) {
        return true;
      }
    }
    return false;
  }

  /** The servers' updates for the documents that opened, changed, were saved or closed. */
  private static Next<Pad.Model, Pad.Msg> sync(Pad.Model before, Pad.Model after, Pad.Env env) {
    return sync(byPath(before), byPath(after), after, env);
  }

  /**
   * Sends the servers what changed from the documents {@code was} to {@code now}, which {@code
   * after} shows.
   */
  private static Next<Pad.Model, Pad.Msg> sync(
      Map<Path, Pad.Doc> was, Map<Path, Pad.Doc> now, Pad.Model after, Pad.Env env) {
    var port = env.languages();
    if (port == LanguagePort.NONE) {
      return Next.of(after);
    }
    var work = new ArrayList<Menus.Work>();
    long seq = after.code().seq();
    var missing = new LinkedHashMap<String, LanguagePort.Missing>();
    for (var e : now.entrySet()) {
      var file = e.getKey();
      var d = e.getValue();
      if (port.language(file).isEmpty()) {
        if (!was.containsKey(file)) {
          port.missing(file)
              .filter(x -> !after.code().status().containsKey(x.language()))
              .ifPresent(x -> missing.putIfAbsent(x.language(), x));
        }
        continue;
      }
      var old = was.get(file);
      var root = after.root();
      if (old == null) {
        long n = ++seq;
        work.add(() -> port.open(root, file, d.text().toString(), n));
      } else {
        if (!old.text().equals(d.text())) {
          long n = ++seq;
          work.add(() -> port.change(root, file, d.text(), n));
        }
        if (!old.saved().equals(d.saved()) && !d.dirty()) {
          long n = ++seq;
          work.add(() -> port.save(file, n));
        }
      }
    }
    for (var file : was.keySet()) {
      if (!now.containsKey(file) && port.language(file).isPresent()) {
        long n = ++seq;
        work.add(() -> port.close(file, n));
      }
    }
    var told = told(after, missing.values(), env);
    if (work.isEmpty()) {
      return told;
    }
    var m = told.state();
    return Next.of(
        m.code(m.code().seq(seq)),
        told.cmd()
            .combine(
                Cmd.perform(
                    () -> {
                      for (var w : work) {
                        w.run();
                      }
                      return true;
                    },
                    Synced::new)));
  }

  /**
   * Says, once per language, that no server serves a file just opened, with a button that installs
   * one where Lotuspad knows how on this platform.
   */
  private static Next<Pad.Model, Pad.Msg> told(
      Pad.Model m, Collection<LanguagePort.Missing> missing, Pad.Env env) {
    Next<Pad.Model, Pad.Msg> out = Next.of(m);
    for (var x : missing) {
      if (x.auto()) { // built in: fetched by itself, with a toast that shows how far it is
        var fetching = Servers.begin(out.state(), x.language(), env);
        out = Next.of(fetching.state(), out.cmd().combine(fetching.cmd()));
        continue;
      }
      var noted =
          out.state()
              .code(
                  out.state()
                      .code()
                      .status(
                          x.language(),
                          Lsp.Status.missing(
                                  x.language(), x.install().orElse("install " + x.server()))
                              .text()));
      Next<Pad.Model, Pad.Msg> toast;
      if (x.managed()) { // Lotuspad can fetch it, when the user says so
        var name =
            ServerSources.of(x.language()).map(ServerSources.Source::name).orElse(x.server());
        toast =
            Toasts.show(
                noted,
                Kit.Tone.INFO,
                "No language server for " + x.language(),
                "Lotuspad can download " + name + " and keep it up to date.",
                Optional.of(new Toasts.Action("Install", new Servers.Install(x.language()))));
      } else {
        toast =
            Toasts.show(
                noted,
                Kit.Tone.INFO,
                "No language server for " + x.language(),
                x.install()
                    .map(line -> "Lotuspad can install " + x.server() + " with: " + line)
                    .orElse("Install " + x.server() + " and Lotuspad starts it for these files."),
                x.install()
                    .map(line ->
                        new Toasts.Action("Install", new InstallServer(x.language(), line))));
      }
      out = Next.of(toast.state(), out.cmd().combine(toast.cmd()));
    }
    return out;
  }

  private static Map<Path, Pad.Doc> byPath(Pad.Model m) {
    var out = new HashMap<Path, Pad.Doc>();
    for (var d : m.texts()) {
      d.path().ifPresent(p -> out.put(p, d));
    }
    return out;
  }

  /** Follow the servers' reports: start once, at launch. */
  static Cmd<Pad.Msg> events(Pad.Env env) {
    return Cmd.stream(
        emit -> env.languages().events(e -> emit.accept(new Event(e))), EventsEnded::new);
  }

  // ---- views -------------------------------------------------------------------------------

  /**
   * The editor with the shown document's problems underlined, and the hooks for completion and
   * hover.
   */
  static Node.Editor<Pad.Msg> decorate(
      Node.Editor<Pad.Msg> editor, Pad.Model m, Pad.Doc d, Theme t) {
    var squiggles = new ArrayList<Squiggle>();
    var shown = shownProblems(m.code().of(d.path()), m.prefs());
    for (var p : shown) {
      int from = Lsp.index(d.text(), p.span().start());
      int to = Math.max(from, Lsp.index(d.text(), p.span().end()));
      squiggles.add(new Squiggle(new TextRange(from, to), color(p.severity(), t)));
    }
    editor = editor.squiggles(squiggles).onCaretAt(CaretAt::new);
    if (m.prefs().options().bool("diagnostics.inline.enabled")) {
      editor = editor.notes(notes(shown, d.text(), t));
    }
    if (m.prefs().options().bool("hover_popover_enabled")) {
      editor = editor.onHover(Hovered::new).onHoverMove(HoverMoved::new);
    }
    editor =
        editor
            .onCommandClick(CommandClicked::new)
            .onCommandOver(LinkOver::new)
            .link(
                m.code().link().filter(l -> l.doc() == d.id()).map(Link::range),
                Style.empty().color(t.info()))
            .tint(
                m.code()
                    .popup()
                    .filter(p -> p instanceof Hover)
                    .map(p -> (Hover) p)
                    .filter(h -> h.doc() == d.id())
                    .flatMap(Hover::tinted)
                    .map(r -> new Tint(r, t.info().withAlpha(0.18))));
    var keys = new HashMap<String, Pad.Msg>(optionLetters(m));
    if (m.code()
        .popup()
        .filter(p -> p instanceof Completions)
        .isPresent()) { // the list takes these keys
      keys.putAll(
          Map.of(
              "up",
              new Move(-1),
              "down",
              new Move(1),
              "enter",
              new Accept(),
              "tab",
              new Accept(),
              "escape",
              new Dismiss()));
    } else if (m.code()
        .popup()
        .filter(p -> p instanceof Signature || p instanceof Hover h && h.visible())
        .isPresent()) {
      keys.put("escape", new Dismiss());
    } else if (m.code()
        .popup()
        .filter(p -> p instanceof Actions)
        .isPresent()) { // the action list, likewise
      keys.putAll(
          Map.of(
              "up",
              new ActionMove(-1),
              "down",
              new ActionMove(1),
              "enter",
              new ActionPick(),
              "tab",
              new ActionPick(),
              "escape",
              new Dismiss()));
    } else if (m.code()
        .tabstops()
        .filter(s -> s.doc() == d.id())
        .isPresent()) { // Tab walks the snippet
      keys.putAll(
          Map.of("tab", new NextStop(), "shift-tab", new PreviousStop(), "escape", new Dismiss()));
    } else if (LspPolicy.waiting(
        m.notice())) { // a question the user asked for waits: Escape cancels it
      keys.put("escape", new CancelAsk());
    }
    return editor.captures(keys);
  }

  /**
   * The problems the editor shows: those at least as serious as {@code diagnostics_max_severity}.
   */
  static List<Lsp.Diagnostic> shownProblems(List<Lsp.Diagnostic> all, Prefs p) {
    var most = p.options().text("diagnostics_max_severity");
    if (most.equals("all")) {
      return all;
    }
    if (most.equals("off")) {
      return List.of();
    }
    var least = Lsp.Severity.valueOf(most.toUpperCase(Locale.ROOT));
    return all.stream().filter(x -> x.severity().ordinal() <= least.ordinal()).toList();
  }

  /** Each line's most serious problem, its message's first line, to write after the line. */
  static List<Ghost> notes(List<Lsp.Diagnostic> problems, Rope text, Theme t) {
    return problems.stream()
        .sorted(Comparator.comparingInt(x -> x.severity().ordinal()))
        .map(x -> {
          var message = x.message().strip().lines().findFirst().orElse("");
          if (message.length() > NOTE_LENGTH) {
            message = message.substring(0, NOTE_LENGTH - 1) + "\u2026";
          }
          return new Ghost(
              Math.min(Lsp.index(text, x.span().start()), text.length()),
              message,
              color(x.severity(), t).withAlpha(0.8));
        })
        .filter(g -> !g.text().isEmpty())
        .toList();
  }

  /** The most characters of a problem's message written after its line. */
  static final int NOTE_LENGTH = 120;

  /**
   * The key map's Option-letter bindings (Shift-Option-F, Shift-Option-H) with their messages.
   * Option-letters type characters on macOS, so a focused editor takes them for text unless it
   * hands them over itself, as a capture.
   */
  private static Map<String, Pad.Msg> optionLetters(Pad.Model m) {
    var out = new HashMap<String, Pad.Msg>();
    for (var key : PadCommands.REGISTRY.keys(m.keymap(), Keymap.Context.APP, m)) {
      if (key.keystroke().contains(" ")) {
        continue; // a sequence starts with the chord key, which text never takes
      }
      var stroke = Keystroke.parse(key.keystroke(), Platform.current());
      if (stroke.key().printable() && !stroke.isShortcut() && stroke.has(Modifier.ALT)) {
        out.put(key.keystroke(), key.message());
      }
    }
    return out;
  }

  static Color color(Lsp.Severity s, Theme t) {
    return switch (s) {
      case ERROR -> t.destructive();
      case WARNING -> t.warning();
      case INFO, HINT -> t.info();
    };
  }

  private static Icon icon(Lsp.Severity s) {
    return switch (s) {
      case ERROR -> Icons.X;
      case WARNING -> Icons.WARNING;
      case INFO, HINT -> Icons.INFO;
    };
  }

  /**
   * The status of the language server for this file ({@code language id, text}), if one has said
   * anything.
   */
  static Optional<Map.Entry<String, String>> serverFor(Pad.Model m, Pad.Doc d) {
    var language =
        d.path()
            .map(p -> Languages.of(p.getFileName().toString()).name().toLowerCase(Locale.ROOT))
            .orElse("");
    return m.code().status().entrySet().stream()
        .filter(e -> e.getKey().equalsIgnoreCase(language) || language.startsWith(e.getKey()))
        .findFirst()
        .map(e -> Map.entry(e.getKey(), e.getValue()));
  }

  /** Ask the server for the uses of the symbol at the caret, to be shown as {@code where} says. */
  private static Next<Pad.Model, Pad.Msg> askReferences(
      Pad.Model m, References.Where where, Pad.Env env) {
    var port = env.languages();
    return m.doc()
        .filter(d -> served(d, env))
        .map(d -> {
          var asking = m.notice(LspPolicy.Kind.REFERENCES.progress());
          var file = d.path().get();
          var pos = caret(d);
          var q =
              new References.Query(
                  References.Kind.REFERENCES, "reference", "References", symbolAt(d), file, pos);
          var open = References.openTexts(m);
          var root = m.root();
          int origin = d.id();
          return Next.<Pad.Model, Pad.Msg>of(
              asking,
              Cmd.perform(
                  () -> References.loadPlaces(port.references(file, pos), q, root, open),
                  r -> new References.Found(q, origin, where, r)));
        })
        .orElse(noServer(m));
  }

  /** The list bar: each commit of a file. */
  static Node.Box<Pad.Msg> references(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    String title;
    int count;
    switch (m.code().refs()) {
      case Nothing _ -> {
        title = "";
        count = 0;
      }
      case Commits history -> {
        title = "History of " + history.path();
        count = history.commits().size();
        rows.addAll(FileGit.rows(history, k));
      }
    }
    var head =
        ui.row(
                k.text(title, Type.SM).fontWeight(FontWeight.MEDIUM),
                k.text(String.valueOf(count), Type.XS).color(t.mutedForeground()),
                ui.spacer(),
                k.button("\u00d7", new Pad.PanelClose(), Kit.Variant.GHOST, Kit.Size.SM))
            .gap(t.space(2))
            .align(Align.CENTER);
    return ui.column(
            head,
            ui.column(rows)
                .gap(t.space(0.25f))
                .scrollY()
                .height(Math.min(240, listHeight(k, count))))
        .gap(t.space(1));
  }

  /** The completion list or hover card, over everything, if one is open. */
  static Optional<Node<Pad.Msg>> layer(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var popup = m.code().popup();
    if (popup.isEmpty() || m.harness().view() != Harness.View.EDITOR || m.doc().isEmpty()) {
      return Optional.empty();
    }
    var d = m.doc().get();
    return switch (popup.get()) {
      case Completions list -> {
        var shown = list.shown(d.text(), d.caret().index());
        if (shown.isEmpty()) {
          yield Optional.empty();
        }
        int n = Math.min(SHOWN, shown.size());
        int first = Math.clamp(list.selected() - n + 1, 0, Math.max(0, shown.size() - n));
        var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (int i = first; i < first + n; i++) {
          var c = shown.get(i);
          boolean chosen = i == list.selected();
          var row =
              k.item(
                      Kit.Size.DEFAULT,
                      chosen,
                      List.of(
                          k.icon(kindIcon(c.kind()), 14).color(kindColor(c.kind(), t)),
                          k.text(c.label(), Type.SM)
                              .fontFamily(t.fonts().mono())
                              .color(t.foreground())
                              .maxLines(1)
                              .grow(1),
                          k.text(c.detail(), Type.XS)
                              .color(t.mutedForeground())
                              .maxLines(1)
                              .maxWidth(180)))
                  .onPress(new AcceptAt(i));
          rows.add(row.key(c.label() + "#" + i));
        }
        float width = 420;
        float height = n * k.metrics(Kit.Size.DEFAULT).height() + 10;
        var panel =
            ui.column(rows)
                .width(width)
                .padding(Insets.all(4))
                .radius(t.radiusMd())
                .border(1, t.border())
                .background(t.card())
                .shadow(k.shadowLg())
                .clip();
        var chosen = list.selected() < shown.size() ? shown.get(list.selected()) : null;
        if (chosen == null || chosen.doc().isBlank()) {
          yield Optional.of(k.popover(list.at(), width, height, panel, new Dismiss()));
        }
        var font = codeFont(m, k);
        var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
        if (!chosen.detail().isBlank()) {
          parts.add(
              k.text(chosen.detail(), Type.SM)
                  .style(font)
                  .color(t.mutedForeground())
                  .key("detail"));
        }
        parts.add(markdown(chosen.doc(), font, m.colours(t), k).key("doc"));
        var docs =
            ui.column(parts)
                .gap(t.space(2))
                .width(DOC_WIDTH)
                .maxHeight(Math.max(height, DOC_HEIGHT))
                .scrollY()
                .padding(Insets.all(t.space(3)))
                .radius(t.radiusMd())
                .border(1, t.border())
                .background(t.card())
                .shadow(k.shadowLg())
                .selectable()
                .key("completion-doc");
        var both = ui.row(panel.key("completion-list"), docs).gap(t.space(1)).align(Align.START);
        yield Optional.of(
            k.popover(
                list.at(),
                width + t.space(1) + DOC_WIDTH,
                Math.max(height, DOC_HEIGHT),
                both,
                new Dismiss()));
      }
      case Actions list -> Optional.of(actionList(list, k));
      case Signature shown -> Optional.of(signatureCard(shown, codeFont(m, k), m.colours(t), k));
      case Hover hover ->
          hover.visible() && hover.doc() == d.id()
              ? Optional.of(hoverCard(hover, codeFont(m, k), m.colours(t), k))
              : Optional.empty();
    };
  }

  /**
   * The code's font: its family and size as the editor draws them, for the text of the cards over
   * it, so a signature or a line of documentation reads as the code it is about does.
   */
  static Style codeFont(Pad.Model m, Kit<Pad.Msg> k) {
    return EditorLook.face(m.prefs(), k.theme()).lineHeight(1.5f);
  }

  /**
   * The hover card: problems, then the server's text read as Markdown, in the code's font ({@code
   * font}), in a column that scrolls past {@link #CARD_HEIGHT}. Unlike the other popups it takes
   * the pointer, so it can be read, scrolled, clicked and selected (drag over it, ⌘C), and a copy
   * button takes the whole text; the layer around it still lets the pointer through to the code.
   */
  private static Node<Pad.Msg> hoverCard(
      Hover hover, Style font, SyntaxTheme syntax, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var p : hover.problems()) {
      parts.add(
          ui.row(
                  k.icon(icon(p.severity()), 14).color(color(p.severity(), t)),
                  k.text(
                          p.message() + (p.source().isEmpty() ? "" : "  (" + p.source() + ")"),
                          Type.SM)
                      .style(font)
                      .color(t.foreground())
                      .grow(1))
              .gap(t.space(2))
              .key("p" + parts.size()));
    }
    if (!hover.text().isEmpty()) {
      if (!parts.isEmpty()) {
        parts.add(k.separator().key("sep"));
      }
      parts.add(markdown(hover.text(), font, syntax, k).key("doc"));
    }
    var copied = new ArrayList<String>();
    hover.problems().forEach(p -> copied.add(p.message()));
    if (!hover.text().isEmpty()) {
      copied.add(Markdown.shownBlocks(Markdown.read(hover.text())));
    }
    if (!copied.isEmpty()) { // in the first line's corner, beside what it copies
      var copy =
          k.iconButton(Icons.COPY, new Menus.Copy(String.join("\n\n", copied)), Kit.Size.XS)
              .key("copy");
      var first = parts.removeFirst();
      // from no width, growing: a long unbreakable name in the text breaks at the card's edge
      // instead of
      // widening the row past it (a row never shrinks a child below its longest word)
      parts.addFirst(
          ui.row(ui.column(first).width(0).grow(1), copy)
              .gap(t.space(2))
              .align(Align.START)
              .key("first"));
    }
    float margin = t.space(2);
    float width = Math.min(CARD_WIDTH, hover.at().width() - 2 * margin);
    var panel =
        ui.column(parts)
            .gap(t.space(2))
            .width(width)
            .maxHeight(CARD_HEIGHT)
            .scrollY()
            .padding(Insets.all(t.space(3)))
            .radius(t.radiusMd())
            .border(1, t.border())
            .background(t.card())
            .shadow(k.shadowLg())
            .passThrough(false)
            .selectable()
            .onHoverChange(CardOver::new)
            .enter(Motion.pop())
            .exit(Motion.leave(Motion.pop()));
    var at = hover.at();
    var guess =
        Math.min(
            CARD_HEIGHT, 40 + 22 * hover.text().lines().count() + 24 * hover.problems().size());
    var place = at.place(width, guess, margin);
    var layer =
        place[1] >= at.y() + at.spanY()
            ? ui.column(ui.row(panel)).padding(Insets.of(place[1], 0, 0, place[0]))
            : ui.column(ui.spacer(), ui.row(panel))
                .padding(
                    Insets.of(
                        0,
                        0,
                        at.height() - at.y() + 4,
                        place[0])); // as high as the text, whatever its height
    return layer.passThrough(true);
  }

  /** The signature card: its label in the code font, then its documentation. */
  private static Node<Pad.Msg> signatureCard(
      Signature shown, Style font, SyntaxTheme syntax, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var doc = shown.sig().doc();
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    parts.add(k.text(shown.sig().label(), Type.SM).style(font).color(t.foreground()).key("label"));
    if (!doc.isEmpty()) {
      var lines = doc.lines().toList();
      var cut = lines.size() > 12 ? String.join("\n", lines.subList(0, 12)) + "\n…" : doc;
      parts.add(k.separator().key("sep"));
      parts.add(markdown(cut, font, syntax, k).key("doc"));
    }
    float width = 480;
    var panel =
        ui.column(parts)
            .gap(t.space(2))
            .width(width)
            .padding(Insets.all(t.space(3)))
            .radius(t.radiusMd())
            .border(1, t.border())
            .background(t.card())
            .shadow(k.shadowLg())
            .enter(Motion.pop())
            .exit(Motion.leave(Motion.pop()));
    var place = shown.at().place(width, Math.min(320, 40 + 22 * doc.lines().count()), t.space(2));
    // the pointer goes through it, as over a hover card
    return ui.column(ui.row(panel)).padding(Insets.of(place[1], 0, 0, place[0])).passThrough(true);
  }

  /** The rename bar: the name now, a field for the new one, Enter renames. */
  static Node.Box<Pad.Msg> renameBar(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var was = m.code().renaming().map(Renaming::name).orElse("");
    // a one-line editor, not an input: an editor takes a selection request, so the bar opens with
    // the old
    // name selected and typing replaces it
    var editor =
        ui.editor(m.query(), RenameText::new)
            .label("New name")
            .lineNumbers(false)
            .autofocus(true)
            .captures(
                Map.<String, Pad.Msg>of(
                    "enter", new RenameConfirm(), "escape", new Pad.PanelClose()));
    if (m.code().renaming().isPresent()) {
      editor = editor.select(new TextRange(0, was.length()), m.code().renaming().get());
    }
    var field = k.framed(k.lineEditor(editor, Kit.Size.SM).key("rename-text"), Kit.Size.SM);
    return ui.row(
            k.text("Rename " + was + " to", Type.SM).fontWeight(FontWeight.MEDIUM).maxLines(1),
            field.grow(1),
            k.button("Rename", new RenameConfirm(), Kit.Variant.PRIMARY, Kit.Size.SM),
            k.button("Cancel", new Pad.PanelClose(), Kit.Variant.GHOST, Kit.Size.SM))
        .gap(t.space(2))
        .align(Align.CENTER)
        .onKey("enter", new RenameConfirm());
  }

  /**
   * The code action list, built as the completion list is: a row each, the chosen one raised, a
   * click picks.
   */
  private static Node<Pad.Msg> actionList(Actions list, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    int n = Math.min(SHOWN, list.all().size());
    int first = Math.clamp(list.selected() - n + 1, 0, Math.max(0, list.all().size() - n));
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (int i = first; i < first + n; i++) {
      var a = list.all().get(i);
      var row =
          k.item(
                  Kit.Size.DEFAULT,
                  i == list.selected(),
                  List.of(
                      k.icon(a.quickFix() ? Icons.ZAP : Icons.SPARKLES, 14)
                          .color(a.quickFix() ? t.warning() : t.mutedForeground()),
                      k.text(a.title(), Type.SM).color(t.foreground()).maxLines(1).grow(1)))
              .onPress(new ActionPickAt(i));
      rows.add(row.key(a.title() + "#" + i));
    }
    float width = 420;
    float height = n * k.metrics(Kit.Size.DEFAULT).height() + 10;
    var panel =
        ui.column(rows)
            .width(width)
            .padding(Insets.all(4))
            .radius(t.radiusMd())
            .border(1, t.border())
            .background(t.card())
            .shadow(k.shadowLg())
            .clip();
    return k.popover(list.at(), width, height, panel, new Dismiss());
  }

  /**
   * How tall a list of {@code n} rows (at least one) is, with the gaps the lists leave between
   * them.
   */
  private static float listHeight(Kit<Pad.Msg> k, int n) {
    return Math.max(1, n) * (k.metrics(Kit.Size.DEFAULT).height() + k.theme().space(0.25f));
  }

  /** The most lines of a document the card lays out. */
  private static final int DOC_LINES = 400;

  /**
   * Hover text drawn from {@link Markdown#read} by {@link MarkdownView}: a link in the link colour
   * that sends {@link OpenLink}, code as the editor shows it ({@link #fence}).
   */
  static Node<Pad.Msg> markdown(String text, Style font, SyntaxTheme syntax, Kit<Pad.Msg> k) {
    var t = k.theme();
    var lines = text.lines().toList();
    var cut =
        lines.size() > DOC_LINES
            ? String.join("\n", lines.subList(0, DOC_LINES)) + "\n\u2026"
            : text;
    var look =
        new MarkdownView.Look(Type.SM, (f, i) -> fence(f, font, syntax, k), OpenLink::new, font);
    return MarkdownView.blocks(Markdown.read(cut), look, k).gap(t.space(2));
  }

  /**
   * A fenced block of a card in the code's font and the editor's syntax colours on the editor's
   * ground, its long lines wrapping between words.
   */
  static Node<Pad.Msg> fence(Markdown.Fence f, Style font, SyntaxTheme syntax, Kit<Pad.Msg> k) {
    var t = k.theme();
    var ink = syntax.foreground().orElse(t.foreground());
    var highlighter = Languages.highlighter(Languages.ofFence(f.language()), syntax);
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    int state = Highlighter.START;
    var lines = f.text().split("\n", -1);
    for (int n = 0; n < lines.length; n++) {
      var line = highlighter.line(lines[n], state);
      state = line.end();
      rows.add(codeLine(lines[n], line.tokens(), font, ink, k).key(n));
    }
    return k.ui()
        .column(rows)
        .padding(Insets.all(t.space(2)))
        .radius(t.radiusSm())
        .background(syntax.background().orElse(t.muted()));
  }

  /**
   * One line of code in a wrapping row of pieces: a piece ends where its colour changes, after a
   * space, a dot or a comma, and before a parenthesis, so a long qualified name breaks between its
   * parts; the line's indent is a piece of its own.
   */
  private static Node<Pad.Msg> codeLine(
      String line, List<Highlighter.Token> tokens, Style font, Color ink, Kit<Pad.Msg> k) {
    var styles = new Style[line.length()];
    for (var token : tokens) {
      for (int i = token.start(); i < Math.min(token.end(), line.length()); i++) {
        styles[i] = token.style();
      }
    }
    var pieces = new ArrayList<Node.Keyed<Pad.Msg>>();
    int indent = 0;
    while (indent < line.length() && line.charAt(indent) == ' ') {
      indent++;
    }
    if (indent > 0) {
      pieces.add(codeRun(line.substring(0, indent), null, font, ink, k).key(0));
    }
    int i = indent;
    while (i < line.length()) {
      int j = i + 1;
      while (j < line.length() && !codeBreak(line, styles, j)) {
        j++;
      }
      while (j < line.length() && line.charAt(j) == ' ') {
        j++;
      }
      pieces.add(codeRun(line.substring(i, j), styles[i], font, ink, k).key(pieces.size()));
      i = j;
    }
    if (pieces.isEmpty()) {
      pieces.add(codeRun(" ", null, font, ink, k).key(0));
    }
    return k.ui().row(pieces).wraps();
  }

  /** Whether a piece of {@code line} ends before index {@code j}. */
  private static boolean codeBreak(String line, Style[] styles, int j) {
    char before = line.charAt(j - 1);
    return styles[j] != styles[j - 1]
        || before == ' '
        || before == '.'
        || before == ','
        || line.charAt(j) == '(';
  }

  private static Node.Text<Pad.Msg> codeRun(
      String text, Style style, Style font, Color ink, Kit<Pad.Msg> k) {
    var run = k.text(text, Type.SM).style(font).color(ink);
    return style == null ? run : run.style(style);
  }

  private static Icon kindIcon(Lsp.Kind kind) {
    return switch (kind) {
      case METHOD, FUNCTION -> SymbolIcons.METHOD;
      case FIELD -> SymbolIcons.FIELD;
      case PROPERTY -> SymbolIcons.PROPERTY;
      case VARIABLE -> SymbolIcons.VARIABLE;
      case CONSTANT -> SymbolIcons.CONSTANT;
      case CLASS -> SymbolIcons.CLASS;
      case INTERFACE -> SymbolIcons.INTERFACE;
      case MODULE -> SymbolIcons.NAMESPACE;
      case KEYWORD -> SymbolIcons.KEYWORD;
      case SNIPPET -> SymbolIcons.SNIPPET;
      case OTHER -> SymbolIcons.MISC;
    };
  }

  private static Color kindColor(Lsp.Kind kind, Theme t) {
    return switch (kind) {
      case METHOD, FUNCTION -> t.info();
      case CLASS, INTERFACE, MODULE -> t.warning();
      case FIELD, PROPERTY, VARIABLE, CONSTANT -> t.success();
      default -> t.mutedForeground();
    };
  }
}
