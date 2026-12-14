package lotus.studio.domain.workspace;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import lotus.agent.Session;
import lotus.api.Indent;
import lotus.api.Position;
import lotus.api.Rope;
import lotus.api.Viewport;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.editor.OnDisk;
import lotus.studio.domain.editor.Panes;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.editor.Untitled;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.search.ProjectSearchMessage;
import lotus.studio.domain.search.ProjectSearchRules;
import lotus.studio.domain.terminal.TerminalMessage;

/**
 * How the window is kept and found again. Pure functions.
 *
 * <p>Laws ({@code WorkspaceRulesTest}): restoring the snapshot of a window with its files as they
 * are opens the same tabs in the same order, with the same carets, the same file shown and the same
 * split panes; an unsaved file kept is open again with its text, still unsaved against the disk;
 * the terminal panel's shells start again in their folders, the one shown shown, when the panel has
 * none; the sidebar is as wide as it was; restoring never closes or changes a tab already open,
 * except to put a kept unsaved text in it; an untitled document kept is open again in its place
 * among the tabs, renumbered when its name is taken by one open now, never with a file on disk
 * behind it; the Search page's query and file filters are in its fields again, nothing found until
 * the query runs.
 */
public final class WorkspaceRules {

  private WorkspaceRules() {}

  /** The window of {@code s} as it is now. */
  public static Snapshot snapshot(Studio s) {
    var tabs = new ArrayList<Snapshot.FileTab>();
    var views = s.workbench().views();
    for (var t : s.editors().tabs()) {
      if (t instanceof Tab.Results || t instanceof Tab.Term) {
        continue;
      }
      var caret = t instanceof Tab.Doc d ? d.caret() : Tab.Doc.START;
      tabs.add(
          new Snapshot.FileTab(
              t.file(),
              caret.anchor(),
              caret.index(),
              views.getOrDefault(t.file(), Viewport.START)));
    }
    var root = s.folder().root();
    var unfolded = s.folder().open().stream().filter(p -> root.filter(p::startsWith).isPresent());
    var shells = new ArrayList<Optional<Path>>();
    int shell = -1;
    for (var t : s.terminals().tabs()) {
      if (t.shell()) {
        if (t.id() == s.terminals().active()) {
          shell = shells.size();
        }
        shells.add(t.folder());
      }
    }
    var agent = s.agent();
    var search = s.find().project();
    var sessions = new ArrayList<String>();
    for (var session : agent.sessions()) {
      sessions.add(session.id());
    }
    return new Snapshot(
        tabs,
        s.editors().shown(),
        unfolded.collect(Collectors.toSet()),
        s.terminals().open(),
        s.terminals().height(),
        search.shown(),
        Optional.of(s.editors().panes()).filter(Panes::split),
        shells,
        Math.max(shell, 0),
        s.sidebarWidth(),
        agent.beside(),
        sessions,
        agent.current(),
        agent.drafts(),
        pins(s),
        new Snapshot.Searched(search.query(), search.include(), search.exclude()),
        s.crew().state().overrides(),
        s.crew().state().spawned(),
        s.crew().trees());
  }

  /**
   * The sessions pinned in the Agent view's sidebar that have a file to name: one open once it was
   * asked something, or one the folder keeps.
   */
  private static List<String> pins(Studio s) {
    var a = s.agent();
    var out = new ArrayList<String>();
    for (var pin : s.pickers().sidebar().pins()) {
      var live = a.find(pin);
      boolean kept =
          live.isPresent()
              ? live.get().items().stream().anyMatch(i -> i instanceof Session.User)
              : a.library().at(pin).isPresent()
                  || a.library().kept().stream().anyMatch(f -> f.id().equals(pin));
      if (kept) {
        out.add(pin);
      }
    }
    return out;
  }

  /** The files of {@code s} with unsaved edits, in tab order, as they would be kept. */
  public static List<Unsaved.Kept> unsaved(Studio s) {
    var out = new ArrayList<Unsaved.Kept>();
    for (var t : s.editors().tabs()) {
      if (t instanceof Tab.Doc d && d.dirty()) {
        out.add(new Unsaved.Kept(d.file(), d.text(), d.eol(), d.caret().index(), d.charset()));
      }
    }
    return out;
  }

