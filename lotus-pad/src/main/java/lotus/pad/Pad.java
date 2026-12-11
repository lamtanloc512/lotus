package lotus.pad;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import lotus.api.Change;
import lotus.api.Cmd;
import lotus.api.Delta;
import lotus.api.Drag;
import lotus.api.Image;
import lotus.api.Indent;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.TextRange;
import lotus.desktop.Desktop;
import lotus.git.GitPort;
import lotus.git.Patch;
import lotus.kit.Kit;
import lotus.kit.Look;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.commands.Keymap;
import lotus.pad.files.Archives;
import lotus.pad.files.Disk;
import lotus.pad.files.Disk.Entry;
import lotus.pad.files.Disk.Eol;
import lotus.pad.files.Picked;
import lotus.pad.lsp.JdkSources;
import lotus.pad.lsp.LanguagePort;
import lotus.pad.lsp.Library;
import lotus.pad.syntax.Languages;
import lotus.pad.text.GoToLine;
import lotus.pad.text.Search;
import lotus.process.ProcessPort;

/**
 * Lotuspad's state and how it changes: pure. Every file operation is a command that reports back as
 * a message, so the whole editor runs headless in tests.
 */
public final class Pad {

  private Pad() {}

  /** How wide the splitter between the sidebar and the content is. */
  static final float SPLITTER = 8;

  /** How many files quick open indexes. */
  static final int INDEX_LIMIT = 20_000;

  /**
   * What a tab holds: a {@link Doc} (text, the only case that edits, saves, finds and talks to
   * language servers), a {@link Picture}, or an {@link Other} file Lotuspad cannot show. Code that
   * works on any tab (the tab strip, closing, pinning, renaming, reloading) takes a {@code Tab};
   * code that only makes sense for text takes a {@code Doc}, reached through {@link Model#doc()} or
   * {@link #asText()}.
   */
  public sealed interface Tab permits Doc, Picture, Other, Results, Preview, Diff, Term {

    /** Unique for the session: keys the tab's view, so each keeps its own state. */
    int id();

    /** Where it lives; empty for a new, unsaved file. */
    Optional<Path> path();

    /** What its tab shows. */
    String name();

    /** It is the preview tab: the next file opened with one click takes its place. */
    boolean preview();

    /** Pinned to the left: Close Others, Left, Right and All leave it. */
    boolean pinned();

    /** {@code true} when it holds changes that are not on disk; only text can. */
    boolean dirty();

    /** Pinned ({@code on}): kept at the left, closed only by its own Close. */
    Tab pinned(boolean on);

    /** Kept: no longer the preview tab. */
    Tab kept();

    /** The same tab at {@code p} (renamed or moved on disk). */
    Tab moved(Path p);

    /**
     * Whether it is a library's source ({@link Library}): its text is never changed, it is never
     * saved, and its editor refuses typing. Decided by where the file is, so it holds after a
     * restart too.
     */
    default boolean readOnly() {
      return path().filter(Library::holds).isPresent();
    }

    /**
     * What its tab shows: the name, with where it came from for a library's source ({@code
     * String.java — java.base}).
     */
    default String title() {
      return path().filter(Library::holds).map(Library::label).orElse(name());
    }

    /** The document, when this tab holds text. */
    default Optional<Doc> asText() {
      return switch (this) {
        case Doc d -> Optional.of(d);
        case Picture _, Other _, Results _, Preview _, Diff _, Term _ -> Optional.empty();
      };
    }
  }

  /**
   * A picture file, shown fitted in its tab.
   *
   * @param id see {@link Tab#id}
   * @param file where it lives
   * @param name what its tab shows
   * @param image the picture, read once when the file was
   * @param size the file's size in bytes
   * @param preview see {@link Tab#preview}
   * @param pinned see {@link Tab#pinned}
   */
  public record Picture(
      int id, Path file, String name, Image image, long size, boolean preview, boolean pinned)
      implements Tab {

    @Override
    public Optional<Path> path() {
      return Optional.of(file);
    }

    @Override
    public boolean dirty() {
      return false;
    }

    @Override
    public Picture pinned(boolean on) {
      return new Picture(id, file, name, image, size, false, on);
    }

    @Override
    public Picture kept() {
      return new Picture(id, file, name, image, size, false, pinned);
    }

    @Override
    public Picture moved(Path p) {
      return new Picture(id, p, p.getFileName().toString(), image, size, preview, pinned);
    }
  }

  /**
   * A file Lotuspad cannot show (not text, not a picture it knows, or too large): its tab says so
   * and offers the system's app and the Finder.
   *
   * @param id see {@link Tab#id}
   * @param file where it lives
   * @param name what its tab shows
   * @param size the file's size in bytes
   * @param why a sentence that says why it is not shown
   * @param preview see {@link Tab#preview}
   * @param pinned see {@link Tab#pinned}
   */
  public record Other(
      int id, Path file, String name, long size, String why, boolean preview, boolean pinned)
      implements Tab {

    @Override
    public Optional<Path> path() {
      return Optional.of(file);
    }

    @Override
    public boolean dirty() {
      return false;
    }

    @Override
    public Other pinned(boolean on) {
      return new Other(id, file, name, size, why, false, on);
    }

    @Override
    public Other kept() {
      return new Other(id, file, name, size, why, false, pinned);
    }

    @Override
    public Other moved(Path p) {
      return new Other(id, p, p.getFileName().toString(), size, why, preview, pinned);
    }
  }

  /**
   * The places a language server named, shown in a tab: grouped by file, with the lines around
   * each. It has no file and holds no text; Find References, the call lists and the several-places
   * answers open it.
   *
   * @param id see {@link Tab#id}
   * @param view what it shows and how
   * @param preview see {@link Tab#preview}: a different search can replace it. Double-click its tab
   *     to keep it. Following a place also keeps other kinds of results.
   * @param pinned see {@link Tab#pinned}
   */
  public record Results(int id, References.View view, boolean preview, boolean pinned)
      implements Tab {

    @Override
    public Optional<Path> path() {
      return Optional.empty();
    }

    @Override
    public String name() {
      return view.query().tab();
    }

    @Override
    public boolean dirty() {
      return false;
    }

    /** This tab showing {@code v}. */
    Results view(References.View v) {
      return new Results(id, v, preview, pinned);
    }

    @Override
    public Results pinned(boolean on) {
      return new Results(id, view, false, on);
    }

    @Override
    public Results kept() {
      return new Results(id, view, false, pinned);
    }

    @Override
    public Results moved(Path p) {
      return this;
    }
  }

  /**
   * A Markdown file drawn as a page: the text of tab {@code source} as it is now, typed but unsaved
   * included. It has no file of its own and holds no text; Open Preview opens it ({@link
   * MdPreview}).
   *
   * @param id see {@link Tab#id}
   * @param source the id of the tab whose text it shows
   * @param name the source's name when it opened
   * @param preview see {@link Tab#preview}
   * @param pinned see {@link Tab#pinned}
   */
  public record Preview(int id, int source, String name, boolean preview, boolean pinned)
      implements Tab {

    @Override
    public Optional<Path> path() {
      return Optional.empty();
    }

    @Override
    public String title() {
      return "Preview " + name;
    }

    @Override
    public boolean dirty() {
      return false;
    }

    @Override
    public Preview pinned(boolean on) {
      return new Preview(id, source, name, false, on);
    }

    @Override
    public Preview kept() {
      return new Preview(id, source, name, false, pinned);
    }

    @Override
    public Preview moved(Path p) {
      return this;
    }
  }

  /**
   * A terminal of the panel under the editor shown as a tab of the editor area instead ({@link
   * Terminals}): the terminal and its program stay the panel's, the tab only draws it. Closing the
   * tab ends the terminal; Move to Bottom Panel gives it back to the panel.
   *
   * @param id see {@link Tab#id}
   * @param terminal the terminal's id in {@link Terminals.State}
   * @param name what its tab shows: the terminal's title when it moved
   * @param preview see {@link Tab#preview}
   * @param pinned see {@link Tab#pinned}
   */
  public record Term(int id, int terminal, String name, boolean preview, boolean pinned)
      implements Tab {

    @Override
    public Optional<Path> path() {
      return Optional.empty();
    }

    @Override
    public boolean dirty() {
      return false;
    }

    @Override
    public Term pinned(boolean on) {
      return new Term(id, terminal, name, false, on);
    }

    @Override
    public Term kept() {
      return new Term(id, terminal, name, false, pinned);
    }

    @Override
    public Term moved(Path p) {
      return this;
    }
  }

  /**
   * A file's diff on one side of the index, drawn wide in a tab of its own: the hunks the diff
   * dialog shows, as it read them, without its actions (staging and discarding stay in the dialog
   * and the git page).
   *
   * @param id see {@link Tab#id}
   * @param file the file, relative to the repository's top folder
   * @param staged the index against HEAD; otherwise the file on disk against the index
   * @param patch its hunks, read when the tab opened
   * @param preview see {@link Tab#preview}
   * @param pinned see {@link Tab#pinned}
   */
  public record Diff(
      int id, String file, boolean staged, Patch patch, boolean preview, boolean pinned)
      implements Tab {

    @Override
    public Optional<Path> path() {
      return Optional
          .empty(); // the tab holds a diff, not the file: nothing saves, watches or reloads it
    }

    @Override
    public String name() {
      var name = file.contains("/") ? file.substring(file.lastIndexOf('/') + 1) : file;
      return name + (staged ? " (staged diff)" : " (diff)");
    }

    @Override
    public boolean dirty() {
      return false;
    }

    @Override
    public Diff pinned(boolean on) {
      return new Diff(id, file, staged, patch, false, on);
    }

    @Override
    public Diff kept() {
      return new Diff(id, file, staged, patch, false, pinned);
    }

    @Override
    public Diff moved(Path p) {
      return this;
    }
  }

  /**
   * A tab for {@code file}, holding what it was read as: a new text document opens with its caret
   * at the start and the indent its lines use ({@code fallback} when they say nothing).
   */
  static Tab tab(int id, Path file, Disk.Contents contents, boolean preview, Indent fallback) {
    var name = file.getFileName().toString();
    return switch (contents) {
      case Disk.Text(var text, var eol, var encoding) -> {
        // one rope for both: an untouched document compares at once
        yield new Doc(
            id,
            Optional.of(file),
            name,
            text,
            text,
            eol,
            new Position(1, 1, 0, 0),
            Indent.detect(text, fallback),
            preview,
            false,
            encoding);
      }
      case Disk.Picture(var image, var size) ->
          new Picture(id, file, name, image, size, preview, false);
      case Disk.Other(var size, var why) -> new Other(id, file, name, size, why, preview, false);
    };
  }

