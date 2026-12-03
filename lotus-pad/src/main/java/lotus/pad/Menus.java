package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Anchor;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Result;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.MenuEntry;
import lotus.kit.Type;
import lotus.api.Insets;

/**
 * The menus a right click opens in Lotuspad (on a file, a folder, a tab, the editor's text or a session) and
 * what their commands do. Pure: revealing, trashing and copying go through {@link Pad.Shell}, in commands.
 */
final class Menus {

    private Menus() {
    }

    /**
     * An open menu.
     *
     * @param at     where it opened
     * @param target what it is about
     */
    record Menu(Anchor at, Target target) {
        Menu {
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(target, "target");
        }
    }

    /** What a menu is about. */
    sealed interface Target permits File, Folder, Tab, Text, Session, Plus, ModePick, ModelPick, Usage, History,
            Project, Branches {
    }

    /** The git panel's branch menu: the branches to switch to, read when it opened. */
    record Branches(List<lotus.git.Git.Branch> branches) implements Target {
        public Branches {
            branches = List.copyOf(branches);
        }
    }

    /** The composer's "+": add files and more. */
    record Plus() implements Target {
    }

    /** The composer's mode picker. */
    record ModePick() implements Target {
    }

    /** The composer's model and effort picker. */
    record ModelPick() implements Target {
    }

    /** How full the context window is. */
    record Usage() implements Target {
    }

    /** A file in the folder panel. */
    record File(Path path) implements Target {
    }

    /** A folder in the folder panel. */
    record Folder(Path path) implements Target {
    }

    /** Tab {@code index}. */
    record Tab(int index) implements Target {
    }

    /**
     * The editor's text.
     *
     * @param served a language server serves the shown file, as {@link Code#served} said when the menu opened
     *               (the view has no way to ask)
     */
    record Text(boolean served) implements Target {

        /** For a view that does not know yet: {@link #update} says whether a server serves the file. */
        Text() {
            this(false);
        }
    }

    /** The agent's session {@code index}. */
    record Session(int index) implements Target {
    }

    /** Every session, newest first: the way back to one whose tab was closed. */
    record History() implements Target {
    }

    /** A project, or one of its worktrees, in the projects panel. */
    record Project(Path folder, boolean root) implements Target {
    }

    /** Messages of the menus. */
    sealed interface Msg extends Pad.Msg permits ShowMenu, CloseMenu, Reveal, Trash, Copy, CloseOthers, CloseRight,
            CloseSaved, NewFileIn, Mention, DeleteSession, Done, CloseLeft, CloseAll, Pin, RevealInPanel, OpenDefault,
            OpenTerminal, CopyTrimmed, NewFolderIn, RenameStart, NameText, NameConfirm, Duplicate, DeleteAsk, Delete, Ignore, FileDone {
    }

    /** Close the tabs left of {@code index} (pinned and unsaved ones stay). */
    record CloseLeft(int index) implements Msg {
    }

    /** Close every tab but the pinned and unsaved ones. */
    record CloseAll() implements Msg {
    }

    /** Pin tab {@code index} to the left ({@code on}), or unpin it. */
    record Pin(int index, boolean on) implements Msg {
    }

    /** Show {@code path} in the folder panel: its folders opened. */
    record RevealInPanel(Path path) implements Msg {
    }

    /** Open {@code path} in the app the system opens it with. */
    record OpenDefault(Path path) implements Msg {
    }

    /** Open a terminal in {@code folder}. */
    record OpenTerminal(Path folder) implements Msg {
    }

    /** Copy the selected lines without their common indentation and without trailing white space. */
    record CopyTrimmed() implements Msg {
    }

    /** Ask for the name of a new folder in {@code folder}. */
    record NewFolderIn(Path folder) implements Msg {
    }

    /** Ask for a new name for {@code path} (F2). */
    record RenameStart(Path path) implements Msg {
    }

    /** The name typed in the name bar. */
    record NameText(String text) implements Msg {
    }

    /** Make the file or folder, or rename, with the name typed. */
    record NameConfirm() implements Msg {
    }

    /** Copy {@code path} beside itself. */
    record Duplicate(Path path) implements Msg {
    }

    /** Ask before deleting {@code path} for good. */
    record DeleteAsk(Path path) implements Msg {
    }

    /** Delete {@code path} for good (not to the Trash). */
    record Delete(Path path) implements Msg {
    }

    /** Add {@code path} to the folder's .gitignore. */
    record Ignore(Path path) implements Msg {
    }

