package lotus.agent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

/**
 * Removes a test's temporary folder. A process a test started may still write into it for a moment after it was
 * told to stop, so a file can appear or vanish during the walk; the removal walks again a few times and then leaves
 * what is left to the system's temporary folder rather than failing a test that passed.
 */
public final class TempDirs {

    private static final int TRIES = 10;

    private TempDirs() {
    }

    public static void delete(Path folder) {
        for (int i = 0; i < TRIES && Files.exists(folder); i++) {
            try (var walk = Files.walk(folder)) {
                for (var f : walk.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(f);
                }
            } catch (IOException | UncheckedIOException e) {
                try {
                    Thread.sleep(20L * (i + 1));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }
}
