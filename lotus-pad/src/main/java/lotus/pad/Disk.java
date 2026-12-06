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

    /**
     * Whether a text file of {@code size} bytes fits in memory: its text is held whole, as a rope of UTF-16
     * chunks (up to twice its bytes), so a file over a quarter of the heap Java may use is not opened (task 1.14
     * removed the fixed 16 MB limit).
     */
    static boolean fits(long size) {
        return size <= Runtime.getRuntime().maxMemory() / 4;
    }

    /** How much text is encoded or written at a time: a slice of a rope, never the whole text as one string. */
    private static final int SLICE = 1 << 16;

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

    /**
     * A file's text, how its lines ended and the character set it was read in (task 1.13).
     *
     * @param encoding a Java charset name: {@link #UTF_8}, or the one a file that is not UTF-8 was read in
     */
    public record Text(lotus.api.Rope text, Eol eol, String encoding) implements Contents {
        public Text {
            java.util.Objects.requireNonNull(text, "text");
            java.util.Objects.requireNonNull(eol, "eol");
            java.util.Objects.requireNonNull(encoding, "encoding");
        }

        /** {@code text}, a string, read in {@code encoding}. */
        public Text(String text, Eol eol, String encoding) {
            this(lotus.api.Rope.of(text), eol, encoding);
        }

        /** UTF-8 text. */
        public Text(String text, Eol eol) {
            this(text, eol, UTF_8);
        }
    }

    /** The charset name of UTF-8, which Lotuspad reads first and writes new files in. */
    static final String UTF_8 = "UTF-8";

    /** What a text that is not UTF-8 and has no byte order mark is read as: Windows' Western code page. */
    static final String FALLBACK = "windows-1252";

    /**
     * A character set a file can be reopened or saved in: its Java name and how people know it.
     *
     * @param charset the Java charset name
     * @param label   the name shown: the region, then the charset ({@code Western (Windows 1252)})
     */
    record Encoding(String charset, String label) {
    }

    /** The character sets offered, Unicode first, those this Java lacks left out. */
    static final List<Encoding> ENCODINGS = java.util.stream.Stream.of(
                    new Encoding(UTF_8, "Unicode (UTF-8)"),
                    new Encoding("UTF-16LE", "Unicode (UTF-16 LE)"),
                    new Encoding("UTF-16BE", "Unicode (UTF-16 BE)"),
                    new Encoding("windows-1252", "Western (Windows 1252)"),
                    new Encoding("ISO-8859-1", "Western (ISO 8859-1)"),
                    new Encoding("ISO-8859-15", "Western (ISO 8859-15)"),
                    new Encoding("x-MacRoman", "Western (Mac Roman)"),
                    new Encoding("windows-1250", "Central European (Windows 1250)"),
                    new Encoding("ISO-8859-2", "Central European (ISO 8859-2)"),
                    new Encoding("windows-1251", "Cyrillic (Windows 1251)"),
                    new Encoding("KOI8-R", "Cyrillic (KOI8-R)"),
                    new Encoding("windows-1253", "Greek (Windows 1253)"),
                    new Encoding("windows-1254", "Turkish (Windows 1254)"),
                    new Encoding("windows-1255", "Hebrew (Windows 1255)"),
                    new Encoding("windows-1256", "Arabic (Windows 1256)"),
                    new Encoding("windows-1257", "Baltic (Windows 1257)"),
                    new Encoding("windows-1258", "Vietnamese (Windows 1258)"),
                    new Encoding("x-windows-874", "Thai (Windows 874)"),
                    new Encoding("Shift_JIS", "Japanese (Shift JIS)"),
                    new Encoding("EUC-JP", "Japanese (EUC-JP)"),
                    new Encoding("GB18030", "Simplified Chinese (GB 18030)"),
                    new Encoding("GBK", "Simplified Chinese (GBK)"),
                    new Encoding("Big5", "Traditional Chinese (Big5)"),
                    new Encoding("EUC-KR", "Korean (EUC-KR)"))
            .filter(e -> java.nio.charset.Charset.isSupported(e.charset())).toList();

    /** How the status bar names {@code charset}: {@code UTF-8}, {@code UTF-16 LE}, {@code Windows 1252}. */
    static String shortLabel(String charset) {
        return ENCODINGS.stream().filter(e -> e.charset().equalsIgnoreCase(charset)).findFirst()
                .map(e -> e.label().substring(e.label().indexOf('(') + 1, e.label().length() - 1)).orElse(charset);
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

    /**
     * The folder's entries, hidden ones too: folders first, then files, each by name. The folder panel leaves out and
     * orders what its settings say ({@link Workbench#shown}).
     */
    static List<Entry> list(Path folder) throws IOException {
        try (var stream = Files.list(folder)) {
            return stream.map(p -> new Entry(p, Files.isDirectory(p)))
                    .sorted(Comparator.comparing((Entry e) -> !e.folder())
                            .thenComparing(e -> e.name().toLowerCase(java.util.Locale.ROOT)))
                    .toList();
        }
    }

    /**
     * What a file holds: a picture when its first bytes say so (whatever its name), else UTF-8 text with
     * {@code \n} line ends (remembering whether it used CRLF), else {@link Other}. A file over the limits
     * (more text than {@link #fits} memory, {@link #MAX_PICTURE_BYTES} or {@link #MAX_PICTURE_PIXELS} of picture)
     * is {@link Other} too, saying which limit. A large text is decoded as it is read, into a rope, never held as
     * one string or one array of its bytes.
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
            var big = lotus.api.Image.of(head);
            if (big.isPresent()) {
                return new Other(size, "This " + big.get().format().label() + " picture is larger than the "
                        + (MAX_PICTURE_BYTES >> 20) + " MB Lotuspad shows.");
            }
            return fits(size) ? decode(file, head, size) : tooLarge(size);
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
        return decode(bytes, size);
    }

    /**
     * The text of {@code bytes}: UTF-16 when a byte order mark says so (the mark kept as the text's first
     * character, as UTF-8's is), else UTF-8 when it reads as UTF-8, else {@link #FALLBACK}; {@link Other} when a
     * text in a one-byte charset holds a NUL, which is binary. Pure.
     */
    static Contents decode(byte[] bytes, long size) {
        try {
            return decode(() -> new java.io.ByteArrayInputStream(bytes), bytes, size);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e); // memory does not fail to read
        }
    }

    /** {@link #decode(byte[], long)} over a file read as it is decoded, {@code head} its first bytes. */
    private static Contents decode(Path file, byte[] head, long size) throws IOException {
        return decode(() -> Files.newInputStream(file), head, size);
    }

    /** Bytes that can be read again from their start. */
    private interface Source {
        java.io.InputStream open() throws IOException;
    }

    private static Contents decode(Source source, byte[] head, long size) throws IOException {
        if (head.length >= 2 && (head[0] & 0xff) == 0xff && (head[1] & 0xff) == 0xfe) {
            return decoded(source, "UTF-16LE", size);
        }
        if (head.length >= 2 && (head[0] & 0xff) == 0xfe && (head[1] & 0xff) == 0xff) {
            return decoded(source, "UTF-16BE", size);
        }
        var utf8 = decoded(source, UTF_8, size);
        if (utf8 instanceof Text || !CANNOT_SHOW.equals(((Other) utf8).why()) || binary(head)) {
            return utf8;
        }
        var fallback = decoded(source, FALLBACK, size);
        return fallback instanceof Text ? fallback : decoded(source, "ISO-8859-1", size); // 1252 leaves five bytes out
    }

    /** The text of {@code bytes} read in {@code charset}, or {@link Other} when they are not text in it. Pure. */
    static Contents decoded(byte[] bytes, String charset, long size) {
        try {
            return decoded(() -> new java.io.ByteArrayInputStream(bytes), charset, size);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /**
     * The text {@code source} holds in {@code charset}, decoded as it is read into a rope, with its line ends
     * made {@code \n}; {@link Other} when it is not text in that charset or holds a NUL.
     *
     * @throws IOException if the bytes cannot be read
     */
    private static Contents decoded(Source source, String charset, long size) throws IOException {
        java.nio.charset.CharsetDecoder decoder;
        try {
            decoder = java.nio.charset.Charset.forName(charset).newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
        } catch (IllegalArgumentException e) {
            return new Other(size, CANNOT_SHOW);
        }
        try (var in = new java.io.InputStreamReader(source.open(), decoder)) {
            var lines = new LineEnds(in);
            var text = lotus.api.Rope.read(lines);
            if (lines.nul) {
                return new Other(size, CANNOT_SHOW);
            }
            return new Text(text, lines.crlf ? Eol.CRLF : Eol.LF, charset);
        } catch (CharacterCodingException e) {
            return new Other(size, CANNOT_SHOW);
        }
    }

    /**
     * A reader that turns {@code \r\n} and a lone {@code \r} into {@code \n} as it reads, noting whether it saw
     * {@code \r\n} and whether it saw a NUL. Mutable, confined to one read.
     */
    static final class LineEnds extends java.io.Reader {
        private final java.io.Reader in;
        private boolean afterCr;
        boolean crlf, nul;

        LineEnds(java.io.Reader in) {
            this.in = in;
        }

        @Override
        public int read(char[] buf, int off, int len) throws IOException {
            while (true) {
                int n = in.read(buf, off, len);
                if (n < 0) {
                    return -1;
                }
                int w = off;
                for (int i = off; i < off + n; i++) {
                    char c = buf[i];
                    if (c == '\n' && afterCr) { // the \r before it already became \n
                        crlf = true;
                        afterCr = false;
                        continue;
                    }
                    afterCr = c == '\r';
                    if (c == '\0') {
                        nul = true;
                    }
                    buf[w++] = afterCr ? '\n' : c;
                }
                if (w > off) {
                    return w - off;
                }
            }
        }

        @Override
        public void close() throws IOException {
            in.close();
        }
    }

    /** Whether {@code bytes} look binary: a NUL among the first few thousand. */
    private static boolean binary(byte[] bytes) {
        for (int i = 0; i < Math.min(bytes.length, 8192); i++) {
            if (bytes[i] == 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * What a file holds read in {@code charset}, for Reopen with Encoding: its text, or {@link Other} when it is not
     * text in that charset or is too large.
     */
    static Contents read(Path file, String charset) throws IOException {
        long size = Files.size(file);
        return fits(size) ? decoded(() -> Files.newInputStream(file), charset, size) : tooLarge(size);
    }

    private static Other tooLarge(long size) {
        return new Other(size, "This file is larger than a quarter of the memory Lotuspad may use ("
                + (Runtime.getRuntime().maxMemory() >> 20) + " MB).");
    }

    /** Writes {@code text} as UTF-8 with {@code eol} line ends, creating folders as needed. */
    static Path write(Path file, CharSequence text, Eol eol) throws IOException {
        return write(file, text, eol, UTF_8);
    }

    /**
     * Writes {@code text} in {@code charset} with {@code eol} line ends, creating folders as needed; nothing is written
     * when a character has no place in the charset. The text is encoded a slice at a time, so a rope is never made
     * one string.
     *
     * @throws IOException naming the first character the charset cannot hold and its line, or what the disk said
     */
    static Path write(Path file, CharSequence text, Eol eol, String charset) throws IOException {
        var cs = charset(charset);
        check(text, cs);
        if (file.getParent() != null) {
            Files.createDirectories(file.getParent());
        }
        lotus.agent.AtomicFile.write(file, stream -> {
            var out = new java.io.OutputStreamWriter(stream, encoder(cs));
            for (int i = 0; i < text.length(); ) {
                int j = sliceEnd(text, i);
                var part = text.subSequence(i, j).toString();
                out.write(eol == Eol.LF ? part : part.replace("\n", eol.bytes));
                i = j;
            }
            out.flush();
        });
        return file;
    }

    /**
     * {@code text} in {@code charset}.
     *
     * @throws IOException naming the first character it cannot hold, and the line it is on
     */
    static byte[] encode(CharSequence text, String charset) throws IOException {
        var cs = charset(charset);
        check(text, cs);
        var bytes = new java.io.ByteArrayOutputStream();
        try (var out = new java.io.OutputStreamWriter(bytes, encoder(cs))) {
            for (int i = 0; i < text.length(); ) {
                int j = sliceEnd(text, i);
                out.write(text.subSequence(i, j).toString());
                i = j;
            }
        }
        return bytes.toByteArray();
    }

    private static java.nio.charset.Charset charset(String charset) throws IOException {
        try {
            return java.nio.charset.Charset.forName(charset);
        } catch (IllegalArgumentException e) {
            throw new IOException("Java does not know the character set " + charset);
        }
    }

    private static java.nio.charset.CharsetEncoder encoder(java.nio.charset.Charset cs) {
        return cs.newEncoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
    }

    /** Where the slice from {@code i} ends: {@link #SLICE} on, never between the halves of a surrogate pair. */
    private static int sliceEnd(CharSequence text, int i) {
        int j = Math.min(text.length(), i + SLICE);
        if (j < text.length() && Character.isHighSurrogate(text.charAt(j - 1))) {
            j--;
        }
        return j;
    }

    /**
     * Fails, naming the character and its line, unless {@code cs} can hold every character of {@code text}.
     * A slice at a time; only a slice that fails is looked at character by character.
     */
    private static void check(CharSequence text, java.nio.charset.Charset cs) throws IOException {
        var encoder = encoder(cs);
        for (int i = 0; i < text.length(); ) {
            int j = sliceEnd(text, i);
            var part = text.subSequence(i, j).toString();
            if (!encoder.canEncode(part)) {
                for (int k = 0; k < part.length(); ) {
                    int c = part.codePointAt(k);
                    if (!encoder.canEncode(new String(Character.toChars(c)))) {
                        int line = 1 + Chars.rope(text).lineOf(i + k);
                        throw new IOException(shortLabel(cs.name()) + " has no place for \u201c"
                                + new String(Character.toChars(c)) + "\u201d (U+" + String.format("%04X", c)
                                + ") on line " + line);
                    }
                    k += Character.charCount(c);
                }
            }
            i = j;
        }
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
        lotus.agent.AtomicFile.writeBytes(file, Lsp.apply(raw, edits).getBytes(StandardCharsets.UTF_8));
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
        lotus.agent.AtomicFile.writeString(file, out);
        return file;
    }

    /**
     * Adds {@code path} to the repository's {@code info/exclude} under {@code top}, the working tree's top folder:
     * ignored in this clone only, never committed. In a linked worktree it is the main repository's, as git reads it.
     */
    static Path exclude(Path top, Path path) throws IOException {
        var dotGit = top.resolve(".git");
        Path git = dotGit;
        if (Files.isRegularFile(dotGit)) { // a linked worktree: "gitdir: <main>/.git/worktrees/<name>"
            var gitdir = Files.readString(dotGit, StandardCharsets.UTF_8).strip();
            var dir = top.resolve(gitdir.substring(gitdir.indexOf(':') + 1).strip()).normalize();
            var common = dir.resolve("commondir");
            git = Files.isRegularFile(common)
                    ? dir.resolve(Files.readString(common, StandardCharsets.UTF_8).strip()).normalize() : dir;
        }
        var file = git.resolve("info").resolve("exclude");
        Files.createDirectories(file.getParent());
        var line = "/" + top.relativize(path).toString().replace('\\', '/') + (Files.isDirectory(path) ? "/" : "");
        var text = Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : "";
        if (text.lines().anyMatch(l -> l.strip().equals(line))) {
            return file;
        }
        var out = text.isEmpty() || text.endsWith("\n") ? text + line + "\n" : text + "\n" + line + "\n";
        lotus.agent.AtomicFile.writeString(file, out);
        return file;
    }
}
