package lotus.agent.setup;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.UUID;

/**
 * Writes a run's files ({@link Projection.Files}) in a folder named by their key, once: a folder holds the same files
 * for as long as it lives, so a run whose set did not change finds it ready. The target may add files of its own
 * there (Codex keeps its state in its {@code CODEX_HOME}); they stay. A link that cannot be made (Windows without the
 * right) is a copy. Engine: reads and writes the disk; safe to call from several threads.
 */
public final class RunFolder {

    private RunFolder() {
    }

    /** The mark a finished folder holds. */
    static final String READY = ".lotus-ready";

    /** The folder of {@code files} under {@code base}, written if it was not. */
    public static Path write(Path base, Projection.Files files) throws IOException {
        var dir = base.resolve(files.key());
        if (Files.isRegularFile(dir.resolve(READY))) {
            return dir;
        }
        Files.createDirectories(base);
        var staging = base.resolve("." + files.key() + "-" + UUID.randomUUID());
        try {
            for (var e : files.files().entrySet()) {
                var target = staging.resolve(e.getKey());
                Files.createDirectories(target.getParent());
                switch (e.getValue()) {
                    case Projection.File.Text(var text) -> Files.writeString(target, text);
                    case Projection.File.Link(var to) -> link(target, to);
                }
            }
            Files.writeString(staging.resolve(READY), files.key() + "\n");
            if (Files.exists(dir, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(dir.resolve(READY))) {
                delete(dir); // a write that did not finish
            }
            try {
                Files.move(staging, dir, StandardCopyOption.ATOMIC_MOVE);
            } catch (FileAlreadyExistsException | java.nio.file.DirectoryNotEmptyException e) {
                if (!Files.isRegularFile(dir.resolve(READY))) {
                    throw e;
                }
            }
        } finally {
            delete(staging);
        }
        return dir;
    }

    private static void link(Path at, Path to) throws IOException {
        try {
            Files.createSymbolicLink(at, to.toAbsolutePath());
        } catch (UnsupportedOperationException | IOException e) {
            if (!Files.exists(to)) {
                return;
            }
            copy(to, at);
        }
    }

    private static void copy(Path from, Path to) throws IOException {
        try (var walk = Files.walk(from)) {
            for (var p : (Iterable<Path>) walk::iterator) {
                var target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(p, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    /**
     * Puts {@code name} of a Codex run folder {@code dir} back as a link to {@code own}'s: Codex may write its
     * {@code auth.json} anew instead of through the link when it refreshes a token. A newer copy goes back to
     * {@code own} first (written beside it, then moved), so {@code codex} in a terminal stays signed in.
     */
    public static void heal(Path dir, Path own, String name) throws IOException {
        var here = dir.resolve(name);
        var theirs = own.resolve(name);
        if (!Files.exists(here, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(here) || Files.isDirectory(here)) {
            return;
        }
        if (!Files.exists(theirs) || Files.getLastModifiedTime(here).compareTo(Files.getLastModifiedTime(theirs)) > 0) {
            var next = theirs.resolveSibling(name + "." + UUID.randomUUID() + ".tmp");
            Files.copy(here, next, StandardCopyOption.COPY_ATTRIBUTES);
            Files.move(next, theirs, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }
        var aside = dir.resolve("." + name + "." + UUID.randomUUID());
        Files.move(here, aside, StandardCopyOption.ATOMIC_MOVE);
        try {
            Files.createSymbolicLink(here, theirs.toAbsolutePath());
            Files.deleteIfExists(aside);
        } catch (UnsupportedOperationException | IOException e) {
            Files.move(aside, here, StandardCopyOption.ATOMIC_MOVE);
        }
    }

    private static void delete(Path p) {
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (var walk = Files.walk(p)) {
            for (var f : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(f);
            }
        } catch (IOException e) {
            System.err.println("lotuspad: could not remove " + p + ": " + e.getMessage());
        }
    }
}
