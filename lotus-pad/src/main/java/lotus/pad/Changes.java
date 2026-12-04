package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.Diff;
import lotus.api.Cmd;
import lotus.api.GutterMark;
import lotus.api.Next;
import lotus.api.Result;
import lotus.git.Git;
import lotus.git.GitPort;
import lotus.git.Gutter;
import lotus.git.Patch;
import lotus.kit.Theme;

/**
 * What git says about the open folder and the open files, for the editor to show: diff bars in the gutter (a file's
 * text against its version in HEAD) and tints in the folder panel (the working tree's status). Pure; git runs in
 * commands through {@link GitPort} ({@link Pad.Env#git}), whose answers come back as {@link Msg}s.
 *
 * <p><b>Status.</b> One {@code git status} for the repository the open folder is in, never one per file. At most one
 * runs at a time ({@link Run}): a request that comes while it runs only marks that another run is due, and a burst
 * of file events costs one more run after the first, not one each. A run is asked for at launch, when the folder
 * changes, when the watcher reports a change (the watcher also follows the repository's {@code .git} folder, so a
 * commit, a checkout or staging counts, see {@link Repo#watch}) and after a save. When git fails, the last answer
 * stays and nothing is said.
 *
 * <p><b>Bars.</b> A file's base text is read once ({@code git show HEAD:path}), again when HEAD moves, never on
 * a key press. Typing moves the marks at once ({@link Gutter#follow}); when typing pauses a command diffs the base
 * with the buffer in this process ({@link Diff}) and the marks become exact. A file that is not in HEAD (new,
 * untracked) shows every line as added, as the status says it is new, and nothing when it is ignored or the
 * repository has no commit yet. A file outside any repository, a binary or oversized file, or one git failed
 * on shows nothing.
 *
 * <p><b>Settings.</b> With git turned off ({@link GitAiSettings#DISABLE_GIT}) nothing is known and git is not asked.
 * A fetch can run by itself every so often ({@link GitAiSettings#AUTO_FETCH}): one timer at a time, counted
 * ({@link AutoFetch}), so a timer left from before a change of the settings stops at its next tick; a fetch that
 * fails says nothing, and one that ends reads the status again.
 */
final class Changes {

    private Changes() {
    }

    /** Texts longer than this get no bars: the line diff is not worth its time. */
    static final int MAX_CHARS = 2_000_000;

    /** How long typing pauses before the marks are made exact by a diff. */
    static final Duration SETTLE = Duration.ofMillis(300);

    // ---- values ---------------------------------------------------------------------------------

    /**
     * What one {@code git status} found, with how to reach it from the folder panel's paths.
     *
     * @param top    the repository's top folder in the spelling of the folder that is open (git prints real paths)
     * @param status git's answer, ignored files included
     * @param tints  the colour of each changed path and of each folder with something changed inside, keyed by the
     *               path relative to {@code top} with {@code /}; ignored files are left out, so an ignored file
     *               does not tint the folder it is in
     * @param direct the tint of each path git itself named (a file, or an untracked or ignored folder as one entry)
     * @param watch  the repository's git folders to follow: where HEAD, the index and the branch's ref are written
     * @param origin the remote permalinks point at ({@code origin}, else the first), when the repository has one
     */
    record Repo(Path top, Git.Status status, Map<String, Git.Tint> tints, Map<String, Git.Tint> direct,
                List<Path> watch, Optional<Git.Remote> origin) {
        Repo {
            Objects.requireNonNull(top, "top");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(origin, "origin");
            tints = Map.copyOf(tints);
            direct = Map.copyOf(direct);
            watch = List.copyOf(watch);
        }

        static Repo of(Path top, Git.Status status, List<Path> watch, Optional<Git.Remote> origin) {
            var direct = new HashMap<String, Git.Tint>();
            for (var e : status.entries()) {
                var path = e.path().endsWith("/") ? e.path().substring(0, e.path().length() - 1) : e.path();
                direct.merge(path, Git.Tint.of(e), Git.Tint::combine);
            }
            var changed = status.entries().stream().filter(e -> !(e instanceof Git.Ignored)).toList();
            return new Repo(top, status, Git.tints(new Git.Status(status.head(), changed)), direct, watch, origin);
        }

        /** {@code file} as git names it, relative to the top folder; nothing when it is outside the repository. */
        Optional<String> relative(Path file) {
            var path = file.toAbsolutePath().normalize();
            if (!path.startsWith(top)) {
                return Optional.empty();
            }
            return Optional.of(top.relativize(path).toString().replace('\\', '/'));
        }

        /**
         * A file's own tint: the one git gave it, else that of the untracked or ignored folder it is in, else
         * {@link Git.Tint#CLEAN}.
         */
        Git.Tint tintOfFile(String relative) {
            for (var p = relative; ; p = p.substring(0, p.lastIndexOf('/'))) {
                var tint = direct.get(p);
                if (tint != null) {
                    return tint;
                }
                if (p.indexOf('/') < 0) {
                    return Git.Tint.CLEAN;
                }
            }
        }

        /** A folder's tint: the most urgent below it, or that of the untracked or ignored folder it is in. */
        Git.Tint tintOfFolder(String relative) {
            return Git.Tint.combine(tints.getOrDefault(relative, Git.Tint.CLEAN), tintOfFile(relative));
        }

        /** The commit HEAD is at, or {@code ""} before the first commit. */
        String head() {
            return status.head().oid();
        }
    }

