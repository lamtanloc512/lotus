package lotus.pad;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * The editor's file work, as plain blocking functions. The program never calls them: it returns commands
 * that run them on virtual threads and turn the result (or the exception) into a message.
 */
public final class Disk {

    private Disk() {
    }

    /** Files larger than this are not opened: an editor this simple keeps the whole text in memory. */
    static final long MAX_BYTES = 16L << 20;

    /** Folders that are never listed for quick open: build output and version control. */
    static final Set<String> SKIPPED = Set.of(".git", ".hg", ".svn", "node_modules", "target", "build", ".gradle",
            ".idea", "out", "dist", ".DS_Store");

    /** An entry of a folder. */
    public record Entry(Path path, boolean folder) {
        /** Its file name. */
        public String name() {
            return path.getFileName() == null ? path.toString() : path.getFileName().toString();
        }
    }

    /** A file's text and how its lines ended. */
    public record Loaded(String text, Eol eol) {
    }

    /** How lines end in a file. */
    public enum Eol {
        LF("LF", "\n"), CRLF("CRLF", "\r\n");

        private final String label;
        private final String bytes;

        Eol(String label, String bytes) {
            this.label = label;
            this.bytes = bytes;
        }

        /** How the status bar names it. */
        public String label() {
            return label;
        }
    }

    /** The folder's entries: folders first, then files, each by name; hidden entries left out. */
    static List<Entry> list(Path folder) throws IOException {
        try (var stream = Files.list(folder)) {
            return stream.filter(p -> !p.getFileName().toString().startsWith("."))
                    .map(p -> new Entry(p, Files.isDirectory(p)))
                    .sorted(Comparator.comparing((Entry e) -> !e.folder())
                            .thenComparing(e -> e.name().toLowerCase(java.util.Locale.ROOT)))
                    .toList();
        }
    }

    /**
     * A file as UTF-8 text with {@code \n} line ends (remembering whether it used CRLF).
     *
     * @throws IOException if it is too large, not UTF-8 text, or unreadable
     */
    static Loaded read(Path file) throws IOException {
        long size = Files.size(file);
        if (size > MAX_BYTES) {
            throw new IOException(file.getFileName() + " is " + (size >> 20) + " MB; Lotuspad opens files up to "
                    + (MAX_BYTES >> 20) + " MB");
        }
        String raw;
        try {
            raw = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(Files.readAllBytes(file)))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new IOException(file.getFileName() + " is not UTF-8 text");
        }
        if (raw.indexOf('\0') >= 0) {
            throw new IOException(file.getFileName() + " looks binary");
        }
        var eol = raw.contains("\r\n") ? Eol.CRLF : Eol.LF;
        return new Loaded(raw.replace("\r\n", "\n").replace('\r', '\n'), eol);
    }

    /** Writes {@code text} as UTF-8 with {@code eol} line ends, creating folders as needed. */
    static Path write(Path file, String text, Eol eol) throws IOException {
        if (file.getParent() != null) {
            Files.createDirectories(file.getParent());
        }
        Files.writeString(file, eol == Eol.LF ? text : text.replace("\n", eol.bytes), StandardCharsets.UTF_8);
        return file;
    }

    /** Every file under {@code root} (up to {@code limit}), skipping {@link #SKIPPED} and hidden folders. */
    static List<Path> index(Path root, int limit) throws IOException {
        var out = new ArrayList<Path>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                var name = dir.getFileName() == null ? "" : dir.getFileName().toString();
                boolean hidden = !dir.equals(root) && (name.startsWith(".") || SKIPPED.contains(name));
                return hidden ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (!file.getFileName().toString().startsWith(".")) {
                    out.add(file);
                }
                return out.size() >= limit ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) {
                return FileVisitResult.CONTINUE;
            }
        });
        out.sort(Comparator.comparing(p -> root.relativize(p).toString()));
        return out;
    }
}
