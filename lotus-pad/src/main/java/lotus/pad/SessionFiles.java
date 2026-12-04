package lotus.pad;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongSupplier;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.agent.SessionCodec;
import lotus.api.Result;

/**
 * Sessions as files in a folder ({@code ~/.lotuspad/sessions}): {@code <launch>-<id>.session}, each the text of
 * {@link SessionCodec}. The first save of a session in a run writes the whole file to a temporary file in the same
 * folder, then moves it over the real one, so a crash leaves the old file or the new one, never half of one. Later
 * saves add a block at the end with what changed ({@link SessionCodec#append}); a block cut short by a crash is passed
 * over when the file is read. Once the blocks hold as much as the file they follow, the next save writes the whole
 * file again. Files are readable by their owner only. Thread-safe: writes to one folder run one at a time.
 */
final class SessionFiles implements SessionStore {

    private static final String SUFFIX = ".session";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    /** How many lines of a file say what a list needs: the head the codec reads. */
    private static final int HEAD_LINES = 11;

    private final Path folder;
    private final String launch;
    private final LongSupplier clock;
    private final Map<String, Long> revisions = new HashMap<>();
    private final Map<String, Kept> kept = new HashMap<>();

    /** The least a file's blocks may grow to before it is written whole again, whatever its size. */
    private static final long LEAST_BLOCKS = 64 * 1024;

    /**
     * What this run wrote to a file: what it holds, its size when written whole and its size now.
     *
     * @param written what the file holds
     * @param whole   its size in bytes when last written whole
     * @param size    its size in bytes now
     */
    private record Kept(SessionCodec.Written written, long whole, long size) {
    }

    /** The sessions in {@code folder}, this run's files named from {@code now} (milliseconds since 1970) and {@code clock}. */
    SessionFiles(Path folder, long now, LongSupplier clock) {
        this.folder = folder;
        this.launch = LocalDateTime.ofEpochSecond(now / 1000, 0, ZoneOffset.UTC).format(STAMP) + "-"
                + HexFormat.of().toHexDigits((short) ThreadLocalRandom.current().nextInt());
        this.clock = clock;
    }

    /** {@code ~/.lotuspad/sessions}, starting now. */
    static SessionFiles home() {
        return new SessionFiles(Path.of(System.getProperty("user.home"), ".lotuspad", "sessions"),
                System.currentTimeMillis(), System::currentTimeMillis);
    }

    @Override
    public String name(String id) {
        return launch + "-" + id;
    }

    private Path path(String file) throws IOException {
        if (file.isEmpty() || file.contains("/") || file.contains("\\") || file.startsWith(".")) {
            throw new IOException("Not a session file name: " + file);
        }
        return folder.resolve(file + SUFFIX);
    }

    @Override
    public synchronized void save(String file, Session session, Path root, long revision) throws IOException {
        if (revision > revisions.getOrDefault(file, 0L)) {
            save(file, session, root);
            revisions.put(file, revision);
        }
    }

    @Override
    public synchronized void save(String file, Session session, Path root) throws IOException {
        var target = path(file);
        var saved = new SavedSession(session, root.toString(), clock.getAsLong());
        var known = kept.remove(file);
        if (known != null && known.size() - known.whole() < Math.max(known.whole(), LEAST_BLOCKS)
                && Files.isRegularFile(target) && Files.size(target) == known.size()) {
            var block = SessionCodec.append(known.written(), saved);
            Files.writeString(target, block.text(), StandardCharsets.UTF_8, StandardOpenOption.APPEND);
            kept.put(file, new Kept(block.written(), known.whole(), Files.size(target)));
            return;
        }
        var whole = SessionCodec.write(saved);
        var text = whole.text();
        Files.createDirectories(folder);
        var temp = Files.createTempFile(folder, ".saving-", ".tmp");
        try {
            Files.writeString(temp, text, StandardCharsets.UTF_8);
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
        long size = Files.size(target);
        kept.put(file, new Kept(whole.written(), size, size));
    }

    @Override
    public List<Entry> list() throws IOException {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        var out = new ArrayList<Entry>();
        try (var files = Files.list(folder)) {
            for (var p : files.filter(f -> f.getFileName().toString().endsWith(SUFFIX)
                    && !f.getFileName().toString().startsWith(".")).toList()) {
                var name = p.getFileName().toString();
                out.add(new Entry(name.substring(0, name.length() - SUFFIX.length()), head(p), p));
            }
        }
        return out;
    }

    private static Result<SessionCodec.Summary> head(Path file) {
        try (var lines = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            var text = new StringBuilder();
            String line;
            for (int i = 0; i < HEAD_LINES && (line = lines.readLine()) != null; i++) {
                text.append(line).append('\n');
            }
            return SessionCodec.summary(text.toString(), lastLine(file));
        } catch (IOException | RuntimeException e) {
            return Result.err("Cannot read " + file.getFileName() + ": " + e.getMessage());
        }
    }

    /** How much of a file's end is read for its last line: a title longer than this leaves what the head says. */
    private static final int TAIL = 8 * 1024;

    /** The file's last complete line, without its line break; empty when there is none in its last {@link #TAIL} bytes. */
    private static String lastLine(Path file) throws IOException {
        try (var channel = java.nio.channels.FileChannel.open(file, StandardOpenOption.READ)) {
            long size = channel.size();
            int n = (int) Math.min(size, TAIL);
            var buffer = java.nio.ByteBuffer.allocate(n);
            channel.read(buffer, size - n);
            var bytes = buffer.array();
            int end = n;
            if (end == 0 || bytes[end - 1] != '\n') {
                return "";
            }
            end--;
            int start = end;
            while (start > 0 && bytes[start - 1] != '\n') {
                start--;
            }
            if (start == 0 && n < size) {
                return "";
            }
            return new String(bytes, start, end - start, StandardCharsets.UTF_8);
        }
    }

    @Override
    public Result<SavedSession> load(String file) throws IOException {
        var bytes = Files.readAllBytes(path(file));
        try {
            return SessionCodec.decode(StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString());
        } catch (java.nio.charset.CharacterCodingException e) {
            return Result.err(file + " is not UTF-8 text");
        }
    }

    @Override
    public long now() {
        return clock.getAsLong();
    }

    @Override
    public synchronized void delete(String file) throws IOException {
        kept.remove(file);
        Files.deleteIfExists(path(file));
        revisions.put(file, Long.MAX_VALUE);
    }
}