    /**
     * The fetch that runs by itself: the timer {@code chain} (0 for none; each new timer counts on, so an old one's
     * tick is told from the live one's), and what it runs for ({@code key}: the repository and the interval).
     */
    record AutoFetch(int chain, String key) {
        static final AutoFetch NONE = new AutoFetch(0, "");

        AutoFetch {
            Objects.requireNonNull(key, "key");
        }

        /** No timer, keeping the count. */
        AutoFetch stopped() {
            return new AutoFetch(chain, "");
        }
    }

    /** Whether a status is being read, and whether another is wanted when it ends. */
    enum Run {
        IDLE, RUNNING,
        /** One is running and something changed since it began: one more follows. */
        AGAIN
    }

    /** What is known of one open file's diff against HEAD. */
    sealed interface File permits Asked, Based, New, Skipped {
    }

    /** Its base text was asked for. */
    record Asked() implements File {
    }

    /**
     * Its text in HEAD, and where the buffer differs. The marks follow each edit and are exact again after a pause.
     */
    record Based(lotus.api.Rope base, List<Gutter.Mark> marks) implements File {
        public Based {
            Objects.requireNonNull(base, "base");
            marks = List.copyOf(marks);
        }
    }

    /** HEAD has no such file: it is new to git. Whether to mark it depends on the status. */
    record New() implements File {
    }

    /** No bars: no repository, git failed, or a file that is binary or too large. */
    record Skipped() implements File {
    }

    /**
     * Git's view of what is open.
     *
     * @param repo  the last status read of the open folder, once there is one (a plain folder never has one)
     * @param run   the status machine
     * @param files the open files with a path, by path
     * @param blame the commit of each line of the files whose blame was asked for ({@link Blame}), by path
     * @param open  the changes shown inline ({@link Hunks}), by path: each by the first base line of its mark
     * @param fetch the fetch that runs by itself ({@link GitAiSettings#AUTO_FETCH}), if one does
     * @param pause where the caret rests, or rested, for the blame's delay ({@link GitAiSettings#BLAME_DELAY})
     */
    record State(Optional<Repo> repo, Run run, Map<Path, File> files, Map<Path, Blame.Entry> blame,
                 Map<Path, java.util.Set<Integer>> open, AutoFetch fetch, Optional<Blame.Pause> pause) {
        State {
            Objects.requireNonNull(repo, "repo");
            Objects.requireNonNull(run, "run");
            files = Map.copyOf(files);
            blame = Map.copyOf(blame);
            open = Hunks.carry(open, files);
            Objects.requireNonNull(fetch, "fetch");
            Objects.requireNonNull(pause, "pause");
        }

        State(Optional<Repo> repo, Run run, Map<Path, File> files) {
            this(repo, run, files, Map.of(), Map.of(), AutoFetch.NONE, Optional.empty());
        }

        static final State EMPTY = new State(Optional.empty(), Run.IDLE, Map.of());

        State repo(Optional<Repo> r) {
            return new State(r, run, files, blame, open, fetch, pause);
        }

        State run(Run r) {
            return new State(repo, r, files, blame, open, fetch, pause);
        }

        State files(Map<Path, File> f) {
            return new State(repo, run, f, blame, open, fetch, pause);
        }

        State blame(Map<Path, Blame.Entry> b) {
            return new State(repo, run, files, b, open, fetch, pause);
        }

        State open(Map<Path, java.util.Set<Integer>> o) {
            return new State(repo, run, files, blame, o, fetch, pause);
        }

        State fetch(AutoFetch f) {
            return new State(repo, run, files, blame, open, f, pause);
        }

        State pause(Optional<Blame.Pause> p) {
            return new State(repo, run, files, blame, open, fetch, p);
        }

        /** The git folders to follow beside the folders the panel shows. */
        List<Path> watch() {
            return repo.map(Repo::watch).orElse(List.of());
        }
    }

