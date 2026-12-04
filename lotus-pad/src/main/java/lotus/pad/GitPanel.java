package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.Anchor;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.Style;
import lotus.git.Git;
import lotus.git.GitPort;
import lotus.git.Patch;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.kit.Type;

/**
 * The git panel (task 4.4): the sidebar's second page beside the folder tree. It lists the open repository's changes
 * in three groups (conflicts, staged, not staged), stages and unstages files, discards what is not staged (a file, a
 * group, from its row, its right-click menu or its diff, after a confirmation, since it cannot be undone), opens a
 * file's diff in a dialog where each hunk is staged, unstaged or discarded, commits what is staged with a message
 * (or amends the last commit), and switches or creates branches from a menu.
 *
 * <p>The model and the update are pure; git runs in commands through {@link GitPort}. The repository's status is the
 * one {@link Changes} already keeps, and every change here asks it again ({@link Changes#refresh}), so the panel,
 * the folder tints and the gutter agree.
 */
final class GitPanel {

    private GitPanel() {
    }

    /**
     * The panel's own state.
     *
     * @param shown   the sidebar shows this panel, not the folder tree
     * @param message the commit message being written
     * @param amend   the next commit rewrites the last one
     * @param busy    a commit is running: Commit waits for it
     * @param branch  the name of a new branch being typed, while its field is open
     */
    record State(boolean shown, String message, boolean amend, boolean busy, Optional<String> branch) {
        State {
            Objects.requireNonNull(message, "message");
            Objects.requireNonNull(branch, "branch");
        }

        static final State EMPTY = new State(false, "", false, false, Optional.empty());

        State shown(boolean s) {
            return new State(s, message, amend, busy, branch);
        }

        State message(String text) {
            return new State(shown, text, amend, busy, branch);
        }

        State amend(boolean a) {
            return new State(shown, message, a, busy, branch);
        }

        State busy(boolean b) {
            return new State(shown, message, amend, b, branch);
        }

        State branch(Optional<String> b) {
            return new State(shown, message, amend, busy, b);
        }
    }

    /**
     * A file's diff on one side of the index, as a dialog over everything: each hunk can be staged, unstaged or
     * discarded.
     *
     * @param path   the file, relative to the repository's top folder
     * @param staged the index against HEAD; otherwise the file on disk against the index
     * @param patch  its hunks, read when the dialog opened or after the last change to them
     * @param armed  the hunk whose Discard was pressed once and waits for the second press, or -1
     */
    record Diff(String path, boolean staged, Patch patch, int armed) implements Harness.Dialog {
        Diff {
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(patch, "patch");
        }
    }

    /** The groups of changes the panel lists, in order. Pure. */
    record Lists(List<Git.Entry> conflicts, List<Git.Entry> staged, List<Git.Entry> unstaged) {
        Lists {
            conflicts = List.copyOf(conflicts);
            staged = List.copyOf(staged);
            unstaged = List.copyOf(unstaged);
        }

        /** How many entries the panel lists: a file both staged and changed again counts twice. */
        int size() {
            return conflicts.size() + staged.size() + unstaged.size();
        }
    }

    /**
     * {@code status} as the panel groups it: conflicts, then what is staged, then what is not; an entry with both
     * sides changed is in both, and ignored files in none. Pure.
     */
    static Lists lists(Git.Status status) {
        var conflicts = new ArrayList<Git.Entry>();
        var staged = new ArrayList<Git.Entry>();
        var unstaged = new ArrayList<Git.Entry>();
        for (var e : status.entries()) {
            if (e instanceof Git.Unmerged) {
                conflicts.add(e);
            }
            if (e.staged()) {
                staged.add(e);
            }
            if (e.unstaged()) {
                unstaged.add(e);
            }
        }
        return new Lists(conflicts, staged, unstaged);
    }

    /** The letter shown beside an entry on one side: git's own, {@code U} for untracked, {@code !} for a conflict. */
    static String letter(Git.Entry e, boolean staged) {
        return switch (e) {
            case Git.Changed c -> String.valueOf((staged ? c.index() : c.worktree()).code());
            case Git.Renamed r -> String.valueOf((staged ? r.index() : r.worktree()).code());
            case Git.Untracked _ -> "U";
            case Git.Unmerged _ -> "!";
            case Git.Ignored _ -> "I";
        };
    }

