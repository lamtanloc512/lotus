package lotus.studio.domain.editor;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import lotus.api.Indent;
import lotus.api.Position;
import lotus.api.Rope;
import lotus.studio.domain.files.Archives;
import lotus.studio.domain.files.Facts;
import lotus.studio.domain.lsp.LibraryPaths;

/** What the editor's messages do to the {@link Editors}. Pure functions. */
public final class EditorRules {

  private EditorRules() {}

  /**
   * Whether {@code file} may not be changed: a library's source kept from a language server's
   * answer ({@link LibraryPaths}), a path of an archive read as a folder, or a file shown under
   * External Libraries ({@link Facts#shelved}). Its editor takes no typing and Save is refused.
   */
  public static boolean readOnly(Path file, Facts facts) {
    return LibraryPaths.holds(file) || Archives.holds(file) || facts.shelved(file);
  }

  /** {@code file}'s tab shown, if it is open. */
  public static Editors show(Editors e, Path file) {
    return e.tab(file).isPresent()
        ? new Editors(e.tabs(), Optional.of(file), e.asking(), e.panes(), e.saveAs(), e.waiting())
        : e;
  }

  /**
   * {@code file} read as {@code contents}: a tab for it after the one shown, and shown, indented as
   * its lines say. A file already open is shown as it is, its edits kept.
   */
  public static Editors opened(Editors e, Path file, Contents contents) {
    return opened(e, file, contents, Tab.Doc.DEFAULT_INDENT);
  }

  /**
   * As {@link #opened(Editors, Path, Contents)}, a file whose lines say nothing indenting by {@code
   * fallback}.
   */
  public static Editors opened(Editors e, Path file, Contents contents, Indent fallback) {
    if (e.tab(file).isPresent()) {
      return show(e, file);
    }
    Tab tab =
        switch (contents) {
          case Contents.Text(var text, var eol, var charset) ->
              Tab.Doc.read(file, text, eol, charset, fallback);
          case Contents.Picture(var image, var size) -> new Tab.Picture(file, image, size, 0);
          case Contents.Unreadable(var why) -> new Tab.Other(file, why);
        };
    var tabs = new ArrayList<>(e.tabs());
    int at = e.current().map(t -> tabs.indexOf(t) + 1).orElse(tabs.size());
    tabs.add(at, tab);
    return new Editors(tabs, Optional.of(file), e.asking(), e.panes(), e.saveAs(), e.waiting());
  }

  /**
   * A new untitled document ({@link Untitled#next}) in a tab after the one shown, and shown.
   *
   * <p>Laws ({@code UntitledLawsTest}): it adds one tab, empty and with nothing to save, whose path
   * no other tab has; every other tab is as it was.
   */
  public static Editors untitled(Editors e) {
    return untitled(e, Tab.Doc.DEFAULT_INDENT);
  }

  /** As {@link #untitled(Editors)}, the new document indenting by {@code indent}. */
  public static Editors untitled(Editors e, Indent indent) {
    var file = Untitled.next(e.tabs());
    var tabs = new ArrayList<>(e.tabs());
    int at = e.current().map(t -> tabs.indexOf(t) + 1).orElse(tabs.size());
    tabs.add(at, Tab.Doc.untitled(file, indent));
    return new Editors(tabs, Optional.of(file), e.asking(), e.panes(), e.saveAs(), e.waiting());
  }

  /**
   * {@code from}'s tab now names {@code to}, which Save As is about to write: its text, edits and
   * caret kept, and to be written even with nothing edited, as a file gone from disk is. Save As's
   * bar closes.
   */
  public static Editors savingAs(Editors e, Path from, Path to) {
    return doc(moved(e, from, to), to, d -> d.onDisk(new OnDisk.Gone())).saveAs(Optional.empty());
  }

  /**
   * The file Save As's {@code typed} path names: a whole path as it is, else under the open folder
   * {@code root}; empty when it is blank, names no file, or is relative with no folder open.
   */
  public static Optional<Path> target(Optional<Path> root, String typed) {
    var t = typed.strip();
    if (t.isEmpty()) {
      return Optional.empty();
    }
    try {
      var p = Path.of(t);
      var file = p.isAbsolute() ? Optional.of(p) : root.map(r -> r.resolve(p));
      return file.map(Path::normalize).filter(f -> f.getFileName() != null && !Untitled.is(f));
    } catch (InvalidPathException e) {
      return Optional.empty();
    }
  }

  /** {@code file}'s text is now {@code text}. */
  public static Editors edited(Editors e, Path file, Rope text) {
    return doc(e, file, d -> d.text(text));
  }

  /** {@code file} was written as {@code text}: that is what is on disk now. */
  public static Editors saved(Editors e, Path file, Rope text) {
    return doc(e, file, d -> d.saved(text).onDisk(OnDisk.SAME));
  }

