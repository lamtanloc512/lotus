package lotus.git;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * {@link GitPort} on the git command line: the OOP shell around {@link Git}, {@link Patch} and {@link Gutter}. It is a
 * value in practice (which git, how long, how much, which extra environment) and holds no parsed state: every read
 * is a run of git with the arguments {@link Git.Args} names, then one pure parser. Any thread may call it, and calls
 * run side by side: each is its own process, and reads take no lock in the repository.
 *
 * <p><b>How a command runs.</b> Its working directory is the repository's root. The environment is
 * {@link #environment}: the caller's, minus what would point git at another repository or make it chatty, plus a fixed
 * part (no prompt for a password, passphrase or editor, so git fails instead; no pager; English messages; paths taken
 * literally). Standard input is closed at once, except for blame, which reads the buffer from it. Standard output and
 * error are read by one thread each while the process runs, so a full pipe never blocks it. Output is decoded as UTF-8
 * (a byte that is not valid becomes U+FFFD) and is limited to {@link #maxOutput()} bytes. After {@link #timeout()} the
 * process and what it started are destroyed and the call fails. A thread interrupted while it waits destroys the
 * process too and fails, keeping its interrupt flag, which is how a latest-wins command cancels a read.
 *
 * <p><b>Exits.</b> A zero exit is an answer. For the reads, any other exit is a {@link GitException} with git's own
 * message, except where an exit is itself an answer: {@link #root} outside a repository is nothing, {@link #show} of a
 * path that is not a file in that version is nothing, {@link #diff} against HEAD before the first commit compares
 * with the empty tree, {@link #blame} of a file that is not in HEAD is every line not committed, and {@link #history}
 * before the first commit is empty. Those are told
 * apart by asking git a second question, never by reading a message, except {@code root}'s.
 *
 * <p><b>Writes</b> ({@link #stage}, {@link #commit}, {@link #switchTo} and the rest) run the arguments of
 * {@link Git.Args} too, one at a time per repository (per common git folder, so a linked worktree and its main checkout
 * share a lock), and fail with git's own message. A commit runs the repository's hooks; its message goes in on
 * standard input ({@code -F -}), so no editor is ever opened.
 */
public final class GitCli implements GitPort {

    /** How long one command may run: the design's 10 s for reads. */
    public static final Duration TIMEOUT = Duration.ofSeconds(10);

    /** The most output one command may print, 64 MiB. */
    public static final long MAX_OUTPUT = 64L << 20;

    /** What every command starts with: no colour, and paths unquoted, whatever the user's configuration says. */
    private static final List<String> OPTIONS = List.of("-c", "color.ui=false", "-c", "core.quotePath=false");

    private static final int MAX_ERROR = 64 << 10;
    private static final Duration GRACE = Duration.ofSeconds(5);

    /** Variables that would send git to another repository or make it print what the parsers do not read. */
    private static final List<String> REMOVED = List.of("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE",
            "GIT_OBJECT_DIRECTORY", "GIT_ALTERNATE_OBJECT_DIRECTORIES", "GIT_COMMON_DIR", "GIT_NAMESPACE", "GIT_PREFIX",
            "GIT_EXTERNAL_DIFF", "GIT_ASKPASS", "SSH_ASKPASS", "LANGUAGE");

    private static final Map<String, String> FIXED = Map.ofEntries(
            Map.entry("LC_ALL", "C"),
            Map.entry("GIT_TERMINAL_PROMPT", "0"),
            Map.entry("GCM_INTERACTIVE", "never"),
            Map.entry("SSH_ASKPASS_REQUIRE", "never"),
            Map.entry("GIT_EDITOR", "false"),
            Map.entry("GIT_SEQUENCE_EDITOR", "false"),
            Map.entry("GIT_MERGE_AUTOEDIT", "no"),
            Map.entry("GIT_PAGER", "cat"),
            Map.entry("PAGER", "cat"),
            Map.entry("GIT_OPTIONAL_LOCKS", "0"),
            Map.entry("GIT_LITERAL_PATHSPECS", "1"));

    private static final Pattern VERSION = Pattern.compile("git version (\\d+)\\.(\\d+)");
    private static final String BLOB = "blob";

    private final Path git;
    private final Duration timeout;
    private final long maxOutput;
    private final Map<String, String> extra;

    private GitCli(Path git, Duration timeout, long maxOutput, Map<String, String> extra) {
        this.git = Objects.requireNonNull(git, "git");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("the time limit is positive: " + timeout);
        }
        if (maxOutput <= 0) {
            throw new IllegalArgumentException("the output limit is positive: " + maxOutput);
        }
        this.maxOutput = maxOutput;
        this.extra = Map.copyOf(extra);
    }

    /** The git program at {@code git}, with the default limits. It need not exist: {@link #available} says. */
    public static GitCli at(Path git) {
        return new GitCli(git, TIMEOUT, MAX_OUTPUT, Map.of());
    }

    /**
     * The first {@code git} on the {@code PATH}, else in the folders a Dock-started app on macOS lacks
     * ({@code /opt/homebrew/bin}, {@code /usr/local/bin}, {@code /usr/bin}), else plain {@code git}, which is not
     * available when there is none. A caller that knows a better {@code PATH} (the login shell's) uses {@link #at}.
     */
    public static GitCli onPath() {
        var dirs = new ArrayList<String>();
        var path = System.getenv("PATH");
        if (path != null) {
            dirs.addAll(List.of(path.split(java.io.File.pathSeparator)));
        }
        dirs.addAll(List.of("/opt/homebrew/bin", "/usr/local/bin", "/usr/bin"));
        for (var dir : dirs) {
            if (dir.isEmpty()) {
                continue;
            }
            for (var name : List.of("git", "git.exe")) {
                try {
                    var candidate = Path.of(dir, name);
                    if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                        return at(candidate);
                    }
                } catch (java.nio.file.InvalidPathException e) {
                    continue;
                }
            }
        }
        return at(Path.of("git"));
    }

    /** This one with another time limit per command. */
    public GitCli withTimeout(Duration timeout) {
        return new GitCli(git, timeout, maxOutput, extra);
    }

    /** This one with another limit, in bytes, on what a command may print. */
    public GitCli withMaxOutput(long bytes) {
        return new GitCli(git, timeout, bytes, extra);
    }

    /**
     * This one with {@code more} added to the environment, after the fixed part, so it can replace any of it (a
     * {@code GIT_ASKPASS} helper that asks through the editor, {@code GIT_CONFIG_GLOBAL} in a test).
     */
    public GitCli withEnvironment(Map<String, String> more) {
        var all = new HashMap<>(extra);
        all.putAll(more);
        return new GitCli(git, timeout, maxOutput, all);
    }

    /** The program this runs. */
    public Path program() {
        return git;
    }

    /** The time limit per command. */
    public Duration timeout() {
        return timeout;
    }

    /** The most bytes one command may print. */
    public long maxOutput() {
        return maxOutput;
    }

    // ---------------------------------------------------------------- pure parts

    /**
     * The environment git runs in: {@code inherited} without what redirects git, then the fixed part, then
     * {@code extra}. Pure.
     */
    static Map<String, String> environment(Map<String, String> inherited, Map<String, String> extra) {
        var env = new HashMap<>(inherited);
        env.keySet().removeIf(k -> REMOVED.contains(k) || k.startsWith("GIT_TRACE"));
        env.putAll(FIXED);
        env.putAll(extra);
        return Map.copyOf(env);
    }

    /** Whether {@code output} of {@code git --version} is git 2.36 or later, the oldest that has {@code worktree list -z}. */
    static boolean supported(String output) {
        var m = VERSION.matcher(output);
        if (!m.find()) {
            return false;
        }
        int major = Integer.parseInt(m.group(1));
        int minor = Integer.parseInt(m.group(2));
        return major > 2 || (major == 2 && minor >= 36);
    }

    /** Whether the one line {@code git cat-file --batch-check} printed names a blob, a file's contents. */
    static boolean isBlob(String line) {
        var f = line.strip().split(" ");
        return f.length == 3 && f[1].equals(BLOB);
    }

    /** Whether git's complaint says the folder holds no working tree, which is an answer for {@link #root}. */
    static boolean noWorkTree(String error) {
        return error.contains("not a git repository") || error.contains("must be run in a work tree");
    }

    // ---------------------------------------------------------------- reads

    @Override
    public boolean available() {
        try {
            if (usesAppleStub()) {
                var tools = run(null, List.of("-p"), null, Path.of("/usr/bin/xcode-select"), List.of());
                if (tools.exit() != 0) {
                    return false;
                }
            }
            var run = run(null, List.of("--version"), null);
            return run.exit() == 0 && supported(run.text());
        } catch (GitException e) {
            return false;
        }
    }

    @Override
    public Optional<Path> root(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) {
            return Optional.empty();
        }
        var args = List.of("rev-parse", "--show-toplevel");
        Run run;
        try {
            run = run(folder, args, null);
        } catch (GitException e) {
            if (e.notInstalled()) {
                return Optional.empty();
            }
            throw e;
        }
        if (run.exit() == 0) {
            var top = run.text();
            return Optional.of(Path.of(top.endsWith("\n") ? top.substring(0, top.length() - 1) : top));
        }
        if (run.exit() == 128 && noWorkTree(run.error())) {
            return Optional.empty();
        }
        throw failure(args, run);
    }

    @Override
    public Git.Status status(Path root) throws IOException {
        return read(root, Git.Args.STATUS, Git::status);
    }

    @Override
    public Git.Status status(Path root, boolean ignored) throws IOException {
        return read(root, ignored ? Git.Args.STATUS_WITH_IGNORED : Git.Args.STATUS, Git::status);
    }

    @Override
    public List<Git.Branch> branches(Path root) throws IOException {
        return read(root, Git.Args.BRANCHES, Git::branches);
    }

    @Override
    public List<Git.Worktree> worktrees(Path root) throws IOException {
        return read(root, Git.Args.WORKTREES, Git::worktrees);
    }

    @Override
    public Optional<String> show(Path root, Git.Rev rev, String path) throws IOException {
        var args = Git.Args.show(rev, path);
        if (!isFile(root, rev.object(path))) {
            return Optional.empty();
        }
        return Optional.of(ok(root, args).text());
    }

    @Override
    public Patch diff(Path root, Git.Compare compare, String path, int context) throws IOException {
        var args = Git.Args.diff(compare, path, context);
        var run = run(root, args, null);
        if (run.exit() != 0) {
            // Outside a repository git diff compares two files and complains about that; say what is wrong instead.
            ok(root, List.of("rev-parse", "--git-dir"));
        }
        if (run.exit() != 0 && compare == Git.Compare.HEAD && unborn(root)) {
            var tree = ok(root, List.of("hash-object", "-t", "tree", "--stdin"), new byte[0]).text().strip();
            var before = new ArrayList<>(args);
            before.set(before.indexOf("HEAD"), tree);
            args = List.copyOf(before);
            run = run(root, args, null);
        }
        return parse(args, run, Patch::parse);
    }

    @Override
    public List<Git.Commit> blame(Path root, String path, String text) throws IOException {
        var args = Git.Args.blame(path);
        var stdin = text.getBytes(UTF_8);
        var run = run(root, args, stdin);
        if (run.exit() != 0 && !isFile(root, Git.Rev.HEAD.object(path))) {
            return notCommitted(Patch.lines(text).size());
        }
        return parse(args, run, Git::blame);
    }

    @Override
    public List<Git.Remote> remotes(Path root) throws IOException {
        return read(root, Git.Args.REMOTES, Git::remotes);
    }

    @Override
    public List<Git.Commit> history(Path root, String path) throws IOException {
        var args = Git.Args.history(path);
        var run = run(root, args, null);
        if (run.exit() != 0 && unborn(root)) {
            return List.of();
        }
        return parse(args, run, Git::history);
    }

    @Override
    public List<Git.Commit> log(Path root) throws IOException {
        var run = run(root, Git.Args.LOG, null);
        if (run.exit() != 0 && unborn(root)) {
            return List.of();
        }
        return parse(Git.Args.LOG, run, Git::history);
    }

    @Override
    public List<Git.Touched> touched(Path root, String oid) throws IOException {
        return read(root, Git.Args.touched(oid), Git::touched);
    }

    private static List<Git.Commit> notCommitted(int lines) {
        var commit = new Git.Commit("0".repeat(40), "Not Committed Yet", "not.committed.yet", Instant.now(), "");
        return java.util.Collections.nCopies(lines, commit);
    }

    // ---------------------------------------------------------------- writes

    @Override
    public void stage(Path root, List<String> paths) throws IOException {
        if (paths.isEmpty()) {
            return;
        }
        write(root, Git.Args.stage(paths), null);
    }

    @Override
    public void unstage(Path root, List<String> paths) throws IOException {
        if (paths.isEmpty()) {
            return;
        }
        write(root, unborn(root) ? Git.Args.unstageUnborn(paths) : Git.Args.unstage(paths), null);
    }

    @Override
    public void discard(Path root, List<String> tracked, List<String> untracked) throws IOException {
        if (!tracked.isEmpty()) {
            write(root, Git.Args.restore(tracked), null);
        }
        if (!untracked.isEmpty()) {
            write(root, Git.Args.clean(untracked), null);
        }
    }

    @Override
    public void apply(Path root, String path, Patch patch, Apply how) throws IOException {
        if (patch.hunks().isEmpty()) {
            return;
        }
        write(root, Git.Args.apply(how), patch.render(path).getBytes(UTF_8));
    }

    @Override
    public String commit(Path root, String message, boolean amend) throws IOException {
        if (message.isBlank() && amend) { // rewrite the last commit's contents, keeping its message
            write(root, List.of("commit", "--amend", "--no-edit"), null);
        } else if (message.isBlank()) {
            throw new GitException(List.of("commit"), -1, "A commit needs a message", null);
        } else {
            write(root, Git.Args.commit(amend), message.getBytes(UTF_8));
        }
        return ok(root, List.of("rev-parse", "HEAD")).text().strip();
    }

    @Override
    public void switchTo(Path root, String branch, boolean create) throws IOException {
        write(root, Git.Args.switchTo(branch, create), null);
    }

    /** How long a push, a fetch or a pull may take: they talk to another machine, so longer than the other commands. */
    public static final Duration PUSH_TIMEOUT = Duration.ofMinutes(2);

    @Override
    public void push(Path root, String remote, String branch) throws IOException {
        var engine = timeout.compareTo(PUSH_TIMEOUT) < 0 ? withTimeout(PUSH_TIMEOUT) : this;
        engine.write(root, Git.Args.push(remote, branch), null);
    }

    @Override
    public void fetch(Path root) throws IOException {
        var engine = timeout.compareTo(PUSH_TIMEOUT) < 0 ? withTimeout(PUSH_TIMEOUT) : this;
        engine.write(root, Git.Args.FETCH, null);
    }

    @Override
    public void pull(Path root) throws IOException {
        var engine = timeout.compareTo(PUSH_TIMEOUT) < 0 ? withTimeout(PUSH_TIMEOUT) : this;
        engine.write(root, Git.Args.PULL, null);
    }

    @Override
    public void pull(Path root, boolean rebase) throws IOException {
        var engine = timeout.compareTo(PUSH_TIMEOUT) < 0 ? withTimeout(PUSH_TIMEOUT) : this;
        engine.write(root, rebase ? Git.Args.PULL_REBASE : Git.Args.PULL, null);
    }

    @Override
    public void forcePush(Path root, String remote, String branch) throws IOException {
        var engine = timeout.compareTo(PUSH_TIMEOUT) < 0 ? withTimeout(PUSH_TIMEOUT) : this;
        engine.write(root, Git.Args.forcePush(remote, branch), null);
    }

    @Override
    public void stash(Path root) throws IOException {
        // stash runs "git clean -- :/" itself, a magic pathspec that literal pathspecs would leave every file behind
        withEnvironment(Map.of("GIT_LITERAL_PATHSPECS", "0")).write(root, Git.Args.STASH, null);
    }

    @Override
    public void unstash(Path root) throws IOException {
        withEnvironment(Map.of("GIT_LITERAL_PATHSPECS", "0")).write(root, Git.Args.STASH_POP, null);
    }

    @Override
    public void uncommit(Path root) throws IOException {
        write(root, Git.Args.UNCOMMIT, null);
    }

    @Override
    public void addWorktree(Path root, Path at, String branch, String base) throws IOException {
        write(root, Git.Args.addWorktree(at, branch, base), null);
    }

    @Override
    public void removeWorktree(Path root, Path at, boolean force) throws IOException {
        if (!force) { // the lock only says it is in use, and the caller says it is not
            run(root, List.of("worktree", "unlock", "--", at.toString()), null);
        }
        write(root, Git.Args.removeWorktree(at, force), null);
    }

    /** One lock per repository (its common git folder), so two writes never race for {@code index.lock}. */
    private static final Map<Path, Object> LOCKS = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Runs a command that changes the repository, holding the repository's lock, with optional locks allowed (it
     * writes anyway) and hooks run as the user configured them. Fails with git's message on any exit but zero.
     */
    private void write(Path root, List<String> args, byte[] stdin) throws GitException {
        var common = ok(root, List.of("rev-parse", "--path-format=absolute", "--git-common-dir")).text().strip();
        var lock = LOCKS.computeIfAbsent(Path.of(common).normalize(), k -> new Object());
        synchronized (lock) {
            ok(root, args, stdin);
        }
    }

    // ---------------------------------------------------------------- questions to git

    /** Whether {@code object} ({@code HEAD:path}, {@code :path}) is a file: one question, answered on standard output. */
    private boolean isFile(Path root, String object) throws GitException {
        var run = ok(root, List.of("--no-optional-locks", "cat-file", "--batch-check"), (object + "\n").getBytes(UTF_8));
        return isBlob(run.text());
    }

    /** Whether this is a repository whose HEAD names no commit yet (git exits 1 for that, 128 when it is no repository). */
    private boolean unborn(Path root) throws GitException {
        return run(root, List.of("rev-parse", "--verify", "--quiet", "HEAD^{commit}"), null).exit() == 1;
    }

    // ---------------------------------------------------------------- running git

    private <T> T read(Path root, List<String> args, Function<String, T> parser) throws GitException {
        return parse(args, run(root, args, null), parser);
    }

    private static <T> T parse(List<String> args, Run run, Function<String, T> parser) throws GitException {
        if (run.exit() != 0) {
            throw failure(args, run);
        }
        try {
            return parser.apply(run.text());
        } catch (IllegalArgumentException e) {
            throw new GitException(args, 0, "Cannot read what git printed: " + e.getMessage(), e);
        }
    }

    private Run ok(Path dir, List<String> args) throws GitException {
        return ok(dir, args, null);
    }

    private Run ok(Path dir, List<String> args, byte[] stdin) throws GitException {
        var run = run(dir, args, stdin);
        if (run.exit() != 0) {
            throw failure(args, run);
        }
        return run;
    }

    private static GitException failure(List<String> args, Run run) {
        return new GitException(args, run.exit(), run.error(), null);
    }

    private boolean usesAppleStub() {
        return System.getProperty("os.name", "").startsWith("Mac") && git.equals(Path.of("/usr/bin/git"));
    }

    /** What a finished command printed. */
    private record Run(int exit, byte[] out, String error) {
        String text() {
            return new String(out, UTF_8);
        }
    }

    private Run run(Path dir, List<String> args, byte[] stdin) throws GitException {
        return run(dir, args, stdin, git, OPTIONS);
    }

    /**
     * Runs {@code program} with {@code leading} then {@code args} in {@code dir} ({@code null}: the caller's folder),
     * and returns what it printed whatever its exit. Fails when it cannot start, takes longer than the time limit,
     * prints more than the output limit, or the thread is interrupted.
     */
    private Run run(Path dir, List<String> args, byte[] stdin, Path program, List<String> leading) throws GitException {
        if (dir != null && !Files.isDirectory(dir)) {
            throw new GitException(args, -1, "Not a folder: " + dir, null);
        }
        var command = new ArrayList<String>();
        command.add(program.toString());
        command.addAll(leading);
        command.addAll(args);
        var builder = new ProcessBuilder(command);
        if (dir != null) {
            builder.directory(dir.toFile());
        }
        var env = builder.environment();
        var all = environment(Map.copyOf(env), extra);
        env.clear();
        env.putAll(all);
        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            throw GitException.notInstalled(args, e);
        }
        var out = new Pump(process.getInputStream(), maxOutput, () -> kill(process));
        var err = new Pump(process.getErrorStream(), MAX_ERROR, () -> {
        });
        var in = new Feed(process.getOutputStream(), stdin == null ? new byte[0] : stdin);
        var threads = List.of(Thread.ofVirtual().name("git out").start(out), Thread.ofVirtual().name("git err").start(err),
                Thread.ofVirtual().name("git in").start(in));
        try {
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                kill(process);
                throw new GitException(args, -1, "git " + String.join(" ", args) + " took longer than "
                        + timeout.toMillis() / 1000.0 + " s and was stopped", null);
            }
            for (var t : threads) {
                t.join(GRACE);
            }
            if (out.over()) {
                throw new GitException(args, -1, "git " + String.join(" ", args) + " printed more than " + maxOutput
                        + " bytes", null);
            }
            return new Run(process.exitValue(), out.bytes(), new String(err.bytes(), UTF_8));
        } catch (InterruptedException e) {
            kill(process);
            Thread.currentThread().interrupt();
            throw new GitException(args, -1, "git " + String.join(" ", args) + " was cancelled", e);
        } finally {
            if (process.isAlive()) {
                kill(process);
            }
        }
    }

    /** Destroys the process and what it started (a hook, a filter), which could hold its pipes open. */
    private static void kill(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        try {
            process.waitFor(GRACE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Reads a stream to its end into memory, keeping at most {@code limit} bytes and saying when there was more. */
    private static final class Pump implements Runnable {
        private final InputStream in;
        private final long limit;
        private final Runnable onOver;
        private final ByteArrayOutputStream sink = new ByteArrayOutputStream();
        private boolean over;

        Pump(InputStream in, long limit, Runnable onOver) {
            this.in = in;
            this.limit = limit;
            this.onOver = onOver;
        }

        @Override
        public void run() {
            var buffer = new byte[64 << 10];
            try (in) {
                int n;
                while ((n = in.read(buffer)) >= 0) {
                    boolean exceeded = false;
                    synchronized (this) {
                        long room = limit - sink.size();
                        sink.write(buffer, 0, (int) Math.min(n, room));
                        if (n > room && !over) {
                            over = exceeded = true;
                        }
                    }
                    if (exceeded) {
                        onOver.run();
                    }
                }
            } catch (IOException e) {
                // The pipe closed under us: the process was destroyed, and the caller reports why.
            }
        }

        synchronized boolean over() {
            return over;
        }

        synchronized byte[] bytes() {
            return sink.toByteArray();
        }
    }

    /** Writes the process's standard input and closes it, so git sees the end of it. */
    private record Feed(OutputStream out, byte[] bytes) implements Runnable {
        @Override
        public void run() {
            try (out) {
                out.write(bytes);
            } catch (IOException e) {
                // Git stopped reading (it failed or was destroyed): its exit and message say why.
            }
        }
    }
}
