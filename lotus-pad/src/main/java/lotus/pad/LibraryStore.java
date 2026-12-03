package lotus.pad;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The copies of library sources on disk (see {@link Library}): writes one for a place a server named and remembers
 * which URI each came from, in a file beside it, so a copy still maps back to its place after a restart (a tab restored by
 * hot exit). An engine (OOP, it touches the disk): thread-safe; every method may block.
 */
final class LibraryStore {

    private final Path sources;
    private final Map<Path, String> origins = new ConcurrentHashMap<>();

    /** The copies of {@code home}'s user, under {@code home/.lotuspad/sources}. */
    LibraryStore(Path home) {
        this.sources = Library.folder(home.toAbsolutePath().normalize());
    }

    /**
     * The copy of the place {@code uri} of {@code server}'s language, made now with {@code text} when it is not there or
     * is not the same text. The copy is complete before its path is returned, and the folder never holds a half-written
     * file.
     *
     * @throws IOException when the copy cannot be written
     */
    Path keep(String server, String uri, String text) throws IOException {
        var file = Library.pathOf(sources, server, uri);
        var bytes = text.getBytes(StandardCharsets.UTF_8);
        if (Files.isRegularFile(file) && sameBytes(file, bytes)) {
            origins.put(file, uri);
            return file;
        }
        Files.createDirectories(file.getParent());
        write(file.resolveSibling(Library.ORIGIN), uri.getBytes(StandardCharsets.UTF_8));
        write(file, bytes);
        origins.put(file, uri);
        return file;
    }

    /** The copy of the place {@code uri} of {@code server}'s language, if one was made. */
    Optional<Path> find(String server, String uri) {
        var file = Library.pathOf(sources, server, uri);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        origins.put(file, uri);
        return Optional.of(file);
    }

    /** The place {@code file} is a copy of; none for a file that is not a copy {@link #keep} made. */
    Optional<String> originalOf(Path file) {
        if (!Library.holds(file)) {
            return Optional.empty();
        }
        var key = file.toAbsolutePath().normalize();
        var known = origins.get(key);
        if (known != null) {
            return Optional.of(known);
        }
        try {
            var uri = Files.readString(key.resolveSibling(Library.ORIGIN), StandardCharsets.UTF_8);
            var folder = key.getParent();
            boolean ours = folder.getFileName().toString().equals(Library.hash(uri))
                    && key.getFileName().toString().equals(Library.safe(Library.name(uri)));
            if (!ours) {
                return Optional.empty();
            }
            origins.put(key, uri);
            return Optional.of(uri);
        } catch (IOException e) {
            return Optional.empty(); // not a copy of ours: the path is an ordinary file
        }
    }

    private static boolean sameBytes(Path file, byte[] bytes) throws IOException {
        return Files.size(file) == bytes.length && java.util.Arrays.equals(Files.readAllBytes(file), bytes);
    }

    private static void write(Path file, byte[] bytes) throws IOException {
        var temp = Files.createTempFile(file.getParent(), ".part", ".tmp");
        try {
            Files.write(temp, bytes);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
