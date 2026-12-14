package lotus.studio.application.files;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.Archives;
import lotus.studio.domain.files.Entry;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.Folder;
import lotus.studio.domain.files.Jdk;
import lotus.studio.domain.files.Panel;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.files.PanelRules;
import lotus.studio.domain.files.ProjectTree;

/**
 * The folder panel's menus and project tree ({@link PanelRules}, {@link ProjectTree}): a menu
 * opened on a row, a name typed for a new file or folder or a rename, an alert before the Trash or
 * a delete, and the I/O each asks. A file made opens in the editor; a renamed file's tab follows it
 * ({@link EditorMessage.Moved}); a removed file's tab is read again, so it shows the file gone. A
 * listed folder is looked into for what it is to the build, and the project's own folder, or a
 * folder of it holding a build file, for its libraries; once the Java server is ready, its JDK is
 * asked for and the libraries read again with its class path (ADR 0100). An archive read as a
 * folder is not looked into.
 */
@Singleton
public final class PanelHandler implements Handler<PanelMessage> {

  @Override
  public Class<PanelMessage> owns() {
    return PanelMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(
        ListFolder.class,
        PeekFolder.class,
        ReadLibraries.class,
        FindJdk.class,
        MakeFile.class,
        MakeFolder.class,
        RenamePath.class,
        TrashPath.class,
        DeletePath.class,
        RevealPath.class,
        OpenTerminal.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, PanelMessage msg) {
    var f = s.folder();
    var p = msg instanceof PanelMessage.ShowMenu ? f.panel() : f.panel().menu(Optional.empty());
    var closed = s.folder(f.panel(p));
    return switch (msg) {
      case PanelMessage.ShowMenu(var target, var at) ->
          Next.of(s.folder(f.panel(p.menu(Optional.of(new Panel.Menu(at, target))))));
      case PanelMessage.CloseMenu() -> Next.of(closed);
      case PanelMessage.NewFile(var folder) -> naming(s, p, Panel.Kind.NEW_FILE, folder, "");
      case PanelMessage.NewFolder(var folder) -> naming(s, p, Panel.Kind.NEW_FOLDER, folder, "");
      case PanelMessage.Rename(var path) ->
          naming(s, p, Panel.Kind.RENAME, path, new Entry(path, false).name());
      case PanelMessage.Typed(var text) ->
          Next.of(
              s.folder(
                  f.panel(
                      p.naming(
                          p.naming().map(n -> new Panel.Naming(n.kind(), n.target(), text))))));
      case PanelMessage.NameCancel() -> Next.of(s.folder(f.panel(p.naming(Optional.empty()))));
      case PanelMessage.NameConfirm() -> confirm(closed);
      case PanelMessage.Made(var what, var from, var made) ->
          made.fold(
              to -> made(closed, what, from, to),
              e ->
                  Next.of(
                      closed.notice(
                          "Could not "
                              + (what == Panel.Kind.RENAME ? "rename " : "make ")
                              + new Entry(from, false).name()
                              + ": "
                              + e)));
      case PanelMessage.AskTrash(var path) ->
          ask(
              s,
              p,
              new Panel.Alert(
                  "Move " + new Entry(path, false).name() + " to the Trash?",
                  "Its open tabs stay, showing the file gone, until closed.",
                  "Move to Trash",
                  new PanelMessage.Trash(path)));
      case PanelMessage.AskDelete(var path) ->
          ask(
              s,
              p,
              new Panel.Alert(
                  "Delete " + new Entry(path, false).name() + "?",
                  "It is deleted for good, not moved to the Trash.",
                  "Delete",
                  new PanelMessage.Delete(path)));
      case PanelMessage.Ask(var alert) -> ask(s, p, alert);
      case PanelMessage.AlertConfirm() -> {
        var answer = PanelRules.confirm(p);
        yield Next.of(
            s.folder(f.panel(answer.panel())),
            answer.send().map(Requests::send).orElse(Cmd.none()));
      }
      case PanelMessage.AlertCancel() -> Next.of(s.folder(f.panel(PanelRules.cancel(p).panel())));
      case PanelMessage.Trash(var path) ->
          Next.of(
              closed,
              Requests.ask(new TrashPath(path), r -> new PanelMessage.Removed(path, true, r)));
      case PanelMessage.Delete(var path) ->
          Next.of(
              closed,
              Requests.ask(new DeletePath(path), r -> new PanelMessage.Removed(path, false, r)));
      case PanelMessage.Removed(var path, var trash, var result) ->
          result.fold(
              gone -> removed(closed, path),
              e ->
                  Next.of(
                      closed.notice(
                          (trash ? "Could not move " : "Could not delete ")
                              + new Entry(path, false).name()
                              + (trash ? " to the Trash: " : ": ")
                              + e)));
      case PanelMessage.Reveal(var path) ->
          Next.of(
              closed,
              Requests.ask(
                  new RevealPath(path),
                  r -> new PanelMessage.Done("Reveal " + new Entry(path, false).name(), r)));
      case PanelMessage.OpenTerminal(var folder) ->
          Next.of(
              closed,
              Requests.ask(
                  new OpenTerminal(folder), r -> new PanelMessage.Done("Open a terminal", r)));
      case PanelMessage.Copy(var text) ->
          Next.of(
              closed.notice("Copied " + text),
              Copies.copy(text, r -> new PanelMessage.Done("Copy", r)));
      case PanelMessage.Done(var what, var result) ->
          Next.of(result.fold(ok -> s, e -> s.notice(what + " failed: " + e)));
      case PanelMessage.Fold(var section) ->
          Next.of(
              closed.folder(
                  closed
                      .folder()
                      .panel(p.sections(p.sections().folded(section)).menu(Optional.empty()))));
      case PanelMessage.RevealInPanel(var path) -> {
        var after = PanelRules.revealed(closed.folder(), path);
        Cmd<Message> lists = Cmd.none();
        for (var dir : PanelRules.unlisted(closed.folder(), path)) {
          lists = lists.combine(list(dir));
        }
        yield Next.of(closed.folder(after), lists);
      }
      case PanelMessage.ToggleChain(var chain) -> {
        var after = PanelRules.toggleChain(closed.folder(), chain);
        var last = chain.isEmpty() ? Optional.<Path>empty() : Optional.of(chain.getLast());
        yield last.filter(after.open()::contains)
            .filter(l -> !after.listed().containsKey(l))
            .map(l -> Next.of(closed.folder(after), list(l)))
            .orElseGet(() -> Next.of(closed.folder(after)));
      }
      case PanelMessage.ToggleShelf(var id) ->
          Next.of(closed.folder(closed.folder().facts(f.facts().toggled(id))));
      case PanelMessage.CollapseAll() -> Next.of(closed.folder(PanelRules.collapsed(f.panel(p))));
      case PanelMessage.ExpandSelected() -> {
        var target = f.selected().or(() -> s.editors().current().map(Tab::file));
        if (target.isEmpty()) {
          yield Next.of(closed);
        }
        var t = target.get();
        var folder = f.listed().containsKey(t) || f.open().contains(t) ? t : t.getParent();
        var after = PanelRules.expanded(closed.folder(), folder);
        Cmd<Message> lists = Cmd.none();
        for (var dir : after.open()) {
          if (!f.open().contains(dir) && !after.listed().containsKey(dir)) {
            lists = lists.combine(list(dir));
          }
        }
        yield Next.of(closed.folder(after), lists);
      }
      case PanelMessage.SetCompact(var on) -> Next.of(s.folder(f.panel(p.compact(on))));
      case PanelMessage.SetNodeModules(var on) -> Next.of(s.folder(f.panel(p.nodeModules(on))));
      case PanelMessage.Listed(var dir, var entries) -> listed(s, dir, entries);
      case PanelMessage.Peeked(var dir, var peek) ->
          Next.of(peek.fold(found -> s.folder(PanelRules.peeked(f, dir, found)), e -> s));
      case PanelMessage.LibrariesRead(var project, var libs) ->
          Next.of(
              libs.fold(
                  read ->
                      f.root().filter(project::equals).isPresent()
                          ? s.folder(f.facts(f.facts().libraries(project, read)))
                          : s,
                  e -> s));
      case PanelMessage.JavaReady() ->
          f.root().isEmpty() || !(f.facts().jdk() instanceof Jdk.Known.Unknown)
              ? Next.of(s)
              : Next.of(
                  s.folder(f.facts(f.facts().jdk(new Jdk.Known.Asking()))),
                  Requests.ask(new FindJdk(f.root().get()), PanelMessage.JdkFound::new)
                      .combine(libraries(f.root().get())));
      case PanelMessage.JdkFound(var found) ->
          f.facts().jdk() instanceof Jdk.Known.Asking
              ? Next.of(
                  s.folder(
                      f.facts(
                          f.facts()
                              .jdk(
                                  found.fold(
                                      r ->
                                          r.<Jdk.Known>map(Jdk.Known.Found::new)
                                              .orElse(new Jdk.Known.None()),
                                      e -> Jdk.UNKNOWN)))))
              : Next.of(s);
    };
  }

  private static Next<Studio, Message> naming(
      Studio s, Panel p, Panel.Kind kind, Path target, String text) {
    return Next.of(
        s.folder(s.folder().panel(p.naming(Optional.of(new Panel.Naming(kind, target, text))))));
  }

  private static Next<Studio, Message> ask(Studio s, Panel p, Panel.Alert alert) {
    return Next.of(s.folder(s.folder().panel(PanelRules.ask(p, alert))));
  }

  private static Next<Studio, Message> confirm(Studio s) {
    var p = s.folder().panel();
    if (p.naming().isEmpty()) {
      return Next.of(s);
    }
    var n = p.naming().get();
    var to = PanelRules.made(n);
    if (to.isEmpty()) {
      return Next.of(s.notice("\"" + n.text().strip() + "\" cannot name a file or folder"));
    }
    var done = s.folder(s.folder().panel(p.naming(Optional.empty())));
    var from = n.target();
    var at = to.get();
    Request<Path> request =
        switch (n.kind()) {
          case NEW_FILE -> new MakeFile(at);
          case NEW_FOLDER -> new MakeFolder(at);
          case RENAME -> new RenamePath(from, at);
        };
    if (n.kind() == Panel.Kind.RENAME && from.equals(at)) {
      return Next.of(done);
    }
    return Next.of(done, Requests.ask(request, r -> new PanelMessage.Made(n.kind(), from, r)));
  }

  private static Next<Studio, Message> made(Studio s, Panel.Kind what, Path from, Path to) {
    var f = s.folder();
    Cmd<Message> cmd = relist(f, to.getParent());
    return switch (what) {
      case NEW_FILE ->
          Next.of(
              s.folder(PanelRules.revealed(f, to)),
              cmd.combine(Requests.send(new EditorMessage.Open(to))));
      case NEW_FOLDER -> Next.of(s.folder(PanelRules.revealed(f, to)), cmd);
      case RENAME -> {
        var open = new HashSet<Path>();
        for (var dir : f.open()) {
          var moved = PanelRules.moved(dir, from, to);
          open.add(moved);
          if (!moved.equals(dir)) {
            cmd = cmd.combine(list(moved));
          }
        }
        if (!from.getParent().equals(to.getParent())) {
          cmd = cmd.combine(relist(f, from.getParent()));
        }
        var after = f.open(open).selected(f.selected().map(sel -> PanelRules.moved(sel, from, to)));
        yield Next.of(
            s.folder(after), cmd.combine(Requests.send(new EditorMessage.Moved(from, to))));
      }
    };
  }

  private static Next<Studio, Message> removed(Studio s, Path path) {
    var f = s.folder();
    var files = new HashSet<Path>();
    for (var t : s.editors().tabs()) {
      if (t.file().startsWith(path)) {
        files.add(t.file());
      }
    }
    var after =
        f.selected().filter(sel -> sel.startsWith(path)).isPresent()
            ? f.selected(Optional.empty())
            : f;
    Cmd<Message> cmd = relist(f, path.getParent());
    if (!files.isEmpty()) {
      cmd = cmd.combine(Requests.send(new EditorMessage.DiskChanged(files)));
    }
    return Next.of(s.folder(after), cmd);
  }

  private static Next<Studio, Message> listed(Studio s, Path dir, List<Entry> entries) {
    var f = s.folder();
    if (f.root().isEmpty()) {
      return Next.of(s);
    }
    if (Archives.holds(dir) || Archives.named(dir)) {
      return Next.of(s);
    }
    Cmd<Message> cmd =
        Requests.ask(
            new PeekFolder(dir, entries, ProjectTree.compacts(f, dir)),
            r -> new PanelMessage.Peeked(dir, r));
    var root = f.root().get();
    if (root.equals(dir)
        || dir.startsWith(root)
            && entries.stream().anyMatch(e -> !e.folder() && BUILD_FILES.contains(e.name()))) {
      cmd = cmd.combine(libraries(root));
    }
    return Next.of(s, cmd);
  }

  /** The files whose change may change a Java project's class path. */
  static final Set<String> BUILD_FILES =
      Set.of(
          "pom.xml", "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts");

  private static Cmd<Message> libraries(Path project) {
    return Requests.ask(
        new ReadLibraries(project), r -> new PanelMessage.LibrariesRead(project, r));
  }

  /** {@code dir} listed again when the panel shows it. */
  private static Cmd<Message> relist(Folder f, Path dir) {
    return dir != null && f.listed().containsKey(dir) ? list(dir) : Cmd.none();
  }

  private static Cmd<Message> list(Path dir) {
    return Requests.ask(new ListFolder(dir), r -> new FilesMessage.Listed(dir, r));
  }
}
