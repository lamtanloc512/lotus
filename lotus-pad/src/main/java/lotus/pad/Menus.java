package lotus.pad;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.IntPredicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lotus.agent.CompactAt;
import lotus.agent.SessionCodec;
import lotus.agent.scope.AgentSettings;
import lotus.api.Align;
import lotus.api.Anchor;
import lotus.api.Axis;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.git.Git;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.MenuEntry;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.pad.agent.SessionList;
import lotus.pad.agent.Spending;
import lotus.pad.commands.Command;
import lotus.pad.files.Disk;
import lotus.pad.files.Picked;
import lotus.pad.lsp.JdkSources;
import lotus.pad.lsp.Lsp;
import lotus.pad.text.CopyTrim;
import lotus.pad.text.SelectedLines;

/**
 * The menus a right click opens in Lotuspad (on a file, a folder, a tab, the editor's text or a
 * session) and what their commands do. Pure: revealing, trashing and copying go through {@link
 * Pad.Shell}, in commands.
 */
final class Menus {

  private Menus() {}

  /**
   * An open menu.
   *
   * @param at where it opened
   * @param target what it is about
   */
  record Menu(Anchor at, Target target) {
    Menu {
      Objects.requireNonNull(at, "at");
      Objects.requireNonNull(target, "target");
    }
  }

  /** What a menu is about. */
  sealed interface Target
      permits File,
          Folder,
          Tab,
          Text,
          Session,
          Group,
          Plus,
          ModePick,
          ModelPick,
          Usage,
          History,
          Project,
          Branches,
          GitFile,
          GitFolder,
          GitBulk,
          GitOptions,
          PanelOptions,
          Choose,
          Reference,
          ServerStatus,
          EffortPick,
          Layout,
          TerminalTab,
          Selection,
          Controls,
          CrumbFolder,
          CrumbSymbols,
          AddToAgent,
          AgentRow,
          SidebarRow,
          SidebarFilter,
          SidebarBots,
          Pick,
          Header {}

  /** A choice among {@code choices}, under {@code header}: a select's menu. */
  record Pick(String header, List<Choice> choices) implements Target {
    public Pick {
      Objects.requireNonNull(header, "header");
      choices = List.copyOf(choices);
    }
  }

  /**
   * One of a {@link Pick}'s choices: what it says, a quieter detail, what it sends, whether it is
   * the one chosen.
   */
  record Choice(String label, String detail, Pad.Msg message, boolean checked) {
    public Choice {
      Objects.requireNonNull(label, "label");
      Objects.requireNonNull(detail, "detail");
      Objects.requireNonNull(message, "message");
    }
  }

  /**
   * One of the Agent view header's popovers: the sub-agent switcher, Environment or the "…" menu
   * ({@link SessionHeader}, ADR 0124).
   */
  record Header(SessionHeader.Pop pop) implements Target {
    public Header {
      Objects.requireNonNull(pop, "pop");
    }
  }

  /** The Customize section's +: what may be added for the agent ({@link Customize}). */
  record AddToAgent() implements Target {}

  /**
   * A row of the Customize section: turn it on or off, update, open, or remove it ({@link
   * Customize}).
   */
  record AgentRow(Customize.Row row) implements Target {}

  /**
   * The editor bar's Selection menu: selections and carets, places to go, lines to move ({@link
   * Toolbar}).
   */
  record Selection() implements Target {}

  /**
   * The editor bar's Editor Controls: what the editors show, each a setting turned on or off
   * ({@link Toolbar}).
   */
  record Controls() implements Target {}

  /**
   * A breadcrumb's folder: its {@code entries} as the folder panel shows them, {@code chosen} (the
   * next folder on the way, or the file) checked.
   */
  record CrumbFolder(Path folder, Path chosen, List<Disk.Entry> entries) implements Target {
    public CrumbFolder {
      Objects.requireNonNull(folder, "folder");
      Objects.requireNonNull(chosen, "chosen");
      entries = List.copyOf(entries);
    }
  }

  /** The symbols of document {@code doc} from a breadcrumb, {@code chosen} checked. */
  record CrumbSymbols(int doc, Optional<Lsp.Symbol> chosen) implements Target {
    public CrumbSymbols {
      Objects.requireNonNull(chosen, "chosen");
    }
  }

  /**
   * A terminal's tab in the panel under the editor: move it to the editor area, clear it, close it.
   */
  record TerminalTab(int id, boolean inEditor) implements Target {}

  /**
   * The editor's panes: split the focused one, or lay them out as one, two or three of equal size.
   */
  record Layout() implements Target {}

  /** The status bar's server in trouble: restart, the log, the settings. */
  record ServerStatus() implements Target {}

  /** A short list of places to choose from, at the caret: several definitions. */
  record Choose(References.Choice choice) implements Target {
    public Choose {
      Objects.requireNonNull(choice, "choice");
    }
  }

  /** A place in a results tab: open it, open it to the side, copy it. */
  record Reference(int tab, References.Hit hit) implements Target {
    public Reference {
      Objects.requireNonNull(hit, "hit");
    }
  }

  /**
   * A file in the git panel, by its path in the repository: on the staged side or not, untracked,
   * in conflict.
   */
  record GitFile(
      String path,
      boolean staged,
      boolean untracked,
      boolean conflict,
      boolean hasStaged,
      boolean hasUnstaged)
      implements Target {
    GitFile {
      Objects.requireNonNull(path, "path");
    }

    /** On one side only: the side the row is on. */
    GitFile(String path, boolean staged, boolean untracked, boolean conflict) {
      this(path, staged, untracked, conflict, staged, !staged);
    }
  }

  /**
   * A folder of the git panel's tree, by its path in the repository, with the changes below it:
   * those not staged, those staged (by their paths) and whether the folder's row is on the staged
   * side.
   */
  record GitFolder(String path, List<String> unstaged, List<String> staged, boolean stagedSide)
      implements Target {
    GitFolder {
      Objects.requireNonNull(path, "path");
      unstaged = List.copyOf(unstaged);
      staged = List.copyOf(staged);
    }
  }

  /** The git panel's Stage All menu: everything not staged, and everything staged, by path. */
  record GitBulk(List<String> unstaged, List<String> staged) implements Target {
    GitBulk {
      unstaged = List.copyOf(unstaged);
      staged = List.copyOf(staged);
    }
  }

  /**
   * The git panel's options: list or tree, how the changes are grouped, and talking to the remote.
   */
  record GitOptions() implements Target {}

  /** The folder panel's ⋯ menu: which files it shows and how. */
  record PanelOptions() implements Target {}

  /** The git panel's branch menu: the branches to switch to, read when it opened. */
  record Branches(List<Git.Branch> branches) implements Target {
    public Branches {
      branches = List.copyOf(branches);
    }
  }

  /** The composer's "+": add files and more. */
  record Plus() implements Target {}

  /** The composer's mode picker. */
  record ModePick() implements Target {}

  /** The composer's model and effort picker, with its own state. */
  record ModelPick(ModelMenu.Open open) implements Target {
    public ModelPick {
      Objects.requireNonNull(open, "open");
    }
  }

  /** The efforts the running model takes, beside the model's chip. */
  record EffortPick(List<AgentSettings.Effort> options) implements Target {
    public EffortPick {
      options = List.copyOf(options);
    }
  }

  /** How full the context window is. */
  record Usage() implements Target {}

  /** A file in the folder panel. */
  record File(Path path) implements Target {}

  /** A folder in the folder panel. */
  record Folder(Path path) implements Target {}

  /** Tab {@code index}. */
  record Tab(int index) implements Target {}

  /**
   * The editor's text.
   *
   * @param served a language server serves the shown file, as {@link Code#served} said when the
   *     menu opened (the view has no way to ask)
   */
  record Text(boolean served) implements Target {

    /** For a view that does not know yet: {@link #update} says whether a server serves the file. */
    Text() {
      this(false);
    }
  }

  /** The agent's session {@code index}. */
  record Session(int index) implements Target {}

  /** The chip of the session tab group headed by session {@code root}, standing at {@code chip}. */
  record Group(String root, Anchor chip) implements Target {}

  /** Every session, newest first: the way back to one whose tab was closed. */
  record History() implements Target {}

  /** A project, or one of its worktrees, in the projects panel. */
  record Project(Path folder, boolean root) implements Target {}

  /**
   * A session's row in the Agent view's sidebar ({@link Sidebar}): its key among {@code project}'s
   * sessions, the file it is kept in ({@code ""} if none) and its index among the harness's
   * sessions ({@code -1} for one kept on disk).
   */
  record SidebarRow(Path project, String key, String file, int live) implements Target {}

  /** The sidebar's filter menu. */
  record SidebarFilter() implements Target {}

  /** The sidebar's Bots place: each bot, and New Bot. */
  record SidebarBots() implements Target {}

  /** Messages of the menus. */
  sealed interface Msg extends Pad.Msg
      permits ShowMenu,
          CloseMenu,
          Reveal,
          Trash,
          Copy,
          CloseOthers,
          CloseRight,
          CloseSaved,
          NewFileIn,
          Mention,
          PickOne,
          PickMore,
          PickRange,
          DeleteSession,
          Done,
          CloseLeft,
          CloseAll,
          Pin,
          RevealInPanel,
          OpenDefault,
          OpenTerminal,
          CopyTrimmed,
          NewFolderIn,
          RenameStart,
          NameText,
          NameConfirm,
          Duplicate,
          DeleteAsk,
          Delete,
          Ignore,
          Exclude,
          FileDone {}