    // ---- messages -------------------------------------------------------------------------------

    /** Messages of the git commands. */
    sealed interface Msg extends Pad.Msg permits StatusRead, Fetched, Settled, Compared, FetchDue, AutoFetched {
    }

    /** {@code git status} of {@code folder} ended: the repository it is in, or nothing outside one. */
    record StatusRead(Path folder, Result<Optional<Repo>> result) implements Msg {
    }

    /** What git said of {@code file}'s base, asked when its text was {@code text}. */
    record Fetched(Path file, lotus.api.Rope text, Result<Answer> answer) implements Msg {
    }

    /** What {@link #fetch} found. */
    sealed interface Answer permits Found, Absent, Unfit {
    }

    /** The base text, and the marks of the text it was asked with. */
    record Found(lotus.api.Rope base, List<Gutter.Mark> marks) implements Answer {
    }

    /** Not in HEAD. */
    record Absent() implements Answer {
    }

    /** Outside any repository, binary or too large. */
    record Unfit() implements Answer {
    }

    /** Typing paused on {@code text} of {@code file}: time to make its marks exact. */
    record Settled(Path file, lotus.api.Rope text) implements Msg {
    }

    /** Time for timer {@code chain}'s fetch. */
    record FetchDue(int chain) implements Msg {
    }

    /** Timer {@code chain}'s fetch ended. */
    record AutoFetched(int chain, Result<Boolean> result) implements Msg {
    }

    /** The exact marks of {@code text}. */
    record Compared(Path file, lotus.api.Rope text, List<Gutter.Mark> marks) implements Msg {
    }

    // ---- start ----------------------------------------------------------------------------------

    /** {@code m} with the first status asked for, at launch. */
    static Next<Pad.Model, Pad.Msg> started(Pad.Model m, Pad.Env env) {
        if (off(m, env)) {
            return Next.of(m);
        }
        var s = m.projects().changes();
        var asked = refresh(s, m.root(), env);
        return Next.of(m.projects(m.projects().changes(asked.state())), asked.cmd());
    }

    /** Whether git is off: there is none, or the settings turn it off ({@link GitAiSettings#DISABLE_GIT}). */
    static boolean off(Pad.Model m, Pad.Env env) {
        return env.git() == GitPort.NONE || m.prefs().options().bool(GitAiSettings.DISABLE_GIT);
    }

    /**
     * What the fetch that runs by itself is for in {@code m}: the repository's top and the interval, when the
     * settings ask for it and the repository has a remote; {@code ""} when none should run.
     */
    static String fetchKey(Pad.Model m) {
        var o = m.prefs().options();
        return m.projects().changes().repo().filter(r -> r.origin().isPresent() && o.bool(GitAiSettings.AUTO_FETCH))
                .map(r -> r.top() + "|" + o.integer(GitAiSettings.FETCH_EVERY)).orElse("");
    }

    /** {@code next} with the fetch timer following the settings and the repository: started, stopped, or kept. */
    private static Next<Pad.Model, Pad.Msg> fetching(Next<Pad.Model, Pad.Msg> next) {
        var m = next.state();
        var s = m.projects().changes();
        var key = fetchKey(m);
        if (key.equals(s.fetch().key())) {
            return next;
        }
        if (key.isEmpty()) {
            return Next.of(m.projects(m.projects().changes(s.fetch(s.fetch().stopped()))), next.cmd());
        }
        var timer = new AutoFetch(s.fetch().chain() + 1, key);
        return Next.of(m.projects(m.projects().changes(s.fetch(timer))), next.cmd().combine(tick(m, timer)));
    }

