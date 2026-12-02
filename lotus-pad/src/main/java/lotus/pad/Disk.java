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

    /** Text files larger than this are not opened: an editor this simple keeps the whole text in memory. */
    static final long MAX_BYTES = 16L << 20;

    /**
     * Pictures larger than this on disk are not shown: their bytes stay in memory while the tab is open. A larger
     * file opens as {@link Other}, saying so.
     */
    static final long MAX_PICTURE_BYTES = 64L << 20;

    /**
     * Pictures with more pixels than this are not shown: decoded, each pixel takes four bytes (200 MB here). A
     * larger one opens as {@link Other}, saying so.
     */
    static final long MAX_PICTURE_PIXELS = 50_000_000;

    /** How many bytes of a file too large to read are read to tell what it is. */
    private static final int HEAD = 64 << 10;

    /** What an {@link Other} says of a file that is neither text nor a picture. */
    static final String CANNOT_SHOW = "Lotuspad cannot show this kind of file.";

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

    /** What a file holds, as Lotuspad shows it: text, a picture, or something it cannot show. */
    public sealed interface Contents permits Text, Picture, Other {
    }

    /** A file's text and how its lines ended. */
    public record Text(String text, Eol eol) implements Contents {
    }

    /**
     * A picture: a PNG, JPEG, GIF, WebP or BMP, told by its first bytes, whatever its name.
     *
     * @param image the picture, read once
     * @param size  the file's size in bytes
     */
    public record Picture(lotus.api.Image image, long size) implements Contents {
    }

    /**
     * A file Lotuspad does not show: not UTF-8 text and not a picture it knows (an archive, a font, a PDF), or too
     * large.
     *
     * @param size the file's size in bytes
     * @param why  a sentence that says why it is not shown
     */
    public record Other(long size, String why) implements Contents {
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
     * What a file holds: a picture when its first bytes say so (whatever its name), else UTF-8 text with
     * {@code \n} line ends (remembering whether it used CRLF), else {@link Other}. A file over the limits
     * ({@link #MAX_BYTES} of text, {@link #MAX_PICTURE_BYTES} or {@link #MAX_PICTURE_PIXELS} of picture) is
     * {@link Other} too, saying which limit.
     *
     * @throws IOException if it cannot be read: gone, a folder, no permission
     */
    static Contents read(Path file) throws IOException {
        long size = Files.size(file);
        if (size > MAX_PICTURE_BYTES) {
            byte[] head;
            try (var in = Files.newInputStream(file)) {
                head = in.readNBytes(HEAD);
            }
            return lotus.api.Image.of(head)
                    .map(i -> new Other(size, "This " + i.format().label() + " picture is larger than the "
                            + (MAX_PICTURE_BYTES >> 20) + " MB Lotuspad shows."))
                    .orElseGet(() -> tooLarge(size));
        }
        var bytes = Files.readAllBytes(file);
        var picture = lotus.api.Image.of(bytes);
        if (picture.isPresent()) {
            var i = picture.get();
            return (long) i.width() * i.height() > MAX_PICTURE_PIXELS
                    ? new Other(size, "This " + i.format().label() + " picture is " + i.width() + " \u00d7 " + i.height()
                            + " pixels, more than the " + MAX_PICTURE_PIXELS / 1_000_000 + " million Lotuspad shows.")
                    : new Picture(i, size);
        }
        if (size > MAX_BYTES) {
            return tooLarge(size);
        }
        String raw;
        try {
            raw = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return new Other(size, CANNOT_SHOW);
        }
        if (raw.indexOf('\0') >= 0) {
            return new Other(size, CANNOT_SHOW);
        }
        var eol = raw.contains("\r\n") ? Eol.CRLF : Eol.LF;
        return new Text(raw.replace("\r\n", "\n").replace('\r', '\n'), eol);
    }

    private static Other tooLarge(long size) {
        return new Other(size, "Lotuspad opens text files up to " + (MAX_BYTES >> 20) + " MB.");
    }

    /** Writes {@code text} as UTF-8 with {@code eol} line ends, creating folders as needed. */
    static Path write(Path file, String text, Eol eol) throws IOException {
        if (file.getParent() != null) {
            Files.createDirectories(file.getParent());
        }
        Files.writeString(file, eol == Eol.LF ? text : text.replace("\n", eol.bytes), StandardCharsets.UTF_8);
        return file;
    }

    /**
     * Applies {@code edits} to a file as it is on disk and writes exactly the result: no line end is converted
     * and nothing outside the edited ranges changes, whatever the file's line ends (the positions are counted
     * as the protocol counts them, see {@link Lsp#index}; a byte order mark stays where it is and is not
     * counted). For a file that is not open in the editor, where {@link #read} and {@link #write} would
     * normalise it.
     *
     * @throws IOException if it is not valid UTF-8 (it is left untouched) or cannot be read or written
     */
    static void edit(Path file, List<Lsp.Edit> edits) throws IOException {
        String raw;
        try {
            raw = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(Files.readAllBytes(file))).toString();
        } catch (CharacterCodingException e) {
            throw new IOException("not valid UTF-8 text");
        }
        Files.write(file, Lsp.apply(raw, edits).getBytes(StandardCharsets.UTF_8));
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

    // ---- what the folder panel's menus do --------------------------------------------------------

    /** Makes an empty file {@code file}, and its folders; fails if it exists. */
    static Path create(Path file) throws IOException {
        if (file.getParent() != null) {
            Files.createDirectories(file.getParent());
        }
        return Files.createFile(file);
    }

    /** Makes folder {@code folder} and those above it; fails if a file is in the way. */
    static Path folder(Path folder) throws IOException {
        return Files.createDirectories(folder);
    }

    /** Renames {@code from} to {@code to} (a file or a whole folder); fails if {@code to} exists. */
    static Path rename(Path from, Path to) throws IOException {
        if (to.getParent() != null) {
            Files.createDirectories(to.getParent());
        }
        return Files.move(from, to);
    }

    /** A copy of {@code path} beside it, named {@code name copy.ext} (then {@code name copy 2.ext}, ...). */
    static Path duplicate(Path path) throws IOException {
        var name = path.getFileName().toString();
        int dot = Files.isDirectory(path) ? -1 : name.lastIndexOf('.');
        var base = dot > 0 ? name.substring(0, dot) : name;
        var ext = dot > 0 ? name.substring(dot) : "";
        var target = path.resolveSibling(base + " copy" + ext);
        for (int n = 2; Files.exists(target); n++) {
            target = path.resolveSibling(base + " copy " + n + ext);
        }
        var to = target;
        if (Files.isDirectory(path)) {
            try (var walk = Files.walk(path)) {
                for (var p : (Iterable<Path>) walk::iterator) {
                    Files.copy(p, to.resolve(path.relativize(p).toString()));
                }
            }
        } else {
            Files.copy(path, to);
        }
        return to;
    }

    /** Deletes {@code path}, and everything in it if it is a folder. Not to the Trash: gone. */
    static Path delete(Path path) throws IOException {
        try (var walk = Files.walk(path)) {
            for (var p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(p);
            }
        }
        return path;
    }

    /** Adds {@code path} (relative to {@code root}) to {@code root/.gitignore}, unless a line already names it. */
    static Path ignore(Path root, Path path) throws IOException {
        var file = root.resolve(".gitignore");
        var line = "/" + root.relativize(path).toString().replace('\\', '/') + (Files.isDirectory(path) ? "/" : "");
        var text = Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : "";
        if (text.lines().anyMatch(l -> l.strip().equals(line))) {
            return file;
        }
        var out = text.isEmpty() || text.endsWith("\n") ? text + line + "\n" : text + "\n" + line + "\n";
        Files.writeString(file, out, StandardCharsets.UTF_8);
        return file;
    }
}
