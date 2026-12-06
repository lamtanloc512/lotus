package lotus.pad;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Follows folders with the system's {@link WatchService} (inotify on Linux; on macOS the JDK polls every two
 * seconds). Only the folders Lotuspad shows are watched, so a large tree costs nothing until it is opened.
 *
 * <p>A resource: thread-safe ({@link #watch} comes from command threads while {@link #run} blocks on its own);
 * {@link #close} ends {@link #run}.
 */
final class FolderWatcher implements Pad.Watcher, AutoCloseable {

    /** How long things must stay quiet before a batch of changes is sent. */
    private static final long QUIET_MS = 150;

    private final WatchService service;
    private final Map<Path, WatchKey> keys = new HashMap<>(); // guarded by this

    FolderWatcher() throws IOException {
        service = FileSystems.getDefault().newWatchService();
    }

    @Override
    public synchronized void watch(Set<Path> folders) throws IOException {
        var gone = new HashSet<>(keys.keySet());
        gone.removeAll(folders);
        for (var folder : gone) {
            keys.remove(folder).cancel();
        }
        for (var folder : folders) {
            if (!keys.containsKey(folder) && folder.getFileSystem() == FileSystems.getDefault() && Files.isDirectory(folder)) {
                keys.put(folder, folder.register(service, StandardWatchEventKinds.ENTRY_CREATE,
                        StandardWatchEventKinds.ENTRY_DELETE, StandardWatchEventKinds.ENTRY_MODIFY));
            }
        }
    }

    @Override
    public void run(Consumer<Set<Path>> changed) throws InterruptedException {
        try {
            while (true) {
                var batch = new HashSet<Path>();
                collect(service.take(), batch);
                WatchKey more;
                while ((more = service.poll(QUIET_MS, TimeUnit.MILLISECONDS)) != null) {
                    collect(more, batch);
                }
                if (!batch.isEmpty()) {
                    changed.accept(Set.copyOf(batch));
                }
            }
        } catch (java.nio.file.ClosedWatchServiceException e) {
            // closed: the app is quitting
        }
    }

    private static void collect(WatchKey key, Set<Path> batch) {
        if (!key.pollEvents().isEmpty() && key.watchable() instanceof Path folder) {
            batch.add(folder);
        }
        key.reset();
    }

    @Override
    public void close() throws IOException {
        service.close();
    }
}
