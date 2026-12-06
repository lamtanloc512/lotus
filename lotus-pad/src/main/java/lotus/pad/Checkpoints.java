package lotus.pad;

import java.io.IOException;
import java.nio.charset.MalformedInputException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lotus.agent.Merge;
import lotus.agent.Session;

/**
 * Putting files back when a session is rewound ({@link Session#rewind}): each file goes back to its text before
 * the request, and where the user changed it since the agent did, only the agent's changes are undone
 * ({@link Merge#three}); where those meet the user's, the file is left as it is and named. Reads and writes the
 * disk: call it in a command.
 */
final class Checkpoints {

    private Checkpoints() {
    }

    /**
     * What putting the files back did.
     *
     * @param restored  files put back as they were (or already so)
     * @param merged    files the user changed too, whose changes were kept around the undone ones
     * @param conflicts files whose later changes meet the agent's: left as they are
     */
    record Report(List<String> restored, List<String> merged, List<String> conflicts) {
        Report {
            restored = List.copyOf(restored);
            merged = List.copyOf(merged);
            conflicts = List.copyOf(conflicts);
        }
    }

    /** Puts {@code files} back in {@code root}. */
    static Report restore(Path root, List<Session.Restore> files) {
        Objects.requireNonNull(root, "root");
        var base = root.toAbsolutePath().normalize();
        var restored = new ArrayList<String>();
        var merged = new ArrayList<String>();
        var conflicts = new ArrayList<String>();
        for (var f : files) {
            var file = base.resolve(f.path()).normalize();
            if (!file.startsWith(base)) {
                conflicts.add(f.path()); // never write outside the folder
                continue;
            }
            try {
                var now = Files.isRegularFile(file) ? Files.readString(file) : "";
                if (now.equals(f.before())) {
                    restored.add(f.path());
                } else if (now.equals(f.agent())) {
                    write(file, f.before());
                    restored.add(f.path());
                } else {
                    var result = Merge.three(f.agent(), now, f.before());
                    if (result.isPresent()) {
                        write(file, result.get());
                        merged.add(f.path());
                    } else {
                        conflicts.add(f.path());
                    }
                }
            } catch (MalformedInputException e) {
                conflicts.add(f.path()); // not text any more
            } catch (IOException e) {
                conflicts.add(f.path());
            }
        }
        return new Report(restored, merged, conflicts);
    }

    /** {@code text} into {@code file}; no text deletes it, since the session made it. */
    private static void write(Path file, String text) throws IOException {
        if (text.isEmpty()) {
            Files.deleteIfExists(file);
            return;
        }
        Files.createDirectories(file.getParent());
        lotus.agent.AtomicFile.writeString(file, text);
    }
}
