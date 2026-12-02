package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import net.jqwik.api.Example;

/**
 * The real client against pyright, when it is installed (skipped otherwise): problems arrive, completion,
 * hover and definition answer, and a late update is dropped.
 */
class LspClientsTest {

    @Example
    void pyrightFindsProblemsAndCompletes() throws Exception {
        var clients = new LspClients(LspClients.searchPath());
        var py = Path.of("x.py");
        if (clients.language(py).isEmpty()) {
            System.out.println("LspClientsTest: no Python server on this machine, skipped");
            return;
        }
        var root = Files.createTempDirectory("lsp").toRealPath();
        var file = root.resolve("main.py");
        var text = "import os\n\ndef greet(name: str) -> str:\n    return 'hi ' + name\n\nprint(greet(1))\nos.pa\n";
        Files.writeString(file, text);
        var events = new LinkedBlockingQueue<Lsp.Event>();
        var listener = Thread.ofVirtual().start(() -> {
            try {
                clients.events(events::add);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            clients.open(root, file, text, 1);
            Lsp.Diagnostics found = null;
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
            while (found == null && System.nanoTime() < until) {
                var e = events.poll(1, TimeUnit.SECONDS);
                if (e instanceof Lsp.Diagnostics d && d.file().equals(file) && !d.diagnostics().isEmpty()) {
                    found = d;
                }
            }
            assertThat(found).as("pyright reported problems").isNotNull();
            assertThat(found.diagnostics()).anyMatch(d -> d.span().start().line() == 5); // greet(1): not a str

            var items = clients.complete(file, new Lsp.Pos(6, 5)); // after "os.pa"
            assertThat(items).extracting(Lsp.Completion::label).contains("path");

            var hover = clients.hover(file, new Lsp.Pos(5, 7)); // on greet
            assertThat(hover).isPresent();
            assertThat(hover.get()).contains("greet");

            var defs = clients.definition(file, new Lsp.Pos(5, 7));
            assertThat(defs).extracting(Lsp.Location::file).contains(file);
            assertThat(defs.getFirst().span().start().line()).isEqualTo(2);

            // a late, older update changes nothing: completion still sees "os.pa"
            clients.change(root, file, text.replace("os.pa", "os.pa"), 3);
            clients.change(root, file, "import os\nos.\n", 2);
            assertThat(clients.complete(file, new Lsp.Pos(6, 5))).extracting(Lsp.Completion::label).contains("path");
        } finally {
            listener.interrupt();
            clients.close();
            try (var walk = Files.walk(root)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        assertThat(List.of(1)).isNotEmpty();
    }
}