    /** Whether Commit can run: a message, and something staged or a commit to amend. Pure. */
    static boolean canCommit(State s, Optional<Changes.Repo> repo) {
        if (s.busy() || repo.isEmpty()) {
            return false;
        }
        var status = repo.get().status();
        boolean anything = status.entries().stream().anyMatch(Git.Entry::staged);
        boolean unmerged = status.entries().stream().anyMatch(e -> e instanceof Git.Unmerged);
        if (unmerged) {
            return false;
        }
        return s.amend() ? !status.head().oid().isEmpty() : anything && !s.message().isBlank();
    }

    /**
     * What discarding the changes of {@code paths} that are not staged does: the tracked files go back to the index,
     * the untracked ones are deleted. Conflicts, ignored files, paths with nothing unstaged and paths the status does
     * not list are left out, so a discard never touches a staged change or a conflict. Pure.
     */
    record Discarding(List<String> tracked, List<String> untracked) {
        Discarding {
            tracked = List.copyOf(tracked);
            untracked = List.copyOf(untracked);
        }

        boolean isEmpty() {
            return tracked.isEmpty() && untracked.isEmpty();
        }

        int size() {
            return tracked.size() + untracked.size();
        }
    }

    /** What discarding {@code paths} (as {@link #pathOf} writes them) would do in {@code status}. Pure. */
    static Discarding discarding(Git.Status status, List<String> paths) {
        var wanted = new java.util.HashSet<>(paths);
        var tracked = new ArrayList<String>();
        var untracked = new ArrayList<String>();
        for (var e : status.entries()) {
            var path = pathOf(e);
            if (!wanted.contains(path)) {
                continue;
            }
            switch (e) {
                case Git.Untracked _ -> untracked.add(path);
                case Git.Changed c when c.unstaged() -> tracked.add(path);
                case Git.Renamed r when r.unstaged() -> tracked.add(path);
                default -> {
                    // a conflict, an ignored file, or nothing but a staged change
                }
            }
        }
        return new Discarding(tracked, untracked);
    }

    /** Hunk {@code i} of {@code patch} alone, as {@code git apply} takes it. Pure. */
    static Patch hunk(Patch patch, int i) {
        return new Patch(List.of(patch.hunks().get(i)), patch.binary());
    }

    // ---- messages -------------------------------------------------------------------------------

    /** Messages of the git panel. */
    sealed interface Msg extends Pad.Msg permits Show, Message, Amend, Stage, Unstage, Commit, Committed, Wrote,
            ShowBranches, BranchesRead, SwitchTo, NewBranch, BranchName, CreateBranch, CancelBranch, OpenDiff,
            DiffRead, Hunk, ArmDiscard, OpenFile, DiscardAsk, Discard, Discarded {
    }

    /** Show the git panel ({@code true}) or the folder tree in the sidebar. */
    record Show(boolean git) implements Msg {
    }

    /** The commit message was edited. */
    record Message(String text) implements Msg {
    }

    /** Turn amending the last commit on or off. */
    record Amend() implements Msg {
    }

    /** Stage these files, relative to the repository's top folder. */
    record Stage(List<String> paths) implements Msg {
        Stage {
            paths = List.copyOf(paths);
        }
    }

    /** Unstage these files. */
    record Unstage(List<String> paths) implements Msg {
        Unstage {
            paths = List.copyOf(paths);
        }
    }

    /** Commit what is staged (⌘Enter in the message). */
    record Commit() implements Msg {
    }

    /** The commit ended: its object id, or git's complaint. */
    record Committed(String message, Result<String> result) implements Msg {
    }

    /**
     * A change to the repository ended; {@code what} names it for a failure's title, and {@code reopen} is the diff
     * dialog to read again when it was made from one.
     */
    record Wrote(String what, Result<Boolean> result, Optional<Diff> reopen) implements Msg {
    }

    /** Open the branch menu at {@code at}: the branches are read first. */
    record ShowBranches(Anchor at) implements Msg {
    }

    /** The branches were read for the menu at {@code at}. */
    record BranchesRead(Anchor at, Result<List<Git.Branch>> result) implements Msg {
    }

    /** Check out {@code branch}, first making it at HEAD with {@code create}. */
    record SwitchTo(String branch, boolean create) implements Msg {
    }

    /** Open the field for a new branch's name. */
    record NewBranch() implements Msg {
    }

    /** The new branch's name was edited. */
    record BranchName(String name) implements Msg {
    }

    /** Make the branch named in the field and check it out. */
    record CreateBranch() implements Msg {
    }

    /** Close the new branch's field. */
    record CancelBranch() implements Msg {
    }

    /** Open {@code path}'s diff on one side of the index. */
    record OpenDiff(String path, boolean staged) implements Msg {
    }

