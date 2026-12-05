package lotus.git;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Git as values: a working tree's status and how it tints the folder tree, branches, worktrees and blame, with
 * the parsers of what the git command line prints and the renderers that print it back. A file's changes are a
 * {@link Patch}, and the editor's diff marks {@link Gutter}'s. Pure: running git is {@link GitPort}'s work; this
 * class never starts a process. The arguments whose output a parser reads are here too ({@link Args}), so a
 * format and its parser change together.
 *
 * <p>Paths are relative to the working tree's root, with {@code /} between folders, exactly as git prints them
 * with {@code -z} (never quoted).
 *
 * <p>Laws ({@code GitLawsTest}): each parser reads back what its renderer prints, {@code status(render(s)) == s},
 * and the same for {@link #branches}, {@link #worktrees}, {@link #blame}, {@link #remotes} and {@link #history};
 * {@link #origin} gives the remote named {@code origin}, else the first, else nothing; {@link Tint#combine} is a monoid
 * with {@link Tint#CLEAN} as identity, and in {@link #tints} every folder is the combination of what is under it.
 */
public final class Git {

    private Git() {
    }

    /** The most commits {@link Args#history} asks for. */
    public static final int HISTORY_LIMIT = 100;

    /** The {@code git} arguments whose output the parsers read. */
    public static final class Args {

        private Args() {
        }

        /** What {@link Git#status} reads. Read only: takes no lock in the repository. */
        public static final List<String> STATUS =
                List.of("--no-optional-locks", "status", "--porcelain=v2", "-z", "--branch");

        /**
         * {@link #STATUS} with the files and folders {@code .gitignore} leaves out, as {@link Ignored} entries.
         * {@code matching} names an ignored folder as one entry and does not walk into it, where plain
         * {@code --ignored} lists what is in an untracked folder and so walks a {@code node_modules} of tens of
         * thousands of files on every status (180 ms against 40 ms for 50,000 files).
         */
        public static final List<String> STATUS_WITH_IGNORED =
                List.of("--no-optional-locks", "status", "--porcelain=v2", "-z", "--branch", "--ignored=matching");

        /** The {@code for-each-ref} format {@link Git#branches} reads: NUL between fields, a line per branch. */
        public static final String BRANCH_FORMAT =
                "%(refname)%00%(objectname)%00%(HEAD)%00%(upstream)%00%(upstream:track,nobracket)";

        /** What {@link Git#branches} reads: local and remote branches. */
        public static final List<String> BRANCHES =
                List.of("for-each-ref", "--format=" + BRANCH_FORMAT, "refs/heads", "refs/remotes");

        /** What {@link Git#worktrees} reads (git 2.36 or later, for {@code -z}). */
        public static final List<String> WORKTREES = List.of("worktree", "list", "--porcelain", "-z");

        /** What {@link Git#remotes} reads: each remote's name and address, as it fetches and as it pushes. */
        public static final List<String> REMOTES = List.of("--no-optional-locks", "remote", "-v");

        /** The {@code log} format {@link Git#history} reads: NUL between fields, and between commits too (with {@code -z}). */
        public static final String LOG_FORMAT = "%H%x00%an%x00%ae%x00%at%x00%s";

        /**
         * What {@link Git#history} reads: the last {@link Git#HISTORY_LIMIT} commits that changed {@code path}, newest
         * first. A file is followed by its name only: history before a rename is not in it.
         */
        public static List<String> history(String path) {
            return List.of("--no-optional-locks", "log", "-z", "--no-color", "--no-ext-diff",
                    "--max-count=" + HISTORY_LIMIT, "--format=" + LOG_FORMAT, "--", requirePath(path, "path"));
        }

        /**
         * Prints {@code path} as {@code rev} has it, converted as a checkout would write it (line endings, filters
         * such as Git LFS), so it compares with the file on disk.
         */
        public static List<String> show(Rev rev, String path) {
            return List.of("--no-optional-locks", "cat-file", "--filters", rev.object(requirePath(path, "path")));
        }

        /** What {@link Patch#parse} reads: {@code path}'s changes, with {@code context} kept lines around them. */
        public static List<String> diff(Compare compare, String path, int context) {
            if (context < 0) {
                throw new IllegalArgumentException("context is never negative: " + context);
            }
            var args = new ArrayList<>(List.of("--no-optional-locks", "diff", "--no-color", "--no-ext-diff",
                    "--no-textconv", "--src-prefix=a/", "--dst-prefix=b/", "-U" + context));
            switch (compare) {
                case UNSTAGED -> {
                }
                case STAGED -> args.add("--cached");
                case HEAD -> args.add("HEAD");
            }
            args.add("--");
            args.add(requirePath(path, "path"));
            return List.copyOf(args);
        }

        /** What {@link Git#blame} reads; the buffer's text goes to git's standard input. */
        public static List<String> blame(String path) {
            return List.of("--no-optional-locks", "blame", "--porcelain", "--contents", "-", "--",
                    requirePath(path, "path"));
        }

        // ------------------------------------------------------------ writes (task 4.4)

        /** Stages {@code paths} as they are on disk, deletions included. */
        public static List<String> stage(List<String> paths) {
            return withPaths(List.of("add", "-A"), paths);
        }

        /** Takes {@code paths} out of the index, back to HEAD. */
        public static List<String> unstage(List<String> paths) {
            return withPaths(List.of("restore", "--staged"), paths);
        }

        /** Puts {@code paths} on disk back as the index has them: what was changed since is lost. */
        public static List<String> restore(List<String> paths) {
            return withPaths(List.of("restore", "--worktree"), paths);
        }

        /** Deletes {@code paths}, files or folders git does not track (and does not ignore). */
        public static List<String> clean(List<String> paths) {
            return withPaths(List.of("clean", "-f", "-d", "-q"), paths);
        }

        /** {@link #unstage} before the first commit, when there is no HEAD to go back to: the files leave the index. */
        public static List<String> unstageUnborn(List<String> paths) {
            return withPaths(List.of("rm", "--cached", "-r", "-q", "--ignore-unmatch"), paths);
        }

        /** Applies the patch on standard input as {@code how} says. */
        public static List<String> apply(GitPort.Apply how) {
            return switch (how) {
                case STAGE -> List.of("apply", "--cached", "--whitespace=nowarn", "-");
                case UNSTAGE -> List.of("apply", "--cached", "-R", "--whitespace=nowarn", "-");
                case DISCARD -> List.of("apply", "-R", "--whitespace=nowarn", "-");
            };
        }

        /** Commits what is staged with the message on standard input, verbatim but for comment lines. */
        public static List<String> commit(boolean amend) {
            return amend ? List.of("commit", "--amend", "--cleanup=strip", "-F", "-")
                    : List.of("commit", "--cleanup=strip", "-F", "-");
        }

        /** Checks out {@code branch}, first creating it at HEAD with {@code create}. */
        public static List<String> switchTo(String branch, boolean create) {
            var name = requireBranch(branch);
            return create ? List.of("switch", "-c", name) : List.of("switch", name);
        }

        /** What {@link Git#history} reads for the whole repository: the last {@link Git#HISTORY_LIMIT} commits of HEAD. */
        public static final List<String> LOG = List.of("--no-optional-locks", "log", "-z", "--no-color", "--no-ext-diff",
                "--max-count=" + HISTORY_LIMIT, "--format=" + LOG_FORMAT);

        /**
         * What {@link Git#touched} reads: the files commit {@code oid} changed against its first parent (all of its
         * files for a commit without one), renames and copies found.
         */
        public static List<String> touched(String oid) {
            return List.of("--no-optional-locks", "show", "--no-color", "--no-ext-diff", "--format=", "-z", "-M",
                    "--name-status", "--diff-merges=first-parent", requireOid(oid));
        }

        /** Asks every remote for what it has, forgetting branches it no longer has. */
        public static final List<String> FETCH = List.of("fetch", "--all", "--prune");

        /** Brings the upstream's commits into the branch, only when that needs no merge commit. */
        public static final List<String> PULL = List.of("pull", "--ff-only");

        /** Sends {@code branch} to {@code remote}, setting it as the branch's upstream. */
        public static List<String> push(String remote, String branch) {
            return List.of("push", "--set-upstream", requireBranch(remote), requireBranch(branch));
        }

        /** Brings the upstream's commits in, putting the branch's own commits on top of them. */
        public static final List<String> PULL_REBASE = List.of("pull", "--rebase");

        /**
         * Sends {@code branch} to {@code remote} over what is there, only if the remote's branch is still where it was
         * last fetched: commits pushed by someone else since are never lost.
         */
        public static List<String> forcePush(String remote, String branch) {
            return List.of("push", "--force-with-lease", "--set-upstream", requireBranch(remote),
                    requireBranch(branch));
        }

        /** Puts every change aside, untracked files too, leaving the working tree as HEAD. */
        public static final List<String> STASH = List.of("stash", "push", "--include-untracked");

        /** Brings the newest stash back and drops it. */
        public static final List<String> STASH_POP = List.of("stash", "pop");

        /** Takes the last commit back, its changes staged again. */
        public static final List<String> UNCOMMIT = List.of("reset", "--soft", "HEAD~1");

        /** Adds a locked worktree at {@code at} on a new branch {@code branch} from {@code base}. */
        public static List<String> addWorktree(java.nio.file.Path at, String branch, String base) {
            return List.of("worktree", "add", "--lock", "-b", requireBranch(branch), "--", at.toString(),
                    requireBranch(base));
        }

        /** Removes the worktree at {@code at}; with {@code force}, even locked or with changes. */
        public static List<String> removeWorktree(java.nio.file.Path at, boolean force) {
            return force ? List.of("worktree", "remove", "--force", "--force", "--", at.toString())
                    : List.of("worktree", "remove", "--", at.toString());
        }

        private static List<String> withPaths(List<String> command, List<String> paths) {
            if (paths.isEmpty()) {
                throw new IllegalArgumentException("no paths");
            }
            var args = new ArrayList<>(command);
            args.add("--");
            paths.forEach(p -> args.add(requirePath(p, "path")));
            return List.copyOf(args);
        }

        /** A branch or revision name git would not read as an option, a range or a blank. */
        static String requireBranch(String name) {
            Objects.requireNonNull(name, "branch");
            if (name.isBlank() || name.startsWith("-") || name.chars().anyMatch(c -> c < 0x20 || c == ' ' || c == 0x7f)
                    || name.contains("..")) {
                throw new IllegalArgumentException("not a branch name: \"" + name + "\"");
            }
            return name;
        }
    }

    // ---------------------------------------------------------------- status

    /** What happened to a file on one side of the index, as a status letter. */
    public enum Change {
        UNMODIFIED('.'), MODIFIED('M'), TYPE_CHANGED('T'), ADDED('A'), DELETED('D'), RENAMED('R'), COPIED('C');

        private final char code;

        Change(char code) {
            this.code = code;
        }

        /** The letter git prints. */
        public char code() {
            return code;
        }

        /**
         * The change git means by {@code code}.
         *
         * @throws IllegalArgumentException for a letter that is not one
         */
        public static Change of(char code) {
            for (var c : values()) {
                if (c.code == code) {
                    return c;
                }
            }
            throw new IllegalArgumentException("not a status letter: '" + code + "'");
        }
    }

    /** How a merge left a file, as the two letters git prints. */
    public enum Conflict {
        BOTH_DELETED("DD"), ADDED_BY_US("AU"), DELETED_BY_THEM("UD"), ADDED_BY_THEM("UA"), DELETED_BY_US("DU"),
        BOTH_ADDED("AA"), BOTH_MODIFIED("UU");

        private final String code;

        Conflict(String code) {
            this.code = code;
        }

        /** The letters git prints. */
        public String code() {
            return code;
        }

        /**
         * The conflict git means by {@code code}.
         *
         * @throws IllegalArgumentException for letters that are not one
         */
        public static Conflict of(String code) {
            for (var c : values()) {
                if (c.code.equals(code)) {
                    return c;
                }
            }
            throw new IllegalArgumentException("not a conflict: \"" + code + "\"");
        }
    }

    /**
     * Where the working tree is.
     *
     * @param oid      the commit checked out, or {@code ""} before the first commit
     * @param branch   the branch checked out, or {@code ""} when detached
     * @param upstream the branch it follows ({@code origin/main}), or {@code ""}
     * @param ahead    commits on the branch and not on the upstream; 0 without an upstream
     * @param behind   commits on the upstream and not on the branch; 0 without an upstream
     */
    public record Head(String oid, String branch, String upstream, int ahead, int behind) {
        public Head {
            Objects.requireNonNull(oid, "oid");
            Objects.requireNonNull(branch, "branch");
            Objects.requireNonNull(upstream, "upstream");
            if (ahead < 0 || behind < 0 || upstream.isEmpty() && (ahead != 0 || behind != 0)) {
                throw new IllegalArgumentException("ahead " + ahead + ", behind " + behind + " of \"" + upstream + "\"");
            }
        }
    }

    /** A file git reports, its path relative to the working tree. */
    public sealed interface Entry permits Changed, Renamed, Unmerged, Untracked, Ignored {

        /** The file (for {@link Untracked} and {@link Ignored}, a folder ends with {@code /}). */
        String path();

        /** Whether the index differs from HEAD here: something to commit. */
        default boolean staged() {
            return switch (this) {
                case Changed c -> c.index() != Change.UNMODIFIED;
                case Renamed r -> r.index() != Change.UNMODIFIED;
                case Unmerged _, Untracked _, Ignored _ -> false;
            };
        }

        /** Whether the file on disk differs from the index (an untracked file does). */
        default boolean unstaged() {
            return switch (this) {
                case Changed c -> c.worktree() != Change.UNMODIFIED;
                case Renamed r -> r.worktree() != Change.UNMODIFIED;
                case Untracked _ -> true;
                case Unmerged _, Ignored _ -> false;
            };
        }
    }

    /**
     * A tracked file that changed ({@code 1} in porcelain v2).
     *
     * @param index    the index against HEAD (git's X)
     * @param worktree the working tree against the index (git's Y)
     */
    public record Changed(String path, Change index, Change worktree) implements Entry {
        public Changed {
            requirePath(path, "path");
            Objects.requireNonNull(index, "index");
            Objects.requireNonNull(worktree, "worktree");
            if (index == Change.UNMODIFIED && worktree == Change.UNMODIFIED || moved(index) || moved(worktree)) {
                throw new IllegalArgumentException(path + ": not a plain change: " + index + ", " + worktree);
            }
        }
    }

    /**
     * A file renamed or copied from {@code from} ({@code 2} in porcelain v2).
     *
     * @param index    the index against HEAD (git's X)
     * @param worktree the working tree against the index (git's Y)
     */
    public record Renamed(String path, String from, Change index, Change worktree) implements Entry {
        public Renamed {
            requirePath(path, "path");
            requirePath(from, "from");
            Objects.requireNonNull(index, "index");
            Objects.requireNonNull(worktree, "worktree");
            if (!moved(index) && !moved(worktree)) {
                throw new IllegalArgumentException(path + ": neither side renamed or copied: " + index + ", " + worktree);
            }
        }
    }

    /** A file a merge left in conflict ({@code u}). */
    public record Unmerged(String path, Conflict conflict) implements Entry {
        public Unmerged {
            requirePath(path, "path");
            Objects.requireNonNull(conflict, "conflict");
        }
    }

    /** A file or folder git does not track ({@code ?}). */
    public record Untracked(String path) implements Entry {
        public Untracked {
            requirePath(path, "path");
        }
    }

    /** A file or folder {@code .gitignore} leaves out ({@code !}; only when asked for). */
    public record Ignored(String path) implements Entry {
        public Ignored {
            requirePath(path, "path");
        }
    }

    /** A working tree's state: where it is, and every file that is not clean, in git's order. */
    public record Status(Head head, List<Entry> entries) {
        public Status {
            Objects.requireNonNull(head, "head");
            entries = List.copyOf(entries);
        }
    }

    /**
     * Reads {@code git status --porcelain=v2 -z --branch} ({@link Args#STATUS}). Headers it does not know (stash) are
     * skipped.
     *
     * @throws IllegalArgumentException when the output is not in that format, naming the record
     */
    public static Status status(String porcelain) {
        var fields = porcelain.split("\0", -1);
        String oid = "";
        String branch = "";
        String upstream = "";
        int ahead = 0;
        int behind = 0;
        var entries = new ArrayList<Entry>();
        for (int i = 0; i < fields.length; i++) {
            var f = fields[i];
            if (f.isEmpty()) {
                continue;
            }
            try {
                switch (f.charAt(0)) {
                    case '#' -> {
                        if (f.startsWith("# branch.oid ")) {
                            var v = f.substring("# branch.oid ".length());
                            oid = v.equals("(initial)") ? "" : v;
                        } else if (f.startsWith("# branch.head ")) {
                            var v = f.substring("# branch.head ".length());
                            branch = v.equals("(detached)") ? "" : v;
                        } else if (f.startsWith("# branch.upstream ")) {
                            upstream = f.substring("# branch.upstream ".length());
                        } else if (f.startsWith("# branch.ab ")) {
                            var ab = f.substring("# branch.ab ".length()).split(" ");
                            ahead = Integer.parseInt(ab[0].substring(1));
                            behind = Integer.parseInt(ab[1].substring(1));
                        }
                    }
                    case '1' -> {
                        var p = fields(f, 9);
                        entries.add(new Changed(p[8], Change.of(p[1].charAt(0)), Change.of(p[1].charAt(1))));
                    }
                    case '2' -> {
                        var p = fields(f, 10);
                        if (i + 1 >= fields.length) {
                            throw new IllegalArgumentException("no original path");
                        }
                        entries.add(new Renamed(p[9], fields[++i], Change.of(p[1].charAt(0)), Change.of(p[1].charAt(1))));
                    }
                    case 'u' -> {
                        var p = fields(f, 11);
                        entries.add(new Unmerged(p[10], Conflict.of(p[1])));
                    }
                    case '?' -> entries.add(new Untracked(f.substring(2)));
                    case '!' -> entries.add(new Ignored(f.substring(2)));
                    default -> throw new IllegalArgumentException("unknown record");
                }
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("not git status --porcelain=v2: \"" + f + "\"", e);
            }
        }
        return new Status(new Head(oid, branch, upstream, ahead, behind), entries);
    }

    private static final String NO_OID = "0".repeat(40);

    /** {@code status} as {@code git status --porcelain=v2 -z --branch} prints it (modes and object ids made up). */
    public static String render(Status status) {
        var out = new StringBuilder();
        var h = status.head();
        out.append("# branch.oid ").append(h.oid().isEmpty() ? "(initial)" : h.oid()).append('\0');
        out.append("# branch.head ").append(h.branch().isEmpty() ? "(detached)" : h.branch()).append('\0');
        if (!h.upstream().isEmpty()) {
            out.append("# branch.upstream ").append(h.upstream()).append('\0');
            out.append("# branch.ab +").append(h.ahead()).append(" -").append(h.behind()).append('\0');
        }
        for (var e : status.entries()) {
            switch (e) {
                case Changed(var path, var index, var worktree) -> out.append("1 ").append(index.code())
                        .append(worktree.code()).append(" N... 100644 100644 100644 ").append(NO_OID).append(' ')
                        .append(NO_OID).append(' ').append(path).append('\0');
                case Renamed(var path, var from, var index, var worktree) -> out.append("2 ").append(index.code())
                        .append(worktree.code()).append(" N... 100644 100644 100644 ").append(NO_OID).append(' ')
                        .append(NO_OID).append(' ').append(moved(index) ? index.code() : worktree.code())
                        .append("100 ").append(path).append('\0').append(from).append('\0');
                case Unmerged(var path, var conflict) -> out.append("u ").append(conflict.code())
                        .append(" N... 100644 100644 100644 100644 ").append(NO_OID).append(' ').append(NO_OID)
                        .append(' ').append(NO_OID).append(' ').append(path).append('\0');
                case Untracked(var path) -> out.append("? ").append(path).append('\0');
                case Ignored(var path) -> out.append("! ").append(path).append('\0');
            }
        }
        return out.toString();
    }

    private static String[] fields(String record, int count) {
        var p = record.split(" ", count);
        if (p.length != count || p[1].length() != 2) {
            throw new IllegalArgumentException("expected " + count + " fields");
        }
        return p;
    }

    private static boolean moved(Change c) {
        return c == Change.RENAMED || c == Change.COPIED;
    }

    // ---------------------------------------------------------------- tree tints

    /**
     * How the folder panel colours a file, and a folder by what is under it. Declared from the least to the most
     * urgent: a folder takes the most urgent of its files.
     */
    public enum Tint {
        CLEAN, IGNORED, UNTRACKED, ADDED, RENAMED, DELETED, MODIFIED, CONFLICTED;

        /** The more urgent of the two. Associative, with {@link #CLEAN} as identity. */
        public static Tint combine(Tint a, Tint b) {
            return a.compareTo(b) >= 0 ? a : b;
        }

        /** How {@code entry} colours its file. */
        public static Tint of(Entry entry) {
            return switch (entry) {
                case Unmerged _ -> CONFLICTED;
                case Untracked _ -> UNTRACKED;
                case Ignored _ -> IGNORED;
                case Renamed _ -> RENAMED;
                case Changed(var _, var index, var worktree) when index == Change.DELETED
                        || worktree == Change.DELETED -> DELETED;
                case Changed(var _, var index, var _) when index == Change.ADDED -> ADDED;
                case Changed _ -> MODIFIED;
            };
        }
    }

    /**
     * The tint of every path {@code status} names and of every folder above one ({@code "src"}, {@code "src/app"};
     * the root is {@code ""}). A folder entry's trailing {@code /} is dropped. Paths not in the map are clean.
     */
    public static Map<String, Tint> tints(Status status) {
        var out = new HashMap<String, Tint>();
        for (var e : status.entries()) {
            var tint = Tint.of(e);
            var path = e.path().endsWith("/") ? e.path().substring(0, e.path().length() - 1) : e.path();
            out.merge(path, tint, Tint::combine);
            for (int slash = path.lastIndexOf('/'); ; slash = path.lastIndexOf('/', slash - 1)) {
                out.merge(slash < 0 ? "" : path.substring(0, slash), tint, Tint::combine);
                if (slash < 0) {
                    break;
                }
            }
        }
        return Map.copyOf(out);
    }

    // ---------------------------------------------------------------- branches

    /**
     * A branch.
     *
     * @param ref      its full name ({@code refs/heads/main}, {@code refs/remotes/origin/main})
     * @param oid      the commit it points at
     * @param current  whether it is checked out here
     * @param upstream the branch it follows ({@code refs/remotes/origin/main}), or {@code ""}
     * @param ahead    commits on it and not on the upstream
     * @param behind   commits on the upstream and not on it
     * @param gone     whether the upstream was deleted
     */
    public record Branch(String ref, String oid, boolean current, String upstream, int ahead, int behind,
                         boolean gone) {
        public Branch {
            Objects.requireNonNull(ref, "ref");
            Objects.requireNonNull(oid, "oid");
            Objects.requireNonNull(upstream, "upstream");
            if (!ref.startsWith("refs/") || ref.contains("\n") || ref.contains("\0")) {
                throw new IllegalArgumentException("not a ref: \"" + ref + "\"");
            }
            if (ahead < 0 || behind < 0 || (upstream.isEmpty() || gone) && (ahead != 0 || behind != 0)
                    || upstream.isEmpty() && gone) {
                throw new IllegalArgumentException(ref + ": ahead " + ahead + ", behind " + behind + ", gone " + gone
                        + " of \"" + upstream + "\"");
            }
        }

        /** Whether it is a remote's ({@code refs/remotes/...}). */
        public boolean remote() {
            return ref.startsWith("refs/remotes/");
        }

        /** Its short name: {@code main}, {@code origin/main}. */
        public String name() {
            return ref.startsWith("refs/heads/") ? ref.substring("refs/heads/".length())
                    : remote() ? ref.substring("refs/remotes/".length()) : ref;
        }
    }

    /**
     * Reads what {@link Args#BRANCHES} prints. A remote's {@code HEAD} (which only names its default branch) is left out.
     *
     * @throws IllegalArgumentException when a line does not have the format's fields
     */
    public static List<Branch> branches(String output) {
        var out = new ArrayList<Branch>();
        for (var line : output.split("\n")) {
            if (line.isEmpty()) {
                continue;
            }
            var f = line.split("\0", -1);
            if (f.length != 5) {
                throw new IllegalArgumentException("not " + Args.BRANCH_FORMAT + ": \"" + line.replace('\0', '|') + "\"");
            }
            if (f[0].startsWith("refs/remotes/") && f[0].endsWith("/HEAD")) {
                continue;
            }
            int ahead = 0;
            int behind = 0;
            boolean gone = f[4].equals("gone");
            if (!gone && !f[4].isEmpty()) {
                for (var part : f[4].split(", ")) {
                    if (part.startsWith("ahead ")) {
                        ahead = Integer.parseInt(part.substring("ahead ".length()));
                    } else if (part.startsWith("behind ")) {
                        behind = Integer.parseInt(part.substring("behind ".length()));
                    } else {
                        throw new IllegalArgumentException("not a tracking state: \"" + f[4] + "\"");
                    }
                }
            }
            out.add(new Branch(f[0], f[1], f[2].equals("*"), f[3], ahead, behind, gone));
        }
        return List.copyOf(out);
    }

    /** {@code branches} as {@link Args#BRANCHES} prints them. */
    public static String renderBranches(List<Branch> branches) {
        var out = new StringBuilder();
        for (var b : branches) {
            var track = b.gone() ? "gone"
                    : b.ahead() > 0 && b.behind() > 0 ? "ahead " + b.ahead() + ", behind " + b.behind()
                    : b.ahead() > 0 ? "ahead " + b.ahead()
                    : b.behind() > 0 ? "behind " + b.behind() : "";
            out.append(b.ref()).append('\0').append(b.oid()).append('\0').append(b.current() ? '*' : ' ').append('\0')
                    .append(b.upstream()).append('\0').append(track).append('\n');
        }
        return out.toString();
    }

    // ---------------------------------------------------------------- worktrees

    /**
     * A checkout of a repository.
     *
     * @param path   its folder
     * @param oid    the commit it is on, or {@code ""} for a bare repository
     * @param branch the branch it is on ({@code main}), or {@code ""} when detached or bare
     * @param bare   whether it is the bare repository itself (no files)
     * @param locked whether {@code git worktree prune} must leave it alone
     */
    public record Worktree(Path path, String oid, String branch, boolean bare, boolean locked) {
        public Worktree {
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(oid, "oid");
            Objects.requireNonNull(branch, "branch");
            if (bare && !(oid.isEmpty() && branch.isEmpty())) {
                throw new IllegalArgumentException(path + ": a bare repository has no commit or branch checked out");
            }
        }
    }

    /**
     * Reads what {@link Args#WORKTREES} prints, the main checkout first.
     *
     * @throws IllegalArgumentException when an attribute comes before any {@code worktree} line
     */
    public static List<Worktree> worktrees(String output) {
        var out = new ArrayList<Worktree>();
        String path = null;
        String oid = "";
        String branch = "";
        boolean bare = false;
        boolean locked = false;
        for (var f : output.split("\0", -1)) {
            if (f.isEmpty()) {
                if (path != null) {
                    out.add(new Worktree(Path.of(path), oid, branch, bare, locked));
                }
                path = null;
                oid = "";
                branch = "";
                bare = false;
                locked = false;
            } else if (f.startsWith("worktree ")) {
                path = f.substring("worktree ".length());
            } else if (path == null) {
                throw new IllegalArgumentException("not git worktree list --porcelain -z: \"" + f + "\"");
            } else if (f.startsWith("HEAD ")) {
                oid = f.substring("HEAD ".length());
            } else if (f.startsWith("branch ")) {
                var ref = f.substring("branch ".length());
                branch = ref.startsWith("refs/heads/") ? ref.substring("refs/heads/".length()) : ref;
            } else if (f.equals("bare")) {
                bare = true;
            } else if (f.equals("locked") || f.startsWith("locked ")) {
                locked = true;
            }
        }
        if (path != null) {
            out.add(new Worktree(Path.of(path), oid, branch, bare, locked));
        }
        return List.copyOf(out);
    }

    /** {@code worktrees} as {@link Args#WORKTREES} prints them. */
    public static String renderWorktrees(List<Worktree> worktrees) {
        var out = new StringBuilder();
        for (var w : worktrees) {
            out.append("worktree ").append(w.path()).append('\0');
            if (w.bare()) {
                out.append("bare").append('\0');
            } else {
                out.append("HEAD ").append(w.oid()).append('\0');
                out.append(w.branch().isEmpty() ? "detached" : "branch refs/heads/" + w.branch()).append('\0');
            }
            if (w.locked()) {
                out.append("locked").append('\0');
            }
            out.append('\0');
        }
        return out.toString();
    }

    // ---------------------------------------------------------------- versions

    /** A version of a file to read: the index, or a commit ({@code HEAD}, a branch, an object id). */
    public sealed interface Rev permits Index, Ref {

        /** The last commit. */
        Ref HEAD = new Ref("HEAD");

        /** What is staged. */
        Index INDEX = new Index();

        /** The object name git reads {@code path} at: {@code :path}, {@code HEAD:path}. */
        default String object(String path) {
            return switch (this) {
                case Index _ -> ":" + path;
                case Ref(var name) -> name + ":" + path;
            };
        }
    }

    /** What is staged. */
    public record Index() implements Rev {
    }

    /** A commit, by any name git takes. */
    public record Ref(String name) implements Rev {
        public Ref {
            if (name.isEmpty() || name.contains(":") || name.startsWith("-")) {
                throw new IllegalArgumentException("not a revision: \"" + name + "\"");
            }
        }
    }

    /** Which two versions a diff compares. */
    public enum Compare {
        /** The index against the working tree: what {@code git add} would stage. */
        UNSTAGED,
        /** HEAD against the index: what a commit would record. */
        STAGED,
        /** HEAD against the working tree. */
        HEAD
    }

    // ---------------------------------------------------------------- blame

    /**
     * A commit, as blame names it.
     *
     * @param oid     its object id; all zeros for lines not committed yet
     * @param author  who wrote it
     * @param email   their address, without the angle brackets
     * @param time    when they wrote it
     * @param summary its message's first line
     */
    public record Commit(String oid, String author, String email, Instant time, String summary) {
        public Commit {
            Objects.requireNonNull(oid, "oid");
            Objects.requireNonNull(author, "author");
            Objects.requireNonNull(email, "email");
            Objects.requireNonNull(time, "time");
            Objects.requireNonNull(summary, "summary");
            if (oid.isEmpty() || (oid + author + email + summary).indexOf('\n') >= 0) {
                throw new IllegalArgumentException("not a commit: " + oid + " " + author + " " + summary);
            }
        }

        /** Whether the line is not committed yet (changed in the buffer or on disk). */
        public boolean uncommitted() {
            return oid.chars().allMatch(c -> c == '0');
        }
    }

    /**
     * Reads {@code git blame --porcelain} ({@link Args#blame}): the commit of each line, the first line first.
     *
     * @throws IllegalArgumentException when a line's commit is never described, or lines are missing
     */
    public static List<Commit> blame(String porcelain) {
        var known = new HashMap<String, Map<String, String>>();
        var byLine = new java.util.TreeMap<Integer, String>();
        String current = null;
        for (var line : porcelain.split("\n")) {
            if (line.isEmpty()) {
                continue;
            }
            if (line.charAt(0) == '\t') {
                current = null;
                continue;
            }
            if (current == null) {
                var h = line.split(" ");
                if (h.length < 3) {
                    throw new IllegalArgumentException("not a blame header: \"" + line + "\"");
                }
                current = h[0];
                byLine.put(Integer.parseInt(h[2]), current);
                known.computeIfAbsent(current, x -> new HashMap<>());
                continue;
            }
            int space = line.indexOf(' ');
            known.get(current).put(space < 0 ? line : line.substring(0, space), space < 0 ? "" : line.substring(space + 1));
        }
        var commits = new HashMap<String, Commit>();
        var out = new ArrayList<Commit>();
        int expected = 1;
        for (var e : byLine.entrySet()) {
            if (e.getKey() != expected++) {
                throw new IllegalArgumentException("blame skips to line " + e.getKey());
            }
            var oid = e.getValue();
            out.add(commits.computeIfAbsent(oid, o -> {
                var info = known.get(o);
                if (!info.containsKey("author") || !info.containsKey("author-time")) {
                    throw new IllegalArgumentException("commit " + o + " is never described");
                }
                var mail = info.getOrDefault("author-mail", "");
                if (mail.startsWith("<") && mail.endsWith(">")) {
                    mail = mail.substring(1, mail.length() - 1);
                }
                return new Commit(o, info.get("author"), mail,
                        Instant.ofEpochSecond(Long.parseLong(info.get("author-time"))), info.getOrDefault("summary", ""));
            }));
        }
        return List.copyOf(out);
    }

    /**
     * {@code lines} as {@code git blame --porcelain} prints them, each commit described once (where it first
     * appears; lines with the same object id must carry the same commit), line texts made up.
     */
    public static String renderBlame(List<Commit> lines) {
        var described = new HashMap<String, Commit>();
        var out = new StringBuilder();
        for (int k = 0; k < lines.size(); k++) {
            var c = lines.get(k);
            out.append(c.oid()).append(' ').append(k + 1).append(' ').append(k + 1).append(" 1\n");
            if (described.putIfAbsent(c.oid(), c) == null) {
                out.append("author ").append(c.author()).append('\n')
                        .append("author-mail <").append(c.email()).append(">\n")
                        .append("author-time ").append(c.time().getEpochSecond()).append('\n')
                        .append("author-tz +0000\n")
                        .append("summary ").append(c.summary()).append('\n')
                        .append("filename f\n");
            }
            out.append('\t').append("line ").append(k + 1).append('\n');
        }
        return out.toString();
    }

    // ---------------------------------------------------------------- remotes

    /**
     * A remote repository.
     *
     * @param name its name ({@code origin}), without white space
     * @param url  the address git fetches from, as {@code git remote -v} prints it (any {@code url.*.insteadOf} applied)
     */
    public record Remote(String name, String url) {
        public Remote {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(url, "url");
            if (name.isEmpty() || name.chars().anyMatch(Character::isWhitespace) || url.isBlank()
                    || url.indexOf('\n') >= 0 || url.indexOf('\t') >= 0 || !url.equals(url.strip())) {
                throw new IllegalArgumentException("not a remote: \"" + name + "\" \"" + url + "\"");
            }
        }
    }

    private static final java.util.regex.Pattern REMOTE_LINE =
            java.util.regex.Pattern.compile("([^\\s]+)\t(.*) \\((fetch|push)\\)");

    /**
     * Reads what {@link Args#REMOTES} prints: each remote once, by the address it fetches from, in the order git lists
     * them (by name). A remote that only pushes is left out.
     *
     * @throws IllegalArgumentException when a line is not {@code name TAB address (fetch)} or {@code (push)}
     */
    public static List<Remote> remotes(String output) {
        var out = new ArrayList<Remote>();
        for (var line : output.split("\n")) {
            if (line.isEmpty()) {
                continue;
            }
            var m = REMOTE_LINE.matcher(line);
            if (!m.matches()) {
                throw new IllegalArgumentException("not git remote -v: \"" + line + "\"");
            }
            if (m.group(3).equals("fetch")) {
                out.add(new Remote(m.group(1), m.group(2)));
            }
        }
        return List.copyOf(out);
    }

    /** {@code remotes} as {@link Args#REMOTES} prints them: a fetch line and a push line each. */
    public static String renderRemotes(List<Remote> remotes) {
        var out = new StringBuilder();
        for (var r : remotes) {
            out.append(r.name()).append('\t').append(r.url()).append(" (fetch)\n");
            out.append(r.name()).append('\t').append(r.url()).append(" (push)\n");
        }
        return out.toString();
    }

    /** The remote named {@code origin}, else the first one, else nothing. */
    public static java.util.Optional<Remote> origin(List<Remote> remotes) {
        return remotes.stream().filter(r -> r.name().equals("origin")).findFirst()
                .or(() -> remotes.stream().findFirst());
    }

    // ---------------------------------------------------------------- history

    /**
     * Reads what {@link Args#history} prints: the commits, newest first, as git lists them.
     *
     * @throws IllegalArgumentException when the fields are not five to a commit, or a time is not a number
     */
    public static List<Commit> history(String output) {
        var f = output.split("\0", -1);
        if (f.length % 5 != 1 || !f[f.length - 1].isEmpty()) {
            throw new IllegalArgumentException("not " + Args.LOG_FORMAT + " with -z: " + (f.length - 1) + " fields");
        }
        var out = new ArrayList<Commit>();
        for (int i = 0; i + 4 < f.length; i += 5) {
            out.add(new Commit(f[i], f[i + 1], f[i + 2], Instant.ofEpochSecond(Long.parseLong(f[i + 3])), f[i + 4]));
        }
        return List.copyOf(out);
    }

    /** {@code commits} as {@link Args#history} prints them. */
    public static String renderHistory(List<Commit> commits) {
        var out = new StringBuilder();
        for (var c : commits) {
            out.append(c.oid()).append('\0').append(c.author()).append('\0').append(c.email()).append('\0')
                    .append(c.time().getEpochSecond()).append('\0').append(c.summary()).append('\0');
        }
        return out.toString();
    }

    /**
     * A file one commit changed.
     *
     * @param status git's status: {@code A}, {@code M}, {@code D} or {@code T}, or {@code R} or {@code C} with a
     *               similarity score ({@code R100})
     * @param path   the file after the commit
     * @param from   the file before it: another path for a rename or a copy, else {@code path}
     */
    public record Touched(String status, String path, String from) {
        public Touched {
            Objects.requireNonNull(status, "status");
            requirePath(path, "path");
            requirePath(from, "from");
            if (!status.matches("[AMDT]|[RC]\\d{1,3}")) {
                throw new IllegalArgumentException("not a status: " + status);
            }
            if (!moved(status) && !from.equals(path)) {
                throw new IllegalArgumentException(status + " has one path: " + from + " " + path);
            }
        }

        /** The status's letter. */
        public char code() {
            return status.charAt(0);
        }

        private static boolean moved(String status) {
            return status.startsWith("R") || status.startsWith("C");
        }
    }

    /** What {@link Args#touched} prints, as {@link Touched} files in git's order. */
    public static List<Touched> touched(String output) {
        var f = output.split("\0", -1);
        if (!f[f.length - 1].isEmpty()) {
            throw new IllegalArgumentException("not --name-status with -z: it does not end in NUL");
        }
        var out = new ArrayList<Touched>();
        int i = 0;
        while (i < f.length - 1) {
            var status = f[i];
            if (status.startsWith("R") || status.startsWith("C")) {
                if (i + 2 > f.length - 2) {
                    throw new IllegalArgumentException("a rename without two paths");
                }
                out.add(new Touched(status, f[i + 2], f[i + 1]));
                i += 3;
            } else {
                if (i + 1 > f.length - 2) {
                    throw new IllegalArgumentException("a status without a path");
                }
                out.add(new Touched(status, f[i + 1], f[i + 1]));
                i += 2;
            }
        }
        return List.copyOf(out);
    }

    /** {@code files} as {@link Args#touched} prints them. */
    public static String renderTouched(List<Touched> files) {
        var out = new StringBuilder();
        for (var t : files) {
            out.append(t.status()).append('\0');
            if (Touched.moved(t.status())) {
                out.append(t.from()).append('\0');
            }
            out.append(t.path()).append('\0');
        }
        return out.toString();
    }

    // ---------------------------------------------------------------- shared

    static String requireOid(String oid) {
        Objects.requireNonNull(oid, "oid");
        if (!oid.matches("[0-9a-f]{4,64}")) {
            throw new IllegalArgumentException("not an object id: \"" + oid + "\"");
        }
        return oid;
    }

    static String requirePath(String path, String name) {
        Objects.requireNonNull(path, name);
        if (path.isEmpty() || path.indexOf('\0') >= 0) {
            throw new IllegalArgumentException(name + " is not a path: \"" + path + "\"");
        }
        return path;
    }
}