  /** Close the tabs left of {@code index} (pinned and unsaved ones stay). */
  record CloseLeft(int index) implements Msg {}

  /** Close every tab but the pinned and unsaved ones. */
  record CloseAll() implements Msg {}

  /** Pin tab {@code index} to the left ({@code on}), or unpin it. */
  record Pin(int index, boolean on) implements Msg {}

  /**
   * Select {@code path} in the Files page and scroll to it, opening its parent folders, and the
   * folder itself when {@code open} (a folder a link names shows what it holds).
   */
  record RevealInPanel(Path path, boolean open) implements Msg {

    /** Select {@code path}, its parents opened. */
    RevealInPanel(Path path) {
      this(path, false);
    }
  }

  /**
   * The target of the Editor's reveal button and command, when its tab has a file in this project.
   */
  static Optional<Pad.Msg> revealActive(Pad.Model m) {
    if (m.harness().view() != Harness.View.EDITOR) {
      return Optional.empty();
    }
    return m.tab().flatMap(Pad.Tab::path).filter(p -> inProject(m, p)).map(RevealInPanel::new);
  }

  static boolean inProject(Pad.Model m, Path path) {
    return path.startsWith(m.root()) && !path.equals(m.root());
  }

  /** Open {@code path} in the app the system opens it with. */
  record OpenDefault(Path path) implements Msg {}

  /** Open a terminal in {@code folder}. */
  record OpenTerminal(Path folder) implements Msg {}

  /** Copy the selected lines without their common indentation and without trailing white space. */
  record CopyTrimmed() implements Msg {}

  /** Ask for the name of a new folder in {@code folder}. */
  record NewFolderIn(Path folder) implements Msg {}

  /** Ask for a new name for {@code path} (F2). */
  record RenameStart(Path path) implements Msg {}

  /** The name typed in the name bar. */
  record NameText(String text) implements Msg {}

  /** Make the file or folder, or rename, with the name typed. */
  record NameConfirm() implements Msg {}

  /** Copy {@code path} beside itself. */
  record Duplicate(Path path) implements Msg {}

  /** Ask before deleting {@code path} for good. */
  record DeleteAsk(Path path) implements Msg {}

  /** Delete {@code path} for good (not to the Trash). */
  record Delete(Path path) implements Msg {}

  /** Add {@code path} to the folder's .gitignore. */
  record Ignore(Path path) implements Msg {}

  /**
   * Add {@code path} to the repository's {@code .git/info/exclude}: ignored here only, never
   * committed.
   */
  record Exclude(Path path) implements Msg {}

  /**
   * A file operation ended: {@code what} it was, the path it acted on, and its outcome (the path it
   * made).
   */
  record FileDone(String what, Path from, Result<Path> result) implements Msg {}

  /** Open the menu for {@code target} at {@code at}. */
  record ShowMenu(Target target, Anchor at) implements Msg {}

  /** Close the menu (a click outside it, Escape). */
  record CloseMenu() implements Msg {}

  /** Show {@code path} in the Finder. */
  record Reveal(Path path) implements Msg {}

  /** Move {@code path} to the Trash. */
  record Trash(Path path) implements Msg {}

  /** Put {@code text} on the clipboard. */
  record Copy(String text) implements Msg {}

  /** Close every tab but {@code index} (tabs with unsaved changes stay). */
  record CloseOthers(int index) implements Msg {}

  /** Close the tabs right of {@code index} (tabs with unsaved changes stay). */
  record CloseRight(int index) implements Msg {}

  /** Close the tabs without unsaved changes. */
  record CloseSaved() implements Msg {}

  /** Start a new file in {@code folder}: a new tab, and the save bar asking for its name there. */
  record NewFileIn(Path folder) implements Msg {}

  /**
   * Mention {@code paths} to the agent: each goes into the composer as {@code @path}. The view the
   * user works in stays: in the Editor view the conversation opens in the right-hand panel.
   */
  record Mention(List<Path> paths) implements Msg {
    public Mention {
      paths = List.copyOf(paths);
    }
  }

  /**
   * A plain click on a row of the folder panel: it alone is picked, then {@code then} (open it,
   * fold it).
   */
  record PickOne(Path path, Pad.Msg then) implements Msg {}

  /** A click with the command key on a row: it joins the picked rows, or leaves them. */
  record PickMore(Path path) implements Msg {}

  /** A click with Shift on a row: the rows from the last one clicked to it are picked. */
  record PickRange(Path path) implements Msg {}

  /** Delete the agent's session {@code index} (not while it works). */
  record DeleteSession(int index) implements Msg {}

  /** A desktop command ended; {@code what} names it for the status bar. */
  record Done(String what, Result<Boolean> result) implements Msg {}