    /** The diff was read. */
    record DiffRead(String path, boolean staged, Result<Patch> result) implements Msg {
    }

    /** Apply hunk {@code index} of the open diff as {@code how} says. */
    record Hunk(int index, GitPort.Apply how) implements Msg {
    }

    /** Open {@code path}, relative to the repository's top folder, in the editor (closing a dialog). */
    record OpenFile(String path) implements Msg {
    }

    /** Ask for a second press before discarding hunk {@code index}. */
    record ArmDiscard(int index) implements Msg {
    }

    /** Ask before discarding the changes of {@code paths} that are not staged. */
    record DiscardAsk(List<String> paths) implements Msg {
        DiscardAsk {
            paths = List.copyOf(paths);
        }
    }

    /** Discard the changes of {@code paths} that are not staged, as {@link #discarding} says: confirmed. */
    record Discard(List<String> paths) implements Msg {
        Discard {
            paths = List.copyOf(paths);
        }
    }

    /** A discard ended; the open files in {@code folders} are read again. */
    record Discarded(java.util.Set<Path> folders, Result<Boolean> result, Optional<Diff> reopen) implements Msg {
        Discarded {
            folders = java.util.Set.copyOf(folders);
        }
    }

    // ---- update ---------------------------------------------------------------------------------

    private static State state(Pad.Model m) {
        return m.projects().panel();
    }

    private static Pad.Model with(Pad.Model m, State s) {
        return m.projects(m.projects().panel(s));
    }

    private static Optional<Changes.Repo> repo(Pad.Model m) {
        return m.projects().changes().repo();
    }

    /** {@code m} with the status asked for again, after a change to the repository. */
    static Next<Pad.Model, Pad.Msg> reread(Pad.Model m, Pad.Env env) {
        var asked = Changes.refresh(m.projects().changes(), m.root(), env);
        return Next.of(m.projects(m.projects().changes(asked.state())), asked.cmd());
    }

    private static Next<Pad.Model, Pad.Msg> also(Next<Pad.Model, Pad.Msg> a, Cmd<Pad.Msg> more) {
        return Next.of(a.state(), a.cmd().combine(more));
    }

    private static Cmd<Pad.Msg> write(String what, Optional<Diff> reopen, Work work) {
        return Cmd.perform(() -> {
            work.run();
            return true;
        }, r -> new Wrote(what, r, reopen));
    }

    /** A change to the repository, run in a command. */
    @FunctionalInterface
    interface Work {
        void run() throws java.io.IOException;
    }