  /**
   * {@code tab} after its file changed on disk to {@code now}. Unsaved text stays; a document whose
   * file is still text takes the new text and keeps its caret; otherwise the tab becomes what the
   * file now is, and stays the same instance when nothing changed (a picture's pixels then stay
   * decoded).
   */
  static Tab reloaded(Tab tab, Path file, Disk.Contents now, Indent fallback) {
    if (tab.dirty()) {
      return tab;
    }
    var text = tab.asText();
    return switch (now) {
      case Disk.Text(var disk, var _, var _) when text.isPresent() ->
          disk.equals(text.get().saved()) ? text.get() : text.get().reloaded(disk);
      case Disk.Text _, Disk.Picture _, Disk.Other _ -> {
        var fresh = tab(tab.id(), file, now, tab.preview(), fallback);
        var same = tab.pinned() ? fresh.pinned(true) : fresh;
        yield same.equals(tab) ? tab : same;
      }
    };
  }

  /**
   * An open text document.
   *
   * @param id unique for the session: keys its editor, so each file keeps its own caret and undo
   * @param path where it lives; empty for a new, unsaved file
   * @param name what its tab shows
   * @param text its text now
   * @param saved its text on disk (or "" for a new file)
   * @param eol how its lines end on disk
   * @param caret where its caret is
   * @param indent how it indents
   * @param preview it is the preview tab: opened by one click in the folder panel, shown in
   *     italics, and replaced by the next file opened that way until it is kept (a double click, an
   *     edit)
   * @param pinned pinned to the left: Close Others, Left, Right and All leave it
   */
  public record Doc(
      int id,
      Optional<Path> path,
      String name,
      Rope text,
      Rope saved,
      Eol eol,
      Position caret,
      Indent indent,
      boolean preview,
      boolean pinned,
      String encoding)
      implements Tab {

    public Doc {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(saved, "saved");
    }

    /** A tab in UTF-8. */
    public Doc(
        int id,
        Optional<Path> path,
        String name,
        CharSequence text,
        CharSequence saved,
        Eol eol,
        Position caret,
        Indent indent,
        boolean preview,
        boolean pinned) {
      this(
          id, path, name, rope(text), rope(saved), eol, caret, indent, preview, pinned, Disk.UTF_8);
    }

    /** A tab that stays. */
    public Doc(
        int id,
        Optional<Path> path,
        String name,
        CharSequence text,
        CharSequence saved,
        Eol eol,
        Position caret,
        Indent indent) {
      this(id, path, name, text, saved, eol, caret, indent, false, false);
    }

    /** A tab, not pinned. */
    public Doc(
        int id,
        Optional<Path> path,
        String name,
        CharSequence text,
        CharSequence saved,
        Eol eol,
        Position caret,
        Indent indent,
        boolean preview) {
      this(id, path, name, text, saved, eol, caret, indent, preview, false);
    }

    private static Rope rope(CharSequence s) {
      return s instanceof Rope r ? r : Rope.of(s);
    }

    @Override
    public Doc pinned(boolean on) {
      return new Doc(id, path, name, text, saved, eol, caret, indent, false, on, encoding);
    }

    @Override
    public Doc moved(Path p) {
      return new Doc(
          id,
          Optional.of(p),
          p.getFileName().toString(),
          text,
          saved,
          eol,
          caret,
          indent,
          preview,
          pinned,
          encoding);
    }

    /** New files indent with four spaces. */
    static final Indent DEFAULT_INDENT = Indent.spaces(4);

    /** The units {@link #nextIndent} steps through, as the status bar shows them. */
    static final List<Indent> INDENTS =
        List.of(Indent.spaces(4), Indent.spaces(2), Indent.TABS, Indent.spaces(8));

    /** {@code true} when the text differs from what is on disk. */
    @Override
    public boolean dirty() {
      return !text.equals(saved);
    }

    Doc text(Rope t) {
      if (readOnly()) {
        return this;
      }
      return new Doc(
          id,
          path,
          name,
          t,
          saved,
          eol,
          caret,
          indent,
          preview && t.equals(text),
          pinned,
          encoding);
    }

    /** {@link #text(Rope)} for a text made as a string. */
    Doc text(String t) {
      return text(Rope.of(t));
    }

    Doc caret(Position p) {
      return new Doc(id, path, name, text, saved, eol, p, indent, preview, pinned, encoding);
    }

    /** This document indented by {@code i} (an {@code .editorconfig} says how). */
    Doc indent(Indent i) {
      return new Doc(id, path, name, text, saved, eol, caret, i, preview, pinned, encoding);
    }

    /** This document written with line ends {@code e} from now on. */
    Doc eol(Eol e) {
      return new Doc(id, path, name, text, saved, e, caret, indent, preview, pinned, encoding);
    }

    /** This document written in {@code charset} from now on. */
    Doc encoding(String charset) {
      return new Doc(id, path, name, text, saved, eol, caret, indent, preview, pinned, charset);
    }

    Doc savedAs(Path p, Rope written) {
      return new Doc(
          id,
          Optional.of(p),
          p.getFileName().toString(),
          text,
          written,
          eol,
          caret,
          indent,
          false,
          pinned,
          encoding);
    }

    @Override
    public Doc kept() {
      return new Doc(id, path, name, text, saved, eol, caret, indent, false, pinned, encoding);
    }

    /** {@code disk} is what its file holds now: taken in when it has no unsaved changes. */
    Doc reloaded(Rope disk) {
      return dirty()
          ? this
          : new Doc(id, path, name, disk, disk, eol, caret, indent, preview, pinned, encoding);
    }

    /** The next indent unit after this one's, for a click on the status bar. */
    Doc nextIndent() {
      int at = -1;
      for (int i = 0; i < INDENTS.size(); i++) {
        if (INDENTS.get(i).unit().equals(indent.unit())) {
          at = i;
        }
      }
      return new Doc(
          id,
          path,
          name,
          text,
          saved,
          eol,
          caret,
          INDENTS.get((at + 1) % INDENTS.size()),
          preview,
          pinned,
          encoding);
    }
  }

  /**
   * What the bar above the editor shows. {@link #REFERENCES} is the list bar: the commits of a file
   * (the places Find References and the call lists found are a tab, {@link Results}).
   */
  public enum Panel {
    NONE,
    FIND,
    QUICK_OPEN,
    GO_TO_LINE,
    SAVE_AS,
    NEW_FILE,
    NEW_FOLDER,
    RENAME,
    REFERENCES,
    SYMBOLS,
    /**
     * The bar that renames the symbol at the caret in code (not the file: that is {@link #RENAME}).
     */
    RENAME_SYMBOL,
    /** The task runner's bar: the project's tasks, filtered by the query. */
    TASKS,
    /** The encodings to read the file in again, filtered by the query. */
    REOPEN_ENCODING,
    /** The encodings to write the file in, filtered by the query. */
    SAVE_ENCODING
  }