  /**
   * {@code s} with what was found for its folder open again, and the messages that bring the panels
   * back. A tab already open stays as it is, but takes a kept unsaved text.
   */
  public static Restoring restored(Studio s, Found found) {
    var e = s.editors();
    var w = s.workbench();
    var tabs = new ArrayList<>(e.tabs());
    var then = new ArrayList<Message>();
    Optional<Path> shown = e.shown();
    var panes = e.panes();
    var keptUntitled = new HashSet<Path>();
    for (var k : found.unsaved()) {
      if (Untitled.is(k.kept().file()) && open(tabs, k.kept().file()) < 0) {
        keptUntitled.add(k.kept().file());
      }
    }
    var placed = new HashSet<Path>();
    for (var snap : found.snapshot().stream().toList()) {
      if (e.tabs().isEmpty() && !panes.split() && snap.panes().isPresent()) {
        panes = snap.panes().get();
      }
      for (var ft : snap.tabs()) {
        if (keptUntitled.contains(ft.file()) && open(tabs, ft.file()) < 0) {
          tabs.add(Tab.Doc.untitled(ft.file()));
          placed.add(ft.file());
          continue;
        }
        if (open(tabs, ft.file()) >= 0 || !found.files().containsKey(ft.file())) {
          continue;
        }
        Tab tab =
            switch (found.files().get(ft.file())) {
              case Contents.Text(var text, var eol, var charset) -> {
                var d = Tab.Doc.read(ft.file(), text, eol, charset);
                yield d.caret(at(text, ft.anchor(), ft.caret()));
              }
              case Contents.Picture(var image, var size) ->
                  new Tab.Picture(ft.file(), image, size, 0);
              case Contents.Unreadable(var why) -> new Tab.Other(ft.file(), why);
            };
        tabs.add(tab);
        if (tab instanceof Tab.Doc d) {
          w = w.restore(ft.file(), d.caret().anchor(), d.caret().index(), ft.view());
        }
      }
      if (snap.shown().filter(f -> open(tabs, f) >= 0).isPresent()) {
        shown = snap.shown();
      }
      for (var dir : snap.unfolded()) {
        if (!s.folder().open().contains(dir)
            && s.folder().root().filter(dir::startsWith).isPresent()) {
          then.add(new FilesMessage.Toggle(dir));
        }
      }
      if (!snap.shells().isEmpty() && s.terminals().tabs().isEmpty()) {
        then.add(new TerminalMessage.Restore(snap.shells(), snap.shell(), snap.terminal()));
      } else if (snap.terminal() && !s.terminals().open()) {
        then.add(new TerminalMessage.Toggle());
      }
      if (snap.search() && !s.find().project().shown()) {
        then.add(new ProjectSearchMessage.Show());
      }
    }
    if (s.terminals().tabs().isEmpty()
        && s.inUse().options().bool("terminal.starts_open")
        && then.stream().noneMatch(TerminalMessage.class::isInstance)) {
      then.add(new TerminalMessage.NewShell());
    }
    for (var k : found.unsaved()) {
      var kept = k.kept();
      if (Untitled.is(kept.file()) && !placed.contains(kept.file())) {
        kept =
            open(tabs, kept.file()) < 0
                ? kept
                : new Unsaved.Kept(
                    Untitled.next(tabs), kept.text(), kept.eol(), kept.caret(), kept.charset());
        tabs.add(Tab.Doc.untitled(kept.file()));
      }
      var text = kept.text();
      var caret = at(text, kept.caret(), kept.caret());
      int i = open(tabs, kept.file());
      if (i >= 0 && tabs.get(i) instanceof Tab.Doc d) {
        if (d.caret().index() == kept.caret()) {
          caret = at(text, d.caret().anchor(), kept.caret());
        }
        tabs.set(i, d.text(text).caret(caret));
      } else if (i < 0) {
        var disk = k.disk();
        tabs.add(
            new Tab.Doc(
                kept.file(),
                text,
                disk.map(Contents.Text::text).orElse(Rope.empty()),
                kept.eol(),
                Indent.detect(text, Tab.Doc.DEFAULT_INDENT),
                kept.charset(),
                caret,
                disk.isPresent() ? OnDisk.SAME : new OnDisk.Gone()));
      }
      var view = w.views().getOrDefault(kept.file(), Viewport.START);
      w = w.restore(kept.file(), caret.anchor(), caret.index(), view);
    }
    if (shown.isEmpty() && !tabs.isEmpty()) {
      shown = Optional.of(tabs.getFirst().file());
    }
    var editors = new Editors(tabs, shown, e.asking(), panes, e.saveAs(), e.waiting(), e.preview());
    var height = found.snapshot().map(Snapshot::height).filter(h -> h > 0);
    var terminals =
        height.map(h -> s.terminals().height(h, Optional.empty())).orElse(s.terminals());
    var sidebar =
        found.snapshot().map(Snapshot::sidebar).filter(px -> px > 0).orElse(s.sidebarWidth());
    var beside = found.snapshot().map(Snapshot::agent).orElse(s.agent().beside());
    var asked = found.snapshot().map(Snapshot::asked);
    var searched =
        asked.map(a -> ProjectSearchRules.kept(s, a.query(), a.include(), a.exclude())).orElse(s);
    return new Restoring(
        searched
            .editors(editors)
            .workbench(w)
            .terminals(terminals)
            .sidebarWidth(sidebar)
            .agent(s.agent().beside(beside)),
        then);
  }

  /** {@code s} and the messages that follow it, sent to the features they belong to. */
  public record Restoring(Studio state, List<Message> then) {
    public Restoring {
      then = List.copyOf(then);
    }
  }

  /** The caret at {@code caret} with the selection from {@code anchor}, both kept in the text. */
  public static Position at(Rope text, int anchor, int caret) {
    int c = Math.clamp(caret, 0, text.length());
    int a = Math.clamp(anchor, 0, text.length());
    int line = text.lineOf(c);
    return new Position(line + 1, c - text.lineStart(line) + 1, c, Math.abs(c - a), a);
  }

  private static int open(List<Tab> tabs, Path file) {
    for (int i = 0; i < tabs.size(); i++) {
      if (tabs.get(i).file().equals(file)) {
        return i;
      }
    }
    return -1;
  }
}