  /** The next state for {@code msg}. Every command closes the menu. */
  static Next<Pad.Model, Pad.Msg> update(Pad.Model model, Msg msg, Pad.Env env) {
    var m = msg instanceof ShowMenu ? model : model.menu(Optional.empty());
    var shell = env.shell();
    return switch (msg) {
      case ShowMenu(var target, var at) ->
          Next.of(
              m.menu(Optional.of(new Menu(at, opened(m, target, env)))),
              target instanceof History
                  ? Harness.listStored(env)
                  : Cmd.none()); // what is kept, read again, with the time
      case CloseMenu() -> Next.of(m);
      case Reveal(var path) ->
          Next.of(m, run(() -> shell.reveal(path), "Reveal " + path.getFileName()));
      case Trash(var path) -> {
        var docs = new ArrayList<Pad.Tab>();
        for (var d : m.docs()) {
          if (d.path().filter(p -> !p.startsWith(path)).isPresent()
              || d.path().isEmpty()
              || d.dirty()) {
            docs.add(d);
          }
        }
        var after = m.docs(docs, Math.min(m.active(), docs.size() - 1));
        yield Toasts.also(
            Next.of(
                after,
                run(() -> shell.trash(path), "Move " + path.getFileName() + " to the Trash")),
            Kit.Tone.SUCCESS,
            "Moved to the Trash",
            path.getFileName().toString());
      }
      case CopyTrimmed() -> {
        var d = m.doc().filter(x -> x.caret().selected() > 0);
        if (d.isEmpty()) {
          yield Next.of(m.notice("Select some lines first to copy them"));
        }
        var text = d.get().text();
        var picked =
            SelectedLines.of(text, d.get().caret().start(), d.get().caret().end()).in(text);
        var trimmed = CopyTrim.of(picked);
        long n = trimmed.lines().count();
        yield Toasts.also(
            Next.of(m, run(() -> shell.copy(trimmed), "Copy")),
            Kit.Tone.SUCCESS,
            "Copied",
            n + (n == 1 ? " line" : " lines") + " without their indentation");
      }
      case Copy(var text) ->
          Toasts.also(
              Next.of(m, run(() -> shell.copy(text), "Copy")), Kit.Tone.SUCCESS, "Copied", text);
      case CloseOthers(var keep) -> closeAsking(m, i -> i != keep && !m.docs().get(i).pinned());
      case CloseRight(var from) -> closeAsking(m, i -> i > from && !m.docs().get(i).pinned());
      case CloseSaved() -> Next.of(closeWhere(m, i -> !m.docs().get(i).pinned()));
      case NewFileIn(var folder) -> Next.of(name(m, Pad.Panel.NEW_FILE, folder, ""));
      case NewFolderIn(var folder) -> Next.of(name(m, Pad.Panel.NEW_FOLDER, folder, ""));
      case RenameStart(var path) ->
          Next.of(name(m, Pad.Panel.RENAME, path, path.getFileName().toString()));
      case NameText(var text) -> Next.of(m.texts(m.find(), m.replace(), m.query(), text));
      case NameConfirm() -> {
        var name = m.saveAs().strip();
        var target = m.nameFor();
        if (name.isEmpty() || target.isEmpty() || name.contains("..")) {
          yield Next.of(m);
        }
        var at = target.get();
        var done = m.panel(Pad.Panel.NONE).nameFor(Optional.empty());
        yield switch (m.panel()) {
          case NEW_FILE ->
              Next.of(done, file("Create " + name, at, () -> Disk.create(at.resolve(name))));
          case NEW_FOLDER ->
              Next.of(done, file("Create " + name, at, () -> Disk.folder(at.resolve(name))));
          case RENAME ->
              Next.of(
                  done,
                  file("Rename to " + name, at, () -> Disk.rename(at, at.resolveSibling(name))));
          default -> Next.of(m);
        };
      }
      case Duplicate(var path) ->
          Next.of(m, file("Duplicate " + path.getFileName(), path, () -> Disk.duplicate(path)));
      case DeleteAsk(var path) ->
          Alerts.ask(
              m.menu(Optional.empty()),
              "Delete " + path.getFileName() + "?",
              "It is deleted for good, not moved to the Trash.",
              "Delete",
              new Delete(path));
      case Delete(var path) -> {
        var after =
            closeWhere(m, i -> m.docs().get(i).path().filter(p -> p.startsWith(path)).isPresent());
        yield Next.of(after, file("Delete " + path.getFileName(), path, () -> Disk.delete(path)));
      }
      case Ignore(var path) ->
          Next.of(
              m,
              file(
                  "Add " + path.getFileName() + " to .gitignore",
                  path,
                  () -> Disk.ignore(m.root(), path)));
      case Exclude(var path) -> {
        var top = m.projects().changes().repo().map(Changes.Repo::top).orElse(m.root());
        yield Next.of(
            m,
            file(
                "Add " + path.getFileName() + " to .git/info/exclude",
                path,
                () -> Disk.exclude(top, path)));
      }
      case FileDone(var what, var from, var result) ->
          result.fold(
              made -> {
                if (what.startsWith(
                    "Rename")) { // tabs of the renamed file (or of files in the renamed folder)
                  // follow
                  var docs = new ArrayList<Pad.Tab>();
                  for (var d : m.docs()) {
                    docs.add(
                        d.path()
                            .filter(p -> p.startsWith(from))
                            .map(p ->
                                d.moved(made.resolve(from.relativize(p).toString()).normalize()))
                            .orElse(d));
                  }
                  return Next.<Pad.Model, Pad.Msg>of(m.docs(docs, m.active()));
                }
                if (what.startsWith("Create") && Files.isRegularFile(made)) {
                  return Pad.update(m, new Pad.Open(made, true), env);
                }
                if (what.startsWith("Add ")) {
                  return Toasts.show(
                      m, Kit.Tone.SUCCESS, "Added to .gitignore", from.getFileName().toString());
                }
                return Next.<Pad.Model, Pad.Msg>of(m);
              },
              err -> Toasts.show(m, Kit.Tone.ERROR, what + " failed", err));
      case CloseLeft(var from) -> closeAsking(m, i -> i < from && !m.docs().get(i).pinned());
      case CloseAll() -> closeAsking(m, i -> !m.docs().get(i).pinned());
      case Pin(var i, var on) -> {
        if (i < 0 || i >= m.docs().size()) {
          yield Next.of(m);
        }
        var docs = new ArrayList<>(m.docs());
        var d = docs.remove(i).pinned(on);
        int at = 0;
        while (at < docs.size() && docs.get(at).pinned()) {
          at++; // pinned tabs stand together at the left
        }
        docs.add(on ? at : Math.max(at, 0), d);
        yield Next.of(m.docs(docs, docs.indexOf(d)));
      }
      case RevealInPanel(var path, var open) -> {
        var jdk =
            m.code().servers().jdk().found().map(JdkSources.Root::zip).filter(path::startsWith);
        if (!inProject(m, path) && jdk.isEmpty()) {
          yield Next.of(m);
        }
        var base = jdk.orElse(m.root());
        var expanded = new HashSet<>(m.expanded());
        Cmd<Pad.Msg> lists = Cmd.none();
        for (var p = open ? path : path.getParent();
            p != null && p.startsWith(base);
            p = p.getParent()) {
          expanded.add(p);
          if (!m.listings().containsKey(p)) {
            lists = lists.combine(Pad.list(m, p));
          }
        }
        var files = GitPanel.update(m, new GitPanel.Show(false), env).state();
        var projects = files.projects();
        if (jdk.isPresent()) {
          var project = PadView.javaProject(m);
          expanded.add(project);
          var heading = new Tree.Heading(project).id();
          if (!projects.tree().shelves().contains(heading)) {
            projects = projects.tree(projects.tree().toggled(heading));
          }
        }
        yield Next.of(
            files
                .tree(m.listings(), expanded)
                .sidebar(true)
                .projects(projects.picked(projects.picked().reveal(path))),
            lists);
      }
      case OpenDefault(var path) ->
          Next.of(m, run(() -> shell.open(path), "Open " + path.getFileName()));
      case OpenTerminal(var folder) ->
          Next.of(m, run(() -> shell.terminal(folder), "Open a terminal"));
      case Mention(var paths) -> {
        var h = m.harness();
        var draft = h.draft();
        for (var path : paths) {
          var rel = m.root().relativize(path).toString();
          draft =
              draft.isEmpty() || draft.endsWith(" ") || draft.endsWith("\n")
                  ? draft + "@" + (rel.isEmpty() ? "." : rel) + " "
                  : draft + " @" + rel + " ";
        }
        yield Next.of(m.harness(Harness.toComposer(h.draft(draft))));
      }
      case PickOne(var path, var then) ->
          Pad.update(m.projects(m.projects().picked(Picked.one(path))), then, env);
      case PickMore(var path) ->
          Next.of(m.projects(m.projects().picked(m.projects().picked().toggle(path))));
      case PickRange(var path) -> {
        var shown =
            PadView.rows(m).stream()
                .filter(r -> r.hidden() == 0 && !r.shelfOnly() && !r.held())
                .map(PadView.Row::path)
                .toList();
        var from = m.tab().flatMap(Pad.Tab::path);
        yield Next.of(
            m.projects(m.projects().picked(m.projects().picked().range(path, shown, from))));
      }
      case DeleteSession(var i) -> {
        var h = m.harness();
        if (i < 0 || i >= h.sessions().size()) {
          yield Next.of(m);
        }
        if (h.sessions().get(i).busy()) {
          yield Toasts.show(
              m, Kit.Tone.WARNING, "The session is working", "Stop it before deleting it.");
        }
        var file = Harness.file(h, h.sessions().get(i).id(), env.sessions());
        var gone = h.without(i, m.prefs().defaultMode());
        yield Next.of(
            m.harness(gone.library(gone.library().forgotten(file))),
            Cmd.perform(
                () -> {
                  env.agent().discard(file); // what the model remembers of it goes with it
                  env.sessions().delete(file);
                  return 0L;
                },
                r -> new Harness.Kept("", r)));
      }
      case Done(var what, var result) ->
          result.fold(
              ok -> Next.<Pad.Model, Pad.Msg>of(m),
              err -> Toasts.show(m, Kit.Tone.ERROR, what + " failed", err));
    };
  }

  /**
   * {@code m} with the tabs {@code which} picks closed, asking first about those with unsaved
   * changes.
   */
  static Next<Pad.Model, Pad.Msg> closeAsking(Pad.Model m, IntPredicate which) {
    var dirty = new ArrayList<Integer>();
    for (int i = 0; i < m.docs().size(); i++) {
      if (which.test(i) && m.docs().get(i).dirty()) {
        dirty.add(m.docs().get(i).id());
      }
    }
    return Unsaved.ask(closeWhere(m, which), dirty);
  }

  /** {@code m} with the tabs {@code which} picks closed, but for those with unsaved changes. */
  static Pad.Model closeWhere(Pad.Model m, IntPredicate which) {
    var docs = new ArrayList<Pad.Tab>();
    int active = -1;
    for (int i = 0; i < m.docs().size(); i++) {
      var d = m.docs().get(i);
      if (!which.test(i) || d.dirty()) {
        if (i == m.active()) {
          active = docs.size();
        }
        docs.add(d);
      }
    }
    if (active < 0 && !docs.isEmpty()) {
      active = docs.size() - 1;
    }
    return m.docs(docs, active);
  }

  /**
   * {@code m} asking for a name in the name bar, for {@code target}, starting from {@code start}.
   */
  private static Pad.Model name(Pad.Model m, Pad.Panel panel, Path target, String start) {
    return m.panel(panel)
        .nameFor(Optional.of(target))
        .texts(m.find(), m.replace(), m.query(), start)
        .harness(m.harness().view(Harness.View.EDITOR));
  }

  /** A file operation that reports its outcome. */
  @FunctionalInterface
  interface FileWork {
    Path run() throws Exception;
  }

  private static Cmd<Pad.Msg> file(String what, Path from, FileWork work) {
    return Cmd.perform(work::run, r -> new FileDone(what, from, r));
  }

  /** Work for the desktop that may fail. */
  @FunctionalInterface
  interface Work {
    void run() throws Exception;
  }

  private static Cmd<Pad.Msg> run(Work work, String what) {
    return Cmd.perform(
        () -> {
          work.run();
          return true;
        },
        r -> new Done(what, r));
  }

  // ---- what each menu holds
  // ----------------------------------------------------------------------

  /** What revealing a file is called: the system's file manager. */
  static String finder() {
    return Platform.current() == Platform.MAC ? "Reveal in Finder" : "Show in Folder";
  }

  /** The menu over several picked rows of the folder panel: what applies to all of them at once. */
  private static void picks(Pad.Model m, List<Path> paths, List<MenuEntry<Pad.Msg>> out) {
    var root = m.root();
    var full = String.join("\n", paths.stream().map(Path::toString).toList());
    var rel =
        String.join(
            "\n",
            paths.stream()
                .map(p -> root.relativize(p).toString())
                .map(r -> r.isEmpty() ? "." : r)
                .toList());
    out.add(item("Ask the Agent About Them", new Mention(paths)).icon(Icons.SPARKLES));
    out.add(MenuEntry.separator());
    out.add(item("Copy Paths", new Copy(full)).shortcut("⌥⌘C"));
    out.add(item("Copy Relative Paths", new Copy(rel)).shortcut("⌥⇧⌘C"));
  }