    private static Cmd<Pad.Msg> tick(Pad.Model m, AutoFetch timer) {
        return Cmd.after(Duration.ofSeconds(m.prefs().options().integer(GitAiSettings.FETCH_EVERY)),
                new FetchDue(timer.chain()));
    }

    // ---- the status machine ---------------------------------------------------------------------

    /** The machine's answer to "a status is wanted": run one now, or note that another is due. */
    static Next<State, Pad.Msg> refresh(State s, Path folder, Pad.Env env) {
        return switch (s.run()) {
            case IDLE -> Next.of(s.run(Run.RUNNING), readStatus(folder, env.git()));
            case RUNNING, AGAIN -> Next.of(s.run(Run.AGAIN));
        };
    }

    /** The machine's answer to "the status read ended". */
    private static Next<State, Pad.Msg> ended(State s, Path folder, Pad.Env env) {
        return switch (s.run()) {
            case AGAIN -> Next.of(s.run(Run.RUNNING), readStatus(folder, env.git()));
            case IDLE, RUNNING -> Next.of(s.run(Run.IDLE));
        };
    }

    private static Cmd<Pad.Msg> readStatus(Path folder, GitPort git) {
        return Cmd.perform(() -> read(git, folder), r -> new StatusRead(folder, r));
    }

    /**
     * The repository {@code folder} is in and its status, or nothing when it is in none (or there is no git). Reads
     * git: run it in a command.
     */
    static Optional<Repo> read(GitPort git, Path folder) throws IOException {
        var root = git.root(folder);
        if (root.isEmpty()) {
            return Optional.empty();
        }
        var status = git.status(root.get(), true);
        var origin = remote(git, root.get());
        var realRoot = root.get().toRealPath();
        var inside = realRoot.relativize(folder.toRealPath());
        var top = folder.toAbsolutePath().normalize();
        for (int i = inside.toString().isEmpty() ? 0 : inside.getNameCount(); i > 0 && top.getParent() != null; i--) {
            top = top.getParent();
        }
        return Optional.of(Repo.of(top, status, gitFolders(realRoot), origin));
    }

