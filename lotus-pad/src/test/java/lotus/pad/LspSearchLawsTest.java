package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import net.jqwik.api.Example;

/**
 * What a folder's language costs: where a server's program is is read from the search path once, and again only after
 * a restart or a rescan (what a command that ended well, an install, asks).
 *
 * <p>The editor asks about every open file on every message ({@code Code.sync}, {@code Decor.follow}), so a search
 * path walked per file put a disk read in the fold of each keystroke: a Windows window stalled for 250 ms to 2.3 s on
 * each language server event, caught by the watchdog in {@code Programs.find}. These laws are what keeps a warmed
 * folder free of the search path. A {@code servers.json} is not kept that way: its time is checked, so an edit applies
 * at once; where the nearest one is is looked for once per folder, and again when the folder watcher reports a change
 * at or above it ({@code LanguagePort.foldersChanged}), after a rescan or after a restart.
 */
class LspSearchLawsTest {

    /** The name a program has on this machine's search path: Windows finds it by a listed extension only. */
    private static String named(String program) {
        return lotus.process.Programs.Rules.current() == lotus.process.Programs.Rules.WINDOWS
                ? program + ".exe"
                : program;
    }

    /** {@code name} as an installed program in {@code dir}, executable where the file system has that bit. */
    private static Path program(Path dir, String name) throws IOException {
        var file = Files.writeString(dir.resolve(name), "");
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        } catch (UnsupportedOperationException e) {
            // Windows: a regular file counts as executable
        }
        return file;
    }

    private static Path folder(Path root, String... names) throws IOException {
        return Files.createDirectories(root.resolve(Path.of("", names)));
    }

    @Example
    void theSearchPathIsReadOnceUntilARestart() throws Exception {
        var root = Files.createTempDirectory("lsp-search");
        var bin = folder(root, "bin");
        var home = folder(root, "home");
        var project = folder(root, "project");
        var jdtls = program(bin, named("jdtls"));
        var file = Files.writeString(project.resolve("App.java"), "");
        try (var clients = new LspClients(List.of(bin), home)) {
            assertThat(clients.language(file)).contains("java");
            Files.delete(jdtls);
            assertThat(clients.language(file)).as("the folder was answered already").contains("java");
            clients.restart();
            assertThat(clients.language(file)).as("a restart reads the disk again").isEmpty();
        }
    }

    @Example
    void aProgramInstalledLaterIsFoundAfterARescanOrARestart() throws Exception {
        var root = Files.createTempDirectory("lsp-missing");
        var bin = folder(root, "bin");
        var home = folder(root, "home");
        var project = folder(root, "project");
        var file = Files.writeString(project.resolve("App.java"), "");
        try (var clients = new LspClients(List.of(bin), home)) {
            assertThat(clients.missing(file)).isPresent();
            program(bin, named("jdtls"));
            assertThat(clients.missing(file)).as("the search path was walked already").isPresent();
            clients.rescan(); // what a command that ended well (an install) asks
            assertThat(clients.missing(file)).isEmpty();
            assertThat(clients.language(file)).contains("java");
            Files.delete(bin.resolve(named("jdtls")));
            clients.restart();
            assertThat(clients.missing(file)).as("a restart reads the disk again too").isPresent();
        }
    }

    @Example
    void theNearestServersJsonIsLookedForOnceUntilTheWatcherSaysAFolderAboveChanged() throws Exception {
        var root = Files.createTempDirectory("lsp-nearest");
        var bin = folder(root, "bin");
        var home = folder(root, "home");
        var project = folder(root, "project");
        var deep = folder(project, "src", "main", "java");
        program(bin, named("jdtls"));
        var file = Files.writeString(deep.resolve("App.java"), "");
        try (var clients = new LspClients(List.of(bin), home)) {
            assertThat(clients.language(file)).contains("java");
            var settings = folder(project, ".lotuspad").resolve(ServerConfig.FILE);
            Files.writeString(settings, "{\"languageServers\": {\"java\": {\"disabled\": true}}}");
            assertThat(clients.language(file)).as("the folders above were walked already").contains("java");
            clients.foldersChanged(java.util.Set.of(folder(root, "elsewhere")));
            assertThat(clients.language(file)).as("a change beside the project changes nothing").contains("java");
            clients.foldersChanged(java.util.Set.of(settings.getParent()));
            assertThat(clients.language(file)).as("the watcher's news of .lotuspad finds the file").isEmpty();
            Files.writeString(settings, "{\"languageServers\": {\"java\": {\"disabled\": false}}}");
            Files.setLastModifiedTime(settings, java.nio.file.attribute.FileTime.fromMillis(
                    System.currentTimeMillis() + 5000));
            assertThat(clients.language(file)).as("the file found is read again when it changes").contains("java");
            Files.delete(settings);
            assertThat(clients.language(file)).as("a file found and gone is looked for again").contains("java");
            Files.writeString(settings, "{\"languageServers\": {\"java\": {\"disabled\": true}}}");
            clients.rescan();
            assertThat(clients.language(file)).as("a rescan walks again").isEmpty();
        }
    }

    @Example
    void eachFolderIsAskedItsOwnWay() throws Exception {
        var root = Files.createTempDirectory("lsp-folders");
        var bin = folder(root, "bin");
        var home = folder(root, "home");
        var served = folder(root, "served");
        var off = folder(root, "off");
        program(bin, named("jdtls"));
        Files.writeString(folder(off, ".lotuspad").resolve(ServerConfig.FILE),
                "{\"languageServers\": {\"java\": {\"disabled\": true}}}");
        var servedFile = Files.writeString(served.resolve("App.java"), "");
        var offFile = Files.writeString(off.resolve("App.java"), "");
        try (var clients = new LspClients(List.of(bin), home)) {
            assertThat(clients.language(servedFile)).contains("java");
            assertThat(clients.language(offFile)).isEmpty();
            assertThat(clients.missing(offFile)).isEmpty();
        }
    }

    @Example
    void aFileOfNoKnownLanguageAsksNothing() throws Exception {
        var root = Files.createTempDirectory("lsp-unknown");
        var bin = folder(root, "bin");
        var home = folder(root, "home");
        var project = folder(root, "project");
        program(bin, named("jdtls"));
        var file = Files.writeString(project.resolve("notes.txt"), "");
        try (var clients = new LspClients(List.of(bin), home)) {
            assertThat(clients.language(file)).isEmpty();
            assertThat(clients.missing(file)).isEmpty();
        }
    }
}
