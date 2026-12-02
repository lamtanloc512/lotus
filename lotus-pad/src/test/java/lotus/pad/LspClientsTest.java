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

    // ---- symbol conversions, with LSP4J values built here --------------------------------------

    private static org.eclipse.lsp4j.Range range(int l1, int c1, int l2, int c2) {
        return new org.eclipse.lsp4j.Range(new org.eclipse.lsp4j.Position(l1, c1), new org.eclipse.lsp4j.Position(l2, c2));
    }

    @Example
    void aTreeOfDocumentSymbolsFlattensWithDepthsAndTheNameSpan() {
        var file = Path.of("/project/a.py");
        var method = new org.eclipse.lsp4j.DocumentSymbol("run", org.eclipse.lsp4j.SymbolKind.Method, range(3, 4, 5, 0),
                range(3, 8, 3, 11));
        var field = new org.eclipse.lsp4j.DocumentSymbol("size", org.eclipse.lsp4j.SymbolKind.Field, range(1, 4, 1, 12),
                range(1, 4, 1, 8));
        var type = new org.eclipse.lsp4j.DocumentSymbol("Box", org.eclipse.lsp4j.SymbolKind.Class, range(0, 0, 6, 0),
                range(0, 6, 0, 9));
        type.setChildren(List.of(field, method));
        var top = new org.eclipse.lsp4j.DocumentSymbol("main", org.eclipse.lsp4j.SymbolKind.Function, range(7, 0, 8, 0),
                range(7, 4, 7, 8));
        var got = LspClients.documentAnswer(file, List.of(org.eclipse.lsp4j.jsonrpc.messages.Either.forRight(type),
                org.eclipse.lsp4j.jsonrpc.messages.Either.forRight(top)));
        assertThat(got).extracting(Lsp.Symbol::name).containsExactly("Box", "size", "run", "main");
        assertThat(got).extracting(Lsp.Symbol::depth).containsExactly(0, 1, 1, 0);
        assertThat(got).extracting(Lsp.Symbol::container).containsExactly("", "Box", "Box", "");
        assertThat(got).extracting(Lsp.Symbol::kind).containsExactly(Lsp.SymbolKind.CLASS, Lsp.SymbolKind.FIELD,
                Lsp.SymbolKind.FUNCTION, Lsp.SymbolKind.FUNCTION);
        assertThat(got.get(2).at()).isEqualTo(new Lsp.Location(file, new Lsp.Span(new Lsp.Pos(3, 8), new Lsp.Pos(3, 11))));
    }

    @SuppressWarnings("deprecation")
    @Example
    void aFlatListOfSymbolInformationKeepsItsContainerAndSelectsAName() {
        var file = Path.of("/project/a.py");
        var info = new org.eclipse.lsp4j.SymbolInformation("run", org.eclipse.lsp4j.SymbolKind.Method,
                new org.eclipse.lsp4j.Location(file.toUri().toString(), range(3, 8, 3, 11)), "Box");
        var body = new org.eclipse.lsp4j.SymbolInformation("Box", org.eclipse.lsp4j.SymbolKind.Interface,
                new org.eclipse.lsp4j.Location(file.toUri().toString(), range(0, 0, 6, 0)));
        var got = LspClients.documentAnswer(file, List.of(org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(info),
                org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(body)));
        assertThat(got).extracting(Lsp.Symbol::name).containsExactly("run", "Box");
        assertThat(got).extracting(Lsp.Symbol::container).containsExactly("Box", "");
        assertThat(got).extracting(Lsp.Symbol::depth).containsExactly(0, 0);
        assertThat(got.get(0).at().span()).isEqualTo(new Lsp.Span(new Lsp.Pos(3, 8), new Lsp.Pos(3, 11)));
        assertThat(got.get(1).at().span()).isEqualTo(new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0))); // a body: its start
        assertThat(got.get(1).kind()).isEqualTo(Lsp.SymbolKind.INTERFACE);
    }

    @SuppressWarnings("deprecation")
    @Example
    void workspaceSymbolsComeInBothShapesAndThoseOutsideTheDiskAreLeftOut() {
        var file = Path.of("/project/a.py");
        var at = new org.eclipse.lsp4j.Location(file.toUri().toString(), range(2, 4, 2, 9));
        var info = new org.eclipse.lsp4j.SymbolInformation("greet", org.eclipse.lsp4j.SymbolKind.Function, at);
        var inJar = new org.eclipse.lsp4j.SymbolInformation("Map", org.eclipse.lsp4j.SymbolKind.Class,
                new org.eclipse.lsp4j.Location("jdt://contents/rt.jar/java.util/Map.class", range(0, 0, 0, 3)));
        var flat = LspClients.workspaceAnswer(org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(List.of(info, inJar)));
        assertThat(flat).extracting(Lsp.Symbol::name).containsExactly("greet");
        var located = new org.eclipse.lsp4j.WorkspaceSymbol("Box", org.eclipse.lsp4j.SymbolKind.Struct,
                org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(at), "pkg");
        var unlocated = new org.eclipse.lsp4j.WorkspaceSymbol("Lazy", org.eclipse.lsp4j.SymbolKind.Constant,
                org.eclipse.lsp4j.jsonrpc.messages.Either.forRight(
                        new org.eclipse.lsp4j.WorkspaceSymbolLocation(file.toUri().toString())));
        var rich = LspClients.workspaceAnswer(org.eclipse.lsp4j.jsonrpc.messages.Either.forRight(List.of(located, unlocated)));
        assertThat(rich).extracting(Lsp.Symbol::name).containsExactly("Box", "Lazy");
        assertThat(rich).extracting(Lsp.Symbol::container).containsExactly("pkg", "");
        assertThat(rich).extracting(Lsp.Symbol::kind).containsExactly(Lsp.SymbolKind.CLASS, Lsp.SymbolKind.CONSTANT);
        assertThat(rich.get(1).at().span()).isEqualTo(new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0)));
        assertThat(LspClients.workspaceAnswer(null)).isEmpty();
        assertThat(LspClients.documentAnswer(file, null)).isEmpty();
    }

    @Example
    void everyProtocolKindHasAKind() {
        for (var k : org.eclipse.lsp4j.SymbolKind.values()) {
            assertThat(LspClients.symbolKind(k)).isNotNull();
        }
        assertThat(LspClients.symbolKind(null)).isEqualTo(Lsp.SymbolKind.OTHER);
        assertThat(LspClients.symbolKind(org.eclipse.lsp4j.SymbolKind.Constructor)).isEqualTo(Lsp.SymbolKind.CONSTRUCTOR);
    }
}
