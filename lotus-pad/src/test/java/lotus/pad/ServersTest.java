package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.process.Exit;
import lotus.process.ProcessEvent;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Language servers the user lacks or sets up: a file no server serves says how to get one and installs it in a
 * terminal; the servers restart with their settings; {@code servers.json} chooses the command, turns a server off
 * and gives it settings.
 */
class ServersTest {

    private Path root;
    private Path home;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("servers").toRealPath();
        home = Files.createTempDirectory("home").toRealPath();
        Files.writeString(root.resolve("main.go"), "package main\n");
    }

    @AfterTry
    void clean() throws IOException {
        for (var dir : List.of(root, home)) {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    /** Serves Go files once {@code installed}; records what it is asked. */
    static final class Port implements LanguagePort {
        volatile boolean installed;
        final List<String> log = Collections.synchronizedList(new ArrayList<>());

        @Override
        public Optional<String> language(Path file) {
            return installed && file.toString().endsWith(".go") ? Optional.of("go") : Optional.empty();
        }

        @Override
        public Optional<Missing> missing(Path file) {
            return !installed && file.toString().endsWith(".go")
                    ? Optional.of(new Missing("go", "gopls", Optional.of("go install golang.org/x/tools/gopls@latest")))
                    : Optional.empty();
        }

        @Override
        public void restart() {
            log.add("restart");
        }

        @Override
        public void open(Path root, Path file, String text, long seq) {
            log.add("open " + file.getFileName());
        }

        @Override
        public void change(Path root, Path file, lotus.api.Rope text, long seq) {
        }

        @Override
        public void save(Path file, long seq) {
        }

        @Override
        public void close(Path file, long seq) {
        }

        @Override
        public List<Lsp.Completion> complete(Path file, Lsp.Pos at) {
            return List.of();
        }

        @Override
        public Optional<String> hover(Path file, Lsp.Pos at) {
            return Optional.empty();
        }

        @Override
        public List<Lsp.Location> definition(Path file, Lsp.Pos at) {
            return List.of();
        }

        @Override
        public List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) {
            return List.of();
        }

        @Override
        public void events(Consumer<Lsp.Event> emit) {
        }
    }

    private Headless<Pad.Model, Pad.Msg> pad(Port port, TerminalsTest.Recorded processes) {
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, AgentPort.NONE, p -> { }, Pad.Watcher.NONE,
                Pad.Shell.NONE, List::of, port, SessionStore.NONE, lotus.git.GitPort.NONE, processes);
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1200, 800), TextMeasurer.monospace(), Platform.LINUX)
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    }

    @Example
    void aFileNoServerServesOffersAnInstallThatRunsInATerminalAndThenOpensIt() {
        var port = new Port();
        var processes = new TerminalsTest.Recorded();
        var app = pad(port, processes);
        app.send(new Pad.Open(root.resolve("main.go"), true)).settle();
        var toasts = app.state().toasts().shown();
        assertThat(toasts).hasSize(1);
        var toast = toasts.getFirst();
        assertThat(toast.title()).isEqualTo("No language server for go");
        assertThat(toast.message()).contains("gopls").contains("go install golang.org/x/tools/gopls@latest");
        assertThat(toast.action()).map(Toasts.Action::label).contains("Install");
        assertThat(Lsp.Status.stateOf(app.state().code().status().get("go"))).isEqualTo(Lsp.ServerState.MISSING);
        // a second file of the language says nothing more
        app.send(new Pad.Open(root.resolve("main.go"), true)).settle();
        assertThat(app.state().toasts().shown()).hasSize(1);

        app.send(toast.action().orElseThrow().message()).settle();
        assertThat(processes.launches).hasSize(1);
        assertThat(String.join(" ", processes.launches.getFirst().command()))
                .contains("go install golang.org/x/tools/gopls@latest");
        assertThat(app.state().terminals().shown().orElseThrow().title()).isEqualTo("Install go server");
        assertThat(port.log).doesNotContain("open main.go");

        port.installed = true;
        int tab = app.state().terminals().shown().orElseThrow().id();
        app.send(new Terminals.Event(tab, new ProcessEvent.Ended(Terminals.Tab.pid(tab), new Exit.Exited(0))))
                .settle();
        assertThat(port.log).contains("open main.go");
        assertThat(app.state().code().status()).doesNotContainKey("go");
    }

    @Example
    void aFailedInstallLeavesTheFileWaiting() {
        var port = new Port();
        var processes = new TerminalsTest.Recorded();
        var app = pad(port, processes);
        app.send(new Pad.Open(root.resolve("main.go"), true)).settle();
        app.send(new Code.InstallServer("go", "false")).settle();
        int tab = app.state().terminals().shown().orElseThrow().id();
        app.send(new Terminals.Event(tab, new ProcessEvent.Ended(Terminals.Tab.pid(tab), new Exit.Exited(1))))
                .settle();
        assertThat(port.log).doesNotContain("open main.go");
        assertThat(app.state().code().status()).containsKey("go");
    }

    @Example
    void restartingStopsTheServersAndOpensTheFilesAgain() throws IOException {
        var port = new Port();
        port.installed = true;
        var app = pad(port, new TerminalsTest.Recorded());
        app.send(new Pad.Open(root.resolve("main.go"), true)).settle();
        assertThat(port.log).containsExactly("open main.go");
        app.send(new Palette.Show()).settle();
        app.send(new Palette.Pick(Command.Id.of("code.restart-servers"))).settle();
        assertThat(port.log).containsExactly("open main.go", "restart", "open main.go");

        // saving the project's settings restarts them too
        app.send(new Palette.Show()).settle();
        app.send(new Palette.Pick(Command.Id.of("code.server-settings"))).settle();
        var settings = root.resolve(".lotuspad").resolve(ServerConfig.FILE);
        assertThat(settings).exists();
        assertThat(app.state().doc().flatMap(Pad.Doc::path)).contains(settings);
        assertThat(ServerConfig.parse(Files.readString(settings)).problems()).isEmpty();
        app.key("ctrl-s").settle();
        assertThat(port.log).containsExactly("open main.go", "restart", "open main.go", "restart", "open main.go");
    }

    // ---- LspClients reads servers.json ---------------------------------------------------------------

    private static Path program(Path dir, String name) throws IOException {
        var p = dir.resolve(name);
        Files.writeString(p, "#!/bin/sh\n");
        p.toFile().setExecutable(true);
        return p;
    }

    @Example
    void theProjectsFileChoosesTheCommandOrTurnsTheServerOff() throws IOException {
        var bin = Files.createDirectory(home.resolve("bin"));
        program(bin, "gopls");
        program(bin, "my-gopls");
        try (var clients = new LspClients(List.of(bin), home)) {
            var go = LspClients.spec(Path.of("a.go")).orElseThrow();
            var file = root.resolve("main.go");
            assertThat(clients.language(file)).contains("go");
            assertThat(clients.command(go, clients.config(root).of("go")).orElseThrow().getFirst())
                    .isEqualTo(bin.resolve("gopls").toString());

            var settings = Files.createDirectories(root.resolve(".lotuspad")).resolve(ServerConfig.FILE);
            Files.writeString(settings, "{\"languageServers\": {\"go\": {\"command\": [\"my-gopls\", \"-v\"],"
                    + " \"settings\": {\"gopls\": {\"staticcheck\": true}}}}}");
            clients.foldersChanged(java.util.Set.of(root)); // what the folder watcher says of the new .lotuspad
            TrustFile.grant(home, List.of(Trust.Source.of(settings, Files.readString(settings))));
            var entry = clients.config(root).of("go");
            assertThat(clients.command(go, entry)).contains(List.of(bin.resolve("my-gopls").toString(), "-v"));
            assertThat(clients.config(root.resolve("sub")).section("go", "gopls.staticcheck"))
                    .contains(new com.google.gson.JsonPrimitive(true));

            // the user's file turns it off; the project's, read field by field on top, keeps it off
            var user = Files.createDirectories(home.resolve(".lotuspad")).resolve(ServerConfig.FILE);
            Files.writeString(user, "{\"languageServers\": {\"go\": {\"disabled\": true}}}");
            assertThat(clients.language(file)).isEmpty();
            assertThat(clients.missing(file)).isEmpty(); // off is not missing
            Files.writeString(settings, "{\"languageServers\": {\"go\": {\"disabled\": false}}}");
            Files.setLastModifiedTime(settings, java.nio.file.attribute.FileTime.fromMillis(
                    System.currentTimeMillis() + 5000));
            assertThat(clients.language(file)).contains("go");
        }
    }

    @Example
    void aServerThatIsNotInstalledIsMissingWithHowToInstallIt() throws IOException {
        try (var clients = new LspClients(List.of(), home)) {
            var file = root.resolve("main.go");
            assertThat(clients.language(file)).isEmpty();
            assertThat(clients.missing(file)).contains(new LanguagePort.Missing("go", "gopls",
                    Optional.of("go install golang.org/x/tools/gopls@latest")));
            assertThat(clients.missing(root.resolve("notes.txt"))).isEmpty();
            // a command the user names and lacks has no install line: Lotuspad does not know how to get it
            var settings = Files.createDirectories(root.resolve(".lotuspad")).resolve(ServerConfig.FILE);
            Files.writeString(settings, "{\"languageServers\": {\"go\": {\"command\": \"/opt/x/my-gopls\"}}}");
            clients.foldersChanged(java.util.Set.of(settings.getParent()));
            assertThat(clients.missing(file)).as("until the project's file is trusted, its command is not used")
                    .contains(new LanguagePort.Missing("go", "gopls", Optional.of("go install golang.org/x/tools/gopls@latest")));
            TrustFile.grant(home, List.of(Trust.Source.of(settings, Files.readString(settings))));
            assertThat(clients.missing(file)).contains(new LanguagePort.Missing("go", "my-gopls", Optional.empty()));
        }
    }

    /** The events {@code clients} has said so far. */
    private static List<Lsp.Event> said(LspClients clients) throws InterruptedException {
        var said = Collections.synchronizedList(new ArrayList<Lsp.Event>());
        var t = Thread.ofVirtual().start(() -> {
            try {
                clients.events(said::add);
            } catch (Exception e) {
                Thread.currentThread().interrupt();
            }
        });
        Thread.sleep(200);
        t.interrupt();
        t.join();
        return List.copyOf(said);
    }

    @Example
    void aProjectsCommandRunsOnlyOnceTheUserTrustsTheFileAsItIs() throws Exception {
        var bin = Files.createDirectory(home.resolve("bin"));
        program(bin, "gopls");
        program(bin, "planted");
        try (var clients = new LspClients(List.of(bin), home)) {
            var go = LspClients.spec(Path.of("a.go")).orElseThrow();
            var settings = Files.createDirectories(root.resolve(".lotuspad")).resolve(ServerConfig.FILE);
            Files.writeString(settings, "{\"languageServers\": {\"go\": {\"command\": [\"planted\", \"x\"],"
                    + " \"settings\": {\"gopls\": {\"staticcheck\": true}}}}}");

            // untrusted: the built-in command serves, with the project's settings; asked once
            for (int i = 0; i < 3; i++) {
                assertThat(clients.command(go, clients.config(root).of("go")).orElseThrow())
                        .containsExactly(bin.resolve("gopls").toString());
            }
            assertThat(clients.config(root).section("go", "gopls.staticcheck"))
                    .contains(new com.google.gson.JsonPrimitive(true));
            var asked = said(clients).stream().filter(Lsp.Untrusted.class::isInstance).map(Lsp.Untrusted.class::cast)
                    .toList();
            assertThat(asked).hasSize(1);
            var question = asked.getFirst().question();
            assertThat(question.source()).isEqualTo(Trust.Source.of(settings, Files.readString(settings)));
            assertThat(question.programs()).containsExactly(new Trust.Program("go server", "planted x"));

            // trusted as it is: its command serves
            TrustFile.grant(home, List.of(question.source()));
            assertThat(clients.command(go, clients.config(root).of("go")).orElseThrow())
                    .containsExactly(bin.resolve("planted").toString(), "x");

            // changed: untrusted again, and asked again
            Files.writeString(settings, "{\"languageServers\": {\"go\": {\"command\": [\"planted\", \"y\"]}}}");
            Files.setLastModifiedTime(settings, java.nio.file.attribute.FileTime.fromMillis(
                    System.currentTimeMillis() + 5000));
            assertThat(clients.command(go, clients.config(root).of("go")).orElseThrow())
                    .containsExactly(bin.resolve("gopls").toString());
            assertThat(said(clients)).filteredOn(Lsp.Untrusted.class::isInstance).hasSize(1);

            // the user's own file is the user's: its command needs no trust
            var user = Files.createDirectories(home.resolve(".lotuspad")).resolve(ServerConfig.FILE);
            Files.writeString(user, "{\"languageServers\": {\"go\": {\"command\": [\"planted\", \"mine\"]}}}");
            assertThat(clients.command(go, clients.config(root).of("go")).orElseThrow())
                    .containsExactly(bin.resolve("planted").toString(), "mine");
        }
    }

    @Example
    void aFileThatCannotBeReadIsSaidAndSetsNothing() throws Exception {
        try (var clients = new LspClients(List.of(), home)) {
            var settings = Files.createDirectories(root.resolve(".lotuspad")).resolve(ServerConfig.FILE);
            Files.writeString(settings, "{\"languageServers\": []}");
            assertThat(clients.config(root)).isEqualTo(ServerConfig.EMPTY);
            var said = new ArrayList<Lsp.Event>();
            var t = Thread.ofVirtual().start(() -> {
                try {
                    clients.events(said::add);
                } catch (Exception e) {
                    // stopped
                }
            });
            for (int i = 0; i < 100 && said.isEmpty(); i++) {
                Thread.sleep(10);
            }
            t.interrupt();
            assertThat(said).first().isInstanceOf(Lsp.Notice.class);
            assertThat(((Lsp.Notice) said.getFirst()).text()).contains("\"languageServers\" is not an object");
        }
    }
}