    /**
     * A file operation ended: {@code what} it was, the path it acted on, and its outcome (the path it made).
     */
    record FileDone(String what, Path from, Result<Path> result) implements Msg {
    }

    /** Open the menu for {@code target} at {@code at}. */
    record ShowMenu(Target target, Anchor at) implements Msg {
    }

    /** Close the menu (a click outside it, Escape). */
    record CloseMenu() implements Msg {
    }

    /** Show {@code path} in the Finder. */
    record Reveal(Path path) implements Msg {
    }

    /** Move {@code path} to the Trash. */
    record Trash(Path path) implements Msg {
    }

    /** Put {@code text} on the clipboard. */
    record Copy(String text) implements Msg {
    }

    /** Close every tab but {@code index} (tabs with unsaved changes stay). */
    record CloseOthers(int index) implements Msg {
    }

    /** Close the tabs right of {@code index} (tabs with unsaved changes stay). */
    record CloseRight(int index) implements Msg {
    }

    /** Close the tabs without unsaved changes. */
    record CloseSaved() implements Msg {
    }

    /** Start a new file in {@code folder}: a new tab, and the save bar asking for its name there. */
    record NewFileIn(Path folder) implements Msg {
    }

    /** Mention {@code path} to the agent: it goes into the composer as {@code @path}. */
    record Mention(Path path) implements Msg {
    }

    /** Delete the agent's session {@code index} (not while it works). */
    record DeleteSession(int index) implements Msg {
    }

    /** A desktop command ended; {@code what} names it for the status bar. */
    record Done(String what, Result<Boolean> result) implements Msg {
    }

