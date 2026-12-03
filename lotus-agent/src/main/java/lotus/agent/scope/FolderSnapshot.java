package lotus.agent.scope;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import lotus.agent.AgentEvent;

/**
 * What a shell command changed in the folder ({@code sed -i}, {@code git checkout}, a code generator): the
 * folder's files are listed with their size and time before the command and again after it, and each text file
 * that changed becomes a {@link AgentEvent.FileChanged}. A file's text before the command comes from
 * {@code git stash create}, which records the working tree as a commit without touching it, so tracked files have
 * their real text before; a new file had none; a changed file git does not track is named but has no diff.
 * Build output and hidden folders are not listed, as the tools do not read them. Engine: reads the disk and runs
 * git; the comparison ({@link #changed}) is pure.
 */
public final class FolderSnapshot {

    /** The most files listed; a larger folder is listed this far. */
    static final int MAX_FILES = 50_000;
    /** The largest file whose text is compared. */
    static final long MAX_SIZE = 2_000_000;

    private static final Set<String> SKIPPED = Set.of(".git", "node_modules", "target", "build", "dist", ".gradle",
            ".idea", ".venv", "venv", "__pycache__", "out");

    /** A file's size and last change (in microseconds), which tell whether it changed. */
    record Stamp(long size, long modified) {
    }

    private final Path root;
    private final Map<String, Stamp> files;
    private final Optional<String> commit;

    private FolderSnapshot(Path root, Map<String, Stamp> files, Optional<String> commit) {
        this.root = root;
        this.files = Map.copyOf(files);
        this.commit = commit;
    }

    /** The folder {@code root} as it is now. */
    public static FolderSnapshot take(Path root) {
        var dir = root.toAbsolutePath().normalize();
        return new FolderSnapshot(dir, list(dir), git(dir, "stash", "create").or(() -> git(dir, "rev-parse", "HEAD")));
    }

    /**
     * The files that were added, removed or changed between {@code before} and {@code after}, sorted. Pure.
     */
    static List<String> changed(Map<String, Stamp> before, Map<String, Stamp> after) {
        var out = new TreeSet<String>();
        for (var e : after.entrySet()) {
            if (!e.getValue().equals(before.get(e.getKey()))) {
                out.add(e.getKey());
            }
        }
        for (var k : before.keySet()) {
            if (!after.containsKey(k)) {
                out.add(k);
            }
        }
        return List.copyOf(out);
    }

    /**
     * What changed since this snapshot: a {@link AgentEvent.FileChanged} for each text file whose text before is
     * known, and the paths of the others (changed, but git does not have their text before, or they are not
     * text).
     */
    public Changes since() {
        var now = list(root);
        var events = new ArrayList<AgentEvent.FileChanged>();
        var unknown = new ArrayList<String>();
        for (var path : changed(files, now)) {
            var after = now.containsKey(path) ? read(root.resolve(path)) : Optional.of("");
            Optional<String> before = files.containsKey(path)
                    ? commit.flatMap(c -> git(root, new String[] {"show", c + ":./" + path}, true)) : Optional.of("");
            if (after.isPresent() && before.isPresent()) {
                if (!before.get().equals(after.get())) {
                    events.add(new AgentEvent.FileChanged(path, before.get(), after.get()));
                } else if (!files.containsKey(path) && now.containsKey(path)) {
                    unknown.add(path); // a new empty file: nothing to diff, but it exists
                }
            } else {
                unknown.add(path);
            }
        }
        return new Changes(events, unknown);
    }

    /**
     * What a command changed.
     *
     * @param files   the text files with their text before and after
     * @param unknown files that changed but whose text before (or after) cannot be had
     */
    public record Changes(List<AgentEvent.FileChanged> files, List<String> unknown) {
        public Changes {
            files = List.copyOf(files);
            unknown = List.copyOf(unknown);
        }

