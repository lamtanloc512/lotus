package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Lotuspad installs language servers by itself: opening a Kotlin file with none found fetches the managed one with a
 * toast, then starts it with the managed command; Settings lists, installs, updates, removes and chooses. The installer
 * is faked, so no network and no disk of the user's are touched.
 */
class ServersInstallTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("install").toRealPath();
        Files.writeString(root.resolve("Main.kt"), "fun main() {}\n");
        Files.writeString(root.resolve("Other.kt"), "fun other() {}\n");
        Files.writeString(root.resolve("main.go"), "package main\n");
    }

    @AfterTry
    void clean() {
        ManagedServers.delete(root);
    }

    /** An installer that records what it is asked, takes {@code steps} to finish, and can fail. */
    static final class Manager implements ServerManager {
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        final Port port;
        volatile String failure;
        final java.util.Map<String, String> latest = new java.util.concurrent.ConcurrentHashMap<>(
                java.util.Map.of("java", "1.64.0", "kotlin", "271.3588.0", "rust", "2026-11-30"));
        volatile boolean auto = true;
        volatile ServerConfig.Source kotlinSource = ServerConfig.Source.AUTO;
        volatile Optional<Path> javaOnPath = Optional.empty();
        /** Called as the fetch reports, to read the editor between steps. */
        volatile Runnable peek = () -> { };

        Manager(Port port) {
            this.port = port;
        }

        @Override
        public Inventory scan() {
            var entries = new LinkedHashMap<String, Entry>();
            entries.put("java", new Entry(javaOnPath, Optional.ofNullable(port.managed.get("java")),
                    ServerConfig.Source.AUTO, true, true));
            entries.put("kotlin", new Entry(Optional.empty(), Optional.ofNullable(port.managed.get("kotlin")), kotlinSource,
                    true, true));
            entries.put("rust", new Entry(Optional.empty(), Optional.ofNullable(port.managed.get("rust")),
                    ServerConfig.Source.AUTO, true, false));
            entries.put("go", new Entry(Optional.empty(), Optional.empty(), ServerConfig.Source.AUTO, false, false));
            return new Inventory(entries, auto);
        }

        @Override
        public String latest(String language) throws IOException {
            log.add("latest " + language);
            return latest.getOrDefault(language, "1.0");
        }

        @Override
        public String install(String language, Consumer<Managed.Progress> progress) throws IOException {
            log.add("install " + language);
            progress.accept(new Managed.Progress(Managed.Phase.LOOKING, 0, 0));
            peek.run();
            progress.accept(new Managed.Progress(Managed.Phase.DOWNLOADING, 40, 100));
            peek.run();
            progress.accept(new Managed.Progress(Managed.Phase.DOWNLOADING, 100, 100));
            if (failure != null) {
                throw new IOException(failure);
            }
            progress.accept(new Managed.Progress(Managed.Phase.UNPACKING, 50, 100));
            port.managed.put(language, latest.getOrDefault(language, "1.0"));
            return port.managed.get(language);
        }

        @Override
        public void remove(String language) {
            log.add("remove " + language);
            port.managed.remove(language);
        }

        @Override
        public void choose(String language, ServerConfig.Source source) {
            log.add("choose " + language + " " + source);
            if (language.equals("kotlin")) {
                kotlinSource = source;
            }
        }

        @Override
        public void autoInstall(boolean on) {
            log.add("auto " + on);
            auto = on;
        }
    }

    /** Serves Kotlin files once the managed server is there, and says it starts it with the managed command. */
    static final class Port implements LanguagePort {
        final java.util.Map<String, String> managed = new java.util.concurrent.ConcurrentHashMap<>();
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        volatile boolean auto = true;
        volatile boolean managedKnown = true;
        Manager manager;

        @Override
        public ServerManager servers() {
            return manager;
        }

        @Override
        public Optional<String> language(Path file) {
            return file.toString().endsWith(".kt") && managed.containsKey("kotlin") ? Optional.of("kotlin") : Optional.empty();
        }

        @Override
        public Optional<Missing> missing(Path file) {
            return file.toString().endsWith(".kt") && !managed.containsKey("kotlin")
                    ? Optional.of(new Missing("kotlin", "kotlin-language-server", Optional.empty(), managedKnown, auto))
                    : file.toString().endsWith(".go")
                    ? Optional.of(new Missing("go", "gopls", Optional.of("go install golang.org/x/tools/gopls@latest")))
                    : Optional.empty();
        }

        @Override
        public void restart() {
            log.add("restart");
        }

        @Override
        public void open(Path root, Path file, String text, long seq) {
            log.add("open " + file.getFileName() + " with " + (managed.containsKey("kotlin") ? "managed" : "?"));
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

    private Pad.Env env;

    private Headless<Pad.Model, Pad.Msg> pad(Port port, Manager manager) {
        port.manager = manager;
        env = new Pad.Env(() -> { }, Optional::empty, p -> { }, AgentPort.NONE, p -> { }, Pad.Watcher.NONE,
                Pad.Shell.NONE, List::of, port, SessionStore.NONE, lotus.git.GitPort.NONE,
                lotus.process.ProcessPort.NONE);
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1200, 800), TextMeasurer.monospace(), Platform.LINUX)
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    }

    private static List<String> titles(Headless<Pad.Model, Pad.Msg> app) {
        return app.state().toasts().shown().stream().map(Toasts.Toast::title).toList();
    }

    @Example
    void openingAKotlinFileWithNoServerFetchesTheManagedOneAndStartsIt() {
        var port = new Port();
        var manager = new Manager(port);
        var app = pad(port, manager);
        var seen = new ArrayList<String>();
        manager.peek = () -> seen.add("peeked");
        app.send(new Pad.Open(root.resolve("Main.kt"), true)).settle();

        assertThat(manager.log).startsWith("install kotlin");
        assertThat(manager.log.stream().filter(l -> l.startsWith("install"))).hasSize(1);
        assertThat(port.log).contains("open Main.kt with managed");
        var shown = app.state().toasts().shown();
        assertThat(shown).extracting(Toasts.Toast::title).containsExactly("Kotlin server ready");
        assertThat(shown.getFirst().message()).contains("271.3588.0").contains("Kotlin Language Server by JetBrains");
        assertThat(app.state().code().status()).doesNotContainKey("kotlin");
        assertThat(app.state().code().servers().of("kotlin")).isEqualTo(new Managed.Installed("271.3588.0"));
        assertThat(app.state().code().servers().toasts()).isEmpty();

        // a second file of the language opens at once, nothing more is fetched
        app.send(new Pad.Open(root.resolve("Other.kt"), true)).settle();
        assertThat(manager.log.stream().filter(l -> l.startsWith("install"))).hasSize(1);
        assertThat(port.log).contains("open Other.kt with managed");
    }

    @Example
    void theToastShowsTheFetchAsItGoesAndSettlesWhenItIsReady() {
        var port = new Port();
        var manager = new Manager(port);
        var app = pad(port, manager);
        var model = app.state();
        var begun = Servers.update(model, new Servers.Install("kotlin"), env);
        var toast = begun.state().toasts().shown().getFirst();
        assertThat(toast.title()).isEqualTo("Installing the Kotlin language server");
        assertThat(toast.message()).contains("Looking up");
        assertThat(begun.state().code().servers().of("kotlin")).isInstanceOf(Managed.Fetching.class);
        assertThat(begun.state().code().status().get("kotlin")).startsWith("Installing ");
        assertThat(Lsp.Status.stateOf(begun.state().code().status().get("kotlin"))).isEqualTo(Lsp.ServerState.STARTING);

        var half = Servers.update(begun.state(), new Servers.Advanced("kotlin",
                new Managed.Progress(Managed.Phase.DOWNLOADING, 40, 100)), env).state();
        assertThat(half.toasts().shown()).hasSize(1);
        assertThat(half.toasts().shown().getFirst().id()).isEqualTo(toast.id());
        assertThat(half.toasts().shown().getFirst().message()).contains("Downloading 40%");
        assertThat(half.code().status().get("kotlin")).contains("Downloading 40%");

        // a second press while it fetches starts nothing
        var again = Servers.update(half, new Servers.Install("kotlin"), env);
        assertThat(again.state()).isEqualTo(half);

        // the user closes the toast: progress says nothing more
        var closed = Toasts.update(half, new Toasts.Close(toast.id()));
        assertThat(Servers.update(closed.state(), new Servers.Advanced("kotlin",
                new Managed.Progress(Managed.Phase.UNPACKING, 5, 10)), env).state().toasts().shown()).isEmpty();
    }

    @Example
    void anUpdateStartsTheServersAgainFromTheNewFiles() {
        var port = new Port();
        port.managed.put("kotlin", "271.2085.0");
        var manager = new Manager(port);
        var app = pad(port, manager);
        app.send(new Pad.Open(root.resolve("Main.kt"), true)).settle();
        assertThat(port.log).containsExactly("open Main.kt with managed");
        app.send(new Settings.Show(Settings.Section.SERVERS)).settle();
        assertThat(app.state().code().servers().of("kotlin")).isEqualTo(new Managed.UpdateAvailable("271.2085.0", "271.3588.0"));
        app.send(new Servers.Install("kotlin")).settle();
        assertThat(app.state().code().servers().of("kotlin")).isEqualTo(new Managed.Installed("271.3588.0"));
        assertThat(port.log).containsSubsequence("restart", "open Main.kt with managed");
    }

    @Example
    void aFailureSaysWhyKeepsTheFileWaitingAndCanBeTriedAgain() {
        var port = new Port();
        var manager = new Manager(port);
        manager.failure = "checksum mismatch for kotlin-server.vsix";
        var app = pad(port, manager);
        app.send(new Pad.Open(root.resolve("Main.kt"), true)).settle();

        assertThat(port.log).doesNotContain("open Main.kt with managed");
        var toast = app.state().toasts().shown().getFirst();
        assertThat(toast.title()).isEqualTo("Could not install the Kotlin language server");
        assertThat(toast.message()).contains("checksum mismatch");
        assertThat(toast.action()).map(Toasts.Action::label).contains("Try again");
        assertThat(app.state().code().servers().of("kotlin")).isInstanceOf(Managed.Failed.class);
        assertThat(Lsp.Status.stateOf(app.state().code().status().get("kotlin"))).isEqualTo(Lsp.ServerState.FAILED);

        // opening another file does not start another fetch by itself
        app.send(new Pad.Open(root.resolve("Other.kt"), true)).settle();
        assertThat(manager.log.stream().filter(l -> l.startsWith("install"))).hasSize(1);

        manager.failure = null;
        app.send(toast.action().orElseThrow().message()).settle();
        assertThat(manager.log.stream().filter(l -> l.startsWith("install"))).hasSize(2);
        assertThat(port.log).contains("open Main.kt with managed");
        assertThat(app.state().code().servers().of("kotlin")).isEqualTo(new Managed.Installed("271.3588.0"));
    }

    @Example
    void withAutomaticInstallsOffTheToastOffersTheInstall() {
        var port = new Port();
        port.auto = false;
        var manager = new Manager(port);
        var app = pad(port, manager);
        app.send(new Pad.Open(root.resolve("Main.kt"), true)).settle();

        assertThat(manager.log).isEmpty();
        var toast = app.state().toasts().shown().getFirst();
        assertThat(toast.title()).isEqualTo("No language server for kotlin");
        assertThat(toast.message()).contains("Kotlin Language Server by JetBrains");
        assertThat(toast.action()).map(Toasts.Action::label).contains("Install");
        app.send(toast.action().orElseThrow().message()).settle();
        assertThat(manager.log).startsWith("install kotlin");
        assertThat(port.log).contains("open Main.kt with managed");
    }

    @Example
    void aLanguageLotuspadCannotFetchKeepsTheCommandToInstallByHand() {
        var port = new Port();
        var manager = new Manager(port);
        var app = pad(port, manager);
        app.send(new Pad.Open(root.resolve("main.go"), true)).settle();
        var toast = app.state().toasts().shown().getFirst();
        assertThat(toast.title()).isEqualTo("No language server for go");
        assertThat(toast.message()).contains("go install golang.org/x/tools/gopls@latest");
        assertThat(manager.log).isEmpty();
    }

    // ---- the page in Settings ---------------------------------------------------------------------------

    private Headless<Pad.Model, Pad.Msg> page(Port port, Manager manager) {
        return pad(port, manager).send(new Settings.Show(Settings.Section.SERVERS)).settle();
    }

    @Example
    void settingsListsEveryServerWithWhatServesItAndWhatCanBeDone() {
        var port = new Port();
        port.managed.put("kotlin", "271.2085.0");
        var manager = new Manager(port);
        manager.javaOnPath = Optional.of(Path.of("/opt/homebrew/bin/jdtls"));
        var app = page(port, manager);
        var rows = Servers.rows(app.state().code().servers(), Platform.LINUX);
        assertThat(rows).extracting(Servers.Row::id).containsExactly("java", "kotlin", "rust", "go");

        var java = rows.get(0);
        assertThat(java.status()).isEqualTo("Using the one on PATH, /opt/homebrew/bin/jdtls");
        assertThat(java.ok()).isTrue();
        assertThat(java.actions()).containsExactly(Servers.Action.INSTALL);
        assertThat(java.detail()).contains("EPL-2.0");

        var kotlin = rows.get(1);
        assertThat(kotlin.status()).isEqualTo("Using the managed server, version 271.2085.0");
        assertThat(kotlin.actions()).containsExactly(Servers.Action.UPDATE, Servers.Action.REMOVE); // the scan asked for updates
        assertThat(kotlin.detail()).contains("Update available: 271.2085.0 to 271.3588.0");

        var rust = rows.get(2);
        assertThat(rust.status()).isEqualTo("Not installed");
        assertThat(rust.actions()).containsExactly(Servers.Action.INSTALL);

        var go = rows.get(3);
        assertThat(go.actions()).containsExactly(Servers.Action.COPY); // gopls: no managed install, the command to copy
        assertThat(manager.log).contains("latest kotlin");

        var dump = app.dump();
        assertThat(dump).contains("Languages & Tools").contains("Install built-in servers automatically")
                .contains("Using the one on PATH, /opt/homebrew/bin/jdtls").contains("Update").contains("Remove");
    }

    @Example
    void installRemoveAndChoosePressedInSettingsRunAndRefresh() {
        var port = new Port();
        var manager = new Manager(port);
        var app = page(port, manager);

        app.send(new Servers.Install("rust")).settle();
        assertThat(manager.log).contains("install rust");
        assertThat(app.state().code().status()).as("no file waited, so no status is left behind").doesNotContainKey("rust");
        assertThat(app.state().code().servers().of("rust")).isEqualTo(new Managed.Installed("2026-11-30"));
        assertThat(app.dump()).contains("Using the managed server, version");

        app.send(new Servers.Remove("rust")).settle();
        assertThat(manager.log).contains("remove rust");
        assertThat(app.state().code().servers().of("rust")).isEqualTo(new Managed.Missing());

        port.managed.put("kotlin", "271.2085.0");
        app.send(new Servers.Scan()).settle();
        app.send(new Servers.Choose("kotlin", ServerConfig.Source.MANAGED)).settle();
        assertThat(manager.log).contains("choose kotlin MANAGED");
        assertThat(port.log).contains("restart"); // the servers start again with the choice
        var kotlin = Servers.rows(app.state().code().servers(), Platform.LINUX).get(1);
        assertThat(kotlin.source()).isEqualTo(ServerConfig.Source.MANAGED);
        assertThat(kotlin.choice()).isTrue();

        app.send(new Servers.SetAuto(false)).settle();
        assertThat(manager.log).contains("auto false");
        assertThat(app.state().code().servers().inventory().autoInstall()).isFalse();
    }

    @Example
    void everyButtonOnThePageIsPressable() {
        var port = new Port();
        port.managed.put("kotlin", "271.2085.0");
        port.managed.put("java", "1.64.0");
        var manager = new Manager(port);
        manager.javaOnPath = Optional.of(Path.of("/opt/homebrew/bin/jdtls"));
        var app = page(port, manager);
        app.press("Update").settle();
        assertThat(manager.log).contains("install kotlin");
        app.press("Use the one on PATH").settle();
        assertThat(manager.log).contains("choose java PATH");
        app.press("Use managed").settle();
        assertThat(manager.log).contains("choose java MANAGED");
        app.press("Automatic").settle();
        assertThat(manager.log).contains("choose java AUTO");
        port.managed.remove("java");
        app.send(new Servers.Scan()).settle();
        app.press("Remove").settle();
        assertThat(manager.log).doesNotContain("remove kotlin"); // removing asks first
        app.send(new Alerts.Confirm()).settle();
        assertThat(manager.log).contains("remove kotlin");
    }

    @Example
    void theCommandForWhatLotuspadCannotFetchCanBeCopied() {
        var port = new Port();
        var manager = new Manager(port);
        var app = page(port, manager);
        var go = Servers.rows(app.state().code().servers(), Platform.LINUX).get(3);
        assertThat(go.command()).contains("go install golang.org/x/tools/gopls@latest");
        assertThat(go.actions()).containsExactly(Servers.Action.COPY);
        assertThat(app.dump()).contains("go install golang.org/x/tools/gopls@latest");
        app.press("Copy command").settle();
        assertThat(app.state().toasts().shown()).extracting(Toasts.Toast::title).contains("Copied");
    }

    @Example
    void aRowsStatusSaysWhatIsHappening() {
        var found = new ServerManager.Entry(Optional.empty(), Optional.empty(), ServerConfig.Source.AUTO, true, true);
        var fetching = new Managed.Fetching(Optional.empty(), new Managed.Progress(Managed.Phase.DOWNLOADING, 34, 100));
        var row = Servers.row("kotlin", found, fetching, Platform.MAC);
        assertThat(row.status()).isEqualTo("Downloading 34%");
        assertThat(row.busy()).isTrue();
        assertThat(row.actions()).isEmpty();
        var failed = Servers.row("kotlin", found, new Managed.Failed("no network", Optional.empty()), Platform.MAC);
        assertThat(failed.status()).isEqualTo("Could not install: no network");
        assertThat(failed.ok()).isFalse();
        assertThat(failed.actions()).containsExactly(Servers.Action.INSTALL);
        var path = new ServerManager.Entry(Optional.of(Path.of("/bin/kotlin-language-server")), Optional.of("1.0"),
                ServerConfig.Source.MANAGED, true, true);
        var chosen = Servers.row("kotlin", path, new Managed.Installed("1.0"), Platform.MAC);
        assertThat(chosen.status()).isEqualTo("Using the managed server, version 1.0");
        assertThat(chosen.detail()).contains("Also on the PATH at /bin/kotlin-language-server");
        assertThat(chosen.choice()).isTrue();
    }
}
