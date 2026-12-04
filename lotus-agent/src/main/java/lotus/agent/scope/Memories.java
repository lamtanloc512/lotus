package lotus.agent.scope;

import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.JsonFileAgentStateStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

/**
 * What the agent remembers of each session, kept on disk so it outlives the object that made it: a Lotuspad restart,
 * a new model or effort, a folder's agent dropped for another.
 *
 * <p>A session's memory is found by its <em>key</em>, the name of the file Lotuspad keeps the session in, which is the
 * same in every launch. Forgetting a session (a rewind, a summary taken in or undone, a turn Stop had to cut) moves
 * its key on to a new <em>generation</em>, written down beside the conversations, and deletes what the older ones
 * held: a forgotten conversation is never read again, even when a cut turn writes to its old name late, and stays
 * forgotten after a restart.
 *
 * <p>Layout under {@code folder} ({@code ~/.lotuspad/agent}): {@code state/} is AgentScope's
 * {@link JsonFileAgentStateStore} (one folder per name), {@code forgotten/<key>} the key's generation as text.
 *
 * <p>Engine: reads and writes the disk; thread-safe. The names ({@link #name(String, int)}, {@link #belongs}) and the
 * choice of the message sent ({@link #message}) are pure, with laws in {@code MemoriesLawsTest}.
 */
public final class Memories {

    /** The user id every conversation is kept under: Lotuspad has one user. */
    static final String USER = "lotus";

    private final Path generations;
    private final AgentStateStore store;

    /** The memories kept in {@code folder}, which is made when the first conversation is kept. */
    private Memories(Path folder) {
        Objects.requireNonNull(folder, "folder");
        this.generations = folder.resolve("forgotten");
        this.store = new Lazy(folder.resolve("state"));
    }

    private static final java.util.concurrent.ConcurrentHashMap<Path, Memories> OPEN =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The memories of the settings folder {@code settingsFolder}, under its {@code agent} folder: one object per
     * folder in this process, so every agent on it takes the same lock.
     */
    public static Memories of(Path settingsFolder) {
        return OPEN.computeIfAbsent(settingsFolder.toAbsolutePath().normalize().resolve("agent"), Memories::new);
    }

    /** Where the agent's conversations are kept. */
    AgentStateStore store() {
        return store;
    }

    /** The name the conversation of {@code key} is kept under now. */
    public synchronized String name(String key) {
        return name(key, generation(key));
    }

    /** Whether there is a conversation kept for {@code key}. */
    public synchronized boolean remembers(String key) {
        return store.exists(USER, name(key));
    }

    /**
     * Forgets the conversation of {@code key}: the next run under it starts a new one, in this launch and after.
     *
     * @throws UncheckedIOException when the new generation cannot be written
     */
    public synchronized void forget(String key) {
        int next = generation(key) + 1;
        write(key, next);
        dropAll(key, next);
    }

    /** Deletes everything kept for {@code key}: its session is gone for good. */
    public synchronized void discard(String key) {
        dropAll(key, -1);
        try {
            Files.deleteIfExists(generations.resolve(file(key)));
        } catch (IOException e) {
            throw new UncheckedIOException("Could not delete the generation of " + key, e);
        }
    }

    private void dropAll(String key, int keep) {
        for (var name : store.listSessionIds(USER)) {
            if (belongs(name, key) && (keep < 0 || !name.equals(name(key, keep)))) {
                store.delete(USER, name);
            }
        }
    }

    private int generation(String key) {
        var file = generations.resolve(file(key));
        try {
            return Files.isRegularFile(file) ? parse(Files.readString(file, StandardCharsets.UTF_8)).orElse(0) : 0;
        } catch (IOException e) {
            return 0;
        }
    }

    private void write(String key, int generation) {
        try {
            Files.createDirectories(generations);
            var file = generations.resolve(file(key));
            var tmp = Files.createTempFile(generations, ".gen", ".tmp");
            Files.writeString(tmp, Integer.toString(generation), StandardCharsets.UTF_8);
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not write the generation of " + key, e);
        }
    }