  /** The entries of {@code menu} over {@code m}. */
  static List<MenuEntry<Pad.Msg>> entries(Pad.Model m, Menu menu) {
    var out = new ArrayList<MenuEntry<Pad.Msg>>();
    var finder = finder();
    switch (menu.target()) {
      case SidebarRow r -> out.addAll(Sidebar.rowMenu(m, r));
      case SidebarFilter() -> out.addAll(Sidebar.filterMenu(m));
      case SidebarBots() -> out.addAll(Sidebar.botsMenu(m));
      case Layout() -> {
        out.add(
            command(m, "view.split-right", "Split Right", new Panes.SplitPane(Axis.ROW))
                .icon(Icons.COLUMNS_2)
                .enabled(m.tab().isPresent()));
        out.add(
            command(m, "view.split-down", "Split Down", new Panes.SplitPane(Axis.COLUMN))
                .icon(Icons.ROWS_2)
                .enabled(m.tab().isPresent()));
        out.add(MenuEntry.separator());
        out.add(
            command(m, "view.layout-single", "Single Pane", new Panes.Layout(1, Axis.ROW))
                .icon(Icons.SQUARE));
        out.add(
            command(m, "view.layout-two-columns", "Two Columns", new Panes.Layout(2, Axis.ROW))
                .icon(Icons.COLUMNS_2)
                .enabled(m.tab().isPresent()));
        out.add(
            command(m, "view.layout-three-columns", "Three Columns", new Panes.Layout(3, Axis.ROW))
                .icon(Icons.COLUMNS_3)
                .enabled(m.tab().isPresent()));
        out.add(
            command(m, "view.layout-two-rows", "Two Rows", new Panes.Layout(2, Axis.COLUMN))
                .icon(Icons.ROWS_2)
                .enabled(m.tab().isPresent()));
      }
      case File(var path) when m.projects().picked().targets(path).size() > 1 ->
          picks(m, m.projects().picked().targets(path), out);
      case Folder(var path) when m.projects().picked().targets(path).size() > 1 ->
          picks(m, m.projects().picked().targets(path), out);
      case File(var path) -> {
        var rel = m.root().relativize(path).toString();
        var folder = path.getParent();
        out.add(item("New File…", new NewFileIn(folder)).icon(Icons.FILE_PLUS).shortcut("⌘N"));
        out.add(item("New Folder…", new NewFolderIn(folder)).icon(Icons.FOLDER).shortcut("⌥⌘N"));
        out.add(MenuEntry.separator());
        out.add(item(finder, new Reveal(path)).icon(Icons.FOLDER_OPEN));
        out.add(item("Open in Default App", new OpenDefault(path)));
        out.add(item("Open in Terminal", new OpenTerminal(folder)).icon(Icons.TERMINAL));
        out.add(item("Ask the Agent About It", new Mention(List.of(path))).icon(Icons.SPARKLES));
        out.add(MenuEntry.separator());
        out.add(item("Duplicate", new Duplicate(path)).icon(Icons.COPY));
        out.add(item("Copy Path", new Copy(path.toString())).shortcut("⌥⌘C"));
        out.add(item("Copy Relative Path", new Copy(rel)).shortcut("⌥⇧⌘C"));
        out.add(MenuEntry.separator());
        out.add(item("Add to .gitignore", new Ignore(path)));
        out.add(MenuEntry.separator());
        out.add(item("Rename…", new RenameStart(path)).shortcut("F2"));
        out.add(item("Move to Trash", new Trash(path)).icon(Icons.TRASH).destructive());
        out.add(item("Delete…", new DeleteAsk(path)).destructive());
      }
      case Folder(var path) -> {
        var folders = PadView.folders(m);
        var base = folders.stream().filter(path::startsWith).findFirst().orElse(m.root());
        var rel = base.relativize(path).toString();
        boolean top = folders.contains(path);
        if (top && !path.equals(m.root())) {
          out.add(item("Set as Working Project", new Projects.Open(path)).icon(Icons.CHECK));
          out.add(item("Remove from Projects", new Projects.Remove(path)).icon(Icons.X));
          out.add(MenuEntry.separator());
        }
        out.add(item("New File…", new NewFileIn(path)).icon(Icons.FILE_PLUS).shortcut("⌘N"));
        out.add(item("New Folder…", new NewFolderIn(path)).icon(Icons.FOLDER).shortcut("⌥⌘N"));
        out.add(
            item(m.expanded().contains(path) ? "Collapse" : "Expand", new Pad.Toggle(path))
                .enabled(!path.equals(m.root()) || folders.size() > 1));
        out.add(MenuEntry.separator());
        out.add(item(finder, new Reveal(path)).icon(Icons.FOLDER_OPEN));
        out.add(item("Open in Terminal", new OpenTerminal(path)).icon(Icons.TERMINAL));
        out.add(item("Ask the Agent About It", new Mention(List.of(path))).icon(Icons.SPARKLES));
        out.add(MenuEntry.separator());
        out.add(item("Copy Path", new Copy(path.toString())).shortcut("⌥⌘C"));
        out.add(item("Copy Relative Path", new Copy(rel.isEmpty() ? "." : rel)).shortcut("⌥⇧⌘C"));
        if (!top) {
          out.add(item("Duplicate", new Duplicate(path)).icon(Icons.COPY));
          out.add(item("Add to .gitignore", new Ignore(path)));
          out.add(MenuEntry.separator());
          out.add(item("Rename…", new RenameStart(path)).shortcut("F2"));
          out.add(item("Move to Trash", new Trash(path)).icon(Icons.TRASH).destructive());
          out.add(item("Delete…", new DeleteAsk(path)).destructive());
        }
      }
      case TerminalTab(var id, var inEditor) -> {
        out.add(item("Move to Editor Area", new Terminals.ToEditor(id)).icon(Icons.COLUMNS_2));
        out.add(item("New Terminal", new Terminals.NewShell(Optional.empty())).icon(Icons.PLUS));
        out.add(item("Clear", new Terminals.Clear(id)));
        out.add(MenuEntry.separator());
        out.add(item("Close", new Terminals.Close(id)).icon(Icons.X));
      }
      case Tab(var i) -> {
        var d = m.docs().get(Math.clamp(i, 0, m.docs().size() - 1));
        int n = m.docs().size();
        out.add(command(m, "file.close-tab", "Close", new Pad.Close(i)));
        out.add(command(m, "tab.close-others", "Close Others", new CloseOthers(i)).enabled(n > 1));
        out.add(MenuEntry.separator());
        out.add(command(m, "tab.close-left", "Close Left", new CloseLeft(i)).enabled(i > 0));
        out.add(command(m, "tab.close-right", "Close Right", new CloseRight(i)).enabled(i < n - 1));
        out.add(MenuEntry.separator());
        out.add(command(m, "tab.close-clean", "Close Clean", new CloseSaved()));
        out.add(command(m, "tab.close-all", "Close All", new CloseAll()));
        out.add(MenuEntry.separator());
        d.path()
            .ifPresent(p -> {
              out.add(item("Copy Path", new Copy(p.toString())).icon(Icons.COPY));
              out.add(item("Copy Relative Path", new Copy(m.root().relativize(p).toString())));
              out.add(MenuEntry.separator());
              out.add(item(finder, new Reveal(p)).icon(Icons.FOLDER_OPEN));
            });
        if (m.panes().dock().tabs().contains(d.id())) {
          out.add(item("Move to Editor Area", new Panes.FromDock(d.id())).icon(Icons.COLUMNS_2));
          out.add(MenuEntry.separator());
        } else if (!(d instanceof Pad.Term)) {
          out.add(item("Move to Bottom Panel", new Panes.ToDock(d.id())).icon(Icons.PANEL_BOTTOM));
          out.add(MenuEntry.separator());
        }
        if (d instanceof Pad.Term term) {
          out.add(
              item("Move to Bottom Panel", new Terminals.ToPanel(term.terminal()))
                  .icon(Icons.TERMINAL));
          out.add(item("Clear", new Terminals.Clear(term.terminal())));
          out.add(MenuEntry.separator());
        }
        out.add(
            item(d.pinned() ? "Unpin Tab" : "Pin Tab", new Pin(i, !d.pinned())).icon(Icons.PIN));
        if (d.preview()) {
          out.add(item("Keep Open", new Pad.Keep(i)));
        }
        d.path()
            .ifPresent(p -> {
              if (inProject(m, p)) {
                out.add(
                    item("Reveal in Project Panel", new RevealInPanel(p)).icon(Icons.CROSSHAIR));
              }
              out.add(
                  item("Open in Terminal", new OpenTerminal(p.getParent())).icon(Icons.TERMINAL));
            });
      }
      case Text(var served) -> out.addAll(text(m, served));
      case Selection() -> out.addAll(Toolbar.selection(m));
      case Controls() -> out.addAll(Toolbar.controls(m));
      case CrumbFolder c -> out.addAll(Crumbs.folderEntries(c));
      case CrumbSymbols c -> out.addAll(Crumbs.symbolEntries(m, c));
      case Plus() -> {
        out.add(item("Add files…", new Harness.Attach(false)).icon(Icons.PAPERCLIP));
        out.add(item("Add a folder…", new Harness.Attach(true)).icon(Icons.FOLDER));
        out.add(
            item("Mention the open file", new Harness.MentionOpenFile())
                .icon(Icons.FILE)
                .enabled(m.tab().flatMap(Pad.Tab::path).isPresent()));
        out.add(
            item("Mention its problems", new Harness.MentionProblems())
                .icon(Icons.INFO)
                .enabled(
                    m.tab()
                        .flatMap(Pad.Tab::path)
                        .map(p -> !m.code().problems().getOrDefault(p, List.of()).isEmpty())
                        .orElse(false)));
        out.add(MenuEntry.separator());
        out.add(item("New session", new Harness.NewSession()).icon(Icons.PLUS).shortcut("\u2318N"));
        out.add(
            item("New session in a worktree", new Harness.NewWorktreeSession())
                .icon(Icons.GIT_BRANCH)
                .detail("Its own branch and folder, to run beside the others"));
      }
      case ModePick() -> {
        out.add(MenuEntry.header("Mode"));
        var now = m.harness().session().mode();
        for (var mode : lotus.agent.Session.Mode.values()) {
          out.add(
              item(HarnessView.modeName(mode), new Harness.ChooseMode(mode))
                  .icon(HarnessView.modeIcon(mode))
                  .detail(HarnessView.modeDetail(mode))
                  .checked(mode == now));
        }
      }
      case ModelPick _ -> {}
      case EffortPick(var options) -> {
        out.add(MenuEntry.header("Effort"));
        for (var effort : options) {
          out.add(
              item(ModelMenu.effortLabel(effort), new ModelMenu.SetEffort(effort))
                  .checked(effort == m.harness().effort()));
        }
      }
      case Choose _ -> {}
      case Pick(var header, var choices) -> {
        if (!header.isEmpty()) {
          out.add(MenuEntry.header(header));
        }
        for (var c : choices) {
          var it = item(c.label(), c.message()).checked(c.checked());
          out.add(c.detail().isEmpty() ? it : it.detail(c.detail()));
        }
      }
      case Reference(var tab, var hit) -> out.addAll(ReferencesView.entries(m, tab, hit));
      case Usage() -> {}
      case Header _ -> {}
      case ServerStatus() -> out.addAll(StatusBar.serverEntries(m));
      case AddToAgent() -> {
        out.add(MenuEntry.header("Add for the agent"));
        for (var a : Customize.Adding.values()) {
          out.add(
              item(
                      a == Customize.Adding.PLUGIN ? "Plugins and Marketplaces…" : a.label + "…",
                      new Customize.Add(a))
                  .icon(a.icon));
        }
      }
      case AgentRow(var row) -> {
        boolean removable = Customize.removable(row);
        switch (row) {
          case Customize.Row.PluginRow p -> {
            out.add(MenuEntry.header(p.name()));
            out.add(
                item(p.enabled() ? "Turn Off" : "Turn On", new Customize.Turn(p.id(), !p.enabled()))
                    .icon(p.enabled() ? Icons.EYE_OFF : Icons.EYE));
            out.add(MenuEntry.separator());
            out.add(
                item("Uninstall\u2026", new Customize.Ask(row)).icon(Icons.TRASH).destructive());
          }
          case Customize.Row.MarketRow mk -> {
            out.add(MenuEntry.header(mk.name()));
            out.add(
                item("Browse Plugins\u2026", new Customize.Browse(mk.name())).icon(Icons.PACKAGE));
            out.add(item("Update", new Customize.Update(mk.name())).icon(Icons.REFRESH));
            out.add(MenuEntry.separator());
            out.add(item("Remove\u2026", new Customize.Ask(row)).icon(Icons.TRASH).destructive());
          }
          case Customize.Row.ServerRow s -> {
            out.add(MenuEntry.header(s.name()));
            var remove =
                item("Remove\u2026", new Customize.Ask(row)).icon(Icons.TRASH).enabled(removable);
            out.add(removable ? remove.destructive() : remove.detail("Comes with its plugin"));
          }
          case Customize.Row.PartRow p -> {
            out.add(MenuEntry.header(p.name()));
            out.add(item("Open", new Customize.OpenPart(p.file())).icon(Icons.FILE));
            out.add(item(finder(), new Reveal(p.file())).icon(Icons.FOLDER_OPEN));
            out.add(MenuEntry.separator());
            var trash =
                item("Move to Trash\u2026", new Customize.Ask(row))
                    .icon(Icons.TRASH)
                    .enabled(removable);
            out.add(removable ? trash.destructive() : trash.detail("Comes with its plugin"));
          }
        }
      }
      case History() -> {
        var h = m.harness();
        out.add(MenuEntry.header("Sessions"));
        for (int i = h.sessions().size() - 1; i >= 0; i--) {
          var s = h.sessions().get(i);
          var root = h.layout().root(s.id(), m.root());
          var where = root.getFileName() == null ? root.toString() : root.getFileName().toString();
          var state =
              switch (s.phase()) {
                case RUNNING -> " · working";
                case ASKING -> " · waiting for you";
                case IDLE -> s.changes().isEmpty() ? "" : " · " + s.changes().size() + " changed";
              };
          out.add(
              item(s.title(), new Harness.PickSession(i))
                  .detail(where + state)
                  .checked(h.layout().tabs().contains(s.id())));
        }
        var earlier = Harness.earlier(m);
        if (!earlier.isEmpty()) {
          var store = m.harness().library();
          long now = store.listedAt() > 0 ? store.listedAt() : SessionList.when(earlier.getFirst());
          var zone = ZoneId.systemDefault();
          int shown = 0;
          for (var group : SessionList.days(earlier, now, zone)) {
            if (shown >= EARLIER_SHOWN) {
              break;
            }
            out.add(MenuEntry.separator());
            out.add(MenuEntry.header(group.heading()));
            for (var e : group.entries()) {
              if (shown++ >= EARLIER_SHOWN) {
                break;
              }
              if (e.summary() instanceof Result.Ok<SessionCodec.Summary>(var x)) {
                out.add(
                    item(x.title(), new Harness.Reopen(e.file()))
                        .detail(SessionList.detail(x, now, zone)));
              } else if (e.summary() instanceof Result.Err<SessionCodec.Summary>(var why)) {
                out.add(
                    item(SessionList.unreadable(e, zone), new Reveal(e.path()))
                        .icon(Icons.FOLDER_OPEN)
                        .detail("Reveal in Finder \u00b7 " + why));
              }
            }
          }
        }
        out.add(MenuEntry.separator());
        out.add(item("New Session", new Harness.NewSession()).shortcut("⌘N").icon(Icons.PLUS));
      }
      case Project(var folder, var root) -> {
        out.add(
            item(root ? "Set as Working Project" : "Open", new Projects.Open(folder))
                .icon(root ? Icons.CHECK : Icons.FOLDER_OPEN)
                .enabled(!folder.equals(m.root())));
        out.add(item("Reveal in Finder", new Reveal(folder)));
        out.add(item("Open in Terminal", new OpenTerminal(folder)).icon(Icons.TERMINAL));
        out.add(item("Copy Path", new Copy(folder.toString())));
        if (root) {
          out.add(MenuEntry.separator());
          out.add(
              item("Remove from Projects", new Projects.Remove(folder))
                  .icon(Icons.X)
                  .enabled(m.projects().owner(m.root()).map(o -> !o.equals(folder)).orElse(true)));
        }
      }
      case GitFile(
              var path,
              var staged,
              var untracked,
              var conflict,
              var hasStaged,
              var hasUnstaged) -> {
        var top = m.projects().changes().repo().map(Changes.Repo::top).orElse(m.root());
        var file = top.resolve(path).normalize();
        if (staged) {
          out.add(item("Unstage File", new GitPanel.Unstage(List.of(path))).icon(Icons.MINUS));
        } else {
          out.add(
              item(conflict ? "Mark as Resolved" : "Stage File", new GitPanel.Stage(List.of(path)))
                  .icon(Icons.PLUS));
        }
        if (!staged && !conflict) {
          out.add(
              item(
                      untracked ? "Delete File…" : "Discard Changes…",
                      new GitPanel.DiscardAsk(List.of(path)))
                  .icon(Icons.UNDO)
                  .destructive());
        }
        out.add(item("Trash File", new Trash(file)).icon(Icons.TRASH).enabled(!conflict));
        out.add(MenuEntry.separator());
        out.add(
            item("Unstaged Changes", new GitPanel.ReviewAt(path, false))
                .enabled(hasUnstaged && !conflict));
        out.add(
            item("Staged Changes", new GitPanel.ReviewAt(path, true))
                .enabled(hasStaged && !conflict));
        out.add(MenuEntry.separator());
        out.add(item(finder, new Reveal(file)).icon(Icons.FOLDER_OPEN));
        out.add(item("Copy Path", new Copy(file.toString())));
        out.add(item("Copy Relative Path", new Copy(path)));
        out.add(MenuEntry.separator());
        out.add(item("Add to .gitignore", new Ignore(file)));
        out.add(item("Add to .git/info/exclude", new Exclude(file)));
        out.add(MenuEntry.separator());
        out.add(
            item("Open Diff", new GitPanel.ReviewAt(path, staged))
                .icon(Icons.FILE_CODE)
                .enabled(!conflict));
        out.add(
            item("Open File Diff", new GitPanel.OpenDiff(path, staged))
                .enabled(!untracked && !conflict));
        out.add(item("View File", new GitPanel.OpenFile(path)));
      }
      case GitFolder(var path, var unstaged, var staged, var stagedSide) -> {
        var top = m.projects().changes().repo().map(Changes.Repo::top).orElse(m.root());
        var folder = top.resolve(path).normalize();
        var all = Stream.concat(unstaged.stream(), staged.stream()).distinct().toList();
        if (!unstaged.isEmpty() && !stagedSide) {
          out.add(item("Stage Folder", new GitPanel.Stage(unstaged)).icon(Icons.PLUS));
        }
        if (!staged.isEmpty()) {
          out.add(item("Unstage Folder", new GitPanel.Unstage(staged)).icon(Icons.MINUS));
        }
        if (!unstaged.isEmpty() && !stagedSide) {
          out.add(
              item("Discard Folder…", new GitPanel.DiscardAsk(unstaged))
                  .icon(Icons.UNDO)
                  .destructive());
        }
        out.add(item("Trash Folder", new Trash(folder)).icon(Icons.TRASH));
        out.add(MenuEntry.separator());
        out.add(
            item(
                    "Unstaged Changes",
                    new GitPanel.ReviewAt(unstaged.isEmpty() ? path : unstaged.getFirst(), false))
                .enabled(!unstaged.isEmpty()));
        out.add(
            item(
                    "Staged Changes",
                    new GitPanel.ReviewAt(staged.isEmpty() ? path : staged.getFirst(), true))
                .enabled(!staged.isEmpty()));
        out.add(MenuEntry.separator());
        out.add(item(finder, new Reveal(folder)).icon(Icons.FOLDER_OPEN));
        out.add(
            item(
                "Copy Paths",
                new Copy(
                    String.join(
                        "\n",
                        all.stream().map(p -> top.resolve(p).normalize().toString()).toList()))));
        out.add(item("Copy Relative Paths", new Copy(String.join("\n", all))));
        out.add(MenuEntry.separator());
        out.add(item("Add to .gitignore", new Ignore(folder)));
        out.add(item("Add to .git/info/exclude", new Exclude(folder)));
      }
      case GitBulk(var unstaged, var staged) -> {
        out.add(
            item("Stage All", new GitPanel.Stage(unstaged))
                .icon(Icons.PLUS)
                .enabled(!unstaged.isEmpty()));
        out.add(
            item("Unstage All", new GitPanel.Unstage(staged))
                .icon(Icons.MINUS)
                .enabled(!staged.isEmpty()));
        out.add(MenuEntry.separator());
        out.add(
            item("Discard All…", new GitPanel.DiscardAsk(unstaged))
                .icon(Icons.UNDO)
                .destructive()
                .enabled(!unstaged.isEmpty()));
      }
      case PanelOptions() -> {
        boolean hiding = Workbench.on(m, "project_panel.hide_hidden");
        boolean compact = Workbench.on(m, "project_panel.compact_packages");
        out.add(
            item(
                    "Show Hidden Files",
                    new Settings.Set("project_panel.hide_hidden", hiding ? "false" : "true"))
                .checked(!hiding));
        out.add(
            item(
                    "Compact Packages",
                    new Settings.Set("project_panel.compact_packages", compact ? "false" : "true"))
                .checked(compact));
        boolean modules = Workbench.on(m, "project_panel.show_node_modules");
        out.add(
            item(
                    "Show node_modules",
                    new Settings.Set("project_panel.show_node_modules", modules ? "false" : "true"))
                .checked(modules));
      }
      case GitOptions() -> {
        var panel = m.projects().panel();
        out.add(MenuEntry.header("View"));
        out.add(
            item("List", new GitPanel.SetListing(GitPanel.Listing.LIST))
                .icon(Icons.LIST)
                .checked(panel.listing() == GitPanel.Listing.LIST));
        out.add(
            item("Tree", new GitPanel.SetListing(GitPanel.Listing.TREE))
                .icon(Icons.FOLDER)
                .checked(panel.listing() == GitPanel.Listing.TREE));
        out.add(MenuEntry.separator());
        out.add(MenuEntry.header("Group By"));
        for (var g : GitPanel.Grouping.values()) {
          out.add(item(g.label, new GitPanel.SetGrouping(g)).checked(panel.grouping() == g));
        }
        var repo = m.projects().changes().repo();
        var head = repo.map(r -> r.status().head());
        boolean idle = panel.syncing().isEmpty();
        boolean tracking = head.filter(h -> !h.upstream().isEmpty()).isPresent();
        boolean remote =
            repo.flatMap(r -> GitPanel.remoteOf(r.status().head(), r.origin())).isPresent()
                && head.filter(h -> !h.branch().isEmpty() && !h.oid().isEmpty()).isPresent();
        out.add(MenuEntry.separator());
        out.add(
            item("Fetch", new GitPanel.SyncNow(GitPanel.Sync.FETCH))
                .icon(Icons.REFRESH)
                .enabled(idle && repo.isPresent()));
        out.add(
            item("Pull", new GitPanel.SyncNow(GitPanel.Sync.PULL))
                .icon(Icons.ARROW_DOWN)
                .enabled(idle && tracking));
        out.add(
            item("Pull (Rebase)", new GitPanel.SyncNow(GitPanel.Sync.PULL_REBASE))
                .enabled(idle && tracking));
        out.add(
            item(
                    tracking ? "Push" : "Publish Branch",
                    new GitPanel.SyncNow(tracking ? GitPanel.Sync.PUSH : GitPanel.Sync.PUBLISH))
                .icon(Icons.ARROW_UP)
                .enabled(idle && remote));
        out.add(
            item(
                    "Force Push",
                    new Alerts.Ask(
                        new Alerts.Alert(
                            "Force push?",
                            "The remote branch is set to yours, and commits on it that you do not"
                                + " have are lost. It is refused if someone pushed since you last"
                                + " fetched.",
                            "Force Push",
                            new GitPanel.SyncNow(GitPanel.Sync.FORCE_PUSH))))
                .destructive()
                .enabled(idle && remote && tracking));
        var entries =
            repo.map(r -> r.status().entries()).orElse(List.of()).stream()
                .filter(e -> !(e instanceof Git.Ignored) && !(e instanceof Git.Unmerged))
                .toList();
        var unstaged = entries.stream().filter(Git.Entry::unstaged).map(GitPanel::pathOf).toList();
        var staged = entries.stream().filter(Git.Entry::staged).map(GitPanel::pathOf).toList();
        var tracked =
            entries.stream()
                .filter(e -> e.unstaged() && !(e instanceof Git.Untracked))
                .map(GitPanel::pathOf)
                .toList();
        var untracked =
            entries.stream().filter(e -> e instanceof Git.Untracked).map(GitPanel::pathOf).toList();
        boolean born = head.filter(h -> !h.oid().isEmpty()).isPresent();
        out.add(MenuEntry.separator());
        out.add(MenuEntry.header("Changes"));
        out.add(
            item("Stage All", new GitPanel.Stage(unstaged))
                .icon(Icons.PLUS)
                .enabled(!unstaged.isEmpty()));
        out.add(
            item("Unstage All", new GitPanel.Unstage(staged))
                .icon(Icons.MINUS)
                .enabled(!staged.isEmpty()));
        out.add(
            item(
                    "Open Diff",
                    new GitPanel.ReviewAt(
                        unstaged.isEmpty()
                            ? staged.isEmpty() ? "" : staged.getFirst()
                            : unstaged.getFirst(),
                        unstaged.isEmpty()))
                .icon(Icons.FILE_CODE)
                .enabled(!entries.isEmpty()));
        out.add(
            item("Discard Tracked Changes…", new GitPanel.DiscardAsk(tracked))
                .icon(Icons.UNDO)
                .destructive()
                .enabled(!tracked.isEmpty()));
        out.add(
            item("Trash Untracked Files…", new GitPanel.DiscardAsk(untracked))
                .icon(Icons.TRASH)
                .destructive()
                .enabled(!untracked.isEmpty()));
        out.add(MenuEntry.separator());
        out.add(
            item("Stash All", new GitPanel.SyncNow(GitPanel.Sync.STASH))
                .enabled(idle && born && !entries.isEmpty()));
        out.add(
            item("Pop Stash", new GitPanel.SyncNow(GitPanel.Sync.STASH_POP)).enabled(idle && born));
        out.add(
            item("Undo Last Commit", new GitPanel.SyncNow(GitPanel.Sync.UNCOMMIT))
                .icon(Icons.UNDO)
                .enabled(idle && born));
      }
      case Branches(var branches) -> {
        var local = branches.stream().filter(b -> !b.remote()).toList();
        var names = local.stream().map(Git.Branch::name).collect(Collectors.toSet());
        out.add(MenuEntry.header("Switch to"));
        for (var b : local) {
          var sync =
              (b.ahead() > 0 ? "↑" + b.ahead() + " " : "")
                  + (b.behind() > 0 ? "↓" + b.behind() : "")
                  + (b.gone() ? "upstream gone" : "");
          out.add(
              item(b.name(), new GitPanel.Ask(b.name()))
                  .detail(sync.strip())
                  .checked(b.current())
                  .enabled(!b.current()));
        }
        var remote =
            branches.stream()
                .filter(b ->
                    b.remote()
                        && !b.name().endsWith("/HEAD")
                        && !names.contains(b.name().substring(b.name().indexOf('/') + 1)))
                .toList();
        if (!remote.isEmpty()) {
          out.add(MenuEntry.separator());
          out.add(MenuEntry.header("Remote"));
          for (var b : remote) { // git switch makes a local branch that tracks it
            out.add(
                item(b.name(), new GitPanel.Ask(b.name().substring(b.name().indexOf('/') + 1))));
          }
        }
        out.add(MenuEntry.separator());
        out.add(item("New Branch…", new GitPanel.NewBranch()).icon(Icons.PLUS));
      }
      case Group(var root, var chip) -> {
        boolean folded = m.harness().layout().groups().collapsed(root);
        out.add(item("Edit Group…", new Harness.EditGroup(root, chip)).icon(Icons.PENCIL));
        out.add(item(folded ? "Expand Group" : "Collapse Group", new Harness.ToggleGroup(root)));
        out.add(item("Ungroup", new Harness.Ungroup(root)));
        out.add(MenuEntry.separator());
        out.add(
            item(
                    "Close Group",
                    new Alerts.Ask(
                        new Alerts.Alert(
                            "Close this group's tabs?",
                            "Its sessions are kept: open them again from the History menu.",
                            "Close Group",
                            new Harness.CloseGroup(root))))
                .icon(Icons.X)
                .destructive());
      }
      case Session(var i) -> {
        out.add(item("Open", new Harness.PickSession(i)));
        if (i >= 0 && i < m.harness().sessions().size()) {
          var id = m.harness().sessions().get(i).id();
          boolean pinned = m.harness().layout().pinned().contains(id);
          out.add(item("Rename Session…", new Harness.RenameSession(id)).icon(Icons.PENCIL));
          out.add(
              item(
                      pinned ? "Unpin Session Tab" : "Pin Session Tab",
                      new Harness.PinSession(id, !pinned))
                  .icon(Icons.PIN));
          if (pinned) {
            out.add(item("Close Tab", new Harness.CloseTab(id)).icon(Icons.X));
          }
        }
        out.add(item("New Session", new Harness.NewSession()).shortcut("⌘N").icon(Icons.PLUS));
        if (i >= 0 && i < m.harness().sessions().size()) {
          var id = m.harness().sessions().get(i).id();
          if (m.harness().layout().groupOf(id).filter(g -> !g.equals(id)).isPresent()) {
            out.add(item("Remove from Group", new Harness.RemoveFromGroup(id)));
          }
        }
        out.add(MenuEntry.separator());
        out.add(
            item(
                    "Delete Session",
                    new Alerts.Ask(
                        new Alerts.Alert(
                            "Delete this session?",
                            "Its conversation and what the agent remembers of it are deleted; the"
                                + " files it changed stay as they are.",
                            "Delete",
                            new DeleteSession(i))))
                .icon(Icons.TRASH)
                .destructive()
                .enabled(
                    i < m.harness().sessions().size() && !m.harness().sessions().get(i).busy()));
      }
    }
    return out;
  }

