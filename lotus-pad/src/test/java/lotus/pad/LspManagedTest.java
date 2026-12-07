package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import lotus.api.Platform;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * {@link LspClients} with the servers Lotuspad keeps itself: a file whose server is neither on the search path nor managed
 * is missing, and (for Java, Scala, Kotlin) to be fetched by itself; once installed the managed command serves it, and a real
 * process started from it answers {@code initialize}. {@code servers.json} chooses the source, and its writes keep what the
 * user wrote.
 */
class LspManagedTest {

    private static final ServerSources.Target MAC = new ServerSources.Target(Platform.MAC, true);

    private Path home;
    private Path root;
    private FakeNet net;

    @BeforeTry
    void folder() throws IOException {
        home = Files.createTempDirectory("managed-home").toRealPath();
        root = Files.createTempDirectory("managed-root").toRealPath();
        net = new FakeNet();
    }

    @AfterTry
    void clean() {
        ManagedServers.delete(home);
        ManagedServers.delete(root);
    }

    private LspClients clients(List<Path> path) {
        return new LspClients(path, home, new ManagedServers(home, net, (c, d, e) -> {
            throw new IOException("no processes");
        }, MAC, Path.of("/jdk/bin/java")));
    }

    private static Path program(Path dir, String name) throws IOException {
        Files.createDirectories(dir);
        var p = dir.resolve(name);
        Files.writeString(p, "#!/bin/sh\n");
        p.toFile().setExecutable(true);
        return p;
    }

    /** A shell script that answers {@code initialize} as a language server does, then reads on until its input closes. */
    private static final String SCRIPT = """
            #!/bin/sh
            while IFS= read -r line; do
              line=$(printf '%s' "$line" | tr -d '\\r')
              [ -z "$line" ] && break
              case "$line" in Content-Length:*) len=${line#Content-Length: } ;; esac
            done
            body=$(head -c "$len")
            id=$(printf '%s' "$body" | sed -n 's/.*"id": *"\\{0,1\\}\\([A-Za-z0-9]*\\)"\\{0,1\\}[,}].*/\\1/p')
            reply='{"jsonrpc":"2.0","id":"'"$id"'","result":{"capabilities":{}}}'
            printf 'Content-Length: %s\\r\\n\\r\\n%s' "${#reply}" "$reply"
            cat > /dev/null
            """;

    private void serveRust(String script) throws IOException {
        var gz = new ByteArrayOutputStream();
        try (var z = new java.util.zip.GZIPOutputStream(gz)) {
            z.write(script.getBytes(StandardCharsets.UTF_8));
        }
        var url = "https://github.com/rust-lang/rust-analyzer/releases/download/2026-11-30/rust-analyzer-aarch64-apple-darwin.gz";
        net.page("https://api.github.com/repos/rust-lang/rust-analyzer/releases/latest", """
                {"tag_name": "2026-11-30", "assets": [{"name": "rust-analyzer-aarch64-apple-darwin.gz",
                "browser_download_url": "%s", "digest": "sha256:%s"}]}""".formatted(url, Checksum.of(gz.toByteArray()).hex()));
        net.file(url, gz.toByteArray());
    }

    @Example
    void aBuiltInLanguageWithNoServerIsMissingAndToBeFetchedByItself() throws IOException {
        try (var clients = clients(List.of())) {
            var kt = root.resolve("Main.kt");
            assertThat(clients.language(kt)).isEmpty();
            var missing = clients.missing(kt).orElseThrow();
            assertThat(missing.language()).isEqualTo("kotlin");
            assertThat(missing.managed()).isTrue();
            assertThat(missing.auto()).isTrue();
            // Rust can be fetched too, but only when the user presses Install
            var rs = clients.missing(root.resolve("lib.rs")).orElseThrow();
            assertThat(rs.managed()).isTrue();
            assertThat(rs.auto()).isFalse();
            // Go cannot
            var go = clients.missing(root.resolve("main.go")).orElseThrow();
            assertThat(go.managed()).isFalse();
            assertThat(go.auto()).isFalse();
        }
    }

    @Example
    void turningAutomaticInstallsOffInTheUsersFileOrTheProjectsStopsTheFetchButNotTheOffer() throws IOException {
        try (var clients = clients(List.of())) {
            clients.autoInstall(false);
            var kt = root.resolve("Main.kt");
            assertThat(clients.missing(kt).orElseThrow().auto()).isFalse();
            assertThat(clients.missing(kt).orElseThrow().managed()).isTrue();
            assertThat(clients.servers().scan().autoInstall()).isFalse();
            clients.autoInstall(true);
            assertThat(clients.missing(kt).orElseThrow().auto()).isTrue();
            // the project's file wins
            var project = Files.createDirectories(root.resolve(".lotuspad")).resolve(ServerConfig.FILE);
            Files.writeString(project, "{\"autoInstall\": false, \"languageServers\": {}}");
            clients.foldersChanged(java.util.Set.of(root)); // what the folder watcher says of the new .lotuspad
            assertThat(clients.missing(kt).orElseThrow().auto()).isFalse();
        }
    }

    @Example
    void theServerOnThePathServesAndNothingIsFetched() throws IOException {
        var bin = home.resolve("bin");
        program(bin, "kotlin-language-server");
        try (var clients = clients(List.of(bin))) {
            var kt = root.resolve("Main.kt");
            assertThat(clients.language(kt)).contains("kotlin");
            assertThat(clients.missing(kt)).isEmpty();
            var entry = clients.servers().scan().entries().get("kotlin");
            assertThat(entry.onPath()).contains(bin.resolve("kotlin-language-server"));
            assertThat(entry.managed()).isEmpty();
        }
    }

