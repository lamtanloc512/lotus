package lotus.pad;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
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
 * {@link SessionCodec}. A write goes to a temporary file in the same folder, then is moved over the real one, so
 * a crash leaves the old file or the new one, never half of one. Files are readable by their owner only.
 * Thread-safe: writes to one folder run one at a time.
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
        var text = SessionCodec.encode(new SavedSession(session, root.toString(), clock.getAsLong()));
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
            return SessionCodec.summary(text.toString());
        } catch (IOException | RuntimeException e) {
            return Result.err("Cannot read " + file.getFileName() + ": " + e.getMessage());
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
        Files.deleteIfExists(path(file));
        revisions.put(file, Long.MAX_VALUE);
    }
}
