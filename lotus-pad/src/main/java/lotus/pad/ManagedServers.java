package lotus.pad;

import java.io.IOException;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * The language servers Lotuspad keeps itself, in {@code ~/.lotuspad/servers/<language>/<version>/}: finds them,
 * fetches the newest one from its publisher ({@link ServerSources}), checks it, unpacks it and moves it into place, or
 * removes it. An engine (OOP): it owns a folder on disk, takes the network and the process that runs Coursier through
 * ports ({@link Transport}, {@link Runner}) so tests use fakes. Thread-safe; installs of one language run one at a time
 * (in this process by a lock, across processes by a file lock); every method may block.
 *
 * <p>An install never touches what is installed until the new version is whole:
 * <ol>
 *   <li>download to {@code .work-*}, a folder of its own (a partial download is never named like a version);
 *   <li>check the sum the publisher gave; a mismatch stops here, nothing is unpacked;
 *   <li>unpack into a folder inside it, with the rules of {@link Archive} (nothing leaves it);
 *   <li>set up what needs it (Metals' class path through Coursier), check the server can be started from it, write
 *       the {@value #MARKER} file last;
 *   <li>move that folder to {@code <version>} in one step. Then older versions are removed.
 * </ol>
 * A failure at any step deletes the work folder and leaves the previous version usable. Stale {@code .work-*}
 * folders from a crash are removed at the next install.
 */
final class ManagedServers {

    /** Fetches pages and files. Blocks. */
    interface Transport extends ServerSources.Fetch {

        /**
         * Downloads {@code uri} (HTTPS) to {@code to}, telling {@code progress} how far; fails when fewer bytes arrive than
         * the server said.
         */
        void download(URI uri, Path to, Archive.Progress progress) throws IOException;
    }

    /** Runs a program and returns what it printed. Blocks. */
    @FunctionalInterface
    interface Runner {

        /**
         * Runs {@code command} in {@code dir} with {@code env} added to the environment.
         *
         * @return what the program wrote to its standard output
         * @throws IOException when it cannot start or exits with a failure
         */
        String run(List<String> command, Path dir, Map<String, String> env) throws IOException;

        /** Real processes. */
        static Runner system() {
            return (command, dir, env) -> {
                var builder = new ProcessBuilder(command).directory(dir.toFile());
                builder.environment().putAll(env);
                var errors = Files.createTempFile("lotuspad-run", ".log");
                try {
                    builder.redirectError(errors.toFile());
                    var process = builder.start();
                    var out = process.getInputStream().readAllBytes();
                    int code = process.waitFor();
                    if (code != 0) {
                        var tail = Files.readString(errors).lines().skip(Math.max(0, Files.readAllLines(errors).size() - 6))
                                .reduce((a, b) -> a + " | " + b).orElse("");
                        throw new IOException(command.getFirst() + " exited with " + code + (tail.isEmpty() ? "" : ": " + tail));
                    }
                    return new String(out, java.nio.charset.StandardCharsets.UTF_8);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted", e);
                } finally {
                    Files.deleteIfExists(errors);
                }
            };
        }
    }

    /** The file that says an install folder is whole, written last. Its text is the version. */
    static final String MARKER = ".lotuspad-installed";

    private final Path root;
    private final Transport transport;
    private final Runner runner;
    private final ServerSources.Target target;
    private final Path jvm;
    private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final Map<String, Started> started = new ConcurrentHashMap<>();

    /** The command of an installed version, worked out once per version. */
    private record Started(String version, Optional<List<String>> command) {
    }

    /**
     * Servers kept below {@code home/.lotuspad/servers}.
     *
     * @param jvm the Java Lotuspad runs on, which starts the servers that are Java programs
     */
    ManagedServers(Path home, Transport transport, Runner runner, ServerSources.Target target, Path jvm) {
        this.root = home.toAbsolutePath().normalize().resolve(".lotuspad").resolve("servers");
        this.transport = transport;
        this.runner = runner;
        this.target = target;
        this.jvm = jvm;
    }

    /**
     * The Java this process runs on: {@code java.home/bin/java}, or, when the runtime has no {@code bin} (the packaged
     * app keeps its runtime in {@code Contents/} and its launcher, a copy of {@code java}, in {@code Contents/MacOS}), the
     * program that is running now, which finds the same runtime the same way.
     */
    static Path ownJava() {
        return ownJava(Path.of(System.getProperty("java.home")), ProcessHandle.current().info().command(),
                Files::isExecutable, System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("windows"));
    }

    /** {@link #ownJava()} for a given {@code java.home}, running program and test of what can run; pure. */
    static Path ownJava(Path javaHome, Optional<String> running, java.util.function.Predicate<Path> executable,
                        boolean windows) {
        var inHome = javaHome.resolve("bin").resolve(windows ? "java.exe" : "java");
        if (executable.test(inHome)) {
            return inHome;
        }
        return running.map(Path::of).filter(executable).orElse(inHome);
    }

    /** The folder {@code language}'s versions are in. */
    Path folder(String language) {
        return root.resolve(language);
    }

    // ---- what is installed -----------------------------------------------------------------------------

    /** The newest whole version of {@code language}'s server on disk. */
    Optional<String> installed(String language) {
        return versions(language).stream().max(Comparator.comparing(Version::new)).map(v -> v);
    }

    private List<String> versions(String language) {
        if (!ServerSources.SAFE.matcher(language).matches()) {
            return List.of();
        }
        var out = new ArrayList<String>();
        try (var list = Files.list(folder(language))) {
            list.filter(Files::isDirectory).forEach(d -> {
                var name = d.getFileName().toString();
                if (!name.startsWith(".") && Files.isRegularFile(d.resolve(MARKER))) {
                    out.add(name);
                }
            });
        } catch (IOException e) {
            return List.of(); // nothing there
        }
        return out;
    }

    /** The command that starts {@code language}'s installed server, if one is installed and whole. */
    Optional<List<String>> command(String language) {
        var version = installed(language);
        if (version.isEmpty()) {
            started.remove(language);
            return Optional.empty();
        }
        var kept = started.get(language);
        if (kept != null && kept.version().equals(version.get())) {
            return kept.command();
        }
        var command = ServerSources.of(language).flatMap(s -> {
            try {
                return ServerSources.command(s, target, installation(folder(language).resolve(version.get())), jvm);
            } catch (IOException e) {
                return Optional.empty();
            }
        });
        started.put(language, new Started(version.get(), command));
        return command;
    }

    private static ServerSources.Installation installation(Path dir) throws IOException {
        var files = new ArrayList<String>();
        try (var walk = Files.walk(dir)) {
            walk.filter(Files::isRegularFile).forEach(f -> files.add(dir.relativize(f).toString().replace('\\', '/')));
        }
        Optional<String> classpath = Optional.empty();
        var file = dir.resolve(ServerSources.CLASSPATH_FILE);
        if (Files.isRegularFile(file)) {
            classpath = Optional.of(Files.readString(file));
        }
        return new ServerSources.Installation(dir, files, classpath);
    }

    // ---- fetching ----------------------------------------------------------------------------------------

    /** The newest version the publisher has. */
    String latest(String language) throws IOException {
        var source = ServerSources.of(language).orElseThrow(() -> new IOException("Lotuspad cannot install a " + language
                + " server"));
        return ServerSources.latestVersion(source, target, transport);
    }

    /**
     * Installs the newest version of {@code language}'s server (see the class comment).
     *
     * @return the version now installed; the one already installed when it is the newest
     * @throws IOException when it fails; what was installed before stays usable
     */
    String install(String language, Consumer<Managed.Progress> progress) throws IOException {
        var source = ServerSources.of(language).orElseThrow(() -> new IOException("Lotuspad cannot install a " + language
                + " server"));
        var lock = locks.computeIfAbsent(language, l -> new ReentrantLock());
        lock.lock();
        try {
            Files.createDirectories(folder(language));
            try (var channel = FileChannel.open(folder(language).resolve(".lock"), StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE)) {
                java.nio.channels.FileLock held;
                try {
                    held = channel.tryLock();
                } catch (OverlappingFileLockException e) {
                    held = null;
                }
                if (held == null) {
                    throw new IOException("another Lotuspad is installing the " + language + " server");
                }
                try {
                    return fetch(source, progress);
                } finally {
                    held.release();
                }
            }
        } finally {
            lock.unlock();
        }
    }

    private String fetch(ServerSources.Source source, Consumer<Managed.Progress> progress) throws IOException {
        var language = source.id();
        var folder = folder(language);
        clearStale(folder);
        progress.accept(new Managed.Progress(Managed.Phase.LOOKING, 0, 0));
        var release = ServerSources.latest(source, target, transport);
        var destination = folder.resolve(release.version());
        if (Files.isRegularFile(destination.resolve(MARKER))) {
            return release.version(); // already there
        }
        var work = Files.createTempDirectory(folder, ".work-");
        try {
            var artifact = release.artifact();
            var file = work.resolve("download").resolve(artifact.file());
            Files.createDirectories(file.getParent());
            transport.download(artifact.url(), file, (done, total) -> progress.accept(
                    new Managed.Progress(Managed.Phase.DOWNLOADING, done, total)));
            progress.accept(new Managed.Progress(Managed.Phase.VERIFYING, 0, 0));
            verify(artifact, file);
            var tree = work.resolve("tree");
            progress.accept(new Managed.Progress(Managed.Phase.UNPACKING, 0, 0));
            if (artifact.format() == Archive.Format.RAW) {
                Files.createDirectories(tree);
                Files.move(file, tree.resolve(artifact.file()));
            } else {
                var single = artifact.format() == Archive.Format.GZ ? singleName(source) : "";
                Archive.extract(file, artifact.format(), tree, single, Archive.Limits.DEFAULT, (done, total) -> progress
                        .accept(new Managed.Progress(Managed.Phase.UNPACKING, done, total)));
            }
            Files.deleteIfExists(file);
            progress.accept(new Managed.Progress(Managed.Phase.FINISHING, 0, 0));
            release.coursier().ifPresent(coordinates -> {
                try {
                    classpath(tree, coordinates);
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
            if (ServerSources.command(source, target, installation(tree), jvm).isEmpty()) {
                throw new IOException("the " + source.name() + " package lacks what starts the server");
            }
            Files.writeString(tree.resolve(MARKER), release.version());
            move(tree, destination);
            started.remove(language);
            removeOthers(folder, release.version());
            return release.version();
        } catch (java.io.UncheckedIOException e) {
            throw e.getCause();
        } finally {
            delete(work);
        }
    }

    /** The file Lombok is kept as, in {@code servers/lombok/<version>/}. */
    static final String LOMBOK_JAR = "lombok.jar";

    /**
     * The Lombok jar to give JDT LS as a Java agent: the one kept in {@code servers/lombok}, fetched from Maven Central
     * and checked against the SHA-1 it publishes the first time; empty when there is none and it cannot be had (offline,
     * say), and JDT LS starts without it.
     */
    Optional<Path> lombok() {
        var folder = folder("lombok");
        var kept = keptLombok(folder);
        if (kept.isPresent()) {
            return kept;
        }
        var lock = locks.computeIfAbsent("lombok", k -> new ReentrantLock());
        lock.lock();
        try {
            kept = keptLombok(folder);
            if (kept.isPresent()) {
                return kept;
            }
            Files.createDirectories(folder);
            clearStale(folder);
            var release = ServerSources.lombok(transport.text(ServerSources.LOMBOK_VERSIONS));
            var work = Files.createTempDirectory(folder, ".work-");
            try {
                var tree = Files.createDirectories(work.resolve("tree"));
                var jar = tree.resolve(LOMBOK_JAR);
                transport.download(release.jar(), jar, (done, total) -> {
                });
                var expected = transport.text(release.sha1()).strip().split("\\s+", 2)[0].toLowerCase(java.util.Locale.ROOT);
                var actual = sha1(jar);
                if (!actual.equals(expected)) {
                    throw new IOException("checksum mismatch for lombok " + release.version() + ": expected " + expected
                            + ", got " + actual);
                }
                Files.writeString(tree.resolve(MARKER), release.version());
                move(tree, folder.resolve(release.version()));
            } finally {
                delete(work);
            }
            return keptLombok(folder);
        } catch (IOException | RuntimeException e) {
            System.err.println("lotuspad: Lombok not fetched: " + e.getMessage());
            return keptLombok(folder);
        } finally {
            lock.unlock();
        }
    }

    /** The newest whole Lombok kept in {@code folder}. */
    private static Optional<Path> keptLombok(Path folder) {
        if (!Files.isDirectory(folder)) {
            return Optional.empty();
        }
        try (var list = Files.list(folder)) {
            return list.filter(d -> Files.isRegularFile(d.resolve(MARKER)) && Files.isRegularFile(d.resolve(LOMBOK_JAR)))
                    .max(Comparator.comparing(d -> new Version(d.getFileName().toString())))
                    .map(d -> d.resolve(LOMBOK_JAR));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private static String sha1(Path file) throws IOException {
        try (var in = Files.newInputStream(file)) {
            var digest = java.security.MessageDigest.getInstance("SHA-1");
            var buffer = new byte[1 << 16];
            for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
                digest.update(buffer, 0, n);
            }
            return java.util.HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java has SHA-1", e);
        }
    }

    /** The name a server's single compressed file takes: {@code rust-analyzer}. */
    private String singleName(ServerSources.Source source) {
        return switch (source.kind()) {
            case RUST_ANALYZER -> "rust-analyzer";
            default -> source.id();
        };
    }

    /** Fails unless the file is what the publisher's sum says; nothing is unpacked from a file that does not match. */
    private void verify(ServerSources.Artifact artifact, Path file) throws IOException {
        Optional<Checksum> expected = artifact.sum();
        if (expected.isEmpty() && artifact.sumUrl().isPresent()) {
            var text = transport.text(artifact.sumUrl().get());
            expected = Checksum.parse(text);
            if (expected.isEmpty()) {
                throw new IOException("the sum file " + artifact.sumUrl().get() + " holds no SHA-256 sum");
            }
        }
        if (expected.isPresent()) {
            var actual = Checksum.of(file);
            if (!actual.equals(expected.get())) {
                throw new IOException("checksum mismatch for " + artifact.file() + ": expected " + expected.get().hex()
                        + ", got " + actual.hex());
            }
        }
    }

    /** Has Coursier resolve {@code coordinates} into {@code tree/cache} and keeps the class path, relative to {@code tree}. */
    private void classpath(Path tree, String coordinates) throws IOException {
        var cache = tree.resolve("cache");
        Files.createDirectories(cache);
        var out = runner.run(ServerSources.java(jvm, "-jar", tree.resolve("coursier.jar").toString(), "fetch",
                "--classpath", coordinates), tree, Map.of("COURSIER_CACHE", cache.toString()));
        var line = out.lines().filter(l -> !l.isBlank()).reduce((a, b) -> b).orElse("");
        if (line.isBlank()) {
            throw new IOException("Coursier printed no class path for " + coordinates);
        }
        try {
            Files.writeString(tree.resolve(ServerSources.CLASSPATH_FILE),
                    ServerSources.relativize(line, tree.toAbsolutePath().normalize(), java.io.File.pathSeparator));
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to);
        }
    }

    /** Removes work folders a crashed install left. */
    private static void clearStale(Path folder) throws IOException {
        try (var list = Files.list(folder)) {
            for (var p : list.toList()) {
                if (p.getFileName().toString().startsWith(".work-")) {
                    delete(p);
                }
            }
        }
    }

    /** Removes every version but {@code keep}, once the new one is in place; one that cannot be removed stays. */
    private static void removeOthers(Path folder, String keep) {
        try (var list = Files.list(folder)) {
            for (var p : list.toList()) {
                var name = p.getFileName().toString();
                if (Files.isDirectory(p) && !name.startsWith(".") && !name.equals(keep)) {
                    delete(p);
                }
            }
        } catch (IOException e) {
            // old versions stay; they are only disk space
        }
    }

    /** Removes everything of {@code language}'s server. */
    void remove(String language) throws IOException {
        if (!ServerSources.SAFE.matcher(language).matches()) {
            throw new IOException("not a language: " + language);
        }
        var lock = locks.computeIfAbsent(language, l -> new ReentrantLock());
        lock.lock();
        try {
            started.remove(language);
            delete(folder(language));
            if (Files.exists(folder(language))) {
                throw new IOException("could not remove " + folder(language));
            }
        } finally {
            lock.unlock();
        }
    }

    /** Deletes {@code p} and what is below it, links as links; best effort, a file that stays is left. */
    static void delete(Path p) {
        try (var walk = Files.walk(p)) {
            for (var q : walk.sorted(Comparator.reverseOrder()).toList()) {
                try {
                    Files.deleteIfExists(q);
                } catch (IOException e) {
                    // left behind
                }
            }
        } catch (NoSuchFileException e) {
            // already gone
        } catch (IOException e) {
            // left behind
        }
    }
}