  /**
   * {@code file}'s text tab after its file was read again following a change on disk: {@code now}
   * is what it holds, empty when it is gone.
   *
   * <p>Laws: a tab without edits takes the disk's text; a tab with edits keeps them, and when the
   * disk holds neither its saved text nor its edited one, it waits for the user's {@link #resolve}
   * ({@link OnDisk.Changed}); a gone file's tab keeps its text ({@link OnDisk.Gone}); a disk that
   * holds what the tab last read or wrote (its own save) changes nothing; a file that no longer
   * reads as text leaves the tab as it was.
   */
  public static Editors reread(Editors e, Path file, Optional<Contents> now) {
    return doc(e, file, d -> reread(d, now));
  }

  /** {@link #reread(Editors, Path, Optional)} of one tab. */
  public static Tab.Doc reread(Tab.Doc d, Optional<Contents> now) {
    if (now.isEmpty()) {
      return d.onDisk() instanceof OnDisk.Gone ? d : d.onDisk(new OnDisk.Gone());
    }
    if (!(now.get() instanceof Contents.Text(var text, var eol, var charset))) {
      return d;
    }
    if (text.equals(d.saved())) {
      return d.onDisk() instanceof OnDisk.Same ? d : d.onDisk(OnDisk.SAME);
    }
    if (!d.dirty()) {
      return d.reread(text, eol, charset);
    }
    if (text.equals(d.text())) {
      return d.saved(text).onDisk(OnDisk.SAME);
    }
    return d.onDisk(new OnDisk.Changed(text, eol));
  }

  /**
   * {@code file}'s answer to "changed on disk": {@link EditorMessage.DiskChoice#RELOAD} takes the
   * disk's text, its edits dropped; {@link EditorMessage.DiskChoice#KEEP} keeps the edits, now
   * measured against the disk's text, so saving writes them over it. A tab not asking is left as it
   * is.
   */
  public static Editors resolve(Editors e, Path file, EditorMessage.DiskChoice choice) {
    return doc(
        e,
        file,
        d ->
            d.onDisk() instanceof OnDisk.Changed(var text, var eol)
                ? switch (choice) {
                  case RELOAD -> d.reread(text, eol, d.charset());
                  case KEEP -> d.saved(text).onDisk(OnDisk.SAME);
                }
                : d);
  }

  /**
   * {@code file}'s tab closed; the tab to its right is shown, else the one to its left. The
   * question about it, if any, goes too.
   */
  public static Editors close(Editors e, Path file) {
    var tabs = new ArrayList<>(e.tabs());
    int at = -1;
    for (int i = 0; i < tabs.size(); i++) {
      if (tabs.get(i).file().equals(file)) {
        at = i;
      }
    }
    if (at < 0) {
      return e;
    }
    tabs.remove(at);
    var shown =
        !e.shown().equals(Optional.of(file))
            ? e.shown()
            : tabs.isEmpty()
                ? Optional.<Path>empty()
                : Optional.of(tabs.get(Math.min(at, tabs.size() - 1)).file());
    return new Editors(
        tabs,
        shown,
        e.asking().filter(a -> !a.equals(file)),
        e.panes(),
        e.saveAs().filter(a -> !a.file().equals(file)),
        e.waiting().stream().filter(w -> !w.equals(file)).toList());
  }

  /**
   * The tabs after {@code from} was renamed {@code to}: a tab of {@code from}, or of a file under
   * it, shows the same file at its new place, with its text, edits and caret; so do the tab shown
   * and the one asked about.
   *
   * <p>Laws: no other tab changes; renaming there and back gives the tabs again.
   */
  public static Editors moved(Editors e, Path from, Path to) {
    var tabs = new ArrayList<Tab>();
    for (var t : e.tabs()) {
      tabs.add(t.file().startsWith(from) ? at(t, moved(t.file(), from, to)) : t);
    }
    return new Editors(
        tabs,
        e.shown().map(p -> moved(p, from, to)),
        e.asking().map(p -> moved(p, from, to)),
        e.panes().moved(from, to),
        e.saveAs().map(a -> a.file(moved(a.file(), from, to))),
        e.waiting().stream().map(p -> moved(p, from, to)).toList());
  }

  private static Path moved(Path p, Path from, Path to) {
    return p.startsWith(from) ? to.resolve(from.relativize(p).toString()).normalize() : p;
  }

  private static Tab at(Tab t, Path file) {
    return switch (t) {
      case Tab.Doc d ->
          new Tab.Doc(
              file, d.text(), d.saved(), d.eol(), d.indent(), d.charset(), d.caret(), d.onDisk());
      case Tab.Picture p -> new Tab.Picture(file, p.image(), p.size(), p.scale());
      case Tab.Other o -> new Tab.Other(file, o.why());
      case Tab.Results r -> r;
    };
  }

  /** Ask whether to save {@code file} before it closes. */
  public static Editors ask(Editors e, Path file) {
    return e.tab(file).isPresent()
        ? new Editors(e.tabs(), e.shown(), Optional.of(file), e.panes(), e.saveAs(), e.waiting())
        : e;
  }