  /**
   * {@code target} as the menu will show it: a text menu learns whether a server serves the file.
   */
  private static Target opened(Pad.Model m, Target target, Pad.Env env) {
    return target instanceof Text
        ? new Text(m.doc().filter(d -> Code.served(d, env)).isPresent())
        : target;
  }

  /**
   * A command's menu row: its label and message, with the keys the key map binds it to, written for
   * this platform.
   */
  private static MenuEntry.Item<Pad.Msg> command(
      Pad.Model m, String id, String label, Pad.Msg message) {
    var row = item(label, message);
    return PadCommands.keyLabel(id, m.keymap(), Platform.current()).map(row::shortcut).orElse(row);
  }

  /**
   * Registered command {@code id}'s row, called {@code label}: what it sends in {@code m}, disabled
   * when it sends nothing, or the editor's key it presses; with its keys as {@link #command} writes
   * them.
   *
   * @throws IllegalArgumentException if no command is registered as {@code id}
   */
  static MenuEntry.Item<Pad.Msg> registered(Pad.Model m, String id, String label) {
    var c =
        PadCommands.REGISTRY
            .find(Command.Id.of(id))
            .orElseThrow(() -> new IllegalArgumentException("no command " + id));
    return switch (c.action()) {
      case Command.Press<Pad.Model, Pad.Msg> press ->
          press
              .on(Platform.current())
              .map(keys -> command(m, id, label, new CloseMenu()).presses(keys))
              .orElseGet(() -> command(m, id, label, new CloseMenu()).enabled(false));
      case Command.Send<Pad.Model, Pad.Msg> _ -> {
        var message = c.message(m);
        yield command(m, id, label, message.orElse(new CloseMenu())).enabled(message.isPresent());
      }
    };
  }