    /** The next state for {@code msg}. Every command closes the menu. */
    static Next<Pad.Model, Pad.Msg> update(Pad.Model model, Msg msg, Pad.Env env) {
        var m = msg instanceof ShowMenu ? model : model.menu(Optional.empty());
        var shell = env.shell();
        return switch (msg) {
            case ShowMenu(var target, var at) -> Next.of(m.menu(Optional.of(new Menu(at, opened(m, target, env)))));
            case CloseMenu() -> Next.of(m);
            case Reveal(var path) -> Next.of(m, run(() -> shell.reveal(path), "Reveal " + path.getFileName()));
            case Trash(var path) -> {
                var docs = new ArrayList<Pad.Tab>();
                for (var d : m.docs()) {
                    if (d.path().filter(p -> !p.startsWith(path)).isPresent() || d.path().isEmpty() || d.dirty()) {
                        docs.add(d);
                    }
                }
                var after = m.docs(docs, Math.min(m.active(), docs.size() - 1));
                yield Toasts.also(Next.of(after, run(() -> shell.trash(path), "Move " + path.getFileName() + " to the Trash")),
                        lotus.kit.Kit.Tone.SUCCESS, "Moved to the Trash", path.getFileName().toString());
            }
            case CopyTrimmed() -> {
                var d = m.doc().filter(x -> x.caret().selected() > 0);
                if (d.isEmpty()) {
                    yield Next.of(m.notice("Select some lines first to copy them"));
                }
                var text = d.get().text();
                var picked = SelectedLines.of(text, d.get().caret().start(), d.get().caret().end()).in(text);
                var trimmed = CopyTrim.of(picked);
                long n = trimmed.lines().count();
                yield Toasts.also(Next.of(m, run(() -> shell.copy(trimmed), "Copy")), lotus.kit.Kit.Tone.SUCCESS, "Copied",
                        n + (n == 1 ? " line" : " lines") + " without their indentation");
            }
            case Copy(var text) -> Toasts.also(Next.of(m, run(() -> shell.copy(text), "Copy")), lotus.kit.Kit.Tone.SUCCESS, "Copied", text);
            case CloseOthers(var keep) -> Next.of(closeWhere(m, i -> i != keep && !m.docs().get(i).pinned()));
            case CloseRight(var from) -> Next.of(closeWhere(m, i -> i > from && !m.docs().get(i).pinned()));
            case CloseSaved() -> Next.of(closeWhere(m, i -> !m.docs().get(i).pinned()));
            case NewFileIn(var folder) -> Next.of(name(m, Pad.Panel.NEW_FILE, folder, ""));
            case NewFolderIn(var folder) -> Next.of(name(m, Pad.Panel.NEW_FOLDER, folder, ""));
            case RenameStart(var path) -> Next.of(name(m, Pad.Panel.RENAME, path, path.getFileName().toString()));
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
                    case NEW_FILE -> Next.of(done, file("Create " + name, at, () -> Disk.create(at.resolve(name))));
                    case NEW_FOLDER -> Next.of(done, file("Create " + name, at, () -> Disk.folder(at.resolve(name))));
                    case RENAME -> Next.of(done, file("Rename to " + name, at, () -> Disk.rename(at, at.resolveSibling(name))));
                    default -> Next.of(m);
                };
            }
            case Duplicate(var path) -> Next.of(m, file("Duplicate " + path.getFileName(), path, () -> Disk.duplicate(path)));
            case DeleteAsk(var path) -> Toasts.show(m, lotus.kit.Kit.Tone.WARNING, "Delete " + path.getFileName() + "?",
                    "It is deleted for good, not moved to the Trash.",
                    Optional.of(new Toasts.Action("Delete", new Delete(path))));
            case Delete(var path) -> {
                var after = closeWhere(m, i -> m.docs().get(i).path().filter(p -> p.startsWith(path)).isPresent());
                yield Next.of(after, file("Delete " + path.getFileName(), path, () -> Disk.delete(path)));
            }
            case Ignore(var path) -> Next.of(m, file("Add " + path.getFileName() + " to .gitignore", path,
                    () -> Disk.ignore(m.root(), path)));
            case FileDone(var what, var from, var result) -> result.fold(made -> {
                if (what.startsWith("Rename")) { // tabs of the renamed file (or of files in the renamed folder) follow
                    var docs = new java.util.ArrayList<Pad.Tab>();
                    for (var d : m.docs()) {
                        docs.add(d.path().filter(p -> p.startsWith(from))
                                .map(p -> d.moved(made.resolve(from.relativize(p).toString()).normalize())).orElse(d));
                    }
                    return Next.<Pad.Model, Pad.Msg>of(m.docs(docs, m.active()));
                }
                if (what.startsWith("Create") && java.nio.file.Files.isRegularFile(made)) {
                    return Pad.update(m, new Pad.Open(made, true), env);
                }
                if (what.startsWith("Add ")) {
                    return Toasts.show(m, lotus.kit.Kit.Tone.SUCCESS, "Added to .gitignore", from.getFileName().toString());
                }
                return Next.<Pad.Model, Pad.Msg>of(m);
            }, err -> Toasts.show(m, lotus.kit.Kit.Tone.ERROR, what + " failed", err));
            case CloseLeft(var from) -> Next.of(closeWhere(m, i -> i < from && !m.docs().get(i).pinned()));
            case CloseAll() -> Next.of(closeWhere(m, i -> !m.docs().get(i).pinned()));
            case Pin(var i, var on) -> {
                if (i < 0 || i >= m.docs().size()) {
                    yield Next.of(m);
                }
                var docs = new java.util.ArrayList<>(m.docs());
                var d = docs.remove(i).pinned(on);
                int at = 0;
                while (at < docs.size() && docs.get(at).pinned()) {
                    at++; // pinned tabs stand together at the left
                }
                docs.add(on ? at : Math.max(at, 0), d);
                yield Next.of(m.docs(docs, docs.indexOf(d)));
            }
            case RevealInPanel(var path) -> {
                var expanded = new java.util.HashSet<>(m.expanded());
                Cmd<Pad.Msg> lists = Cmd.none();
                for (var p = path.getParent(); p != null && p.startsWith(m.root()); p = p.getParent()) {
                    expanded.add(p);
                    if (!m.listings().containsKey(p)) {
                        lists = lists.combine(Pad.list(p));
                    }
                }
                yield Next.of(m.tree(m.listings(), expanded).sidebar(true), lists);
            }
            case OpenDefault(var path) -> Next.of(m, run(() -> shell.open(path), "Open " + path.getFileName()));
            case OpenTerminal(var folder) -> Next.of(m, run(() -> shell.terminal(folder), "Open a terminal"));
            case Mention(var path) -> {
                var h = m.harness();
                var rel = m.root().relativize(path).toString();
                var draft = h.draft().isEmpty() || h.draft().endsWith(" ") || h.draft().endsWith("\n")
                        ? h.draft() + "@" + rel + " " : h.draft() + " @" + rel + " ";
                yield Next.of(m.harness(h.draft(draft).view(Harness.View.AGENT)));
            }
            case DeleteSession(var i) -> {
                var h = m.harness();
                if (i < 0 || i >= h.sessions().size()) {
                    yield Next.of(m);
                }
                if (h.sessions().get(i).busy()) {
                    yield Toasts.show(m, lotus.kit.Kit.Tone.WARNING, "The session is working", "Stop it before deleting it.");
                }
                var file = Harness.file(h, h.sessions().get(i).id(), env.sessions());
                var gone = h.without(i, m.prefs().defaultMode());
                yield Next.of(m.harness(gone.library(gone.library().forgotten(file))), Cmd.perform(() -> {
                    env.sessions().delete(file);
                    return true;
                }, r -> new Harness.Kept(r)));
            }
            case Done(var what, var result) -> result.fold(ok -> Next.<Pad.Model, Pad.Msg>of(m),
                    err -> Toasts.show(m, lotus.kit.Kit.Tone.ERROR, what + " failed", err));
        };
    }

    /** Closes the tabs at the indices {@code which} accepts, keeping those with unsaved changes. */
    private static Pad.Model closeWhere(Pad.Model m, java.util.function.IntPredicate which) {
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

    /** {@code m} asking for a name in the name bar, for {@code target}, starting from {@code start}. */
    private static Pad.Model name(Pad.Model m, Pad.Panel panel, Path target, String start) {
        return m.panel(panel).nameFor(Optional.of(target)).texts(m.find(), m.replace(), m.query(), start)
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
        return Cmd.perform(() -> {
            work.run();
            return true;
        }, r -> new Done(what, r));
    }

    // ---- what each menu holds ----------------------------------------------------------------------

    /** What revealing a file is called: the system's file manager. */
    static String finder() {
        return lotus.api.Platform.current() == lotus.api.Platform.MAC ? "Reveal in Finder" : "Show in Folder";
    }

    /** The entries of {@code menu} over {@code m}. */
    static List<MenuEntry<Pad.Msg>> entries(Pad.Model m, Menu menu) {
        var out = new ArrayList<MenuEntry<Pad.Msg>>();
        var finder = finder();
        switch (menu.target()) {
            case File(var path) -> {
                var rel = m.root().relativize(path).toString();
                var folder = path.getParent();
                out.add(item("New File…", new NewFileIn(folder)).icon(Icons.FILE_PLUS).shortcut("⌘N"));
                out.add(item("New Folder…", new NewFolderIn(folder)).icon(Icons.FOLDER).shortcut("⌥⌘N"));
                out.add(MenuEntry.separator());
                out.add(item(finder, new Reveal(path)).icon(Icons.FOLDER_OPEN));
                out.add(item("Open in Default App", new OpenDefault(path)));
                out.add(item("Open in Terminal", new OpenTerminal(folder)).icon(Icons.TERMINAL));
                out.add(item("Ask the Agent About It", new Mention(path)).icon(Icons.SPARKLES));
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
                var rel = m.root().relativize(path).toString();
                boolean top = path.equals(m.root());
                out.add(item("New File…", new NewFileIn(path)).icon(Icons.FILE_PLUS).shortcut("⌘N"));
                out.add(item("New Folder…", new NewFolderIn(path)).icon(Icons.FOLDER).shortcut("⌥⌘N"));
                out.add(item(m.expanded().contains(path) ? "Collapse" : "Expand", new Pad.Toggle(path)).enabled(!top));
                out.add(MenuEntry.separator());
                out.add(item(finder, new Reveal(path)).icon(Icons.FOLDER_OPEN));
                out.add(item("Open in Terminal", new OpenTerminal(path)).icon(Icons.TERMINAL));
                out.add(item("Ask the Agent About It", new Mention(path)).icon(Icons.SPARKLES));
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
            case Tab(var i) -> {
                var d = m.docs().get(Math.clamp(i, 0, m.docs().size() - 1));
                int n = m.docs().size();
                out.add(item("Close", new Pad.Close(i)).shortcut("⌘W"));
                out.add(item("Close Others", new CloseOthers(i)).enabled(n > 1).shortcut("⌥⌘T"));
                out.add(MenuEntry.separator());
                out.add(item("Close Left", new CloseLeft(i)).enabled(i > 0));
                out.add(item("Close Right", new CloseRight(i)).enabled(i < n - 1));
                out.add(MenuEntry.separator());
                out.add(item("Close Clean", new CloseSaved()));
                out.add(item("Close All", new CloseAll()));
                out.add(MenuEntry.separator());
                d.path().ifPresent(p -> {
                    out.add(item("Copy Path", new Copy(p.toString())).icon(Icons.COPY));
                    out.add(item("Copy Relative Path", new Copy(m.root().relativize(p).toString())));
                    out.add(MenuEntry.separator());
                    out.add(item(finder, new Reveal(p)).icon(Icons.FOLDER_OPEN));
                });
                out.add(item(d.pinned() ? "Unpin Tab" : "Pin Tab", new Pin(i, !d.pinned())).icon(Icons.PIN));
                if (d.preview()) {
                    out.add(item("Keep Open", new Pad.Keep(i)));
                }
                d.path().ifPresent(p -> {
                    out.add(item("Reveal in Project Panel", new RevealInPanel(p)));
                    out.add(item("Open in Terminal", new OpenTerminal(p.getParent())).icon(Icons.TERMINAL));
                });
            }
            case Text(var served) -> out.addAll(text(m, served));
            case Plus() -> {
                out.add(item("Add files…", new Harness.Attach(false)).icon(Icons.PAPERCLIP));
                out.add(item("Add a folder…", new Harness.Attach(true)).icon(Icons.FOLDER));
                out.add(item("Mention the open file", new Harness.MentionOpenFile()).icon(Icons.FILE)
                        .enabled(m.tab().flatMap(Pad.Tab::path).isPresent()));
                out.add(item("Mention its problems", new Harness.MentionProblems()).icon(Icons.INFO)
                        .enabled(m.tab().flatMap(Pad.Tab::path).map(p -> !m.code().problems()
                                .getOrDefault(p, List.of()).isEmpty()).orElse(false)));
                out.add(MenuEntry.separator());
                out.add(item("New session", new Harness.NewSession()).icon(Icons.PLUS).shortcut("\u2318N"));
                out.add(item("New session in a worktree", new Harness.NewWorktreeSession()).icon(Icons.GIT_BRANCH)
                        .detail("Its own branch and folder, to run beside the others"));
            }
            case ModePick() -> {
                out.add(MenuEntry.header("Mode"));
                var now = m.harness().session().mode();
                for (var mode : lotus.agent.Session.Mode.values()) {
                    out.add(item(HarnessView.modeName(mode), new Harness.ChooseMode(mode)).icon(HarnessView.modeIcon(mode))
                            .detail(HarnessView.modeDetail(mode)).checked(mode == now));
                }
            }
            case ModelPick() -> {
                var h = m.harness();
                var listed = h.layout().chat().models();
                out.add(MenuEntry.header(h.layout().chat().backend().isEmpty() ? "Model"
                        : "Model · " + h.layout().chat().backend()));
                var usable = listed.entries().stream().filter(lotus.agent.scope.Catalog.Entry::usable)
                        .limit(Settings.Models.SHOWN).toList();
                if (!usable.isEmpty()) {
                    boolean current = false;
                    for (var entry : usable) {
                        current |= entry.id().equals(h.model());
                        out.add(item(entry.name().isBlank() ? HarnessView.modelName(entry.id()) : entry.name(),
                                new Harness.UseEntry(entry)).detail(entry.context() > 0
                                ? HarnessView.tokens(entry.context()) + " context" : entry.id())
                                .checked(entry.id().equals(h.model())));
                    }
                    if (!current && !h.model().isEmpty()) {
                        out.add(item(HarnessView.modelName(h.model()), new Harness.PickModel(h.model())).checked(true));
                    }
                } else {
                    var models = h.model().startsWith("claude") ? lotus.agent.scope.AgentSettings.CLAUDE_MODELS
                            : List.of(h.model());
                    for (var model : models) {
                        out.add(item(HarnessView.modelName(model), new Harness.PickModel(model)).detail(switch (model) {
                            case "claude-opus-5-5" -> "The most capable, for hard work";
                            case "claude-sonnet-5-5" -> "Fast and capable, for most work";
                            case "claude-haiku-5-5" -> "The fastest, for small changes";
                            default -> model;
                        }).checked(model.equals(h.model())));
                    }
                    if (listed.loading()) {
                        out.add(item("Asking the service for its models…", new CloseMenu()).enabled(false));
                    } else if (!listed.error().isEmpty()) {
                        out.add(item("Could not list the service's models", new CloseMenu()).detail(listed.error())
                                .enabled(false));
                    }
                }
                out.add(MenuEntry.separator());
                out.add(MenuEntry.header("Effort"));
                for (var effort : lotus.agent.scope.AgentSettings.Effort.values()) {
                    out.add(item(effort.label(), new Harness.PickEffort(effort)).detail(switch (effort) {
                        case LOW -> "Answers at once";
                        case MEDIUM -> "Thinks a little first";
                        case HIGH -> "Thinks it through";
                        case EXTRA -> "Thinks the longest, for the hardest problems";
                    }).checked(effort == h.effort()));
                }
                out.add(MenuEntry.separator());
                out.add(item("Other services and keys…", new Settings.Show(Settings.Section.MODEL)).icon(Icons.SETTINGS));
            }
            case Usage() -> {
            }
            case History() -> {
                var h = m.harness();
                out.add(MenuEntry.header("Sessions"));
                for (int i = h.sessions().size() - 1; i >= 0; i--) {
                    var s = h.sessions().get(i);
                    var root = h.layout().root(s.id(), m.root());
                    var where = root.getFileName() == null ? root.toString() : root.getFileName().toString();
                    var state = switch (s.phase()) {
                        case RUNNING -> " · working";
                        case ASKING -> " · waiting for you";
                        case IDLE -> s.changes().isEmpty() ? "" : " · " + s.changes().size() + " changed";
                    };
                    out.add(item(s.title(), new Harness.PickSession(i)).detail(where + state)
                            .checked(h.layout().tabs().contains(s.id())));
                }
                var earlier = Harness.earlier(m);
                if (!earlier.isEmpty()) {
                    out.add(MenuEntry.separator());
                    out.add(MenuEntry.header("Earlier"));
                    int shown = 0;
                    for (var e : earlier) {
                        if (e.summary() instanceof lotus.api.Result.Ok<lotus.agent.SessionCodec.Summary>(var x)) {
                            if (shown++ < EARLIER_SHOWN) {
                                out.add(item(x.title(), new Harness.Reopen(e.file())).detail(earlier(x)));
                            }
                        } else if (e.summary() instanceof lotus.api.Result.Err<lotus.agent.SessionCodec.Summary>(var why)) {
                            out.add(item("Unreadable: " + e.file(), new Harness.Reopen(e.file())).detail(why));
                        }
                    }
                }
                out.add(MenuEntry.separator());
                out.add(item("New Session", new Harness.NewSession()).shortcut("⌘N").icon(Icons.PLUS));
            }
            case Project(var folder, var root) -> {
                out.add(item("Open", new Projects.Open(folder)).icon(Icons.FOLDER_OPEN));
                out.add(item("Reveal in Finder", new Reveal(folder)));
                out.add(item("Open in Terminal", new OpenTerminal(folder)).icon(Icons.TERMINAL));
                out.add(item("Copy Path", new Copy(folder.toString())));
                if (root) {
                    out.add(MenuEntry.separator());
                    out.add(item("Remove from Projects", new Projects.Remove(folder)).icon(Icons.X)
                            .enabled(m.projects().owner(m.root()).map(o -> !o.equals(folder)).orElse(true)));
                }
            }
            case Branches(var branches) -> {
                var local = branches.stream().filter(b -> !b.remote()).toList();
                var names = local.stream().map(lotus.git.Git.Branch::name).collect(java.util.stream.Collectors.toSet());
                out.add(MenuEntry.header("Switch to"));
                for (var b : local) {
                    var sync = (b.ahead() > 0 ? "↑" + b.ahead() + " " : "") + (b.behind() > 0 ? "↓" + b.behind() : "")
                            + (b.gone() ? "upstream gone" : "");
                    out.add(item(b.name(), new GitPanel.SwitchTo(b.name(), false)).detail(sync.strip())
                            .checked(b.current()).enabled(!b.current()));
                }
                var remote = branches.stream().filter(b -> b.remote() && !b.name().endsWith("/HEAD")
                        && !names.contains(b.name().substring(b.name().indexOf('/') + 1))).toList();
                if (!remote.isEmpty()) {
                    out.add(MenuEntry.separator());
                    out.add(MenuEntry.header("Remote"));
                    for (var b : remote) { // git switch makes a local branch that tracks it
                        out.add(item(b.name(), new GitPanel.SwitchTo(b.name().substring(b.name().indexOf('/') + 1),
                                false)));
                    }
                }
                out.add(MenuEntry.separator());
                out.add(item("New Branch…", new GitPanel.NewBranch()).icon(Icons.PLUS));
            }
            case Session(var i) -> {
                out.add(item("Open", new Harness.PickSession(i)));
                out.add(item("New Session", new Harness.NewSession()).shortcut("⌘N").icon(Icons.PLUS));
                out.add(MenuEntry.separator());
                out.add(item("Delete Session", new DeleteSession(i)).icon(Icons.TRASH).destructive()
                        .enabled(i < m.harness().sessions().size() && !m.harness().sessions().get(i).busy()));
            }
        }
        return out;
    }

    /** {@code target} as the menu will show it: a text menu learns whether a server serves the file. */
    private static Target opened(Pad.Model m, Target target, Pad.Env env) {
        return target instanceof Text ? new Text(m.doc().filter(d -> Code.served(d, env)).isPresent()) : target;
    }

    /** A command's menu row: its label and message, with the keys the key map binds it to, written for this platform. */
    private static MenuEntry.Item<Pad.Msg> command(Pad.Model m, String id, String label, Pad.Msg message) {
        var row = item(label, message);
        return PadCommands.keyLabel(id, m.keymap(), lotus.api.Platform.current()).map(row::shortcut).orElse(row);
    }

    /**
     * The editor's right-click menu: four groups, in the order Zed's has them. Where the language server's answer,
     * the selection or the repository is missing the items that need it stay, disabled, so the menu keeps its shape.
     */
    static List<MenuEntry<Pad.Msg>> text(Pad.Model m, boolean served) {
        var out = new ArrayList<MenuEntry<Pad.Msg>>();
        var c = m.code();
        boolean selected = m.doc().filter(d -> d.caret().selected() > 0).isPresent();
        out.add(command(m, "code.definition", "Go to Definition", new Code.Define()).enabled(served));
        out.add(command(m, "code.declaration", "Go to Declaration", new Code.Declare()).enabled(served));
        out.add(command(m, "code.type-definition", "Go to Type Definition", new Code.TypeDefine()).enabled(served));
        out.add(command(m, "code.implementation", "Go to Implementation", new Code.Implement()).enabled(served));
        out.add(command(m, "code.references", "Find References", new Code.FindReferences()).enabled(served));
        out.add(command(m, "code.incoming-calls", "Show Incoming Calls", new Code.ShowCalls(true)).enabled(served));
        out.add(command(m, "code.outgoing-calls", "Show Outgoing Calls", new Code.ShowCalls(false)).enabled(served));
        out.add(command(m, "go.symbol-in-file", "Go to Symbol in File…", new Symbols.ShowInFile()).enabled(served));
        out.add(command(m, "go.symbol-in-project", "Go to Symbol in Project…", new Symbols.ShowInProject()).enabled(served));
        out.add(command(m, "code.back", "Go Back", new Code.Back()).enabled(!c.back().isEmpty()));
        out.add(command(m, "code.forward", "Go Forward", new Code.Forward()).enabled(!c.forward().isEmpty()));
        out.add(command(m, "code.problems", "Show Problems", new Code.ShowProblems()));
        out.add(MenuEntry.separator());
        out.add(command(m, "code.rename-symbol", "Rename Symbol…", new Code.RenameSymbol()).enabled(served));
        out.add(command(m, "code.format", "Format Document", new Code.Format()).enabled(served));
        out.add(command(m, "code.format-selection", "Format Selection", new Code.FormatSelection())
                .enabled(served && selected));
        out.add(command(m, "code.quick-fix", "Quick Fix…", new Code.QuickFix()).enabled(served));
        out.add(command(m, "agent.add-selection", "Add to Agent Thread", new Harness.MentionLines()).enabled(m.doc().flatMap(Pad.Doc::path).isPresent()));
        out.add(MenuEntry.separator());
        out.add(command(m, "edit.cut", "Cut", new CloseMenu()).presses("mod-x")
                .enabled(selected));
        out.add(command(m, "edit.copy", "Copy", new CloseMenu()).presses("mod-c")
                .enabled(selected));
        out.add(command(m, "edit.copy-trimmed", "Copy and Trim", new CopyTrimmed()).enabled(selected));
        out.add(command(m, "edit.paste", "Paste", new CloseMenu()).presses("mod-v"));
        out.add(command(m, "edit.select-all", "Select All", new CloseMenu()).presses("mod-a"));
        out.add(command(m, "find.show", "Find and Replace…", new Pad.FindShow()));
        out.add(MenuEntry.separator());
        var file = m.doc().flatMap(Pad.Doc::path);
        out.add(command(m, "file.reveal", finder(), new Reveal(file.orElse(m.root())))
                .enabled(file.isPresent()));
        out.add(command(m, "file.open-terminal", "Open in Terminal", new OpenTerminal(file.map(Path::getParent).orElse(m.root()))).enabled(file.isPresent()));
        out.add(command(m, "git.permalink", "Copy Permalink to Line", new FileGit.CopyPermalink())
                .enabled(FileGit.hasRemote(m)));
        out.add(command(m, "git.file-history", "View File History", new FileGit.ShowHistory())
                .enabled(FileGit.inRepository(m)));
        out.add(command(m, "git.line-commit", "Show Commit for Line", new Blame.ShowLineCommit())
                .enabled(Blame.hasLineCommit(m)));
        out.add(command(m, "git.compare-head", "Compare with HEAD", new Blame.CompareWithHead())
                .enabled(FileGit.inRepository(m)));
        return out;
    }

    /** How many earlier sessions History lists. */
    private static final int EARLIER_SHOWN = 20;

    private static final java.time.format.DateTimeFormatter WHEN = java.time.format.DateTimeFormatter.ofPattern("d MMM HH:mm");

    /** What History says under an earlier session: when it was kept, and how many files it changed. */
    private static String earlier(lotus.agent.SessionCodec.Summary x) {
        var when = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(x.saved()),
                java.time.ZoneId.systemDefault()).format(WHEN);
        return when + (x.changes() == 0 ? "" : " · " + x.changes() + " changed");
    }

    private static MenuEntry.Item<Pad.Msg> item(String label, Pad.Msg message) {
        return MenuEntry.item(label, message);
    }

    /** The open menu as a layer over everything, if one is open. */
    static Optional<lotus.api.Node<Pad.Msg>> layer(Pad.Model m, Kit<Pad.Msg> k) {
        return m.menu().map(menu -> switch (menu.target()) {
            case Usage() -> usage(m, menu.at(), k);
            case ModePick(), ModelPick(), History() -> k.contextMenu(menu.at(), new CloseMenu(), entries(m, menu), 300);
            default -> fitted(menu.at(), entries(m, menu), k);
        });
    }

    /** {@code entries} as a context menu; one taller than the window room scrolls instead of running off it. */
    private static lotus.api.Node<Pad.Msg> fitted(Anchor at, List<MenuEntry<Pad.Msg>> entries, Kit<Pad.Msg> k) {
        float room = at.height() - 2 * k.theme().space(2);
        if (k.menuHeight(entries) <= room) {
            return k.contextMenu(at, new CloseMenu(), entries);
        }
        var scrolling = k.ui().column(k.menu(entries)).scrollY().height(room);
        return k.popover(at, Kit.MENU_WIDTH, room, scrolling, new CloseMenu());
    }

    /** How full the context window is: a bar, the numbers, and a way to start afresh. */
    private static lotus.api.Node<Pad.Msg> usage(Pad.Model m, Anchor at, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var h = m.harness();
        var used = h.session().usage();
        int window = HarnessView.contextWindow(h);
        double f = Math.clamp(used.context() / (double) window, 0, 1);
        float width = 300;
        float bar = width - 2 * t.space(4);
        var track = ui.row(ui.row().width(Math.max(2, (float) (bar * f))).height(6).radius(3)
                        .background(f > 0.8 ? t.warning() : t.foreground()))
                .width(bar).height(6).radius(3).background(t.muted());
        var panel = ui.column(
                        k.text("Context window", Type.SM).fontWeight(lotus.api.FontWeight.SEMI_BOLD).color(t.foreground()),
                        track,
                        k.text(HarnessView.tokens(used.context()) + " of " + HarnessView.tokens(window) + " tokens ("
                                + Math.round(f * 100) + "%)", Type.XS).color(t.mutedForeground()),
                        k.separator(),
                        k.text("The model reads the whole session each time: the conversation, files it read, the"
                                + " system prompt and tools. It has written " + HarnessView.tokens(used.output())
                                + " tokens so far.", Type.XS).color(t.mutedForeground()),
                        k.button("New session", new Harness.NewSession(), Kit.Variant.SECONDARY, Kit.Size.SM))
                .gap(t.space(2.5f)).width(width).padding(Insets.all(t.space(4))).radius(t.radiusLg())
                .border(1, t.border()).background(t.card()).shadow(k.shadowLg());
        return k.popover(at, width, 330, panel, new CloseMenu());
    }
}