    /** {@code key} as a file name: its characters that a file name cannot hold as {@code _xx} escapes. */
    static String file(String key) {
        var out = new StringBuilder();
        for (var c : key.toCharArray()) {
            if (Character.isLetterOrDigit(c) && c < 128 || c == '-' || c == '.' && !out.isEmpty()) {
                out.append(c);
            } else {
                out.append('_').append(String.format("%04x", (int) c));
            }
        }
        return out.toString();
    }

    /** The name of generation {@code generation} of {@code key}: the key itself first, then {@code key#1}, .... */
    static String name(String key, int generation) {
        if (generation < 0) {
            throw new IllegalArgumentException("A generation is never negative: " + generation);
        }
        return generation == 0 ? key : key + "#" + generation;
    }

    /** Whether {@code name} is the name of some generation of {@code key}. */
    static boolean belongs(String name, String key) {
        if (name.equals(key)) {
            return true;
        }
        if (!name.startsWith(key + "#")) {
            return false;
        }
        return parse(name.substring(key.length() + 1)).filter(g -> g > 0).isPresent();
    }

    /** A generation written as {@link Integer#toString} does it, or nothing. */
    static Optional<Integer> parse(String text) {
        var t = text.strip();
        if (t.isEmpty() || t.length() > 9 || !t.chars().allMatch(c -> c >= '0' && c <= '9') || t.length() > 1 && t.charAt(0) == '0') {
            return Optional.empty();
        }
        return Optional.of(Integer.parseInt(t));
    }

    /**
     * What to send for {@code request}: the request itself when the model remembers the conversation, else
     * {@code replay}, the conversation as text with the request at its end, when the caller has one.
     */
    public static String message(boolean remembers, String request, Optional<String> replay) {
        return remembers ? request : replay.orElse(request);
    }

    /** The store, made on disk only when something is first kept, so an agent that keeps nothing writes nothing. */
    private static final class Lazy implements AgentStateStore {
        private final Path folder;
        private volatile JsonFileAgentStateStore made;

        Lazy(Path folder) {
            this.folder = folder;
        }

        private synchronized JsonFileAgentStateStore made() {
            if (made == null) {
                made = new JsonFileAgentStateStore(folder);
            }
            return made;
        }

        private Optional<JsonFileAgentStateStore> ifMade() {
            if (made != null) {
                return Optional.of(made);
            }
            return Files.isDirectory(folder) ? Optional.of(made()) : Optional.empty();
        }

        @Override
        public void save(String userId, String sessionId, String key, io.agentscope.core.state.State value) {
            made().save(userId, sessionId, key, value);
        }

        @Override
        public void save(String userId, String sessionId, String key,
                         java.util.List<? extends io.agentscope.core.state.State> values) {
            made().save(userId, sessionId, key, values);
        }

        @Override
        public <T extends io.agentscope.core.state.State> Optional<T> get(String userId, String sessionId, String key,
                                                                           Class<T> type) {
            return ifMade().flatMap(s -> s.get(userId, sessionId, key, type));
        }

        @Override
        public <T extends io.agentscope.core.state.State> java.util.List<T> getList(String userId, String sessionId,
                                                                                     String key, Class<T> type) {
            return ifMade().map(s -> s.getList(userId, sessionId, key, type)).orElse(java.util.List.of());
        }

        @Override
        public boolean exists(String userId, String sessionId) {
            return ifMade().map(s -> s.exists(userId, sessionId)).orElse(false);
        }

        @Override
        public void delete(String userId, String sessionId) {
            ifMade().ifPresent(s -> s.delete(userId, sessionId));
        }

        @Override
        public void delete(String userId, String sessionId, String key) {
            ifMade().ifPresent(s -> s.delete(userId, sessionId, key));
        }

        @Override
        public java.util.Set<String> listSessionIds(String userId) {
            return ifMade().map(s -> s.listSessionIds(userId)).orElse(java.util.Set.of());
        }
    }
}