  /**
   * The editor's right-click menu: four groups, in a fixed order. Where the language server's
   * answer, the selection or the repository is missing the items that need it stay, disabled, so
   * the menu keeps its shape.
   */
  static List<MenuEntry<Pad.Msg>> text(Pad.Model m, boolean served) {
    var out = new ArrayList<MenuEntry<Pad.Msg>>();
    var c = m.code();
    boolean selected = m.doc().filter(d -> d.caret().selected() > 0).isPresent();
    out.add(command(m, "code.definition", "Go to Definition", new Code.Define()).enabled(served));
    out.add(
        command(m, "code.declaration", "Go to Declaration", new Code.Declare()).enabled(served));
    out.add(
        command(m, "code.type-definition", "Go to Type Definition", new Code.TypeDefine())
            .enabled(served));
    out.add(
        command(m, "code.implementation", "Go to Implementation", new Code.Implement())
            .enabled(served));
    out.add(
        command(m, "code.references", "Find References", new Code.FindReferences())
            .enabled(served));
    out.add(command(m, "code.usages", "Show Usages", new Code.ShowUsages()).enabled(served));
    out.add(
        command(m, "code.incoming-calls", "Show Incoming Calls", new Code.ShowCalls(true))
            .enabled(served));
    out.add(
        command(m, "code.outgoing-calls", "Show Outgoing Calls", new Code.ShowCalls(false))
            .enabled(served));
    out.add(
        command(m, "go.symbol-in-file", "Go to Symbol in File…", new Symbols.ShowInFile())
            .enabled(served));
    out.add(
        command(m, "go.symbol-in-project", "Go to Symbol in Project…", new Symbols.ShowInProject())
            .enabled(served));
    out.add(command(m, "code.back", "Go Back", new Code.Back()).enabled(!c.back().isEmpty()));
    out.add(
        command(m, "code.forward", "Go Forward", new Code.Forward())
            .enabled(!c.forward().isEmpty()));
    out.add(command(m, "code.problems", "Show Problems", new Code.ShowProblems()));
    out.add(MenuEntry.separator());
    out.add(
        command(m, "code.rename-symbol", "Rename Symbol…", new Code.RenameSymbol())
            .enabled(served));
    out.add(command(m, "code.format", "Format Document", new Code.Format()).enabled(served));
    out.add(
        command(m, "code.format-selection", "Format Selection", new Code.FormatSelection())
            .enabled(served && selected));
    out.add(command(m, "code.quick-fix", "Quick Fix…", new Code.QuickFix()).enabled(served));
    out.add(
        command(m, "agent.add-selection", "Add to Agent Thread", new Harness.MentionLines())
            .enabled(m.doc().flatMap(Pad.Doc::path).isPresent()));
    out.add(MenuEntry.separator());
    out.add(command(m, "edit.cut", "Cut", new CloseMenu()).presses("mod-x").enabled(selected));
    out.add(command(m, "edit.copy", "Copy", new CloseMenu()).presses("mod-c").enabled(selected));
    out.add(command(m, "edit.copy-trimmed", "Copy and Trim", new CopyTrimmed()).enabled(selected));
    out.add(command(m, "edit.paste", "Paste", new CloseMenu()).presses("mod-v"));
    out.add(command(m, "edit.select-all", "Select All", new CloseMenu()).presses("mod-a"));
    out.add(command(m, "find.show", "Find and Replace…", new Pad.FindShow()));
    out.add(MenuEntry.separator());
    var file = m.doc().flatMap(Pad.Doc::path);
    out.add(
        command(m, "file.reveal", finder(), new Reveal(file.orElse(m.root())))
            .enabled(file.isPresent()));
    out.add(
        command(
                m,
                "file.open-terminal",
                "Open in Terminal",
                new OpenTerminal(file.map(Path::getParent).orElse(m.root())))
            .enabled(file.isPresent()));
    out.add(
        command(m, "git.permalink", "Copy Permalink to Line", new FileGit.CopyPermalink())
            .enabled(FileGit.hasRemote(m)));
    out.add(
        command(m, "git.file-history", "View File History", new FileGit.ShowHistory())
            .enabled(FileGit.inRepository(m)));
    out.add(
        command(m, "git.line-commit", "Show Commit for Line", new Blame.ShowLineCommit())
            .enabled(Blame.hasLineCommit(m)));
    out.add(
        command(m, "git.compare-head", "Compare with HEAD", new Blame.CompareWithHead())
            .enabled(FileGit.inRepository(m)));
    return out;
  }

