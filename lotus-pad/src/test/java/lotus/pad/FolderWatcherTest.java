package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import net.jqwik.api.Example;

/** The watcher reports the folder in which a file appears, and stops reporting a folder no longer watched. */
class FolderWatcherTest {

    @Example
    void aNewFileReportsItsFolder() throws Exception {
        var root = Files.createTempDirectory("watch");
        var sub = Files.createDirectories(root.resolve("sub"));
        var seen = new LinkedBlockingQueue<Set<Path>>();
        var watcher = new FolderWatcher();
        try {
            watcher.watch(Set.of(root, sub));
            var thread = Thread.ofVirtual().start(() -> {
                try {
                    watcher.run(seen::add);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            Files.writeString(sub.resolve("new.txt"), "hi");
            var batch = seen.poll(15, TimeUnit.SECONDS);
            assertThat(batch).contains(sub);
            watcher.watch(Set.of(root));
            seen.clear();
            Files.writeString(sub.resolve("other.txt"), "hi");
            Files.writeString(root.resolve("top.txt"), "hi");
            var next = seen.poll(15, TimeUnit.SECONDS);
            assertThat(next).containsExactly(root);
            watcher.close();
            thread.join(5_000);
            assertThat(thread.isAlive()).isFalse(); // closing ends run
        } finally {
            watcher.close();
            try (var walk = Files.walk(root)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }
}
