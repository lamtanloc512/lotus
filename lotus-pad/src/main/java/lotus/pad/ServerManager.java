package lotus.pad;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * What the editor asks of the language servers' installation: what is installed and where, the newest version,
 * fetching, removing and choosing where a server comes from. The real one is {@code LspClients} over
 * {@code ManagedServers}; tests use a fake. Every method may block (disk, network), so they run inside commands,
 * off the UI thread; none throws for a user's mistake, only {@link IOException} for what the disk or the network did.
 */
interface ServerManager {

    /**
     * What is known of one language's server.
     *
     * @param onPath  the program on the search path that serves it, if one is there
     * @param managed the version Lotuspad has installed, if any
     * @param source  where the user chose it to come from
     * @param can     whether Lotuspad can manage it (it has a {@link ServerSources.Source})
     * @param builtIn whether it is fetched by itself when a file needs it
     */
    record Entry(Optional<Path> onPath, Optional<String> managed, ServerConfig.Source source, boolean can,
                 boolean builtIn) {
        public Entry {
            Objects.requireNonNull(onPath, "onPath");
            Objects.requireNonNull(managed, "managed");
            Objects.requireNonNull(source, "source");
        }
    }

    /**
     * Every language Lotuspad has a server for, in the order it lists them.
     *
     * @param entries     by language id
     * @param autoInstall whether built-in servers are fetched when needed
     */
    record Inventory(Map<String, Entry> entries, boolean autoInstall) {
        public Inventory {
            entries = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(entries));
        }

        /** Nothing known. */
        public static final Inventory EMPTY = new Inventory(Map.of(), true);
    }

    /** What is installed and found now. Quick: reads folders and the configuration, no network. */
    Inventory scan();

    /**
     * The newest version the publisher has for {@code language}'s managed server.
     *
     * @throws IOException when the publisher cannot be reached or its answer cannot be read
     */
    String latest(String language) throws IOException;

    /**
     * Fetches and installs {@code language}'s server, telling {@code progress} as it goes; a version that is installed
     * stays usable until the new one is whole, and still is if this fails. Returns the version installed.
     *
     * @throws IOException when it fails: the network, a sum that does not match, an archive that is unsafe or damaged, the disk
     */
    String install(String language, Consumer<Managed.Progress> progress) throws IOException;

    /** Removes every managed version of {@code language}'s server. */
    void remove(String language) throws IOException;

    /** Chooses where {@code language}'s server comes from, in the user's {@code servers.json}. */
    void choose(String language, ServerConfig.Source source) throws IOException;

    /** Turns fetching built-in servers when a file needs one on or off, in the user's {@code servers.json}. */
    void autoInstall(boolean on) throws IOException;

    /** Nothing installs. */
    ServerManager NONE = new ServerManager() {
        @Override
        public Inventory scan() {
            return Inventory.EMPTY;
        }

        @Override
        public String latest(String language) throws IOException {
            throw new IOException("this Lotuspad cannot manage language servers");
        }

        @Override
        public String install(String language, Consumer<Managed.Progress> progress) throws IOException {
            throw new IOException("this Lotuspad cannot manage language servers");
        }

        @Override
        public void remove(String language) {
        }

        @Override
        public void choose(String language, ServerConfig.Source source) {
        }

        @Override
        public void autoInstall(boolean on) {
        }
    };

    /** The languages in {@code list}, for tests. */
    static List<String> ids(Inventory inventory) {
        return List.copyOf(inventory.entries().keySet());
    }
}