  /**
   * Everything the editor shows.
   *
   * @param root the folder open in the folder panel
   * @param listings the entries of every folder listed so far
   * @param expanded the folders open in the panel
   * @param index every file under the root, for quick open
   * @param docs the open tabs, in order
   * @param active the shown tab, or -1
   * @param panel the bar above the editor
   * @param find the find text and how to read it (regular expression, case, whole word, selection)
   * @param replace the replace text
   * @param query the quick-open or go-to-line text
   * @param saveAs the save-as path, relative to the root
   * @param found the match find selected last
   * @param token counts find's selection requests
   * @param notice a message for the status bar, or ""
   * @param sidebar the folder panel shows
   * @param nextId the next document id
   * @param closing the tabs (by id) asked to close with their changes saved: each closes when its
   *     save is written
   * @param quitArmed quitting was asked once with unsaved files: the next ⌘Q quits anyway
   * @param syntax imported TextMate colours, instead of the theme's own
   * @param harness the coding agent's sessions and what the main area shows
   * @param prefs the user's settings
   * @param menu the menu open over everything (a right click), if any
   * @param code the language servers' findings and popups
   * @param toasts the notifications shown
   * @param nameFor the file or folder the name bar names: the one renamed, or the folder a new one
   *     goes in
   * @param keys the user's key map, laid over the defaults
   * @param panes the editor's split panes
   * @param imported the VS Code theme file the user imported, read: empty until it has been, or
   *     when none was
   * @param live what the model keeps for {@link Workspace restoring the window}: where each file is
   *     scrolled, what is waiting to be put back, and when the window was last written
   * @param quick the row chosen in Go to File ({@link QuickOpen})
   * @param welcome no folder is open yet: the window shows the {@link Welcome welcome screen}, and
   *     {@code root} is only the home folder held as a place, which nothing lists, indexes,
   *     follows, runs git in or writes a workspace for
   */
  public record Model(
      Path root,
      Map<Path, List<Entry>> listings,
      Set<Path> expanded,
      List<Path> index,
      List<Tab> docs,
      int active,
      Panel panel,
      Search.Find find,
      String replace,
      String query,
      String saveAs,
      Optional<TextRange> found,
      int token,
      String notice,
      boolean sidebar,
      int nextId,
      Set<Integer> closing,
      boolean quitArmed,
      Optional<SyntaxTheme> syntax,
      Harness.State harness,
      Prefs prefs,
      Optional<Menus.Menu> menu,
      Code.State code,
      Toasts.State toasts,
      Optional<Path> nameFor,
      Projects.State projects,
      Terminals.State terminals,
      UserKeys keys,
      Panes panes,
      Optional<Look> imported,
      Workspace.Live live,
      int quick,
      boolean welcome) {

    public Model {
      Objects.requireNonNull(keys, "keys");
      Objects.requireNonNull(panes, "panes");
      Objects.requireNonNull(projects, "projects");
      Objects.requireNonNull(terminals, "terminals");
      Objects.requireNonNull(live, "live");
      listings = Map.copyOf(listings);
      expanded = Set.copyOf(expanded);
      index = List.copyOf(index);
      docs = List.copyOf(docs);
      closing = Set.copyOf(closing);
    }

    /**
     * The same tabs over the folder {@code folder}: its panel starts closed but for the top, listed
     * afresh. A model on a folder is no longer {@link #welcome}.
     */
    Model rooted(Path folder) {
      var search = projects.search();
      var there =
          projects.picked(Picked.NONE).search(search.asked(search.query(), search.options()));
      var shown = panel == Panel.TASKS ? Panel.NONE : panel;
      return new Model(
          folder,
          Map.of(),
          Set.of(folder),
          List.of(),
          docs,
          active,
          shown,
          find,
          replace,
          query,
          saveAs,
          found,
          token,
          notice,
          sidebar,
          nextId,
          closing,
          quitArmed,
          syntax,
          harness,
          prefs,
          menu,
          code,
          toasts,
          nameFor,
          there,
          terminals.tasks(List.of()),
          keys,
          panes,
          imported,
          live,
          quick,
          false);
    }

    /** The model showing the welcome screen when {@code on}, with no folder open. */
    Model welcome(boolean on) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, code,
          toasts, nameFor, projects, terminals, keys, panes, imported, live, quick, on);
    }

    /** The model with row {@code row} chosen in Go to File. */
    Model quick(int row) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, code,
          toasts, nameFor, projects, terminals, keys, panes, imported, live, row, welcome);
    }

    /** The model with {@code l} as what it keeps for the workspace. */
    Model live(Workspace.Live l) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, code,
          toasts, nameFor, projects, terminals, keys, panes, imported, l, quick, welcome);
    }

    /** The model whose next tab gets id {@code id}, at least. */
    Model nextId(int id) {
      return new Model(
          root,
          listings,
          expanded,
          index,
          docs,
          active,
          panel,
          find,
          replace,
          query,
          saveAs,
          found,
          token,
          notice,
          sidebar,
          Math.max(nextId, id),
          closing,
          quitArmed,
          syntax,
          harness,
          prefs,
          menu,
          code,
          toasts,
          nameFor,
          projects,
          terminals,
          keys,
          panes,
          imported,
          live,
          quick,
          welcome);
    }

    /** The look in use: the user's choice at {@code system}'s appearance, fonts and size. */
    Look look(Theme system) {
      return prefs.look(system, imported);
    }

    /**
     * The syntax colours code gets, drawn under {@code t} (the theme the view resolved): the file
     * the user opened with ⇧⌘T when there is one, else the look's own.
     */
    SyntaxTheme colours(Theme t) {
      return syntax.orElseGet(() -> prefs.look(t, imported).syntax());
    }

    Model imported(Optional<Look> look) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, code,
          toasts, nameFor, projects, terminals, keys, panes, look, live, quick, welcome);
    }

    Model terminals(Terminals.State t) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, code,
          toasts, nameFor, projects, t, keys, panes, imported, live, quick, welcome);
    }

    Model prefs(Prefs p) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, p, menu, code,
          toasts, nameFor, projects, terminals, keys, panes, imported, live, quick, welcome);
    }

    Model projects(Projects.State p) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, code,
          toasts, nameFor, p, terminals, keys, panes, imported, live, quick, welcome);
    }

    Model harness(Harness.State h) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, h, prefs, menu, code, toasts,
          nameFor, projects, terminals, keys, panes, imported, live, quick, welcome);
    }

    Model syntax(Optional<SyntaxTheme> colours) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, colours, harness, prefs, menu, code,
          toasts, nameFor, projects, terminals, keys, panes, imported, live, quick, welcome);
    }

    Model nameFor(Optional<Path> p) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, code,
          toasts, p, projects, terminals, keys, panes, imported, live, quick, welcome);
    }

    Model toasts(Toasts.State t) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, code, t,
          nameFor, projects, terminals, keys, panes, imported, live, quick, welcome);
    }

    Model code(Code.State c) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, c,
          toasts, nameFor, projects, terminals, keys, panes, imported, live, quick, welcome);
    }

    Model menu(Optional<Menus.Menu> open) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, open, code,
          toasts, nameFor, projects, terminals, keys, panes, imported, live, quick, welcome);
    }

    /** Tab {@code i} replaced by {@code d}, which is shown. */
    Model replaced(int i, Tab d) {
      var list = new ArrayList<>(docs);
      list.set(i, d);
      return new Model(
          root,
          listings,
          expanded,
          index,
          list,
          i,
          panel,
          find,
          replace,
          query,
          saveAs,
          Optional.empty(),
          token,
          notice,
          sidebar,
          Math.max(nextId, d.id() + 1),
          closing,
          quitArmed,
          syntax,
          harness,
          prefs,
          menu,
          code,
          toasts,
          nameFor,
          projects,
          terminals,
          keys,
          panes,
          imported,
          live,
          quick,
          welcome);
    }

    /** The shown tab, if any. */
    public Optional<Tab> tab() {
      return active >= 0 && active < docs.size() ? Optional.of(docs.get(active)) : Optional.empty();
    }

    /** The shown tab's document, when it holds text: what text commands work on. */
    public Optional<Doc> doc() {
      return tab().flatMap(Tab::asText);
    }

    /** The open text documents, in tab order. */
    public List<Doc> texts() {
      return docs.stream().flatMap(t -> t.asText().stream()).toList();
    }

    /**
     * A tab is shown and holds no text (a picture, a file Lotuspad cannot show): text commands
     * leave it.
     */
    boolean textless() {
      return tab().isPresent() && doc().isEmpty();
    }

    Model docs(List<Tab> docs, int active) {
      return new Model(
          root,
          listings,
          expanded,
          index,
          docs,
          active,
          panel,
          find,
          replace,
          query,
          saveAs,
          Optional.empty(),
          token,
          notice,
          sidebar,
          nextId,
          closing,
          quitArmed,
          syntax,
          harness,
          prefs,
          menu,
          code,
          toasts,
          nameFor,
          projects,
          terminals,
          keys,
          panes,
          imported,
          live,
          quick,
          welcome);
    }

    Model doc(Doc d) {
      var list = new ArrayList<>(docs);
      list.set(active, d);
      return new Model(
          root, listings, expanded, index, list, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, code,
          toasts, nameFor, projects, terminals, keys, panes, imported, live, quick, welcome);
    }

    /** The model with the user's key map {@code k}. */
    Model keys(UserKeys k) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, code,
          toasts, nameFor, projects, terminals, k, panes, imported, live, quick, welcome);
    }

    /** The model with the panes {@code p}. */
    Model panes(Panes p) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, code,
          toasts, nameFor, projects, terminals, keys, p, imported, live, quick, welcome);
    }

    /** The default keys with the user's laid over them. */
    Keymap keymap() {
      return keys.merged();
    }

    /**
     * The model with the tab of {@code t}'s id holding {@code t}, active or not; nothing else
     * changes.
     */
    Model with(Tab t) {
      var list = new ArrayList<>(docs);
      list.replaceAll(x -> x.id() == t.id() ? t : x);
      return new Model(
          root, listings, expanded, index, list, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, code,
          toasts, nameFor, projects, terminals, keys, panes, imported, live, quick, welcome);
    }

    /**
     * The model with the tab of {@code d}'s id holding {@code d}, active or not; nothing else
     * changes.
     */
    Model replaced(Doc d) {
      var list = new ArrayList<>(docs);
      list.replaceAll(t -> t.id() == d.id() ? d : t);
      return new Model(
          root, listings, expanded, index, list, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, code,
          toasts, nameFor, projects, terminals, keys, panes, imported, live, quick, welcome);
    }

    Model panel(Panel p) {
      return new Model(
          root, listings, expanded, index, docs, active, p, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, code,
          toasts, nameFor, projects, terminals, keys, panes, imported, live, quick, welcome);
    }

    Model notice(String n) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, n, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, code, toasts,
          nameFor, projects, terminals, keys, panes, imported, live, quick, welcome);
    }

    Model found(Optional<TextRange> f) {
      return new Model(
          root,
          listings,
          expanded,
          index,
          docs,
          active,
          panel,
          find,
          replace,
          query,
          saveAs,
          f,
          f.isPresent() ? token + 1 : token,
          notice,
          sidebar,
          nextId,
          closing,
          quitArmed,
          syntax,
          harness,
          prefs,
          menu,
          code,
          toasts,
          nameFor,
          projects,
          terminals,
          keys,
          panes,
          imported,
          live,
          quick,
          welcome);
    }

    Model texts(Search.Find find, String replace, String query, String saveAs) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, code,
          toasts, nameFor, projects, terminals, keys, panes, imported, live, quick, welcome);
    }

    Model tree(Map<Path, List<Entry>> listings, Set<Path> expanded) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, code,
          toasts, nameFor, projects, terminals, keys, panes, imported, live, quick, welcome);
    }

    Model index(List<Path> index) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, quitArmed, syntax, harness, prefs, menu, code,
          toasts, nameFor, projects, terminals, keys, panes, imported, live, quick, welcome);
    }

    Model sidebar(boolean on) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, on, nextId, closing, quitArmed, syntax, harness, prefs, menu, code, toasts,
          nameFor, projects, terminals, keys, panes, imported, live, quick, welcome);
    }

    Model closing(Set<Integer> ids) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, ids, quitArmed, syntax, harness, prefs, menu, code,
          toasts, nameFor, projects, terminals, keys, panes, imported, live, quick, welcome);
    }

    Model quit(boolean armed) {
      return new Model(
          root, listings, expanded, index, docs, active, panel, find, replace, query, saveAs, found,
          token, notice, sidebar, nextId, closing, armed, syntax, harness, prefs, menu, code,
          toasts, nameFor, projects, terminals, keys, panes, imported, live, quick, welcome);
    }

    Model added(Tab d) {
      var list = new ArrayList<>(docs);
      list.add(d);
      return new Model(
          root,
          listings,
          expanded,
          index,
          list,
          list.size() - 1,
          panel,
          find,
          replace,
          query,
          saveAs,
          Optional.empty(),
          token,
          notice,
          sidebar,
          Math.max(nextId, d.id() + 1),
          closing,
          quitArmed,
          syntax,
          harness,
          prefs,
          menu,
          code,
          toasts,
          nameFor,
          projects,
          terminals,
          keys,
          panes,
          imported,
          live,
          quick,
          welcome);
    }
  }

  /** Messages. */
  public sealed interface Msg
      permits Toggle,
          Listed,
          Vanished,
          Indexed,
          Open,
          Opened,
          Edit,
          Caret,
          Show,
          Close,
          CloseActive,
          NewDoc,
          Cycle,
          Save,
          Saved,
          SaveAsShow,
          SaveAsPath,
          SaveAsConfirm,
          FindShow,
          FindText,
          ReplaceText,
          FindNext,
          FindPrev,
          ReplaceOne,
          ReplaceAll,
          PanelClose,
          QuickShow,
          Query,
          QuickPick,
          QuickFirst,
          QuickMove,
          GoToLineShow,
          GoToLineText,
          GoToLineConfirm,
          ToggleSidebar,
          Quit,
          Quitting,
          WindowMinimize,
          WindowMaximize,
          WindowDone,
          CycleIndent,
          UseSyntax,
          OpenFolder,
          FolderChosen,
          Remembered,
          Harness.Msg,
          Crews.Msg,
          Servers.Msg,
          StatusBar.Msg,
          Settings.Msg,
          SettingsFile.Msg,
          Code.Msg,
          Symbols.Msg,
          Palette.Msg,
          ThemePicker.Msg,
          TitlePickers.Msg,
          SessionHeader.Msg,
          Customize.Msg,
          McpForm.Msg,
          SetupView.Msg,
          McpSignIns.Msg,
          ModelMenu.Msg,
          Toasts.Msg,
          Alerts.Msg,
          ResizeSidebar,
          Keep,
          Changed,
          Reloaded,
          Watched,
          WatchEnded,
          Menus.Msg,
          Projects.Msg,
          Sidebar.Msg,
          FindBar.Msg,
          Changes.Msg,
          FileGit.Msg,
          InlineEdit.Msg,
          Predict.Msg,
          GitPanel.Msg,
          Review.Msg,
          Blame.Msg,
          Terminals.Msg,
          Tasks.Msg,
          ProjectSearch.Msg,
          Saves.Msg,
          HotExit.Msg,
          UserKeys.Msg,
          Encodings.Msg,
          Panes.Msg,
          Workspace.Msg,
          References.Msg,
          Diagnostics.Msg,
          Hunks.Msg,
          Merges.Msg,
          Unsaved.Msg,
          Trusting.Msg,
          Connect.Msg,
          MdPreview.Msg,
          Outline.Msg,
          Tree.Msg,
          Crumbs.Msg,
          Problems.Msg,
          Workbench.Msg,
          Decor.Msg,
          Trees.Msg,
          Pictures.Msg,
          Runnables.Msg,
          TrajectoryView.Msg,
          StatisticsView.Msg {}

  /** Ask for a folder to show in the panel (⌘O). */
  public record OpenFolder() implements Msg {}

  /** The folder the user chose, if any. */
  public record FolderChosen(Result<Optional<Path>> folder) implements Msg {}

  /** The open folder was written down for the next launch. */
  public record Remembered() implements Msg {}

  /**
   * Colour code with the TextMate or VS Code theme open in the current tab ({@code .tmTheme} or
   * {@code .json}); in a tab that is not one, go back to the theme's own colours.
   */
  public record UseSyntax() implements Msg {}

  /** Indent the current file with the next unit (a click on the status bar's "Spaces: 4"). */
  public record CycleIndent() implements Msg {}

  /** The user asked to quit (⌘Q, the window's close button). */
  public record Quit() implements Msg {}

  /** Quitting is under way. */
  public record Quitting() implements Msg {}

  /**
   * The window's minimize button, which the program draws where the system's caption is gone
   * (Windows).
   */
  public record WindowMinimize() implements Msg {}

  /**
   * The window's maximize or restore button, which the program draws where the system's caption is
   * gone.
   */
  public record WindowMaximize() implements Msg {}

  /** The window was asked to minimize or to change its size; nothing in the model follows. */
  public record WindowDone() implements Msg {}

  /** Open or close a folder in the panel. */
  public record Toggle(Path folder) implements Msg {}

  /** A folder's entries arrived. */
  public record Listed(Path folder, Result<List<Entry>> entries, Tree.Peek peek) implements Msg {
    public Listed(Path folder, Result<List<Entry>> entries) {
      this(folder, entries, Tree.Peek.NONE);
    }
  }

  /**
   * A folder asked to be listed is no longer there (deleted, a worktree removed, a disk gone): it
   * leaves the panel quietly, with what was under it; only the open folder itself going says so,
   * once.
   */
  public record Vanished(Path folder) implements Msg {}

  /** The quick-open index arrived. */
  public record Indexed(Path root, Result<List<Path>> files) implements Msg {}

  /**
   * Open a file (or show its tab): in the preview tab unless {@code keep}, as one click in the
   * folder panel does; a double click keeps it.
   */
  public record Open(Path file, boolean keep) implements Msg {

    /** Open {@code file} in a tab that stays. */
    public Open(Path file) {
      this(file, true);
    }
  }

  /** A file was read: its text, picture or what it is. */
  public record Opened(Path file, Result<Disk.Contents> loaded, boolean keep) implements Msg {}

  /**
   * The splitter beside the sidebar is dragged: the sidebar's edge follows the pointer.
   *
   * @param lead the room left of the sidebar in its row: the activity bar, or the margin from the
   *     window's edge
   */
  public record ResizeSidebar(Drag drag, float lead) implements Msg {
    /** A sidebar at the row's left edge. */
    public ResizeSidebar(Drag drag) {
      this(drag, 0);
    }
  }

  /** Keep tab {@code index}: it stops being the preview tab (a double click on it). */
  public record Keep(int index) implements Msg {}

  /** Something changed on disk in these watched folders. */
  public record Changed(Set<Path> folders) implements Msg {}

  /** An open file was read again after it changed on disk. */
  public record Reloaded(int id, Result<Disk.Contents> loaded) implements Msg {}

  /** The watcher took the new set of folders. */
  public record Watched() implements Msg {}

  /** The watcher stopped (it only does when it fails). */
  public record WatchEnded(Result<Void> end) implements Msg {}

  /** The shown document's text changed. */
  public record Edit(Change change) implements Msg {

    /** The text became {@code text}, as a whole: for a program or a test that sets it. */
    public static Edit of(String text) {
      var after = Rope.of(text);
      return new Edit(Change.of(Rope.empty(), Delta.replace(0, 0, 0, after)));
    }
  }

  /** The shown document's caret moved. */
  public record Caret(Position at) implements Msg {}

  /** Show tab {@code index}. */
  public record Show(int index) implements Msg {}

  /** Close tab {@code index} (a dirty one asks first). */
  public record Close(int index) implements Msg {}

  /** Close the shown tab. */
  public record CloseActive() implements Msg {}

  /** A new, empty document. */
  public record NewDoc() implements Msg {}

  /** Show the tab {@code delta} away, wrapping. */
  public record Cycle(int delta) implements Msg {}

  /** Save the shown document (asking for a path if it has none). */
  public record Save() implements Msg {}

  /** A document was written: {@code text} is what was written. */
  public record Saved(int id, Path file, Rope text, Result<Path> result) implements Msg {}

  /** Ask where to save the shown document. */
  public record SaveAsShow() implements Msg {}

  /** The save-as path changed. */
  public record SaveAsPath(String path) implements Msg {}

  /** Save to the save-as path. */
  public record SaveAsConfirm() implements Msg {}

  /** Open the find bar. */
  public record FindShow() implements Msg {}

  /** The find text changed. */
  public record FindText(String text) implements Msg {}

  /** The replace text changed. */
  public record ReplaceText(String text) implements Msg {}

  /** Select the next match. */
  public record FindNext() implements Msg {}

  /** Select the previous match. */
  public record FindPrev() implements Msg {}

  /** Replace the selected match and select the next. */
  public record ReplaceOne() implements Msg {}

  /** Replace every match. */
  public record ReplaceAll() implements Msg {}

  /** Close the bar above the editor. */
  public record PanelClose() implements Msg {}

  /** Open quick open. */
  public record QuickShow() implements Msg {}

  /** Open Go to Line. */
  public record GoToLineShow() implements Msg {}

  /** The go-to-line text changed. */
  public record GoToLineText(String text) implements Msg {}

  /** Go to the place typed, and close the bar; a text that is no place keeps the bar open. */
  public record GoToLineConfirm() implements Msg {}

  /** The quick-open text changed. */
  public record Query(String text) implements Msg {}

  /** Open this file from quick open. */
  public record QuickPick(Path file) implements Msg {}

  /** Open the chosen quick-open match. */
  public record QuickFirst() implements Msg {}

  /** Move the choice in quick open by {@code delta} rows, round the ends. */
  public record QuickMove(int delta) implements Msg {}

  /** Show or hide the folder panel. */
  public record ToggleSidebar() implements Msg {}

  // ---- start ---------------------------------------------------------------------------------

  /** {@code monokai-color-theme.json} without its extension. */
  static String baseName(String file) {
    int dot = file.lastIndexOf('.');
    return dot > 0 ? file.substring(0, dot) : file;
  }

  /** The empty editor on {@code root}, code coloured by {@code syntax} when given. */
  static Model initial(Path root, Optional<SyntaxTheme> syntax) {
    return initial(root).syntax(syntax);
  }

  /** The empty editor on {@code root}. */
  static Model initial(Path root) {
    return new Model(
        root,
        Map.of(),
        Set.of(root),
        List.of(),
        List.of(),
        -1,
        Panel.NONE,
        Search.Find.EMPTY,
        "",
        "",
        "",
        Optional.empty(),
        0,
        "",
        true,
        1,
        Set.of(),
        false,
        Optional.empty(),
        Harness.State.initial(false, ""),
        Prefs.DEFAULT,
        Optional.empty(),
        Code.State.EMPTY,
        Toasts.State.EMPTY,
        Optional.empty(),
        Projects.State.of(List.of(root)),
        Terminals.State.EMPTY,
        UserKeys.NONE,
        Panes.ONE,
        Optional.empty(),
        Workspace.Live.NONE,
        0,
        false);
  }

  /** List the root and index it. */
  static Cmd<Msg> start(Path root) {
    return Cmd.batch(list(root), index(root), SettingsFile.readProject(root));
  }

  private static Cmd<Msg> index(Path root) {
    return Cmd.perform(() -> Disk.index(root, INDEX_LIMIT), r -> new Indexed(root, r));
  }

  /** Refresh the new folder and remember it as the window's project. */
  static Next<Model, Msg> folderOpened(Next<Model, Msg> next, Env env) {
    var root = next.state().root();
    return Projects.joined(
        Next.of(
            Harness.ofWorkingProject(next.state().notice("")),
            Cmd.batch(
                next.cmd(),
                start(root),
                Cmd.perform(
                    () -> {
                      env.remember().accept(root);
                      return root;
                    },
                    r -> new Remembered()))),
        root,
        env);
  }

  static Cmd<Msg> list(Path folder) {
    return list(folder, false);
  }

  /** List {@code folder}, peeking into its subfolders as {@link Tree#peek} does. */
  static Cmd<Msg> list(Model m, Path folder) {
    return list(folder, Tree.compacts(m, folder));
  }

  private static Cmd<Msg> list(Path folder, boolean compacts) {
    record Found(List<Entry> entries, Tree.Peek peek) {}
    return Cmd.perform(
        () -> {
          var dir = Archives.listed(folder);
          if (!Files.isDirectory(dir)) {
            return Optional.<Found>empty();
          }
          var entries = Disk.list(dir);
          return Optional.of(
              new Found(
                  entries,
                  dir != folder || JdkSources.holds(folder)
                      ? Tree.Peek.NONE
                      : Tree.peek(folder, entries, compacts)));
        },
        r ->
            r.fold(
                found ->
                    found
                        .<Msg>map(f -> new Listed(folder, Result.ok(f.entries()), f.peek()))
                        .orElseGet(() -> new Vanished(folder)),
                e -> new Listed(folder, Result.err(e))));
  }

  // ---- update --------------------------------------------------------------------------------

  /** {@link #update(Model, Msg, Runnable)} for tests that never quit. */
  static Next<Model, Msg> update(Model m, Msg msg) {
    return update(m, msg, () -> {});
  }

  /** The next state for {@code msg}; {@code quit} ends the app (run as a command, never here). */
  static Next<Model, Msg> update(Model m, Msg msg, Runnable quit) {
    return update(m, msg, Env.quitting(quit));
  }

  /**
   * What the editor asks of the computer, outside its pure update: ending the app, asking the user
   * for a folder (a native dialog), and remembering the folder for the next launch. Each runs
   * inside a command.
   *
   * @param quit ends the app
   * @param chooseFolder asks for a folder; empty when the user cancels or there is no dialog
   * @param remember keeps the folder open now for the next launch
   * @param agent the coding agent
   * @param savePrefs writes the settings
   * @param watcher follows folders on disk
   * @param shell the desktop's file manager, Trash and clipboard
   * @param chooseFiles asks for files; empty when the user cancels
   * @param languages the language servers
   * @param sessions where the agent's sessions are kept between launches
   * @param git git: diff bars in the editor and tints in the folder panel; {@link
   *     lotus.git.GitPort#NONE} shows none
   * @param terminals runs the terminal panel's shells on pseudo-terminals; {@link
   *     lotus.process.ProcessPort#NONE} starts none
   * @param backups where unsaved files are kept at quit (hot exit); {@link HotExit.Backups#NONE}
   *     keeps none, so ⌘Q asks about them
   * @param consoles the terminal panel's programs on {@code terminals}, with their screens parsed
   *     off the UI thread
   * @param workspaces where each folder's window is kept at quit and as it rests ({@link
   *     Workspace}); the same kind of store as {@code backups}; {@link HotExit.Backups#NONE} keeps
   *     none
   * @param extensions the installed extensions; {@link Extensions#NONE} has none
   * @param gallery where themes are found to install; {@link Gallery#NONE} finds none
   */
  record Env(
      Runnable quit,
      Callable<Optional<Path>> chooseFolder,
      Consumer<Path> remember,
      AgentPort agent,
      Consumer<Prefs> savePrefs,
      Watcher watcher,
      Shell shell,
      Callable<List<Path>> chooseFiles,
      LanguagePort languages,
      SessionStore sessions,
      GitPort git,
      ProcessPort terminals,
      HotExit.Backups backups,
      Consoles consoles,
      HotExit.Backups workspaces,
      Extensions extensions,
      Gallery gallery) {

    /** Finding no themes to install. */
    Env(
        Runnable quit,
        Callable<Optional<Path>> chooseFolder,
        Consumer<Path> remember,
        AgentPort agent,
        Consumer<Prefs> savePrefs,
        Watcher watcher,
        Shell shell,
        Callable<List<Path>> chooseFiles,
        LanguagePort languages,
        SessionStore sessions,
        GitPort git,
        ProcessPort terminals,
        HotExit.Backups backups,
        Consoles consoles,
        HotExit.Backups workspaces,
        Extensions extensions) {
      this(
          quit,
          chooseFolder,
          remember,
          agent,
          savePrefs,
          watcher,
          shell,
          chooseFiles,
          languages,
          sessions,
          git,
          terminals,
          backups,
          consoles,
          workspaces,
          extensions,
          Gallery.NONE);
    }

    /** Keeping no extensions. */
    Env(
        Runnable quit,
        Callable<Optional<Path>> chooseFolder,
        Consumer<Path> remember,
        AgentPort agent,
        Consumer<Prefs> savePrefs,
        Watcher watcher,
        Shell shell,
        Callable<List<Path>> chooseFiles,
        LanguagePort languages,
        SessionStore sessions,
        GitPort git,
        ProcessPort terminals,
        HotExit.Backups backups,
        Consoles consoles,
        HotExit.Backups workspaces) {
      this(
          quit,
          chooseFolder,
          remember,
          agent,
          savePrefs,
          watcher,
          shell,
          chooseFiles,
          languages,
          sessions,
          git,
          terminals,
          backups,
          consoles,
          workspaces,
          Extensions.NONE);
    }

    /** Keeping no windows between launches. */
    Env(
        Runnable quit,
        Callable<Optional<Path>> chooseFolder,
        Consumer<Path> remember,
        AgentPort agent,
        Consumer<Prefs> savePrefs,
        Watcher watcher,
        Shell shell,
        Callable<List<Path>> chooseFiles,
        LanguagePort languages,
        SessionStore sessions,
        GitPort git,
        ProcessPort terminals,
        HotExit.Backups backups,
        Consoles consoles) {
      this(
          quit,
          chooseFolder,
          remember,
          agent,
          savePrefs,
          watcher,
          shell,
          chooseFiles,
          languages,
          sessions,
          git,
          terminals,
          backups,
          consoles,
          HotExit.Backups.NONE);
    }

    /**
     * Screens handed over at every read of {@code terminals} (deterministic: tests and headless
     * runs).
     */
    Env(
        Runnable quit,
        Callable<Optional<Path>> chooseFolder,
        Consumer<Path> remember,
        AgentPort agent,
        Consumer<Prefs> savePrefs,
        Watcher watcher,
        Shell shell,
        Callable<List<Path>> chooseFiles,
        LanguagePort languages,
        SessionStore sessions,
        GitPort git,
        ProcessPort terminals,
        HotExit.Backups backups,
        HotExit.Backups workspaces) {
      this(
          quit,
          chooseFolder,
          remember,
          agent,
          savePrefs,
          watcher,
          shell,
          chooseFiles,
          languages,
          sessions,
          git,
          terminals,
          backups,
          Consoles.immediate(terminals),
          workspaces);
    }

    /** Keeping no windows between launches, and screens handed over at every read. */
    Env(
        Runnable quit,
        Callable<Optional<Path>> chooseFolder,
        Consumer<Path> remember,
        AgentPort agent,
        Consumer<Prefs> savePrefs,
        Watcher watcher,
        Shell shell,
        Callable<List<Path>> chooseFiles,
        LanguagePort languages,
        SessionStore sessions,
        GitPort git,
        ProcessPort terminals,
        HotExit.Backups backups) {
      this(
          quit,
          chooseFolder,
          remember,
          agent,
          savePrefs,
          watcher,
          shell,
          chooseFiles,
          languages,
          sessions,
          git,
          terminals,
          backups,
          Consoles.immediate(terminals),
          HotExit.Backups.NONE);
    }

    /** Keeping no unsaved files at quit. */
    Env(
        Runnable quit,
        Callable<Optional<Path>> chooseFolder,
        Consumer<Path> remember,
        AgentPort agent,
        Consumer<Prefs> savePrefs,
        Watcher watcher,
        Shell shell,
        Callable<List<Path>> chooseFiles,
        LanguagePort languages,
        SessionStore sessions,
        GitPort git,
        ProcessPort terminals) {
      this(
          quit,
          chooseFolder,
          remember,
          agent,
          savePrefs,
          watcher,
          shell,
          chooseFiles,
          languages,
          sessions,
          git,
          terminals,
          HotExit.Backups.NONE);
    }

    /** Without terminals. */
    Env(
        Runnable quit,
        Callable<Optional<Path>> chooseFolder,
        Consumer<Path> remember,
        AgentPort agent,
        Consumer<Prefs> savePrefs,
        Watcher watcher,
        Shell shell,
        Callable<List<Path>> chooseFiles,
        LanguagePort languages,
        SessionStore sessions,
        GitPort git) {
      this(
          quit,
          chooseFolder,
          remember,
          agent,
          savePrefs,
          watcher,
          shell,
          chooseFiles,
          languages,
          sessions,
          git,
          ProcessPort.NONE);
    }

    /** Without git. */
    Env(
        Runnable quit,
        Callable<Optional<Path>> chooseFolder,
        Consumer<Path> remember,
        AgentPort agent,
        Consumer<Prefs> savePrefs,
        Watcher watcher,
        Shell shell,
        Callable<List<Path>> chooseFiles,
        LanguagePort languages,
        SessionStore sessions) {
      this(
          quit,
          chooseFolder,
          remember,
          agent,
          savePrefs,
          watcher,
          shell,
          chooseFiles,
          languages,
          sessions,
          GitPort.NONE);
    }

    /** Keeping no sessions between launches. */
    Env(
        Runnable quit,
        Callable<Optional<Path>> chooseFolder,
        Consumer<Path> remember,
        AgentPort agent,
        Consumer<Prefs> savePrefs,
        Watcher watcher,
        Shell shell,
        Callable<List<Path>> chooseFiles,
        LanguagePort languages) {
      this(
          quit,
          chooseFolder,
          remember,
          agent,
          savePrefs,
          watcher,
          shell,
          chooseFiles,
          languages,
          SessionStore.NONE);
    }

    /** Without language servers. */
    Env(
        Runnable quit,
        Callable<Optional<Path>> chooseFolder,
        Consumer<Path> remember,
        AgentPort agent,
        Consumer<Prefs> savePrefs,
        Watcher watcher,
        Shell shell,
        Callable<List<Path>> chooseFiles) {
      this(
          quit,
          chooseFolder,
          remember,
          agent,
          savePrefs,
          watcher,
          shell,
          chooseFiles,
          LanguagePort.NONE);
    }

    /**
     * Without a watcher or a shell: nothing on disk is followed, no file is revealed or trashed.
     */
    Env(
        Runnable quit,
        Callable<Optional<Path>> chooseFolder,
        Consumer<Path> remember,
        AgentPort agent,
        Consumer<Prefs> savePrefs) {
      this(
          quit,
          chooseFolder,
          remember,
          agent,
          savePrefs,
          Watcher.NONE,
          Shell.NONE,
          List::of,
          LanguagePort.NONE);
    }

    /** With settings that are not saved anywhere. */
    Env(
        Runnable quit,
        Callable<Optional<Path>> chooseFolder,
        Consumer<Path> remember,
        AgentPort agent) {
      this(quit, chooseFolder, remember, agent, p -> {});
    }

    /** Quits with {@code quit}; no folder dialog, nothing remembered, no agent. */
    static Env quitting(Runnable quit) {
      return new Env(quit, Optional::empty, p -> {}, AgentPort.NONE);
    }
  }

  /**
   * Follows folders on disk, outside the pure update: the shell's side of {@link Changed}.
   * Implementations are thread-safe: {@link #watch} comes from a command while {@link #run} blocks
   * on its own thread.
   */
  interface Watcher {

    /** Watch exactly {@code folders} from now on. */
    void watch(Set<Path> folders) throws Exception;

    /** Blocks, sending the folders in which something changed, a batch after each quiet moment. */
    void run(Consumer<Set<Path>> changed) throws Exception;

    /** Watches nothing; {@link #run} returns at once. */
    Watcher NONE =
        new Watcher() {
          @Override
          public void watch(Set<Path> folders) {}

          @Override
          public void run(Consumer<Set<Path>> changed) {}
        };
  }

  /**
   * What the folder panel's menu asks of the desktop: reveal a file in the Finder, move it to the
   * Trash, copy text. Each runs inside a command.
   */
  interface Shell {

    /** Shows {@code file} in the system's file manager. */
    void reveal(Path file) throws Exception;

    /** Moves {@code file} to the Trash (or the desktop's wastebasket), where it can be restored. */
    void trash(Path file) throws Exception;

    /** Puts {@code text} on the clipboard. */
    void copy(String text) throws Exception;

    /** Opens {@code file} in the app the system opens it with. */
    default void open(Path file) throws Exception {}

    /** Opens {@code uri} (an http or https address) in the default browser. */
    default void browse(String uri) throws Exception {}

    /** Opens the system's terminal in {@code folder}. */
    default void terminal(Path folder) throws Exception {}

    /** Plays the system's alert sound. */
    default void beep() throws Exception {}

    /**
     * What {@code git args} prints in {@code folder}, or nothing when git fails there (not a
     * repository, or no git). Runs git for real; ten seconds at most.
     */
    default Optional<String> git(Path folder, String... args) throws Exception {
      var command = new ArrayList<String>();
      command.add("git");
      command.addAll(List.of(args));
      Process p;
      try {
        p =
            new ProcessBuilder(command)
                .directory(folder.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
      } catch (IOException e) {
        return Optional.empty(); // no git
      }
      p.getOutputStream().close();
      var out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      if (!p.waitFor(10, TimeUnit.SECONDS)) {
        p.destroy();
        return Optional.empty();
      }
      return p.exitValue() == 0 ? Optional.of(out) : Optional.empty();
    }

    /** Does nothing. */
    Shell NONE =
        new Shell() {
          @Override
          public void reveal(Path file) {}

          @Override
          public void trash(Path file) {}

          @Override
          public void copy(String text) {}
        };
  }

  /** Follow what changes on disk under {@code root}: start once, at launch. */
  static Cmd<Msg> watch(Env env, Path root) {
    return Cmd.stream(
        emit -> {
          env.watcher().watch(Set.of(root));
          env.watcher().run(folders -> emit.accept(new Changed(folders)));
        },
        WatchEnded::new);
  }

  /** A message that comes from work in the background, not from the user. */
  static boolean background(Msg msg) {
    return switch (msg) {
      case Listed _,
          Indexed _,
          Opened _,
          Reloaded _,
          Changed _,
          Watched _,
          WatchEnded _,
          Saved _,
          Caret _,
          Remembered _,
          Quitting _,
          Harness.Event _,
          Harness.Ended _,
          Harness.Woke _,
          Harness.Followed _,
          Harness.Follow _,
          Harness.FileLoaded _,
          Harness.KeySaved _,
          Harness.SignedIn _,
          Harness.SignedOut _,
          Harness.CodexReady _,
          Harness.Done _,
          Harness.StopReturned _,
          Harness.StopDue _,
          Harness.SteerAnswered _,
          Harness.Backgrounded _,
          Harness.BackgroundStopped _,
          Harness.Compacted _,
          Harness.ContextRead _,
          Harness.PreviewRead _,
          Harness.ModelsKept _,
          Harness.WorktreeMade _,
          Customize.Was _,
          Customize.Failed _,
          Customize.Hot _,
          Harness.Configured _,
          Harness.Kept _,
          Harness.StoredListed _,
          Harness.ModelsListed _,
          Harness.LimitsRead _,
          Harness.LimitsKept _,
          Harness.FormsKept _,
          Harness.PictureFetched _,
          Harness.Second _,
          Menus.Done _,
          Code.Event _,
          Code.EventsEnded _,
          Code.Synced _,
          Code.CaretAt _,
          Code.Completed _,
          Code.LinkOver _,
          Code.LinkDue _,
          Code.LinkProbed _,
          Code.HoverShown _,
          Code.Hovered _,
          Code.Signed _,
          Code.HighlightDue _,
          Code.Highlighted _,
          FileGit.Linked _,
          FileGit.Historied _,
          FileGit.CommitRead _,
          Code.RenamePrepared _,
          Code.ActionsFound _,
          Code.ActionResolved _,
          Code.Edited _,
          Code.EditWritten _,
          Code.Commanded _,
          Code.Recheck _,
          Code.Restarted _,
          Code.ServerSettingsReady _,
          Toasts.Close _,
          Changes.Msg _,
          Blame.Due _,
          Blame.Blamed _,
          Blame.Rested _,
          Tasks.Found _,
          Hunks.Staged _ ->
          true;
      case Harness.Ran r -> background(r.msg());
      case Crews.Msg c -> Crews.background(c);
      case ModelMenu.Msg x -> ModelMenu.background(x);
      case Terminals.Msg t -> Terminals.background(t);
      case Servers.Msg s -> Servers.background(s);
      case ProjectSearch.Msg s -> ProjectSearch.background(s);
      case Outline.Msg o -> Outline.background(o);
      case Tree.Msg t -> Tree.background(t);
      case Crumbs.Msg c -> Crumbs.background(c);
      case Decor.Msg d -> Decor.background(d);
      case Trees.Msg _ -> true;
      case Problems.Msg o -> Problems.background(o);
      case Saves.Msg s -> Saves.background(s);
      case HotExit.Msg h -> HotExit.background(h);
      case UserKeys.Msg u -> UserKeys.background(u);
      case Encodings.Msg e -> Encodings.background(e);
      case Diagnostics.Msg d -> Diagnostics.background(d);
      case Panes.Msg _ -> false;
      case Pictures.Msg _ -> false;
      case Runnables.Msg r -> Runnables.background(r);
      case Workspace.Msg w -> Workspace.background(w);
      case References.Msg r -> References.background(r);
      default -> false;
    };
  }

  /**
   * The folders to follow: the root, the open folders shown in the panel, and those of open files.
   */
  static Set<Path> watched(Model m) {
    var out = new TreeSet<Path>();
    out.add(m.root());
    for (var f : m.expanded()) {
      if (m.listings().containsKey(f) && !JdkSources.holds(f) && !Archives.named(f)) {
        out.add(f);
      }
    }
    for (var d : m.docs()) {
      d.path().map(Path::getParent).ifPresent(out::add);
    }
    out.addAll(
        m.projects()
            .changes()
            .watch()); // git's own folders: a commit, a checkout or staging changes them
    return out;
  }

  /**
   * The next state for {@code msg}, running effects through {@code env}; the watcher follows the
   * model.
   */
  static Next<Model, Msg> update(Model m, Msg msg, Env env) {
    if (m.menu().isPresent() && !(msg instanceof Menus.ShowMenu) && !background(msg)) {
      m = m.menu(Optional.empty()); // whatever the user does next, the menu closes
    }
    var before = m;
    var next =
        Harness.checked(
            m,
            Terminals.follow(
                m,
                msg,
                Workbench.reveal(
                    m,
                    Trees.follow(
                        Decor.follow(
                            Outline.follow(
                                Blame.follow(
                                    Changes.follow(
                                        m, msg, Code.follow(m, msg, react(m, msg, env), env), env),
                                    env),
                                env),
                            env))),
                env));
    next = Connect.carried(before, next, env);
    var folders = watched(next.state());
    if (env.watcher() == Watcher.NONE
        || next.state().welcome()
        || folders.equals(watched(m)) && !(msg instanceof FolderChosen)) {
      return next;
    }
    return Next.of(
        next.state(),
        Cmd.batch(
            next.cmd(),
            Cmd.perform(
                () -> {
                  env.watcher().watch(folders);
                  return true;
                },
                r -> new Watched())));
  }

  private static Next<Model, Msg> react(Model m, Msg msg, Env env) {
    Runnable quit = env.quit();
    if (!(msg instanceof Quit)
        && !(msg instanceof Quitting)
        && m.quitArmed()
        && !(msg instanceof Caret)
        && !(msg instanceof Listed)
        && !(msg instanceof Indexed)) {
      m = m.quit(false); // anything the user does in between takes the ⌘Q back
    }
    var model = m;
    return switch (msg) {
      case Quit()
          when !model.quitArmed()
              && Workbench.on(model, "confirm_quit")
              && model.docs().stream().noneMatch(Tab::dirty) ->
          Next.of(model.quit(true).notice("\u2318Q again to quit"));
      case Quit() -> {
        long unsaved = model.docs().stream().filter(Tab::dirty).count();
        if (!model.quitArmed() && env.backups() != HotExit.Backups.NONE && HotExit.keeps(model)) {
          var backup = HotExit.backup(model);
          var backups = env.backups();
          yield Next.of(
              model.notice("Keeping the unsaved files\u2026"),
              Cmd.<Boolean, Msg>perform(
                  () -> {
                    backups.write(model.root(), backup);
                    Harness.keepBusy(model, env);
                    Workspace.keep(model, env);
                    quit.run();
                    return true;
                  },
                  r -> r.<Msg>fold(ok -> new Quitting(), HotExit.KeepFailed::new)));
        }
        if (unsaved == 0 || model.quitArmed()) {
          yield Next.of(
              model.quit(false),
              Cmd.perform(
                  () -> {
                    Harness.keepBusy(model, env);
                    Workspace.keep(model, env);
                    quit.run();
                    return true;
                  },
                  r -> new Quitting()));
        }
        yield Next.of(
            model
                .quit(true)
                .notice(
                    unsaved
                        + (unsaved == 1 ? " file has" : " files have")
                        + " unsaved changes: \u2318S to save, \u2318Q again to quit without"
                        + " saving"));
      }
      case Quitting() -> Next.of(model);
      case WindowMinimize() ->
          Next.of(
              model,
              Cmd.perform(
                  () -> {
                    Desktop.minimize();
                    return true;
                  },
                  r -> new WindowDone()));
      case WindowMaximize() ->
          Next.of(
              model,
              Cmd.perform(
                  () -> {
                    Desktop.toggleMaximize();
                    return true;
                  },
                  r -> new WindowDone()));
      case WindowDone() -> Next.of(model);
      default -> Sidebar.observed(model, Harness.followed(model, step(model, msg, env), env));
    };
  }

  private static Next<Model, Msg> step(Model m, Msg msg, Env env) {
    return switch (msg) {
      case Quit _, Quitting _ -> throw new IllegalStateException("handled in update");
      case WindowMinimize _, WindowMaximize _, WindowDone _ ->
          throw new IllegalStateException("handled in update");
      case Harness.Msg h -> Harness.update(m, h, env);
      case Crews.Msg c -> Crews.update(m, c, env);
      case Settings.Msg x -> Settings.update(m, x, env);
      case SettingsFile.Msg x -> SettingsFile.update(m, x, env);
      case InlineEdit.Msg x -> InlineEdit.update(m, x, env);
      case Predict.Msg x -> Predict.update(m, x, env);
      case Symbols.Msg x -> Symbols.update(m, x, env);
      case Palette.Msg x -> Palette.update(m, x, env);
      case ThemePicker.Msg x -> ThemePicker.update(m, x, env);
      case TitlePickers.Msg x -> TitlePickers.update(m, x, env);
      case SessionHeader.Msg x -> SessionHeader.update(m, x, env);
      case Customize.Msg x -> Customize.update(m, x, env);
      case McpForm.Msg x -> McpForm.update(m, x, env);
      case SetupView.Msg x -> SetupView.update(m, x, env);
      case McpSignIns.Msg x -> McpSignIns.update(m, x, env);
      case ModelMenu.Msg x -> ModelMenu.update(m, x, env);
      case CycleIndent() -> Next.of(m.doc().map(d -> m.doc(d.nextIndent())).orElse(m));
      case OpenFolder() -> {
        var choose = env.chooseFolder();
        yield Next.of(
            m,
            Cmd.perform(
                () -> choose.call().filter(Files::isDirectory),
                FolderChosen::new)); // the stat here: on a slow mount it must not stall the window
      }
      case FolderChosen(var chosen) when m.welcome() ->
          chosen.fold(
              folder ->
                  folder
                      .map(f -> Welcome.open(m, f.toAbsolutePath().normalize(), env))
                      .orElse(Next.of(m)),
              err -> Toasts.show(m, Kit.Tone.ERROR, "Could not open the folder", err));
      case FolderChosen(var chosen) ->
          chosen.fold(
              folder ->
                  folder
                      .map(f ->
                          folderOpened(
                              Workspace.switched(m, f.toAbsolutePath().normalize(), env), env))
                      .orElse(Next.of(m)),
              err -> Toasts.show(m, Kit.Tone.ERROR, "Could not open the folder", err));
      case Remembered() -> Next.of(m);
      case UseSyntax() ->
          Next.of(
              m.doc()
                  .map(d ->
                      SyntaxTheme.parse(d.text().toString(), baseName(d.name()))
                          .fold(
                              theme ->
                                  m.syntax(Optional.of(theme))
                                      .notice("Syntax colours: " + theme.name()),
                              err ->
                                  m.syntax(Optional.empty())
                                      .notice(
                                          "Syntax colours: the theme's own ("
                                              + d.name()
                                              + " is "
                                              + err
                                              + ")")))
                  .orElse(m));
      case Toggle(var folder) -> {
        var expanded = new HashSet<>(m.expanded());
        if (!expanded.remove(folder)) {
          expanded.add(folder);
          yield Next.of(
              m.tree(m.listings(), expanded),
              m.listings().containsKey(folder) ? Cmd.none() : list(m, folder));
        }
        yield Next.of(m.tree(m.listings(), expanded));
      }
      case Listed(var folder, var entries, var peek) ->
          entries.fold(
              list -> Tree.listed(m, folder, list, peek, env.languages()),
              err -> Toasts.show(m, Kit.Tone.ERROR, "Cannot list " + folder.getFileName(), err));
      case Vanished(var folder) -> {
        boolean known = m.listings().containsKey(folder);
        var listings = new HashMap<>(m.listings());
        listings.keySet().removeIf(p -> p.startsWith(folder));
        var expanded = new HashSet<>(m.expanded());
        expanded.removeIf(p -> p.startsWith(folder));
        var next = m.tree(listings, expanded);
        yield folder.equals(m.root()) && known
            ? Toasts.show(
                next,
                Kit.Tone.WARNING,
                folder.getFileName() + " is gone",
                "The open folder was deleted or moved. Open another with \u2318O.")
            : Next.of(next);
      }
      case Indexed(var root, var files) ->
          Next.of(
              root.equals(m.root())
                  ? files.fold(m::index, err -> m.notice("Cannot index the folder: " + err))
                  : m);
      case Open(var file, var asked) when m.welcome() ->
          Toasts.show(
              m,
              Kit.Tone.INFO,
              "Open a folder first",
              file.getFileName() + " opens in a folder's window: choose one with Open Folder.");
      case Open(var file, var asked) when JdkSources.holds(file) ->
          Code.update(m, new Code.OpenJdkFile(file, asked), env);
      case Open(var file, var asked) -> {
        boolean keep = Workbench.keeps(m, asked);
        for (int i = 0; i < m.docs().size(); i++) {
          if (m.docs().get(i).path().equals(Optional.of(file))) {
            var shown = m.docs(m.docs(), i).panel(Panel.NONE).notice("");
            yield Next.of(keep ? keep(shown, i) : shown);
          }
        }
        yield Next.of(
            m.panel(Panel.NONE).notice("Opening " + file.getFileName() + "…"),
            Cmd.perform(() -> Disk.read(file), r -> new Opened(file, r, keep)));
      }
      case Opened(var file, var loaded, var keep)
          when m.docs().stream().anyMatch(d -> d.path().equals(Optional.of(file))) ->
          step(m, new Open(file, keep), env); // a double click overtook the read
      case Opened(var file, var loaded, var keep) ->
          loaded.fold(
              contents -> {
                int id = m.nextId();
                var shown =
                    Next.<Model, Msg>of(
                        opened(m.notice(""), tab(id, file, contents, !keep, m.prefs().indent())),
                        contents instanceof Disk.Text ? Saves.configure(id, file) : Cmd.none());
                if (!(contents instanceof Disk.Text)
                    || !m.prefs().options().bool("markdown_preview.open_markdown_files_in_preview")
                    || !Languages.of(file.getFileName().toString()).name().equals("Markdown")) {
                  return shown;
                }
                var preview = MdPreview.update(shown.state(), new MdPreview.OpenHere(id), env);
                return Next.of(preview.state(), shown.cmd().combine(preview.cmd()));
              },
              err ->
                  Toasts.show(
                      m.notice(""), Kit.Tone.ERROR, "Could not open " + file.getFileName(), err));
      case ResizeSidebar(
              var drag,
              var lead) -> { // narrower than the least width it closes; the same drag can open it
        // again
        float others =
            lead
                + PadView.CONTENT_BASIS
                + SPLITTER
                + (m.harness().layout().right()
                    ? Prefs.PANEL_MIN + SPLITTER
                    : 0); // the text and the right panel's least
        int most = Prefs.most(Prefs.SIDEBAR_MAX, Prefs.SIDEBAR_MIN, drag.within().width(), others);
        var fit = Prefs.fit(drag.x() - lead - SPLITTER / 2f, Prefs.SIDEBAR_MIN, most);
        var next =
            fit.isPresent()
                ? m.prefs(m.prefs().sidebar(m.harness().view(), fit.getAsInt())).sidebar(true)
                : m.sidebar(false);
        var prefs = next.prefs();
        yield drag.phase() != Drag.Phase.END
            ? Next.of(next)
            : Next.of(
                next,
                Cmd.perform(
                    () -> {
                      env.savePrefs().accept(prefs);
                      return true;
                    },
                    r -> new Remembered()));
      }
      case Keep(var i) -> Next.of(i >= 0 && i < m.docs().size() ? keep(m.docs(m.docs(), i), i) : m);
      case Changed(var folders) -> {
        env.languages().foldersChanged(folders);
        var cmds = new ArrayList<Cmd<Msg>>();
        for (var f : folders) {
          if (m.listings().containsKey(f)) {
            cmds.add(list(m, f));
          }
        }
        for (var d : m.docs()) {
          if (d.path().isPresent() && folders.contains(d.path().get().getParent())) {
            var file = d.path().get();
            // a file reopened in a charset of the user's choosing is read in it again
            var charset = d.asText().map(Doc::encoding).filter(e -> !e.equals(Disk.UTF_8));
            cmds.add(
                Cmd.perform(
                    () -> charset.isPresent() ? Disk.read(file, charset.get()) : Disk.read(file),
                    r -> new Reloaded(d.id(), r)));
          }
        }
        if (!cmds.isEmpty()) {
          cmds.add(index(m.root()));
        }
        cmds.add(Workbench.askGone(m, folders));
        Cmd<Msg> all = Cmd.none();
        for (var c : cmds) {
          all = all.combine(c);
        }
        yield Next.of(m, all);
      }
      case Reloaded(var id, var loaded) ->
          Next.of(
              loaded.fold(
                  now -> {
                    var docs = new ArrayList<Tab>();
                    String changed = null;
                    for (var d : m.docs()) {
                      if (d.id() == id && d.path().isPresent()) {
                        boolean differs =
                            switch (now) {
                              case Disk.Text(var text, var _, var _) ->
                                  d.asText().filter(x -> text.equals(x.saved())).isEmpty();
                              case Disk.Picture _, Disk.Other _ -> d.asText().isPresent();
                            };
                        if (d.dirty() && differs) {
                          changed =
                              d.name()
                                  + " changed on disk; you have unsaved changes (⌘S keeps yours)";
                        }
                        docs.add(reloaded(d, d.path().get(), now, m.prefs().indent()));
                      } else {
                        docs.add(d);
                      }
                    }
                    var after = m.docs(docs, m.active());
                    return changed == null ? after : after.notice(changed);
                  },
                  err -> m)); // gone or unreadable: the tab keeps its text
      case Watched(), WatchEnded _ -> Next.of(m);
      case Menus.Msg f -> Menus.update(m, f, env);
      case Projects.Msg p -> Projects.update(m, p, env);
      case Sidebar.Msg x -> Sidebar.update(m, x, env);
      case Tree.Msg t -> Tree.update(m, t);
      case Changes.Msg g -> Changes.update(m, g, env);
      case GitPanel.Msg g -> GitPanel.update(m, g, env);
      case Review.Msg r -> Review.update(m, r, env);
      case Blame.Msg b -> Blame.update(m, b, env);
      case Hunks.Msg h -> Hunks.update(m, h, env);
      case Merges.Msg x -> Merges.update(m, x, env);
      case Terminals.Msg x -> Terminals.update(m, x, env);
      case Servers.Msg x -> Servers.update(m, x, env);
      case StatusBar.Msg x -> StatusBar.update(m, x, env);
      case Tasks.Msg x -> Tasks.update(m, x, env);
      case ProjectSearch.Msg x -> ProjectSearch.update(m, x, env);
      case Outline.Msg x -> Outline.update(m, x, env);
      case Crumbs.Msg x -> Crumbs.update(m, x);
      case Pictures.Msg x -> Pictures.update(m, x);
      case Runnables.Msg x -> Runnables.update(m, x, env);
      case TrajectoryView.Open o -> {
        var opened = TrajectoryView.update(m, o);
        var shown =
            SessionHeader.update(
                opened.state(),
                new SessionHeader.ShowTab(o.session(), SessionHeader.Tab.CHAT),
                env);
        yield Next.of(shown.state(), opened.cmd().combine(shown.cmd()));
      }
      case TrajectoryView.Msg x -> TrajectoryView.update(m, x);
      case StatisticsView.Msg x -> StatisticsView.update(m, x);
      case Decor.Msg x -> Decor.update(m, x, env);
      case Trees.Msg x -> Trees.update(m, x);
      case Problems.Msg x -> Problems.update(m, x);
      case Saves.Msg x -> Saves.update(m, x, env);
      case HotExit.Msg x -> HotExit.update(m, x, env);
      case UserKeys.Msg x -> UserKeys.update(m, x, env);
      case Diagnostics.Msg x -> Diagnostics.update(m, x, env);
      case Encodings.Msg x -> Encodings.update(m, x, env);
      case Panes.Msg x -> Panes.update(m, x, env);
      case Workspace.Msg x -> Workspace.update(m, x, env);
      case References.Msg x -> References.update(m, x, env);
      case FileGit.Msg f -> FileGit.update(m, f, env);
      case Code.Msg c -> Code.update(m, c, env);
      case Toasts.Act(var id, var message) ->
          update(Toasts.update(m, new Toasts.Close(id)).state(), message, env);
      case Toasts.Msg t -> Toasts.update(m, t);
      case Alerts.Msg a -> {
        var answered = Alerts.answer(m, a);
        yield answered
            .run()
            .map(run -> update(answered.model(), run, env))
            .orElseGet(() -> Next.of(answered.model()));
      }
      case Unsaved.Msg u -> Unsaved.update(m, u, env);
      case Trusting.Msg t -> Trusting.update(m, t, env);
      case Connect.Msg c -> Connect.update(m, c, env);
      case MdPreview.Msg u -> MdPreview.update(m, u, env);
      case Workbench.Msg u -> Workbench.update(m, u);
      case Edit(var change) -> {
        var edited = m.doc().map(d -> m.doc(d.text(change.after()))).orElse(m);
        yield Next.of(edited, Predict.typed(edited).combine(HotExit.typed(edited)));
      }
      case Caret(var at) ->
          Next.of(m.doc().map(d -> m.doc(d.caret(at)).live(m.live().done(d.id()))).orElse(m));
      case Show(var i) -> Next.of(i >= 0 && i < m.docs().size() ? m.docs(m.docs(), i) : m);
      case Cycle(var delta) ->
          Next.of(
              m.docs().isEmpty()
                  ? m
                  : m.docs(m.docs(), Math.floorMod(m.active() + delta, m.docs().size())));
      case Close(var i) -> close(m, i);
      case CloseActive() ->
          m.active() >= 0
              ? close(m, m.active())
              : m.docs().isEmpty()
                      && m.harness().view() == Harness.View.EDITOR
                      && Workbench.closesWindow(m, Platform.current())
                  ? react(m, new Quit(), env)
                  : Next.of(m);
      case NewDoc() -> {
        int n = 1;
        for (var d : m.docs()) {
          if (d.path().isEmpty()) {
            n++;
          }
        }
        yield Next.of(
            m.added(
                new Doc(
                    m.nextId(),
                    Optional.empty(),
                    "Untitled " + n,
                    "",
                    "",
                    Saves.newEol(m.prefs()),
                    new Position(1, 1, 0, 0),
                    m.prefs().indent())));
      }
      case Save() when readOnly(m) -> refuse(m);
      case Save() ->
          m.doc()
              .map(d -> d.path().isPresent() ? Saves.save(m, d, d.path().get()) : saveAsShow(m, d))
              .orElse(Next.of(m));
      case Saved(var id, var file, var text, var result) when m.closing().contains(id) -> {
        var rest = new HashSet<>(m.closing());
        rest.remove(id);
        var after = update(m.closing(rest), msg, env);
        yield result.fold(p -> Unsaved.closeSaved(after, id), e -> after);
      }
      case Saved(var id, var file, var text, var result) ->
          result.fold(
              p -> {
                var docs = new ArrayList<Tab>();
                for (var d : m.docs()) {
                  docs.add(
                      d.id() == id ? d.asText().<Tab>map(x -> x.savedAs(file, text)).orElse(d) : d);
                }
                return SettingsFile.saved(
                    Code.saved(
                        UserKeys.saved(
                            m.docs(docs, m.active())
                                .panel(m.panel() == Panel.SAVE_AS ? Panel.NONE : m.panel())
                                .notice(
                                    "Saved "
                                        + m.root().relativize(file.toAbsolutePath()).toString()),
                            file,
                            text),
                        file,
                        env),
                    file,
                    text,
                    env);
              },
              err -> Toasts.show(m.notice(""), Kit.Tone.ERROR, "Could not save", err));
      case SaveAsShow() -> m.doc().map(d -> saveAsShow(m, d)).orElse(Next.of(m));
      case SaveAsPath(var p) -> Next.of(m.texts(m.find(), m.replace(), m.query(), p));
      case SaveAsConfirm() -> {
        var target = m.saveAs().strip();
        if (target.isEmpty() || m.doc().isEmpty()) {
          yield Next.of(m);
        }
        var file = m.root().resolve(target).normalize();
        yield Saves.save(m, m.doc().get(), file);
      }
      case FindShow() ->
          m.tab().orElse(null) instanceof Results r
              ? References.update(m, new References.FocusFilter(r.id()), env)
              : Next.of(m.textless() ? m : FindBar.opened(m));
      case FindText(var t) -> Next.of(FindBar.text(m, t));
      case ReplaceText(var t) -> Next.of(m.texts(m.find(), t, m.query(), m.saveAs()));
      case FindNext() -> Next.of(FindBar.next(m));
      case FindPrev() -> Next.of(FindBar.previous(m));
      case ReplaceOne(), ReplaceAll() when readOnly(m) -> refuse(m);
      case ReplaceOne() -> Next.of(FindBar.replaceOne(m));
      case ReplaceAll() -> Next.of(FindBar.replaceAll(m));
      case FindBar.Msg f -> FindBar.update(m, f);
      case PanelClose() when m.menu().isPresent() -> Next.of(m.menu(Optional.empty()));
      case PanelClose() when m.code().popup().isPresent() ->
          Next.of(m.code(m.code().popup(Optional.empty())));
      case PanelClose()
          when m.harness().dialog().filter(Connect.Open.class::isInstance).isPresent() ->
          Next.of(Connect.closed(m));
      case PanelClose()
          when m.harness().dialog().filter(Trusting.Ask.class::isInstance).isPresent() ->
          Harness.update(m, new Harness.CloseDialog(), env);
      case PanelClose() ->
          m.harness().dialog().isPresent()
              ? Next.of(m.harness(m.harness().dialog(Optional.empty())))
              : Next.of(
                  m.panel(Panel.NONE)
                      .found(Optional.empty())
                      .notice("")
                      .closing(
                          m.panel() != Panel.SAVE_AS
                              ? m.closing()
                              : m.closing().stream()
                                  .filter(id -> m.doc().filter(d -> d.id() == id).isEmpty())
                                  .collect(Collectors.toSet())));
      case QuickShow() ->
          Next.of(m.panel(Panel.QUICK_OPEN).texts(m.find(), m.replace(), "", m.saveAs()).quick(0));
      case GoToLineShow() ->
          Next.of(
              m.textless()
                  ? m
                  : m.panel(Panel.GO_TO_LINE)
                      .texts(m.find(), m.replace(), "", m.saveAs())
                      .notice(""));
      case GoToLineText(var t) -> Next.of(m.texts(m.find(), m.replace(), t, m.saveAs()));
      case GoToLineConfirm() -> {
        var at = m.doc().flatMap(d -> GoToLine.target(m.query(), d.text()));
        yield at.isEmpty()
            ? Next.of(m)
            : Next.of(
                m.panel(Panel.NONE)
                    .found(Optional.of(new TextRange(at.get().index(), at.get().index()))));
      }
      case Query(var q) -> Next.of(m.texts(m.find(), m.replace(), q, m.saveAs()).quick(0));
      case QuickPick(var file) -> step(m, new Open(file, Workbench.keepsFromFinder(m)), env);
      case QuickMove(var delta) -> {
        int n = QuickOpen.hits(m).size();
        yield Next.of(n == 0 ? m : m.quick(Math.floorMod(m.quick() + delta, n)));
      }
      case QuickFirst() -> {
        var hits = QuickOpen.hits(m);
        yield hits.isEmpty()
            ? Next.of(m)
            : step(
                m,
                new Open(
                    hits.get(Math.clamp(m.quick(), 0, hits.size() - 1)),
                    Workbench.keepsFromFinder(m)),
                env);
      }
      case ToggleSidebar() -> Next.of(m.sidebar(!m.sidebar()));
    };
  }

  /** Whether the shown document is a library's source, which no command may change. */
  static boolean readOnly(Model m) {
    return m.doc().filter(d -> readOnly(m, d)).isPresent();
  }

  /**
   * Whether tab {@code t} is a library's source: a copy {@link Library} keeps, or a file of a
   * library shown under External Libraries ({@link Tree#shelved}).
   */
  static boolean readOnly(Model m, Tab t) {
    return t.readOnly() || t.path().filter(p -> readOnly(m, p)).isPresent();
  }

  /**
   * Whether {@code file} may not be changed: a library's copy ({@link Library}) or a file under
   * External Libraries ({@link Tree#shelved}). Every write a document or a server asks for ({@link
   * Saves#save}, {@link Code#applyEdit}) is refused for it.
   */
  static boolean readOnly(Model m, Path file) {
    return Library.holds(file) || JdkSources.holds(file) || Tree.shelved(m.projects().tree(), file);
  }

  /** Says that the shown document cannot be changed or saved, and how to get a copy that can. */
  static Next<Model, Msg> refuse(Model m) {
    return Toasts.show(
        m,
        Kit.Tone.INFO,
        m.doc().map(Doc::name).orElse("This file") + " is read-only",
        "It is a library's source. Save As keeps a copy you can edit.");
  }

  /**
   * {@code d} opened: a preview replaces the preview tab if there is one without changes, else it
   * opens in a new tab; a kept file always opens in a new tab.
   */
  private static Model opened(Model m, Tab d) {
    if (d.preview()) {
      for (int i = 0; i < m.docs().size(); i++) {
        var old = m.docs().get(i);
        if (old.preview() && !old.dirty() && !(old instanceof Results)) {
          return m.replaced(i, d);
        }
      }
    }
    return Workbench.limited(m.added(d));
  }

  /** Tab {@code i} kept. */
  private static Model keep(Model m, int i) {
    var docs = new ArrayList<>(m.docs());
    docs.set(i, docs.get(i).kept());
    return m.docs(docs, m.active());
  }

  /**
   * Where a search from the caret starts: at the selection's start, so typing refines the match in
   * place.
   */
  private static int start(Doc d) {
    return d.caret().start();
  }

  static Next<Model, Msg> saveAsShow(Model m, Doc d) {
    var suggestion =
        d.path()
            .map(p -> m.root().relativize(p.toAbsolutePath()).toString())
            .orElse(d.name().toLowerCase(Locale.ROOT).replace(' ', '-') + ".txt");
    return Next.of(m.panel(Panel.SAVE_AS).texts(m.find(), m.replace(), m.query(), suggestion));
  }

  static Cmd<Msg> write(Doc d, Path file) {
    var text = d.text();
    return Cmd.perform(
        () -> Disk.write(file, text, d.eol(), d.encoding()), r -> new Saved(d.id(), file, text, r));
  }

  private static Next<Model, Msg> close(Model m, int i) {
    if (i < 0 || i >= m.docs().size()) {
      return Next.of(m);
    }
    var d = m.docs().get(i);
    if (d.dirty()) {
      return Unsaved.ask(m, List.of(d.id()));
    }
    return Next.of(drop(m, i).notice(""));
  }

  /**
   * {@code m} without tab {@code i}, whatever it holds: the shown tab stays, or its neighbour
   * shows.
   */
  static Model drop(Model m, int i) {
    var docs = new ArrayList<>(m.docs());
    docs.remove(i);
    int active;
    if (docs.isEmpty()) {
      active = -1;
    } else if (i < m.active()) {
      active = m.active() - 1; // a tab on the left went: the shown one moves left
    } else if (i == m.active()) {
      active = Workbench.afterClose(m, i, docs.size()); // the shown one went: show its neighbour
    } else {
      active = m.active();
    }
    return m.docs(docs, active);
  }
}