  /** How wide History is: its titles and what is said under them need room. */
  private static final float HISTORY_WIDTH = 340;

  /** How many earlier sessions History lists. */
  private static final int EARLIER_SHOWN = 40;

  private static MenuEntry.Item<Pad.Msg> item(String label, Pad.Msg message) {
    return MenuEntry.item(label, message);
  }

  /** The open menu as a layer over everything, if one is open. */
  static Optional<Node<Pad.Msg>> layer(Pad.Model m, Kit<Pad.Msg> k) {
    return m.menu()
        .map(menu ->
            switch (menu.target()) {
              case Usage() -> usage(m, menu.at(), k);
              case Header(var pop) -> SessionHeader.layer(m, menu.at(), pop, k);
              case ModelPick(var open) -> ModelMenu.layer(m, menu, open, k);
              case Choose(var choice) -> ReferencesView.choice(m, menu.at(), choice, k);
              case ModePick() -> k.contextMenu(menu.at(), new CloseMenu(), entries(m, menu), 300);
              case History() -> fitted(menu.at(), entries(m, menu), k, HISTORY_WIDTH);
              default -> fitted(menu.at(), entries(m, menu), k, Kit.MENU_WIDTH);
            });
  }

  /**
   * {@code entries} as a context menu {@code width} wide; one with less room than it needs scrolls
   * inside the room it has.
   */
  private static Node<Pad.Msg> fitted(
      Anchor at, List<MenuEntry<Pad.Msg>> entries, Kit<Pad.Msg> k, float width) {
    return k.contextMenu(at, new CloseMenu(), entries, width);
  }