    @Example
    void anInstalledManagedServerServesAndTheChoiceOfSourceDecidesWhichOne() throws Exception {
        var bin = home.resolve("bin");
        var onPath = program(bin, "rust-analyzer");
        serveRust("#!/bin/sh\nexit 0\n");
        try (var clients = clients(List.of(bin))) {
            var rs = root.resolve("lib.rs");
            assertThat(clients.install("rust", p -> { })).isEqualTo("2026-11-30");
            var managed = home.resolve(".lotuspad/servers/rust/2026-11-30/rust-analyzer").toString();
            var spec = LspClients.spec(rs).orElseThrow();

            // automatic: the one on the search path first
            assertThat(clients.command(spec, ServerConfig.Entry.NONE)).contains(List.of(onPath.toString()));
            // the user chooses the managed one, or only the one on the path
            clients.choose("rust", ServerConfig.Source.MANAGED);
            assertThat(clients.command(spec, clients.config(root).of("rust"))).contains(List.of(managed));
            clients.choose("rust", ServerConfig.Source.PATH);
            assertThat(clients.command(spec, clients.config(root).of("rust"))).contains(List.of(onPath.toString()));
            var inventory = clients.servers().scan().entries().get("rust");
            assertThat(inventory.managed()).contains("2026-11-30");
            assertThat(inventory.onPath()).contains(onPath);
            assertThat(inventory.source()).isEqualTo(ServerConfig.Source.PATH);
        }
        // with nothing on the search path, the managed one serves
        try (var clients = clients(List.of())) {
            clients.choose("rust", ServerConfig.Source.AUTO);
            var spec = LspClients.spec(root.resolve("lib.rs")).orElseThrow();
            assertThat(clients.command(spec, ServerConfig.Entry.NONE)).isPresent();
            assertThat(clients.language(root.resolve("lib.rs"))).contains("rust");
            assertThat(clients.missing(root.resolve("lib.rs"))).isEmpty();
            // "path only" with nothing on it leaves the file without a server, and says so
            clients.choose("rust", ServerConfig.Source.PATH);
            assertThat(clients.language(root.resolve("lib.rs"))).isEmpty();
            assertThat(clients.missing(root.resolve("lib.rs")).orElseThrow().auto()).isFalse();
            clients.remove("rust");
            assertThat(clients.servers().scan().entries().get("rust").managed()).isEmpty();
        }
    }

    @Example
    void aRealProcessStartedFromTheManagedCommandAnswersInitialize() throws Exception {
        assumeFalse(Platform.current() == Platform.WINDOWS, "the stand-in server is a shell script");
        serveRust(SCRIPT);
        var events = new LinkedBlockingQueue<Lsp.Event>();
        try (var clients = clients(List.of(Path.of("/usr/bin"), Path.of("/bin")))) { // the script's own tools
            var rs = root.resolve("lib.rs");
            Files.writeString(rs, "fn main() {}\n");
            assertThat(clients.language(rs)).isEmpty();
            clients.install("rust", p -> { });
            assertThat(clients.language(rs)).contains("rust");
            var listener = Thread.ofVirtual().start(() -> {
                try {
                    clients.events(events::add);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            try {
                clients.open(root, rs, "fn main() {}\n", 1);
                var ready = false;
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
                while (!ready && System.nanoTime() < until) {
                    var e = events.poll(1, TimeUnit.SECONDS);
                    ready = e instanceof Lsp.Status s && s.state() == Lsp.ServerState.READY && s.text().equals("rust-analyzer ready");
                }
                assertThat(ready).as("the managed server answered initialize").isTrue();
            } finally {
                listener.interrupt();
            }
        }
    }

    @Example
    void choosingWritesTheUsersFileAndKeepsWhatItHolds() throws IOException {
        var user = Files.createDirectories(home.resolve(".lotuspad")).resolve(ServerConfig.FILE);
        Files.writeString(user, "{\"languageServers\": {\"python\": {\"command\": [\"pylsp\"], \"settings\": {\"a\": 1}}}}");
        try (var clients = clients(List.of())) {
            clients.choose("java", ServerConfig.Source.MANAGED);
            clients.autoInstall(false);
            var read = ServerConfig.parse(Files.readString(user));
            assertThat(read.problems()).isEmpty();
            assertThat(read.config().of("java").origin()).isEqualTo(ServerConfig.Source.MANAGED);
            assertThat(read.config().of("python").command()).contains(List.of("pylsp"));
            assertThat(read.config().of("python").settings()).contains("{\"a\":1}");
            assertThat(read.config().installsByItself()).isFalse();
            // no temporary file is left beside it
            try (var list = Files.list(user.getParent())) {
                assertThat(list.map(p -> p.getFileName().toString()).toList()).containsExactly(ServerConfig.FILE);
            }
        }
    }

    @Example
    void aFileWithProblemsIsNeverOverwrittenWithAGuess() throws IOException {
        var user = Files.createDirectories(home.resolve(".lotuspad")).resolve(ServerConfig.FILE);
        var text = "{\"languageServers\": {\"go\": {\"command\": 3}}}";
        Files.writeString(user, text);
        try (var clients = clients(List.of())) {
            assertThatThrownBy(() -> clients.choose("java", ServerConfig.Source.MANAGED)).isInstanceOf(IOException.class)
                    .hasMessageContaining("fix them first");
        }
        assertThat(user).hasContent(text);
        assertThat(Optional.of(user)).isPresent();
    }
}