    static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
        var s = state(m);
        var git = env.git();
        var top = repo(m).map(Changes.Repo::top);
        return switch (msg) {
            case Show(var shown) -> Next.of(Outline.with(ProjectSearch.with(with(m.sidebar(true), s.shown(shown)),
                    ProjectSearch.state(m).shown(false)), Outline.state(m).shown(false))); // Files or Git, not the others
            case Message(var text) -> Next.of(with(m, s.message(text)));
            case Amend() -> Next.of(with(m, s.amend(!s.amend())));
            case Stage(var paths) when top.isPresent() && !paths.isEmpty() ->
                    Next.of(m, write("Could not stage", Optional.empty(), () -> git.stage(top.get(), paths)));
            case Unstage(var paths) when top.isPresent() && !paths.isEmpty() ->
                    Next.of(m, write("Could not unstage", Optional.empty(), () -> git.unstage(top.get(), paths)));
            case Stage _, Unstage _ -> Next.of(m);
            case Commit() -> {
                if (!canCommit(s, repo(m))) {
                    yield Next.of(m);
                }
                var text = s.message();
                boolean amend = s.amend();
                var root = top.orElseThrow();
                yield Next.of(with(m, s.busy(true)), Cmd.perform(() -> git.commit(root, text, amend),
                        r -> new Committed(text, r)));
            }
            case Committed(var text, var result) -> {
                var cleared = with(m, result.fold(oid -> s.busy(false).message("").amend(false), e -> s.busy(false)));
                var next = reread(cleared, env);
                yield result.fold(oid -> Toasts.also(next, Kit.Tone.SUCCESS, "Committed " + FileGit.shortId(oid),
                                summary(text)),
                        e -> Toasts.also(next, Kit.Tone.ERROR, "Could not commit", e));
            }
            case Wrote(var what, var result, var reopen) -> {
                var next = reread(m, env);
                if (result instanceof Result.Err<Boolean>(var why)) {
                    next = Toasts.also(next, Kit.Tone.ERROR, what, why);
                }
                if (reopen.isPresent() && top.isPresent()) {
                    var d = reopen.get();
                    var root = top.get();
                    next = also(next, readDiff(git, root, d.path(), d.staged()));
                }
                yield next;
            }
            case ShowBranches(var at) when top.isPresent() -> {
                var root = top.get();
                yield Next.of(m, Cmd.perform(() -> git.branches(root), r -> new BranchesRead(at, r)));
            }
            case ShowBranches _ -> Next.of(m);
            case BranchesRead(var at, var result) -> result.fold(
                    list -> Next.<Pad.Model, Pad.Msg>of(m.menu(Optional.of(new Menus.Menu(at, new Menus.Branches(list))))),
                    e -> Toasts.show(m, Kit.Tone.ERROR, "Could not read the branches", e));
            case SwitchTo(var branch, var create) when top.isPresent() -> {
                var root = top.get();
                yield Next.of(with(m.menu(Optional.empty()), s.branch(Optional.empty())),
                        write(create ? "Could not make the branch" : "Could not switch branches", Optional.empty(),
                                () -> git.switchTo(root, branch, create)));
            }
            case SwitchTo _ -> Next.of(m);
            case NewBranch() -> Next.of(with(m.menu(Optional.empty()).sidebar(true), s.shown(true)
                    .branch(Optional.of(""))));
            case BranchName(var name) -> Next.of(with(m, s.branch(s.branch().map(x -> name))));
            case CreateBranch() -> {
                var name = s.branch().map(String::strip).orElse("");
                if (!validBranch(name)) {
                    yield Next.of(m);
                }
                yield update(m, new SwitchTo(name, true), env);
            }
            case CancelBranch() -> Next.of(with(m, s.branch(Optional.empty())));
            case OpenDiff(var path, var staged) when top.isPresent() ->
                    Next.of(m, readDiff(git, top.get(), path, staged));
            case OpenDiff _ -> Next.of(m);
            case OpenFile(var path) when top.isPresent() -> {
                var file = top.get().resolve(path).normalize();
                var closed = m.harness(m.harness().dialog(Optional.empty()).view(Harness.View.EDITOR));
                yield Pad.update(closed, new Pad.Open(file), env);
            }
            case OpenFile _ -> Next.of(m);
            case DiffRead(var path, var staged, var result) -> {
                var open = m.harness().dialog();
                boolean reading = open.isEmpty() || open.get() instanceof Diff d && d.path().equals(path);
                if (!reading) {
                    yield Next.of(m); // another dialog opened meanwhile
                }
                yield result.fold(patch -> {
                    if (patch.hunks().isEmpty() && open.isPresent()) { // nothing left on this side
                        return Next.<Pad.Model, Pad.Msg>of(m.harness(m.harness().dialog(Optional.empty())));
                    }
                    return Next.<Pad.Model, Pad.Msg>of(m.harness(m.harness().dialog(Optional.of(
                            new Diff(path, staged, patch, -1)))));
                }, e -> Toasts.show(m, Kit.Tone.ERROR, "Could not read the diff", e));
            }
            case DiscardAsk(var paths) -> {
                var closed = m.menu(Optional.empty());
                var plan = repo(m).map(r -> discarding(r.status(), paths));
                if (plan.isEmpty() || plan.get().isEmpty()) {
                    yield Next.of(closed);
                }
                yield Toasts.show(closed, Kit.Tone.WARNING, askTitle(plan.get()), askDetail(plan.get()),
                        Optional.of(new Toasts.Action("Discard", new Discard(paths))));
            }
            case Discard(var paths) when top.isPresent() -> {
                var plan = discarding(repo(m).orElseThrow().status(), paths);
                if (plan.isEmpty()) {
                    yield Next.of(m);
                }
                var root = top.get();
                var deleted = plan.untracked().stream().map(p -> root.resolve(p).normalize()).toList();
                // tabs of the files deleted close, unless they hold unsaved text
                var after = Menus.closeWhere(m, i -> m.docs().get(i).path()
                        .filter(f -> deleted.stream().anyMatch(f::startsWith)).isPresent());
                var folders = new java.util.HashSet<Path>();
                for (var p : plan.tracked()) {
                    folders.add(root.resolve(p).normalize().getParent());
                }
                for (var p : deleted) {
                    folders.add(p.getParent());
                }
                var reopen = m.harness().dialog().filter(d -> d instanceof Diff x && !x.staged()
                        && paths.contains(x.path())).map(d -> (Diff) d);
                yield Next.of(after, Cmd.perform(() -> {
                    git.discard(root, plan.tracked(), plan.untracked());
                    return true;
                }, r -> new Discarded(folders, r, reopen)));
            }
            case Discard _ -> Next.of(m);
            case Discarded(var folders, var result, var reopen) -> {
                var next = update(m, new Wrote("Could not discard the changes", result, reopen), env);
                var reread = Pad.update(next.state(), new Pad.Changed(folders), env); // open files show the disk again
                yield Next.of(reread.state(), next.cmd().combine(reread.cmd()));
            }
            case ArmDiscard(var index) -> m.harness().dialog().filter(d -> d instanceof Diff)
                    .map(d -> Next.<Pad.Model, Pad.Msg>of(m.harness(m.harness().dialog(Optional.of(
                            new Diff(((Diff) d).path(), ((Diff) d).staged(), ((Diff) d).patch(), index))))))
                    .orElse(Next.of(m));
            case Hunk(var index, var how) -> {
                if (!(m.harness().dialog().orElse(null) instanceof Diff d) || top.isEmpty()
                        || index < 0 || index >= d.patch().hunks().size()) {
                    yield Next.of(m);
                }
                if (how == GitPort.Apply.DISCARD && d.armed() != index) {
                    yield Next.of(m); // a discard takes two presses
                }
                var root = top.get();
                var one = hunk(d.patch(), index);
                var what = switch (how) {
                    case STAGE -> "Could not stage the hunk";
                    case UNSTAGE -> "Could not unstage the hunk";
                    case DISCARD -> "Could not discard the hunk";
                };
                var shown = new Diff(d.path(), d.staged(), d.patch(), -1);
                yield Next.of(m.harness(m.harness().dialog(Optional.of(shown))),
                        write(what, Optional.of(shown), () -> git.apply(root, d.path(), one, how)));
            }
        };
    }

    private static Cmd<Pad.Msg> readDiff(GitPort git, Path root, String path, boolean staged) {
        return Cmd.perform(() -> git.diff(root, staged ? Git.Compare.STAGED : Git.Compare.UNSTAGED, path, 3),
                r -> new DiffRead(path, staged, r));
    }

    /** The confirmation's title: what is about to be lost. */
    static String askTitle(Discarding plan) {
        if (plan.size() == 1) {
            var path = plan.tracked().isEmpty() ? plan.untracked().getFirst() : plan.tracked().getFirst();
            var name = path.substring(path.lastIndexOf('/') + 1);
            return plan.tracked().isEmpty() ? "Delete " + name + "?" : "Discard changes to " + name + "?";
        }
        return "Discard changes to " + plan.size() + " files?";
    }

    /** The confirmation's text: what happens, and that it cannot be undone. */
    static String askDetail(Discarding plan) {
        if (plan.tracked().isEmpty()) {
            return (plan.size() == 1 ? "It is untracked, so it is" : "They are untracked, so they are")
                    + " deleted for good.";
        }
        var untracked = plan.untracked().size();
        return "Changes that are not staged are lost for good"
                + (untracked == 0 ? "" : untracked == 1 ? "; 1 untracked file is deleted" : "; " + untracked
                + " untracked files are deleted") + ". Staged changes stay.";
    }

    /** The first line of a commit message. */
    static String summary(String message) {
        var t = message.strip();
        int nl = t.indexOf('\n');
        return nl < 0 ? t : t.substring(0, nl);
    }

    /** Whether {@code name} can be a new branch's name: what git's own check would refuse most often, refused here. */
    static boolean validBranch(String name) {
        if (name.isBlank() || name.startsWith("-") || name.startsWith("/") || name.endsWith("/") || name.endsWith(".")
                || name.endsWith(".lock") || name.contains("..") || name.contains("//") || name.contains("@{")
                || name.equals("@") || name.equals("HEAD")) {
            return false;
        }
        return name.chars().noneMatch(c -> c <= 0x20 || c == 0x7f || "~^:?*[\\".indexOf(c) >= 0);
    }

    // ---- view -----------------------------------------------------------------------------------

    /** The header's two pages: the folder tree and git, with how many changes git lists. */
    static Node<Pad.Msg> switcher(Pad.Model m, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        boolean git = state(m).shown();
        boolean search = ProjectSearch.state(m).shown();
        boolean outline = Outline.state(m).shown();
        var count = repo(m).map(r -> lists(r.status()).size()).orElse(0);
        var files = k.segment("Files", !git && !search && !outline, new Show(false), Kit.Size.XS);
        // a no-break space: the label stays on one line when the folder's name takes the room
        var changes = k.segment(count == 0 ? "Git" : "Git\u00a0" + count, git, new Show(true), Kit.Size.XS);
        var find = k.segment("Search", search, new ProjectSearch.Show(), Kit.Size.XS);
        var symbols = k.segment("Outline", outline, new Outline.Show(), Kit.Size.XS);
        return ui.row(files, changes, find, symbols).gap(t.space(0.5f)).align(Align.CENTER);
    }

    /** The panel: the branch, the message and Commit, then the groups of changes. */
    static Node<Pad.Msg> view(Pad.Model m, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var s = state(m);
        var repo = repo(m);
        if (repo.isEmpty()) {
            var why = m.projects().changes().run() == Changes.Run.IDLE ? "This folder is not in a git repository."
                    : "Reading git…";
            return ui.column(k.text(why, Type.SM).color(t.mutedForeground())).padding(Insets.all(t.space(4))).grow(1);
        }
        var status = repo.get().status();
        var head = status.head();
        var name = head.branch().isEmpty() ? "detached at " + FileGit.shortId(head.oid()) : head.branch();
        var sync = head.upstream().isEmpty() ? "" : (head.ahead() > 0 ? "↑" + head.ahead() + " " : "")
                + (head.behind() > 0 ? "↓" + head.behind() : "");
        var branch = k.item(Kit.Size.SM, false, List.of(k.icon(Icons.GIT_BRANCH, 14).color(t.mutedForeground()),
                        k.text(name, Type.SM).color(t.foreground()).maxLines(1).grow(1),
                        k.text(sync.strip(), Type.XS).color(t.mutedForeground()),
                        k.icon(Icons.CHEVRON_DOWN, 12).color(t.mutedForeground())))
                .onPressAt(ShowBranches::new).grow(1);
        var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
        parts.add(ui.row(branch).key("branch"));
        s.branch().ifPresent(draft -> parts.add(ui.row(
                        k.input(draft, "New branch name", BranchName::new, true, Kit.Size.SM)
                                .onKey("enter", new CreateBranch()).onKey("escape", new CancelBranch()).grow(1),
                        k.button("Create", new CreateBranch(), validBranch(draft.strip()) ? Kit.Variant.PRIMARY
                                : Kit.Variant.SECONDARY, Kit.Size.SM))
                .gap(t.space(1)).align(Align.CENTER).key("new-branch")));
        parts.add(message(m, s, k).key("message"));
        var lists = lists(status);
        var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
        if (!lists.conflicts().isEmpty()) {
            rows.add(group(k, "Merge conflicts", lists.conflicts(), false, true).key("conflicts"));
        }
        if (!lists.staged().isEmpty()) {
            rows.add(group(k, "Staged changes", lists.staged(), true, false).key("staged"));
        }
        if (!lists.unstaged().isEmpty()) {
            rows.add(group(k, "Changes", lists.unstaged(), false, false).key("unstaged"));
        }
        if (rows.isEmpty()) {
            rows.add(k.text("Nothing to commit: the working tree matches " + (head.oid().isEmpty() ? "the empty repository"
                    : "HEAD") + ".", Type.SM).color(t.mutedForeground()).key("clean"));
        }
        var top = ui.column(parts).gap(t.space(2)).padding(Insets.symmetric(t.space(2), t.space(3)));
        var list = ui.column(rows).gap(t.space(3)).padding(Insets.of(t.space(1), t.space(3), t.space(4), t.space(3)))
                .grow(1).scrollY();
        return ui.column(top, list).grow(1);
    }

    private static Node<Pad.Msg> message(Pad.Model m, State s, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        float size = t.size(Type.SM);
        int lines = Math.clamp(s.message().split("\n", -1).length, 2, 8);
        // autofocus: the message takes the keys when the panel opens, as in VS Code, and a field that opens later
        // (a new branch's name) takes them from it
        var editor = ui.editor(s.message(), Message::new).lineNumbers(false).autofocus(true)
                .style(Style.empty().fontSize(size).lineHeight(1.5f).color(t.foreground())
                        .height(lines * size * 1.5f + 2))
                .captures(java.util.Map.of("mod-enter", new Commit())).key("commit-message");
        var hint = !s.message().isEmpty() ? "" : s.amend() ? "Message (empty keeps the last commit's)" : "Message (⌘↩ to commit)";
        Node<Pad.Msg> field = ui.stack(ui.column(k.text(hint, Type.SM).color(t.mutedForeground()).maxLines(1)), editor);
        var box = ui.column(field).padding(Insets.symmetric(t.space(1.5f), t.space(2))).radius(t.radiusMd())
                .border(1, t.fieldBorder()).background(t.fieldBackground());
        boolean ready = canCommit(s, repo(m));
        var label = s.busy() ? "Committing…" : s.amend() ? "Amend" : "Commit";
        var commit = k.button(label, new Commit(), ready ? Kit.Variant.PRIMARY : Kit.Variant.SECONDARY, Kit.Size.SM)
                .grow(1);
        var amend = ui.row(k.toggle(s.amend(), new Amend()), k.text("Amend", Type.XS).color(t.mutedForeground()))
                .gap(t.space(1)).align(Align.CENTER).onPress(new Amend());
        return ui.column(box, ui.row(commit, amend).gap(t.space(2)).align(Align.CENTER)).gap(t.space(1.5f));
    }

    /** A group's title with its count and a button for all of it, then one row per file. */
    private static Node<Pad.Msg> group(Kit<Pad.Msg> k, String title, List<Git.Entry> entries, boolean staged,
                                       boolean conflicts) {
        var ui = k.ui();
        var t = k.theme();
        var paths = entries.stream().map(GitPanel::pathOf).toList();
        Pad.Msg all = staged ? new Unstage(paths) : new Stage(paths);
        Node<Pad.Msg> discardAll = staged || conflicts ? ui.row()
                : k.iconButton(Icons.UNDO, new DiscardAsk(paths), Kit.Size.XS);
        var head = ui.row(k.text(title.toUpperCase(java.util.Locale.ROOT), Type.XS).fontWeight(FontWeight.SEMI_BOLD)
                        .color(t.mutedForeground()).grow(1),
                k.badge(String.valueOf(entries.size()), Kit.Variant.SECONDARY), discardAll,
                k.iconButton(staged ? Icons.MINUS : Icons.PLUS, all, Kit.Size.XS))
                .gap(t.space(1)).align(Align.CENTER).height(t.space(7));
        var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (var e : entries) {
            rows.add(row(k, e, staged, conflicts).key(e.path()));
        }
        return ui.column(head, ui.column(rows));
    }

    /**
     * A file's row: its icon, name and folder, its status letter, Discard (for a change not staged) and the button
     * that moves it across; a right click opens its menu.
     */
    private static Node.Box<Pad.Msg> row(Kit<Pad.Msg> k, Git.Entry e, boolean staged, boolean conflict) {
        var ui = k.ui();
        var t = k.theme();
        var path = pathOf(e);
        int slash = path.lastIndexOf('/');
        var name = slash < 0 ? path : path.substring(slash + 1);
        var folder = slash < 0 ? "" : path.substring(0, slash);
        var tint = Changes.color(Git.Tint.of(e), t);
        Pad.Msg open = e instanceof Git.Untracked || conflict ? new OpenFile(path) : new OpenDiff(path, staged);
        var button = k.iconButton(staged ? Icons.MINUS : Icons.PLUS,
                staged ? new Unstage(List.of(path)) : new Stage(List.of(path)), Kit.Size.XS);
        Node<Pad.Msg> discard = staged || conflict ? ui.row()
                : k.iconButton(Icons.UNDO, new DiscardAsk(List.of(path)), Kit.Size.XS);
        var target = new Menus.GitFile(path, staged, e instanceof Git.Untracked, conflict);
        return k.item(Kit.Size.SM, false, List.of(PadView.fileGlyph(k, name, PadView.GLYPH),
                        // the folder gives its room up first, then a long name ends in an ellipsis: the buttons stay
                        k.text(name, Type.SM).color(t.foreground()).maxLines(1),
                        k.text(folder, Type.XS).color(t.mutedForeground()).maxLines(1).keepEnd().grow(1).giveUp(1),
                        k.text(letter(e, staged), Type.XS).fontFamily(t.fonts().mono()).color(tint).width(10),
                        discard, button))
                .onPress(open).onContextMenu(a -> new Menus.ShowMenu(target, a));
    }

    /** The path an entry's actions name: a renamed file's new name, an untracked folder without its slash. */
    static String pathOf(Git.Entry e) {
        var p = e.path();
        return p.endsWith("/") ? p.substring(0, p.length() - 1) : p;
    }

    /** The diff dialog: the file's hunks on one side of the index, each with its actions. */
    static Node<Pad.Msg> dialog(Pad.Model m, Diff d, Kit<Pad.Msg> k, Theme theme) {
        var ui = k.ui();
        var t = k.theme();
        var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
        int added = 0;
        int removed = 0;
        int key = 0;
        for (int i = 0; i < d.patch().hunks().size(); i++) {
            var h = d.patch().hunks().get(i);
            var title = k.text("@@ −" + h.oldStart() + " +" + h.newStart() + " @@", Type.XS)
                    .fontFamily(t.fonts().mono()).color(t.info());
            Node<Pad.Msg> buttons;
            if (d.staged()) {
                buttons = k.button("Unstage", new Hunk(i, GitPort.Apply.UNSTAGE), Kit.Variant.SECONDARY, Kit.Size.XS);
            } else {
                buttons = ui.row(d.armed() == i
                                ? k.button("Discard for good", new Hunk(i, GitPort.Apply.DISCARD), Kit.Variant.DESTRUCTIVE,
                                Kit.Size.XS)
                                : k.button("Discard", new ArmDiscard(i), Kit.Variant.GHOST, Kit.Size.XS),
                        k.button("Stage", new Hunk(i, GitPort.Apply.STAGE), Kit.Variant.SECONDARY, Kit.Size.XS))
                        .gap(t.space(1));
            }
            rows.add(ui.row(title, ui.spacer(), buttons).gap(t.space(1)).align(Align.CENTER)
                    .padding(Insets.symmetric(t.space(1), t.space(3))).background(t.info().withAlpha(0.08))
                    .key("h" + key++));
            int oldLine = h.oldStart();
            int newLine = h.newStart();
            for (var line : h.lines()) {
                var kind = switch (line.kind()) {
                    case SAME -> lotus.agent.Diff.Kind.SAME;
                    case ADDED -> lotus.agent.Diff.Kind.ADDED;
                    case REMOVED -> lotus.agent.Diff.Kind.REMOVED;
                };
                var shown = new lotus.agent.Diff.Line(kind, kind == lotus.agent.Diff.Kind.ADDED ? 0 : oldLine,
                        kind == lotus.agent.Diff.Kind.REMOVED ? 0 : newLine, line.text());
                if (kind != lotus.agent.Diff.Kind.ADDED) {
                    oldLine++;
                }
                if (kind != lotus.agent.Diff.Kind.REMOVED) {
                    newLine++;
                }
                added += kind == lotus.agent.Diff.Kind.ADDED ? 1 : 0;
                removed += kind == lotus.agent.Diff.Kind.REMOVED ? 1 : 0;
                rows.add(HarnessView.diffLine(shown, k).key("l" + key++));
            }
        }
        Node<Pad.Msg> body = d.patch().binary() ? ui.column(k.muted("A binary file: git shows no lines."))
                .padding(Insets.all(t.space(6)))
                : ui.column(rows).grow(1).scrollY().key("git-diff-" + d.path() + "-" + d.staged());
        var name = d.path().contains("/") ? d.path().substring(d.path().lastIndexOf('/') + 1) : d.path();
        Node<Pad.Msg> whole = d.staged()
                ? k.button("Unstage File", new Unstage(List.of(d.path())), Kit.Variant.SECONDARY, Kit.Size.SM)
                : ui.row(k.button("Discard File…", new DiscardAsk(List.of(d.path())), Kit.Variant.GHOST, Kit.Size.SM),
                        k.button("Stage File", new Stage(List.of(d.path())), Kit.Variant.SECONDARY, Kit.Size.SM))
                        .gap(t.space(1));
        var header = ui.row(PadView.fileGlyph(k, name, PadView.GLYPH),
                        k.text(d.path(), Type.SM).fontWeight(FontWeight.MEDIUM).color(t.foreground()).maxLines(1).grow(1),
                        k.badge(d.staged() ? "Staged" : "Not staged", Kit.Variant.SECONDARY),
                        k.text("+" + added, Type.SM).color(t.success()), k.text("−" + removed, Type.SM).color(t.destructive()),
                        whole,
                        k.button("Open in Editor", new OpenFile(d.path()), Kit.Variant.GHOST, Kit.Size.SM),
                        k.iconButton(Icons.X, new Harness.CloseDialog(), Kit.Size.SM))
                .gap(t.space(2)).align(Align.CENTER).height(t.space(12)).padding(Insets.symmetric(0, t.space(4)));
        var panel = ui.column(header, k.separator(), body).width(980).height(640).radius(t.radiusLg())
                .border(1, t.border()).background(t.background()).shadow(k.shadowLg()).clip()
                .onKey("escape", new Harness.CloseDialog());
        var scrim = ui.row().background(Color.rgba(0, 0, 0, theme.darkMode() ? 150 : 90))
                .onPress(new Harness.CloseDialog());
        return k.modal(scrim, panel);
    }
}