  /**
   * The colour of a context bar at {@code level}: calm, then the warning, then the danger of the
   * theme.
   */
  static Color levelColor(ContextUse.Level level, Theme t) {
    return switch (level) {
      case NORMAL -> t.mutedForeground();
      case WARNING -> t.warning();
      case DANGER -> t.destructive();
    };
  }

  /** What the window's size rests on, in a few words. */
  static String sourceLabel(ContextUse use, String backend) {
    return switch (use.source()) {
      case REPORTED -> "Reported by " + (backend.isEmpty() ? "the model" : backend);
      case LISTED -> "From the model list";
      case TABLE -> "Estimate";
      case UNKNOWN -> "Size unknown";
    };
  }

  /**
   * The share of the window in use as the popover and the panel say it: "31.7K of 258.4K tokens",
   * or the count alone.
   */
  static String usedLine(ContextUse use) {
    return !use.counted()
        ? "No calls yet"
        : use.known()
            ? HarnessView.tokens(use.used()) + " of " + HarnessView.tokens(use.window()) + " tokens"
            : HarnessView.tokens(use.used()) + " tokens";
  }

  /** One sentence under the numbers: what to know about the window now. */
  static String contextHint(ContextUse use, Pad.Model m) {
    var h = m.harness();
    if (!use.counted()) {
      return "Counted after the model's first reply.";
    }
    if (!use.known()) {
      return "The window's size is shown once the model's backend reports it.";
    }
    var at = m.prefs().agent().compactAt();
    var state = h.layout().summary(h.session().id());
    if (state instanceof Compaction.Running) {
      return "A summary of the conversation is being made in the background; you choose whether to"
          + " use it.";
    }
    if (state instanceof Compaction.Ready) {
      return "A summary of the conversation is ready in the chat: use it to free the window, or"
          + " keep everything.";
    }
    if (use.due(at, h.model())) {
      return "Past "
          + at.percent(h.model())
          + "%: a summary is made when this turn ends, or compact now.";
    }
    return "Everything the model reads each call: the conversation, files, system prompt and tools."
        + " Summed up at "
        + at.percent(h.model())
        + "%"
        + (CompactAt.strong(h.model()) ? " for a strong model" : "")
        + ", in the background.";
  }

  /**
   * How full the context window is: the share as a bar, the count against the window and where the
   * window comes from, what was served from the cache and written, a line of advice, and the two
   * ways out (sum the conversation up, or start afresh), as quiet buttons one under another. The
   * panel's height is the sum of its rows, so it opens where it fits.
   */
  private static Node<Pad.Msg> usage(Pad.Model m, Anchor at, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var h = m.harness();
    var use = ContextUse.of(h);
    var used = use.usage();
    float width = 320;
    float pad = t.space(4);
    float gap = t.space(2);
    float line = 16;
    var color = levelColor(use.level(), t);
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    float height = 0;

    rows.add(
        ui.row(
                k.text("Context window", Type.SM)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.foreground())
                    .grow(1)
                    .maxLines(1),
                k.text(use.known() && use.counted() ? use.percent() + "%" : "", Type.SM)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(use.level() == ContextUse.Level.NORMAL ? t.foreground() : color)
                    .noWrap())
            .align(Align.CENTER)
            .height(20)
            .key("title"));
    height += 20;

    // the fill is a share of the track by flex, so the bar needs no width of its own
    float f = (float) use.fraction();
    var fill = use.known() && use.counted() ? Math.max(f, 0.01f) : 0f;
    rows.add(
        ui.row(ui.row().width(0).grow(fill).background(color), ui.row().width(0).grow(1 - fill))
            .height(6)
            .radius(3)
            .background(t.muted())
            .clip()
            .key("bar"));
    height += 6;

    rows.add(
        ui.column(
                k.text(usedLine(use), Type.XS).color(t.foreground()).maxLines(1),
                k.text(sourceLabel(use, h.layout().chat().backend()), Type.XS)
                    .color(t.mutedForeground())
                    .maxLines(1))
            .height(2 * line)
            .key("used"));
    height += 2 * line;

    rows.add(k.separator().key("rule"));
    height += 1;

    var facts = new ArrayList<Node.Keyed<Pad.Msg>>();
    if (use.counted() && used.cached() > 0) {
      facts.add(
          fact(
                  k,
                  "Read from the cache",
                  HarnessView.tokens(used.cached())
                      + " ("
                      + Math.round(100.0 * used.cached() / used.context())
                      + "%)")
              .key("cached"));
    }
    facts.add(fact(k, "Written this session", HarnessView.tokens(used.output())).key("written"));
    if (used.spent() > 0) {
      facts.add(fact(k, "Spent this session", Spending.money(used.spent())).key("spent"));
    }
    var limits = h.layout().limits(Harness.engine(h.layout().chat().running().provider()));
    for (var w : limits.windows()) {
      var said =
          Spending.percent(w.used())
              + " used"
              + Spending.resets(w, ZoneId.systemDefault()).map(r -> " · resets " + r).orElse("");
      facts.add(
          fact(k, (w.label().isEmpty() ? w.key() : w.label()) + " limit", said)
              .key("limit-" + w.key()));
    }
    rows.add(ui.column(facts).gap(t.space(1)).key("facts"));
    height += facts.size() * line + (facts.size() - 1) * t.space(1);

    rows.add(
        ui.column(k.text(contextHint(use, m), Type.XS).color(t.mutedForeground()).maxLines(3))
            .height(3 * line)
            .key("hint"));
    height += 3 * line;

    var actions = new ArrayList<Node.Keyed<Pad.Msg>>();
    boolean canCompact =
        !h.session().busy()
            && !h.layout().gone(h.session().id())
            && h.session().items().stream().anyMatch(i -> i instanceof lotus.agent.Session.User);
    if (canCompact) {
      actions.add(
          HarnessView.quiet(k, Icons.SCISSORS, "Compact now", new Harness.Compact())
              .key("compact"));
    }
    actions.add(
        HarnessView.quiet(k, Icons.LIST, "What it carries", new Harness.ShowContext())
            .key("carries"));
    actions.add(
        HarnessView.quiet(k, Icons.PLUS, "New session", new Harness.NewSession()).key("new"));
    // one action a line: a row of them overflows the card when the interface font is wide
    rows.add(ui.column(actions).key("actions"));
    height += actions.size() * k.metrics(Kit.Size.XS).height();

    height += (rows.size() - 1) * gap + 2 * pad;
    var panel =
        ui.column(rows)
            .gap(gap)
            .width(width)
            .height(height)
            .padding(Insets.all(pad))
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.card())
            .shadow(k.shadowLg());
    return k.popover(at, width, height, panel, new CloseMenu());
  }

  /** A label on the left, its value on the right. */
  private static Node.Box<Pad.Msg> fact(Kit<Pad.Msg> k, String label, String value) {
    var t = k.theme();
    return k.ui()
        .row(
            k.text(label, Type.XS).color(t.mutedForeground()).grow(1).maxLines(1),
            k.text(value, Type.XS).color(t.foreground()).noWrap())
        .align(Align.CENTER)
        .height(16);
  }
}
