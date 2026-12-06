package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;

/**
 * The {@link Trust} record on disk, {@code ~/.lotuspad/trusted.json}: read whole, and written beside itself then moved
 * into place in one step, so a reader never sees half a file. Called from commands and the language servers' engine,
 * never on the UI thread; writes are one at a time.
 */
final class TrustFile {

    private TrustFile() {
    }

    /** The record's file for the user whose home is {@code home}. */
    static Path of(Path home) {
        return home.resolve(".lotuspad").resolve(Trust.FILE);
    }

    /** What {@code home}'s record trusts; nothing when there is no file or it cannot be read. */
    static Trust read(Path home) {
        var file = of(home);
        try {
            return Files.isRegularFile(file) ? Trust.parse(Files.readString(file)) : Trust.NONE;
        } catch (IOException | RuntimeException unreadable) {
            return Trust.NONE;
        }
    }

    /**
     * Adds {@code sources} to {@code home}'s record, read again first so no other grant is lost.
     *
     * @return the record as written
     * @throws IOException when the file cannot be written; the record on disk is then as it was
     */
    static synchronized Trust grant(Path home, Collection<Trust.Source> sources) throws IOException {
        var trust = read(home);
        for (var s : sources) {
            trust = trust.grant(s);
        }
        lotus.agent.AtomicFile.writeString(of(home), trust.render() + "\n");
        return trust;
    }
}