  /**
   * The question answered: the next file waiting to be asked about that is still open with unsaved
   * edits is asked about, else none.
   */
  public static Editors answered(Editors e) {
    var rest = e.waiting().stream().filter(f -> e.tab(f).filter(Tab::dirty).isPresent()).toList();
    return rest.isEmpty()
        ? new Editors(e.tabs(), e.shown(), Optional.empty(), e.panes(), e.saveAs(), List.of())
        : new Editors(
            e.tabs(),
            e.shown(),
            Optional.of(rest.getFirst()),
            e.panes(),
            e.saveAs(),
            rest.subList(1, rest.size()));
  }

  /** Every question about closing dropped: the files asked and waiting stay open, edits kept. */
  public static Editors cancelled(Editors e) {
    return new Editors(e.tabs(), e.shown(), Optional.empty(), e.panes(), e.saveAs(), List.of());
  }

  /**
   * The tabs {@code which} picks closed, but for those with unsaved edits, which are asked about
   * one after the other: the first now, the rest as each question is answered. The tab shown stays
   * shown if it stays open, else the last tab left.
   *
   * <p>Laws ({@code ClosingLawsTest}): no tab is added; every tab {@code which} does not pick
   * stays, in order; every tab it picks with no unsaved edits goes; every one with edits stays and
   * is asked about.
   */
  public static Editors closeWhere(Editors e, Predicate<Path> which) {
    var tabs = new ArrayList<Tab>();
    var dirty = new ArrayList<Path>();
    for (var t : e.tabs()) {
      if (!which.test(t.file())) {
        tabs.add(t);
      } else if (t.dirty()) {
        tabs.add(t);
        dirty.add(t.file());
      }
    }
    var shown =
        e.shown().filter(f -> tabs.stream().anyMatch(t -> t.file().equals(f))).isPresent()
            ? e.shown()
            : tabs.isEmpty() ? Optional.<Path>empty() : Optional.of(tabs.getLast().file());
    var kept =
        new Editors(
            tabs,
            shown,
            e.asking(),
            e.panes(),
            e.saveAs().filter(a -> tabs.stream().anyMatch(t -> t.file().equals(a.file()))),
            e.waiting());
    if (dirty.isEmpty()) {
      return kept;
    }
    var queue = new ArrayList<>(kept.waiting());
    kept.asking().ifPresent(queue::add);
    for (var f : dirty) {
      if (!queue.contains(f)) {
        queue.add(f);
      }
    }
    return new Editors(
        tabs,
        shown,
        Optional.of(queue.getFirst()),
        kept.panes(),
        kept.saveAs(),
        queue.subList(1, queue.size()));
  }

  /**
   * The files of the tabs left of {@code file}'s ({@code before}) or right of it, in tab order;
   * none when it is not open.
   */
  public static List<Path> beside(Editors e, Path file, boolean before) {
    int at = -1;
    for (int i = 0; i < e.tabs().size(); i++) {
      if (e.tabs().get(i).file().equals(file)) {
        at = i;
      }
    }
    if (at < 0) {
      return List.of();
    }
    var side = before ? e.tabs().subList(0, at) : e.tabs().subList(at + 1, e.tabs().size());
    return side.stream().map(Tab::file).toList();
  }

  /** {@code file}'s caret is now {@code at}. */
  public static Editors caret(Editors e, Path file, Position at) {
    return doc(e, file, d -> d.caret(at));
  }

  /**
   * {@code file}'s tab, when it is a text file, changed by {@code change}; the others as they are.
   */
  public static Editors doc(Editors e, Path file, UnaryOperator<Tab.Doc> change) {
    return map(e, file, t -> t instanceof Tab.Doc d ? change.apply(d) : t);
  }

  /**
   * {@code file}'s tab, when it is a picture, changed by {@code change}; the others as they are.
   */
  public static Editors picture(Editors e, Path file, UnaryOperator<Tab.Picture> change) {
    return map(e, file, t -> t instanceof Tab.Picture p ? change.apply(p) : t);
  }

  /**
   * {@code tab} added after the one shown, and shown; a tab of its file already open is replaced by
   * it in its place.
   */
  public static Editors added(Editors e, Tab tab) {
    if (e.tab(tab.file()).isPresent()) {
      return show(map(e, tab.file(), t -> tab), tab.file());
    }
    var tabs = new ArrayList<>(e.tabs());
    int at = e.current().map(t -> tabs.indexOf(t) + 1).orElse(tabs.size());
    tabs.add(at, tab);
    return new Editors(tabs, Optional.of(tab.file()), e.asking(), e.panes(), e.saveAs());
  }

  /**
   * {@code file}'s tab, when it is a results tab, changed by {@code change}; the others as they
   * are.
   */
  public static Editors results(Editors e, Path file, UnaryOperator<Tab.Results> change) {
    return map(e, file, t -> t instanceof Tab.Results r ? change.apply(r) : t);
  }

  private static Editors map(Editors e, Path file, UnaryOperator<Tab> change) {
    var tabs = new ArrayList<Tab>();
    for (var t : e.tabs()) {
      tabs.add(t.file().equals(file) ? change.apply(t) : t);
    }
    return new Editors(tabs, e.shown(), e.asking(), e.panes(), e.saveAs(), e.waiting());
  }
}
