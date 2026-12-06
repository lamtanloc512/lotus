package lotus.agent;

import java.io.BufferedOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;
import java.util.UUID;

/**
 * Writes a file so that a reader, or a crash, sees the old content or the new and never half of it.
 *
 * <p>The content goes to a temporary file in the target's folder, is forced to the disk, and is moved over the target
 * in one step (a plain replacing move where the file system has no atomic one). A failure at any point deletes the
 * temporary file and leaves the target as it was. Laws:
 *
 * <ul>
 *   <li>after {@code write}, the target holds exactly what the body wrote;
 *   <li>when the body or the disk fails, the target is unchanged and no temporary file remains;
 *   <li>an existing target keeps its POSIX permissions, and a target that is a symbolic link stays a link: the file it
 *       points at is replaced;
 *   <li>{@code writePrivate} creates the file readable and writable by its owner only, from the first byte.
 * </ul>
 */
public final class AtomicFile {

    private static final Set<PosixFilePermission> OWNER_ONLY = PosixFilePermissions.fromString("rw-------");
    private static final Set<PosixFilePermission> OWNER_FOLDER = PosixFilePermissions.fromString("rwx------");

    private AtomicFile() {}

    /** What fills the file: it writes to {@code out} and must not close it. */
    @FunctionalInterface
    public interface Body {
        void write(OutputStream out) throws IOException;
    }

    /** Writes {@code text} as UTF-8; see {@link #write}. */
    public static Path writeString(Path target, CharSequence text) throws IOException {
        return write(target, out -> out.write(text.toString().getBytes(StandardCharsets.UTF_8)));
    }

    /** Writes {@code bytes}; see {@link #write}. */
    public static Path writeBytes(Path target, byte[] bytes) throws IOException {
        return write(target, out -> out.write(bytes));
    }

    /** Writes {@code text} as UTF-8 to a file only its owner can read; see {@link #writePrivate}. */
    public static Path writePrivateString(Path target, CharSequence text) throws IOException {
        return writePrivate(target, out -> out.write(text.toString().getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * Replaces {@code target} (and its folders, if missing) with what {@code body} writes. A new file gets the
     * permissions the system gives a new file; an existing one keeps its own.
     *
     * @return {@code target}
     * @throws IOException what the body or the disk said; the target is then untouched
     */
    public static Path write(Path target, Body body) throws IOException {
        return replace(target, body, false);
    }

    /**
     * As {@link #write}, but the file is created owner-only (mode 600) before anything is written to it, and an
     * existing target is made owner-only too. On a file system without POSIX permissions it is as {@link #write}.
     */
    public static Path writePrivate(Path target, Body body) throws IOException {
        return replace(target, body, true);
    }

    /** Creates {@code folder} and its parents, each new one owner-only (mode 700) where the file system has modes. */
    public static Path privateFolders(Path folder) throws IOException {
        var absolute = folder.toAbsolutePath();
        if (Files.isDirectory(absolute)) {
            return folder;
        }
        var parent = absolute.getParent();
        if (parent != null) {
            privateFolders(parent);
        }
        try {
            if (posix(absolute)) {
                Files.createDirectory(absolute, PosixFilePermissions.asFileAttribute(OWNER_FOLDER));
            } else {
                Files.createDirectory(absolute);
            }
        } catch (FileAlreadyExistsException e) {
            if (!Files.isDirectory(absolute)) {
                throw e;
            }
        }
        return folder;
    }

    private static Path replace(Path target, Body body, boolean owner) throws IOException {
        var real = Files.exists(target) ? target.toRealPath() : target.toAbsolutePath();
        var folder = real.getParent();
        Files.createDirectories(folder);
        Set<PosixFilePermission> kept = null;
        if (posix(folder)) {
            kept = owner ? OWNER_ONLY : Files.isRegularFile(real) ? Files.getPosixFilePermissions(real) : null;
        }
        var temp = create(folder, real.getFileName().toString(), owner);
        try {
            try (var channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                var out = new Flushing(new BufferedOutputStream(Channels.newOutputStream(channel), 1 << 16));
                body.write(out);
                out.flush();
                channel.force(true);
            }
            if (kept != null && !owner) {
                Files.setPosixFilePermissions(temp, kept);
            }
            move(temp, real);
        } finally {
            Files.deleteIfExists(temp);
        }
        return target;
    }

    private static Path create(Path folder, String name, boolean owner) throws IOException {
        while (true) {
            var temp = folder.resolve("." + name + "." + UUID.randomUUID().toString().substring(0, 8) + ".tmp");
            try {
                if (owner) {
                    return Files.createFile(temp, PosixFilePermissions.asFileAttribute(OWNER_ONLY));
                }
                return Files.createFile(temp, new FileAttribute<?>[0]);
            } catch (FileAlreadyExistsException e) {
                // another name
            }
        }
    }

    private static void move(Path temp, Path real) throws IOException {
        try {
            Files.move(temp, real, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, real, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static boolean posix(Path inFolder) {
        return inFolder.getFileSystem().supportedFileAttributeViews().contains("posix");
    }

    private static final class Flushing extends FilterOutputStream {
        Flushing(OutputStream out) {
            super(out);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
        }

        @Override
        public void close() throws IOException {
            flush();
        }
    }
}