        /** A line for the tool's output naming what changed, or {@code ""}. */
        public String note() {
            var names = new ArrayList<String>();
            files.forEach(f -> names.add(f.path()));
            names.addAll(unknown);
            return names.isEmpty() ? "" : NOTE + String.join(", ", names);
        }

        /** What {@link #note} starts with. */
        public static final String NOTE = "Files changed by the command: ";

        /**
         * The files a command's output names in its {@link #note}, in order; empty when it has none. A name that
         * itself holds a comma and a space is cut there. Pure; the law is that the names of a note read back.
         */
        public static List<String> named(String output) {
            int at = output.lastIndexOf(NOTE);
            if (at < 0 || at > 0 && output.charAt(at - 1) != '\n') {
                return List.of();
            }
            var line = output.substring(at + NOTE.length()).lines().findFirst().orElse("");
            return line.isBlank() ? List.of() : List.of(line.split(", "));
        }
    }

    private static Map<String, Stamp> list(Path root) {
        var out = new HashMap<String, Stamp>();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    var name = dir.getFileName() == null ? "" : dir.getFileName().toString();
                    return !dir.equals(root) && (SKIPPED.contains(name) || name.startsWith("."))
                            ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (attrs.isRegularFile()) {
                        out.put(root.relativize(file).toString().replace('\\', '/'),
                                new Stamp(attrs.size(), attrs.lastModifiedTime().to(TimeUnit.MICROSECONDS)));
                    }
                    return out.size() >= MAX_FILES ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            // what was listed so far
        }
        return out;
    }

    /** The file's text, unless it is too large or not UTF-8 text. */
    private static Optional<String> read(Path file) {
        try {
            if (Files.size(file) > MAX_SIZE) {
                return Optional.empty();
            }
            var bytes = Files.readAllBytes(file);
            for (byte b : bytes) {
                if (b == 0) {
                    return Optional.empty(); // binary
                }
            }
            return Optional.of(StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString());
        } catch (CharacterCodingException e) {
            return Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /** Git's output for {@code args} in {@code root}, stripped; empty when git fails or says nothing. */
    private static Optional<String> git(Path root, String... args) {
        return git(root, args, false).map(String::strip).filter(t -> !t.isEmpty());
    }

    private static Optional<String> git(Path root, String[] args, boolean exact) {
        var command = new ArrayList<String>();
        command.addAll(List.of("git", "--no-optional-locks"));
        command.addAll(List.of(args));
        return run(command, root, GIT_LIMIT);
    }

    /** The longest a git command may take: a hung one (a lock, a dead network drive) must not hold a turn up. */
    static final java.time.Duration GIT_LIMIT = java.time.Duration.ofSeconds(20);

    /**
     * What {@code command} prints in {@code dir}, or nothing when it fails or takes longer than {@code limit}, in
     * which case it is killed. The output is read on its own thread, so a process that never ends cannot hold this
     * one up.
     */
    public static Optional<String> run(List<String> command, Path dir, java.time.Duration limit) {
        Process p = null;
        try {
            p = new ProcessBuilder(command).directory(dir.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            p.getOutputStream().close();
            var process = p;
            var out = new java.util.concurrent.CompletableFuture<byte[]>();
            Thread.ofVirtual().start(() -> {
                try {
                    out.complete(process.getInputStream().readAllBytes());
                } catch (IOException e) {
                    out.complete(new byte[0]);
                }
            });
            if (!p.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS)) {
                p.destroyForcibly();
                return Optional.empty();
            }
            var bytes = out.get(limit.toMillis(), TimeUnit.MILLISECONDS);
            return p.exitValue() == 0 ? Optional.of(new String(bytes, StandardCharsets.UTF_8)) : Optional.empty();
        } catch (IOException | java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            if (p != null) {
                p.destroyForcibly();
            }
            return Optional.empty();
        } catch (InterruptedException e) {
            if (p != null) {
                p.destroyForcibly();
            }
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    /** The folder this is a snapshot of. */
    public Path root() {
        return Objects.requireNonNull(root);
    }
}
