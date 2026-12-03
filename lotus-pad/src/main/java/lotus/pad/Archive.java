package lotus.pad;

import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Unpacking a downloaded archive ({@code .tar.gz}, {@code .zip}, a single {@code .gz}) in pure Java, with no shell,
 * so that nothing in it can leave the folder it is unpacked into. The rules are pure ({@link #within},
 * {@link #linkWithin}); {@link #extract} applies them to a file on disk.
 *
 * <ul>
 *   <li>An entry's name is a relative path with no {@code ..}, no drive and no leading slash (either slash);
 *       otherwise the whole archive is refused ({@link Unsafe}), nothing half-trusted.
 *   <li>A symbolic link is made only when its target is a relative path that stays inside the folder; hard links and
 *       device files are refused. A file is never written through a link: every folder on the way, and the file,
 *       must not be one.
 *   <li>The number of entries and the bytes written are bounded, so an archive that expands without end stops.
 *   <li>The files' executable bits are kept (tar's mode, zip's Unix attributes).
 * </ul>
 *
 * <p>A truncated archive fails ({@link EOFException}), never leaves a short file as if whole. Utility class; the
 * rules are pure, {@code extract} writes only below the folder it is given. Safe to call from any thread.
 */
final class Archive {

    private Archive() {
    }

    /** The archive formats Lotuspad reads. */
    enum Format {
        TAR_GZ, ZIP, GZ,
        /** Not an archive: the download is the file. */
        RAW;

        /** The format {@code name} ends with, if it is one: {@code .tar.gz} and {@code .tgz}, {@code .zip} and {@code .vsix}, {@code .gz}. */
        static Optional<Format> of(String name) {
            var n = name.toLowerCase(Locale.ROOT);
            if (n.endsWith(".tar.gz") || n.endsWith(".tgz")) {
                return Optional.of(TAR_GZ);
            }
            if (n.endsWith(".zip") || n.endsWith(".vsix")) {
                return Optional.of(ZIP);
            }
            return n.endsWith(".gz") ? Optional.of(GZ) : Optional.empty();
        }
    }

    /** An entry that would write outside the folder, a link that points out of it, or a kind of entry Lotuspad refuses. */
    static final class Unsafe extends IOException {
        private static final long serialVersionUID = 1L;

        Unsafe(String message) {
            super(message);
        }
    }

    /** What an unpacking may write at most. */
    record Limits(long bytes, int entries) {

        /** 4 GiB in at most 200,000 entries: more than any server Lotuspad installs. */
        static final Limits DEFAULT = new Limits(4L << 30, 200_000);
    }

    /** How far an unpacking is. */
    @FunctionalInterface
    interface Progress {

        /** Nothing is told. */
        Progress NONE = (done, total) -> { };

        /** {@code done} of {@code total} units (bytes, of the archive or of what it holds); {@code total} 0 when unknown. */
        void at(long done, long total);
    }

    // ---- the rules, pure -----------------------------------------------------------------------------

    /**
     * Where the entry {@code name} goes below {@code dir}, or empty when it must not be written there: an empty name,
     * one with a NUL, an absolute one (a leading slash or backslash, or a drive), one with a {@code ..} part, or one that
     * names {@code dir} itself.
     *
     * @param dir an absolute, normalised folder
     */
    static Optional<Path> within(Path dir, String name) {
        if (name.isEmpty() || name.indexOf('\0') >= 0) {
            return Optional.empty();
        }
        var n = name.replace('\\', '/');
        if (n.startsWith("/") || n.matches("(?s)^[A-Za-z]:.*")) {
            return Optional.empty();
        }
        for (var part : n.split("/")) {
            if (part.equals("..")) {
                return Optional.empty();
            }
        }
        try {
            var p = dir.resolve(n).normalize();
            return p.startsWith(dir) && !p.equals(dir) ? Optional.of(p) : Optional.empty();
        } catch (InvalidPathException e) {
            return Optional.empty();
        }
    }

    /** Whether {@code name} is the folder itself ({@code ./}, {@code /}-less empty parts): nothing to write. */
    static boolean isRoot(String name) {
        for (var part : name.replace('\\', '/').split("/")) {
            if (!part.isEmpty() && !part.equals(".")) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether a symbolic link at {@code link} (below {@code dir}) pointing to {@code target} stays inside {@code dir}:
     * the target is relative and, read from the link's folder, lands below {@code dir}.
     */
    static boolean linkWithin(Path dir, Path link, String target) {
        if (target.isEmpty() || target.indexOf('\0') >= 0) {
            return false;
        }
        var t = target.replace('\\', '/');
        if (t.startsWith("/") || t.matches("(?s)^[A-Za-z]:.*")) {
            return false;
        }
        try {
            var parent = link.getParent() == null ? dir : link.getParent();
            var p = parent.resolve(t).normalize();
            return p.startsWith(dir) && !p.equals(dir);
        } catch (InvalidPathException e) {
            return false;
        }
    }

    // ---- unpacking ------------------------------------------------------------------------------------

    /**
     * Unpacks {@code archive} into {@code dir} (made if need be). {@code single} names the file a {@link Format#GZ}
     * holds.
     *
     * @throws Unsafe       when an entry breaks a rule above
     * @throws IOException  when the archive is corrupt or truncated, or a limit is passed
     */
    static void extract(Path archive, Format format, Path dir, String single, Limits limits, Progress progress)
            throws IOException {
        Files.createDirectories(dir);
        var root = dir.toRealPath();
        var sink = new Sink(root, limits, progress);
        switch (format) {
            case ZIP -> zip(archive, sink);
            case TAR_GZ -> tar(archive, sink);
            case RAW -> throw new IllegalArgumentException("a raw file is not unpacked");
            case GZ -> {
                var target = within(root, single).orElseThrow(() -> new Unsafe("unsafe file name " + single));
                long size = Files.size(archive);
                try (var in = new Counting(Files.newInputStream(archive), done -> progress.at(done, size));
                     var gz = new GZIPInputStream(in)) {
                    sink.file(target, 0755, gz, -1);
                }
            }
        }
    }

    /** Where the entries go, and the checks that keep them there. Not thread-safe; one extraction's. */
    private static final class Sink {
        private final Path root;
        private final Limits limits;
        private final Progress progress;
        private int entries;
        private long written;
        private long total;

        Sink(Path root, Limits limits, Progress progress) {
            this.root = root;
            this.limits = limits;
            this.progress = progress;
        }

        void expecting(long bytes) {
            total = bytes;
        }

        /** The path for {@code name}, or null for the folder itself; refuses what is unsafe. */
        Path resolve(String name) throws IOException {
            if (++entries > limits.entries()) {
                throw new IOException("the archive holds more than " + limits.entries() + " entries");
            }
            if (isRoot(name)) {
                return null;
            }
            return within(root, name).orElseThrow(() -> new Unsafe("unsafe entry name: " + name));
        }

        void directory(Path p) throws IOException {
            noLinksOn(p.getParent());
            if (Files.isSymbolicLink(p)) {
                throw new Unsafe("a folder over a link: " + root.relativize(p));
            }
            Files.createDirectories(p);
        }

        /** Writes {@code size} bytes of {@code in} (all of it when {@code size} is -1) as the file {@code p}. */
        void file(Path p, int mode, InputStream in, long size) throws IOException {
            Files.createDirectories(p.getParent());
            noLinksOn(p.getParent());
            if (Files.isSymbolicLink(p)) {
                throw new Unsafe("a file over a link: " + root.relativize(p));
            }
            try (OutputStream out = Files.newOutputStream(p, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                var buffer = new byte[1 << 16];
                long left = size;
                while (left != 0) {
                    int n = in.read(buffer, 0, left < 0 ? buffer.length : (int) Math.min(buffer.length, left));
                    if (n < 0) {
                        if (left > 0) {
                            throw new EOFException("the archive ends inside " + root.relativize(p));
                        }
                        break;
                    }
                    written += n;
                    if (written > limits.bytes()) {
                        throw new IOException("the archive expands past " + limits.bytes() + " bytes");
                    }
                    out.write(buffer, 0, n);
                    if (left > 0) {
                        left -= n;
                    }
                    if (total > 0) {
                        progress.at(written, total);
                    }
                }
            }
            permissions(p, mode);
        }

        void symlink(Path p, String target) throws IOException {
            if (!linkWithin(root, p, target)) {
                throw new Unsafe("a link that leaves the folder: " + root.relativize(p) + " -> " + target);
            }
            Files.createDirectories(p.getParent());
            noLinksOn(p.getParent());
            try {
                Files.deleteIfExists(p);
                Files.createSymbolicLink(p, Path.of(target));
            } catch (UnsupportedOperationException | java.nio.file.FileSystemException e) {
                // a file system without links (Windows without the right): the link is left out
            }
        }

        /** Every existing folder from the root to {@code p} is a real folder, not a link. */
        private void noLinksOn(Path p) throws IOException {
            for (var q = root.relativize(p); ; ) {
                var at = root.resolve(q);
                if (Files.isSymbolicLink(at)) {
                    throw new Unsafe("an entry below a link: " + q);
                }
                q = q.getParent();
                if (q == null || q.toString().isEmpty()) {
                    return;
                }
            }
        }
    }

    private static void permissions(Path p, int mode) throws IOException {
        if (!FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            return;
        }
        Set<PosixFilePermission> set = new HashSet<>();
        var all = PosixFilePermission.values(); // OWNER_READ, OWNER_WRITE, OWNER_EXECUTE, GROUP_..., OTHERS_...
        int bits = (mode & 0777) | 0600;
        for (int i = 0; i < 9; i++) {
            if ((bits & (0400 >> i)) != 0) {
                set.add(all[i]);
            }
        }
        Files.setPosixFilePermissions(p, set);
    }

    // ---- zip --------------------------------------------------------------------------------------------

    private static void zip(Path archive, Sink sink) throws IOException {
        var modes = zipModes(archive);
        try (var zip = new ZipFile(archive.toFile())) {
            long total = 0;
            for (var e = zip.entries(); e.hasMoreElements(); ) {
                total += Math.max(0, e.nextElement().getSize());
            }
            sink.expecting(total);
            for (var e = zip.entries(); e.hasMoreElements(); ) {
                ZipEntry entry = e.nextElement();
                var name = entry.getName();
                var at = sink.resolve(name);
                if (at == null) {
                    continue;
                }
                int mode = modes.getOrDefault(name, 0644);
                int kind = mode & 0170000;
                if (entry.isDirectory()) {
                    sink.directory(at);
                } else if (kind == 0120000) { // a symbolic link: its text is the target
                    try (var in = zip.getInputStream(entry)) {
                        sink.symlink(at, new String(in.readNBytes(4096), StandardCharsets.UTF_8));
                    }
                } else if (kind != 0 && kind != 0100000) {
                    throw new Unsafe("an entry that is neither a file, a folder nor a link: " + name);
                } else {
                    try (var in = zip.getInputStream(entry)) {
                        sink.file(at, mode, in, -1);
                    }
                }
            }
        }
    }

    /**
     * The Unix modes the zip's central directory holds, by entry name; empty for an entry made on another system, or
     * when the directory cannot be read (a zip64 archive): its files are then plain files.
     */
    static Map<String, Integer> zipModes(Path archive) {
        var out = new HashMap<String, Integer>();
        try (var file = new RandomAccessFile(archive.toFile(), "r")) {
            long length = file.length();
            int tail = (int) Math.min(length, 22 + 65_535);
            var end = new byte[tail];
            file.seek(length - tail);
            file.readFully(end);
            int eocd = -1;
            for (int i = tail - 22; i >= 0; i--) {
                if (end[i] == 0x50 && end[i + 1] == 0x4b && end[i + 2] == 5 && end[i + 3] == 6) {
                    eocd = i;
                    break;
                }
            }
            if (eocd < 0) {
                return out;
            }
            var b = ByteBuffer.wrap(end).order(ByteOrder.LITTLE_ENDIAN);
            int count = b.getShort(eocd + 10) & 0xffff;
            long size = b.getInt(eocd + 12) & 0xffffffffL;
            long offset = b.getInt(eocd + 16) & 0xffffffffL;
            if (size == 0xffffffffL || offset == 0xffffffffL || size > (64 << 20)) {
                return out;
            }
            var central = new byte[(int) size];
            file.seek(offset);
            file.readFully(central);
            var c = ByteBuffer.wrap(central).order(ByteOrder.LITTLE_ENDIAN);
            int at = 0;
            while (at + 46 <= central.length && c.getInt(at) == 0x02014b50) {
                int host = (c.getShort(at + 4) >> 8) & 0xff;
                int nameLength = c.getShort(at + 28) & 0xffff;
                int extra = c.getShort(at + 30) & 0xffff;
                int comment = c.getShort(at + 32) & 0xffff;
                long attributes = c.getInt(at + 38) & 0xffffffffL;
                var name = new String(central, at + 46, nameLength, StandardCharsets.UTF_8);
                if (host == 3 && (attributes >>> 16) != 0) {
                    out.put(name, (int) (attributes >>> 16));
                }
                at += 46 + nameLength + extra + comment;
            }
            if (count < 0) {
                out.clear();
            }
        } catch (IOException | RuntimeException e) {
            out.clear();
        }
        return out;
    }

    // ---- tar --------------------------------------------------------------------------------------------

    private static void tar(Path archive, Sink sink) throws IOException {
        long size = Files.size(archive);
        try (var in = new Counting(Files.newInputStream(archive), done -> sink.progress.at(done, size));
             var tar = new GZIPInputStream(in)) {
            String longName = null;
            String longLink = null;
            Map<String, String> pax = new HashMap<>();
            var header = new byte[512];
            while (true) {
                if (!readBlock(tar, header)) {
                    return;
                }
                if (isZero(header)) {
                    return;
                }
                checkSum(header);
                char type = (char) (header[156] == 0 ? '0' : header[156]);
                long length = octal(header, 124, 12);
                var name = text(header, 0, 100);
                if (new String(header, 257, 5, StandardCharsets.US_ASCII).equals("ustar") && header[345] != 0) {
                    name = text(header, 345, 155) + "/" + name;
                }
                var link = text(header, 157, 100);
                switch (type) {
                    case 'x' -> {
                        pax = paxRecords(tar.readNBytes(boundedMeta(length)));
                        skipPadding(tar, length);
                        continue;
                    }
                    case 'g' -> {
                        tar.readNBytes(boundedMeta(length));
                        skipPadding(tar, length);
                        continue;
                    }
                    case 'L' -> {
                        longName = nul(tar.readNBytes(boundedMeta(length)));
                        skipPadding(tar, length);
                        continue;
                    }
                    case 'K' -> {
                        longLink = nul(tar.readNBytes(boundedMeta(length)));
                        skipPadding(tar, length);
                        continue;
                    }
                    default -> { }
                }
                if (longName != null) {
                    name = longName;
                }
                if (pax.containsKey("path")) {
                    name = pax.get("path");
                }
                if (longLink != null) {
                    link = longLink;
                }
                if (pax.containsKey("linkpath")) {
                    link = pax.get("linkpath");
                }
                if (pax.containsKey("size")) {
                    length = Long.parseLong(pax.get("size"));
                }
                longName = null;
                longLink = null;
                pax = new HashMap<>();
                int mode = (int) octal(header, 100, 8);
                var at = sink.resolve(name);
                switch (type) {
                    case '0', '7' -> {
                        if (at == null) {
                            throw new Unsafe("a file named like the folder itself: " + name);
                        }
                        sink.file(at, mode, tar, length);
                        skipPadding(tar, length);
                    }
                    case '5' -> {
                        if (at != null) {
                            sink.directory(at);
                        }
                        skipPadding(tar, length);
                    }
                    case '2' -> {
                        if (at != null) {
                            sink.symlink(at, link);
                        }
                    }
                    case '1' -> throw new Unsafe("a hard link: " + name);
                    default -> throw new Unsafe("an entry that is neither a file, a folder nor a link (type " + type + "): "
                            + name);
                }
            }
        }
    }

    private static int boundedMeta(long length) throws IOException {
        if (length < 0 || length > (1 << 20)) {
            throw new IOException("a tar header block of " + length + " bytes");
        }
        return (int) length;
    }

    private static boolean readBlock(InputStream in, byte[] block) throws IOException {
        int n = in.readNBytes(block, 0, block.length);
        if (n == 0) {
            return false;
        }
        if (n < block.length) {
            throw new EOFException("the tar ends inside a header");
        }
        return true;
    }

    private static boolean isZero(byte[] block) {
        for (var x : block) {
            if (x != 0) {
                return false;
            }
        }
        return true;
    }

    private static void checkSum(byte[] header) throws IOException {
        long sum = 0;
        for (int i = 0; i < 512; i++) {
            sum += i >= 148 && i < 156 ? ' ' : header[i] & 0xff;
        }
        if (sum != octal(header, 148, 8)) {
            throw new IOException("the tar has a corrupt header");
        }
    }

    private static void skipPadding(InputStream in, long length) throws IOException {
        int pad = (int) ((512 - length % 512) % 512);
        if (in.readNBytes(pad).length != pad) {
            throw new EOFException("the tar ends inside an entry");
        }
    }

    /** A number in a tar header: octal text, or base-256 when the top bit of the first byte is set. */
    private static long octal(byte[] b, int from, int length) throws IOException {
        if ((b[from] & 0x80) != 0) {
            long v = b[from] & 0x7f;
            for (int i = 1; i < length; i++) {
                v = (v << 8) | (b[from + i] & 0xff);
            }
            return v;
        }
        long v = 0;
        int i = from;
        int end = from + length;
        while (i < end && (b[i] == ' ' || b[i] == 0)) {
            i++;
        }
        for (; i < end && b[i] >= '0' && b[i] <= '7'; i++) {
            v = (v << 3) | (b[i] - '0');
        }
        return v;
    }

    private static String text(byte[] b, int from, int max) {
        int n = 0;
        while (n < max && b[from + n] != 0) {
            n++;
        }
        return new String(b, from, n, StandardCharsets.UTF_8);
    }

    private static String nul(byte[] b) {
        int n = 0;
        while (n < b.length && b[n] != 0) {
            n++;
        }
        return new String(b, 0, n, StandardCharsets.UTF_8);
    }

    /** The {@code key=value} records of a pax header: each is {@code <length> <key>=<value>\n}. */
    static Map<String, String> paxRecords(byte[] data) throws IOException {
        var out = new HashMap<String, String>();
        int at = 0;
        while (at < data.length) {
            int space = at;
            while (space < data.length && data[space] != ' ') {
                space++;
            }
            if (space >= data.length) {
                break;
            }
            int length;
            try {
                length = Integer.parseInt(new String(data, at, space - at, StandardCharsets.US_ASCII));
            } catch (NumberFormatException e) {
                throw new IOException("a corrupt pax header");
            }
            if (length <= space - at + 1 || at + length > data.length) {
                throw new IOException("a corrupt pax header");
            }
            var record = new String(data, space + 1, at + length - space - 2, StandardCharsets.UTF_8);
            int eq = record.indexOf('=');
            if (eq > 0) {
                out.put(record.substring(0, eq), record.substring(eq + 1));
            }
            at += length;
        }
        return out;
    }

    /** An input that tells how many bytes were read from it. */
    private static final class Counting extends FilterInputStream {
        private final java.util.function.LongConsumer count;
        private long read;

        Counting(InputStream in, java.util.function.LongConsumer count) {
            super(in);
            this.count = count;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                tell(1);
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                tell(n);
            }
            return n;
        }

        private void tell(int n) {
            long before = read;
            read += n;
            if (read / (1 << 18) != before / (1 << 18)) { // at most every 256 KiB
                count.accept(read);
            }
        }
    }
}
