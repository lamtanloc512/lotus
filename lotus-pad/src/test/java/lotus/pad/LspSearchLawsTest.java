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
 * at once.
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
