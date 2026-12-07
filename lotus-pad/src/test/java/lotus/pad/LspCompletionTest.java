package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import lotus.api.Platform;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Completions through the protocol, against {@link ScriptedServer} run as a process: listing and resolving. */
class LspCompletionTest {

    private Path home;
    private Path root;
    private Path log;
    private LspClients clients;

    @BeforeEach
    void start() throws Exception {
        assumeFalse(Platform.current() == Platform.WINDOWS, "the scripted server is started from a shell's search path");
        home = Files.createTempDirectory("lsp-home").toRealPath();
        root = Files.createTempDirectory("lsp-root").toRealPath();
        log = home.resolve("server.log");
        var json = new com.google.gson.Gson().toJson(ScriptedServer.command(log));
        Files.createDirectories(home.resolve(".lotuspad"));
        Files.writeString(home.resolve(".lotuspad").resolve(ServerConfig.FILE),
                "{\"languageServers\": {\"java\": {\"command\": " + json + "}}}");
        clients = new LspClients(List.of(Path.of("/usr/bin")), home);
    }

    @AfterEach
    void clean() throws Exception {
        if (clients != null) {
            clients.close();
        }
        for (var dir : new Path[] {home, root}) {
            if (dir == null) {
                continue;
            }
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    @Test
    void aListedItemIsResolvedWithItsDocumentationAndImport() throws Exception {
        var text = "class A {\n    Li\n}\n";
        var file = root.resolve("A.java");
        Files.writeString(file, text);
        clients.open(root, file, text, 1);
        var items = clients.complete(file, new Lsp.Pos(1, 6));
        assertThat(items).extracting(Lsp.Completion::label).containsExactly("List", "LinkedList");
        var list = items.getFirst();
        assertThat(list.unresolved()).as("the server resolves items").isTrue();
        assertThat(list.doc()).isEmpty();

        var done = clients.resolve(file, list);

        assertThat(ScriptedServer.lines(log)).as("the item goes back whole, its data too")
                .contains("resolve List {\"fqn\":\"java.util.List\"}");
        assertThat(done.unresolved()).isFalse();
        assertThat(done.detail()).isEqualTo("interface java.util.List<E>");
        assertThat(done.doc()).isEqualTo("An ordered collection.");
        assertThat(done.also()).containsExactly(new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0)),
                "import java.util.List;\n"));
        assertThat(clients.resolve(file, done)).as("nothing more to ask").isEqualTo(done);
    }

    @Test
    void anItemOfAnOlderListIsNotAsked() throws Exception {
        var text = "class A {\n    Li\n}\n";
        var file = root.resolve("A.java");
        Files.writeString(file, text);
        clients.open(root, file, text, 1);
        var old = clients.complete(file, new Lsp.Pos(1, 6)).getFirst();
        clients.complete(file, new Lsp.Pos(1, 6));

        assertThat(clients.resolve(file, old)).isEqualTo(old);
        assertThat(ScriptedServer.lines(log)).noneMatch(l -> l.startsWith("resolve"));
    }
}