    /** The remote permalinks point at; none when there is none or git cannot say (that never fails the status). */
    private static Optional<Git.Remote> remote(GitPort git, Path root) {
        try {
            return Git.origin(git.remotes(root));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /** Where git writes HEAD, the index and the current branch's ref: {@code .git}, or what a linked worktree's points at. */
    static List<Path> gitFolders(Path top) throws IOException {
        var dot = top.resolve(".git");
        Path dir = dot;
        if (Files.isRegularFile(dot)) {
            var pointer = Files.readString(dot).strip();
            if (!pointer.startsWith("gitdir:")) {
                return List.of();
            }
            dir = top.resolve(pointer.substring("gitdir:".length()).strip()).normalize();
        }
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        var out = new ArrayList<Path>();
        out.add(dir);
        var heads = dir.resolve("refs").resolve("heads");
        if (Files.isDirectory(heads)) {
            out.add(heads);
        }
        return out;
    }

    // ---- following the model --------------------------------------------------------------------

    /**
     * {@code next}, the result of {@code msg} on {@code before}, with git's part done: bars follow the edits the
     * message made, files that lack a base ask for one, and the status is read again when the message says
     * something on disk changed. Does nothing without a git port.
     */
    static Next<Pad.Model, Pad.Msg> follow(Pad.Model before, Pad.Msg msg, Next<Pad.Model, Pad.Msg> next, Pad.Env env) {
        if (env.git() == GitPort.NONE) {
            return next;
        }
        var m = next.state();
        var was = m.projects().changes();
        if (off(m, env)) {
            var none = State.EMPTY.fetch(was.fetch().stopped());
            return was.equals(none) ? next : Next.of(m.projects(m.projects().changes(none)), next.cmd());
        }
        return fetching(files(before, msg, next, env));
    }

    private static Next<Pad.Model, Pad.Msg> files(Pad.Model before, Pad.Msg msg, Next<Pad.Model, Pad.Msg> next,
                                                  Pad.Env env) {
        var m = next.state();
        Cmd<Pad.Msg> cmd = next.cmd();
        boolean elsewhere = !before.root().equals(m.root()) || off(before, env);
        var s = elsewhere ? State.EMPTY.fetch(m.projects().changes().fetch()) : m.projects().changes();
        boolean wanted = elsewhere || msg instanceof Pad.Changed
                || msg instanceof Pad.Saved(var _, var _, var _, var done) && done.fold(_ -> true, _ -> false);
        if (wanted) {
            var asked = refresh(s, m.root(), env);
            s = asked.state();
            cmd = cmd.combine(asked.cmd());
        }
        var files = new HashMap<Path, File>();
        var open = new HashMap<Path, Pad.Doc>();
        for (var d : m.texts()) {
            d.path().ifPresent(p -> open.put(p, d));
        }
        var was = new HashMap<Integer, Pad.Doc>();
        if (!elsewhere) {
            for (var d : before.texts()) {
                was.put(d.id(), d);
            }
        }
        for (var e : open.entrySet()) {
            var path = e.getKey();
            var d = e.getValue();
            var file = s.files().get(path);
            if (file == null) {
                files.put(path, new Asked());
                cmd = cmd.combine(ask(d, env.git()));
            } else if (file instanceof Based b) {
                var old = was.get(d.id());
                if (old == null || old.text() == d.text() || old.text().equals(d.text())) {
                    files.put(path, file);
                } else if (d.text().length() > MAX_CHARS) {
                    files.put(path, new Skipped());
                } else if (d.text().equals(b.base())) {
                    files.put(path, new Based(b.base(), List.of()));
                } else {
                    files.put(path, new Based(b.base(), Gutter.follow(b.marks(), edit(old.text(), d.text()))));
                    cmd = cmd.combine(Cmd.after(SETTLE, new Settled(path, d.text())));
                }
            } else {
                files.put(path, file);
            }
        }
        return Next.of(m.projects(m.projects().changes(s.files(files))), cmd);
    }

    /**
     * The edit of lines from {@code before} to {@code after}. The marks count real lines, and the empty line after a
     * final break is not one (a line diff has none), so typing on it is a new line, not a changed one.
     */
    static Gutter.Edit edit(CharSequence before, CharSequence after) {
        if (before instanceof lotus.api.Rope a && after instanceof lotus.api.Rope b) {
            return between(withoutFinalBreak(a), withoutFinalBreak(b));
        }
        return Gutter.Edit.between(withoutFinalBreak(before.toString()), withoutFinalBreak(after.toString()));
    }

    /**
     * {@link Gutter.Edit#between} for two versions of a rope, read from their common start and end: the lines both
     * begin and end with, without reading the text the two share.
     */
    private static Gutter.Edit between(lotus.api.Rope a, lotus.api.Rope b) {
        int la = a.length();
        int lb = b.length();
        int p = Math.min(a.commonPrefix(b), Math.min(la, lb));
        int k = a.lineOf(p);
        boolean whole = (p == la || a.charAt(p) == '\n') && (p == lb || b.charAt(p) == '\n');
        int head = k + (whole ? 1 : 0);
        int q = Math.min(a.commonSuffix(b), Math.min(la, lb));
        int ta = la - q;
        int tb = lb - q;
        int line = a.lineOf(ta);
        boolean starts = a.lineStart(line) == ta && (tb == 0 || b.charAt(tb - 1) == '\n');
        int tail = a.lineCount() - 1 - line + (starts ? 1 : 0);
        tail = Math.min(tail, Math.min(a.lineCount(), b.lineCount()) - head);
        return new Gutter.Edit(head, a.lineCount() - tail, b.lineCount() - tail - head);
    }

    private static String withoutFinalBreak(String text) {
        return text.endsWith("\n") ? text.substring(0, text.length() - 1) : text;
    }

    private static lotus.api.Rope withoutFinalBreak(lotus.api.Rope text) {
        int n = text.length();
        return n > 0 && text.charAt(n - 1) == '\n' ? text.slice(0, n - 1) : text;
    }

    private static Cmd<Pad.Msg> ask(Pad.Doc d, GitPort git) {
        var file = d.path().orElseThrow();
        var text = d.text();
        return Cmd.perform(() -> fetch(git, file, text), r -> new Fetched(file, text, r));
    }

    /**
     * {@code file}'s text in HEAD and the marks of {@code text} against it. Reads git: run it in a command.
     */
    static Answer fetch(GitPort git, Path file, lotus.api.Rope text) throws IOException {
        if (text.length() > MAX_CHARS) {
            return new Unfit();
        }
        var root = git.root(file.toAbsolutePath().getParent());
        if (root.isEmpty()) {
            return new Unfit();
        }
        var real = root.get().toRealPath();
        var path = file.toRealPath();
        if (!path.startsWith(real)) {
            return new Unfit();
        }
        var base = git.show(root.get(), Git.Rev.HEAD, real.relativize(path).toString().replace('\\', '/'));
        if (base.isEmpty()) {
            return new Absent();
        }
        if (base.get().length() > MAX_CHARS || base.get().indexOf('\0') >= 0) {
            return new Unfit();
        }
        var normal = base.get().replace("\r\n", "\n").replace('\r', '\n');
        return new Found(lotus.api.Rope.of(normal), marks(normal, text));
    }

    /** The marks of {@code text} against {@code base}, exact. Pure. */
    static List<Gutter.Mark> marks(String base, CharSequence text) {
        var script = new ArrayList<Patch.Line>();
        for (var l : Diff.lines(base, text.toString())) {
            script.add(new Patch.Line(switch (l.kind()) {
                case SAME -> Patch.Kind.SAME;
                case REMOVED -> Patch.Kind.REMOVED;
                case ADDED -> Patch.Kind.ADDED;
            }, l.text(), true));
        }
        return Gutter.marks(Patch.of(script, 0));
    }

    // ---- update ---------------------------------------------------------------------------------

    static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
        var s = m.projects().changes();
        return switch (msg) {
            case StatusRead(var folder, var result) when !folder.equals(m.root()) -> Next.of(m); // an older folder's
            case StatusRead(var folder, var result) -> {
                var previous = s.repo();
                var now = result.fold(r -> r, err -> previous);
                var asked = ended(s.repo(now), folder, env);
                var cmd = asked.cmd();
                boolean moved = previous.isPresent() && now.isPresent() && !previous.get().head().equals(now.get().head());
                for (var d : m.texts()) {
                    boolean found = previous.isEmpty() && now.isPresent()
                            && d.path().map(asked.state().files()::get).orElse(null) instanceof Skipped;
                    if (d.path().isPresent() && (moved || found)) {
                        cmd = cmd.combine(ask(d, env.git()));
                    }
                }
                yield Next.of(m.projects(m.projects().changes(asked.state())), cmd);
            }
            case Fetched(var file, var text, var answer) -> {
                var doc = m.texts().stream().filter(d -> d.path().equals(Optional.of(file))).findFirst();
                if (doc.isEmpty()) {
                    yield Next.of(m);
                }
                var d = doc.get();
                File found = answer.fold(a -> switch (a) {
                    case Found(var base, var marks) -> {
                        boolean same = d.text().equals(text);
                        yield new Based(base, same ? marks : d.text().length() > MAX_CHARS ? List.of()
                                : Gutter.follow(marks, edit(text, d.text())));
                    }
                    case Absent _ -> new New();
                    case Unfit _ -> new Skipped();
                }, err -> new Skipped());
                var files = new HashMap<>(s.files());
                files.put(file, found);
                boolean late = found instanceof Based && !d.text().equals(text);
                yield Next.of(m.projects(m.projects().changes(s.files(files))),
                        late ? Cmd.after(SETTLE, new Settled(file, d.text())) : Cmd.none());
            }
            case Settled(var file, var text) -> {
                var current = m.texts().stream().filter(d -> d.path().equals(Optional.of(file)))
                        .anyMatch(d -> d.text().equals(text));
                var base = s.files().get(file);
                yield current && base instanceof Based b ? Next.of(m, Cmd.perform(() -> marks(b.base().toString(), text),
                        r -> new Compared(file, text, r.fold(marks -> marks, err -> b.marks())))) : Next.of(m);
            }
            case FetchDue(var chain) when chain == s.fetch().chain() && !s.fetch().key().isEmpty()
                    && s.repo().isPresent() -> {
                var git = env.git();
                var top = s.repo().get().top();
                yield Next.of(m, Cmd.perform(() -> {
                    git.fetch(top);
                    return true;
                }, r -> new AutoFetched(chain, r)));
            }
            case FetchDue _ -> Next.of(m); // an old timer's, or git went off
            case AutoFetched(var chain, var result) when chain == s.fetch().chain() && !s.fetch().key().isEmpty() -> {
                var asked = refresh(s, m.root(), env); // what the remote has shows as ahead and behind
                yield Next.of(m.projects(m.projects().changes(asked.state())),
                        asked.cmd().combine(tick(m, s.fetch())));
            }
            case AutoFetched _ -> Next.of(m);
            case Compared(var file, var text, var marks) -> {
                var base = s.files().get(file);
                var current = m.texts().stream().filter(d -> d.path().equals(Optional.of(file)))
                        .anyMatch(d -> d.text().equals(text));
                if (!current || !(base instanceof Based b)) {
                    yield Next.of(m); // typed on since: the next pause has its own diff
                }
                var files = new HashMap<>(s.files());
                files.put(file, new Based(b.base(), marks));
                yield Next.of(m.projects(m.projects().changes(s.files(files))));
            }
        };
    }

    // ---- what the views show --------------------------------------------------------------------

    /** The marks to draw for {@code d}: its bars against HEAD, or every line for a new file. */
    static List<Gutter.Mark> marks(State s, Pad.Doc d) {
        var file = d.path().map(s.files()::get).orElse(null);
        if (file instanceof Based b) {
            return b.marks();
        }
        if (file instanceof New && newToGit(s, d.path().orElseThrow())) {
            var t = d.text();
            int lines = t.length() == 0 ? 0 : t.lineCount() - (t.charAt(t.length() - 1) == '\n' ? 1 : 0);
            return lines == 0 ? List.of() : List.of(new Gutter.Mark(0, lines, 0, 0));
        }
        return List.of();
    }

    /** Whether the status says {@code file} is new to git (untracked, or added to the index), with a commit to compare to. */
    private static boolean newToGit(State s, Path file) {
        return s.repo().filter(r -> !r.head().isEmpty()).flatMap(r -> r.relative(file).map(r::tintOfFile))
                .filter(t -> t == Git.Tint.UNTRACKED || t == Git.Tint.ADDED).isPresent();
    }

    /** {@link #marks(State, Pad.Doc)} as the editor takes them, in the theme's colours. */
    static List<GutterMark> bars(State s, Pad.Doc d, Theme t) {
        var out = new ArrayList<GutterMark>();
        for (var mark : marks(s, d)) {
            out.add(new GutterMark(mark.from(), mark.to(), switch (mark.kind()) {
                case ADDED -> t.success();
                case MODIFIED -> t.info();
                case REMOVED -> t.destructive();
            }));
        }
        return out;
    }

    /** {@link #bars(State, Pad.Doc, Theme)} of {@code m}, none when the settings hide them ({@link GitAiSettings#GIT_GUTTER}). */
    static List<GutterMark> bars(Pad.Model m, Pad.Doc d, Theme t) {
        return m.prefs().options().text(GitAiSettings.GIT_GUTTER).equals("hide") ? List.of()
                : bars(m.projects().changes(), d, t);
    }

    /** {@link #tint(State, Path, boolean)} of {@code m}, none when the settings turn tints off ({@link GitAiSettings#GIT_STATUS}). */
    static Optional<Git.Tint> tint(Pad.Model m, Path path, boolean folder) {
        return m.prefs().options().bool(GitAiSettings.GIT_STATUS) ? tint(m.projects().changes(), path, folder)
                : Optional.empty();
    }

    /** The tint of the file or folder at {@code path} in the panel, if git has something to say of it. */
    static Optional<Git.Tint> tint(State s, Path path, boolean folder) {
        return s.repo().flatMap(r -> r.relative(path).map(rel -> folder ? r.tintOfFolder(rel) : r.tintOfFile(rel)))
                .filter(t -> t != Git.Tint.CLEAN);
    }

    /** How a name looks in the panel for {@code tint}: the theme's colour for it. */
    static lotus.api.Color color(Git.Tint tint, Theme t) {
        return switch (tint) {
            case CLEAN -> t.foreground();
            case IGNORED -> t.mutedForeground().withAlpha(0.7);
            case UNTRACKED, ADDED -> t.success();
            case RENAMED -> t.info();
            case DELETED, CONFLICTED -> t.destructive();
            case MODIFIED -> t.warning();
        };
    }
}
