package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The real rust-analyzer, when it and a Rust toolchain with its sources are installed: Go to Definition on {@code String}
 * names a file of the standard library outside the project, which opens as a read-only copy. Skipped otherwise, or with
 * {@code -Dlotus.skipRealServers=true}.
 */
@Tag("real-server")
class RustAnalyzerLibraryTest {

    private static final String MAIN = """
            fn main() {
                let s: String = String::new();
                println!("{}", s.len());
            }
            """;

    @Test
    void definitionOfStringOpensTheStandardLibrarysSourceAsACopy() throws Exception {
        assumeTrue(!Boolean.getBoolean("lotus.skipRealServers"), "real servers are skipped");
        var spec = LspClients.spec(Path.of("main.rs")).orElseThrow();
        assumeTrue(new LspClients(LspClients.searchPath()).command(spec).isPresent(), "rust-analyzer is not installed");
        var home = Files.createTempDirectory("ra-home").toRealPath();
        var root = Files.createTempDirectory("ra-project").toRealPath();
        Files.writeString(root.resolve("Cargo.toml"), "[package]\nname = \"demo\"\nversion = \"0.1.0\"\nedition = \"2021\"\n");
        Files.createDirectories(root.resolve("src"));
        var main = root.resolve("src").resolve("main.rs");
        Files.writeString(main, MAIN);
        var clients = new LspClients(LspClients.searchPath(), home);
        try {
            clients.open(root, main, MAIN, 1);
            var at = Lsp.pos(MAIN, MAIN.indexOf("String") + 2);
            long until = System.nanoTime() + Duration.ofMinutes(2).toNanos();
            List<Lsp.Location> found = List.of();
            while (found.isEmpty() && System.nanoTime() < until) {
                try {
                    found = clients.definition(main, at);
                } catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException e) {
                    found = List.of();
                } catch (org.eclipse.lsp4j.jsonrpc.ResponseErrorException e) {
                    if (!busy(e)) {
                        throw e;
                    }
                    found = List.of();
                }
                if (found.isEmpty()) {
                    Thread.sleep(2000);
                }
            }
            assertThat(found).as("rust-analyzer answered").isNotEmpty();
            var copy = found.getFirst().file();
            assertThat(Library.holds(copy)).as(copy.toString()).isTrue();
            assertThat(Files.readString(copy)).contains("pub struct String");
            clients.open(root, copy, Files.readString(copy), 2);
            List<Lsp.Symbol> symbols = List.of();
            while (symbols.isEmpty() && System.nanoTime() < until) {
                try {
                    symbols = clients.documentSymbols(copy);
                } catch (org.eclipse.lsp4j.jsonrpc.ResponseErrorException e) {
                    if (!busy(e)) {
                        throw e;
                    }
                }
                if (symbols.isEmpty()) {
                    Thread.sleep(500);
                }
            }
            assertThat(symbols).isNotEmpty();
        } finally {
            clients.close();
            for (var dir : List.of(home, root)) {
                try (var walk = Files.walk(dir)) {
                    walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                } catch (java.io.IOException | java.io.UncheckedIOException e) {
                    // a temporary folder: the system cleans it up
                }
            }
        }
    }

    /** The server's answer while it is still reading the project: ask again (LSP's ContentModified, -32801). */
    private static boolean busy(org.eclipse.lsp4j.jsonrpc.ResponseErrorException e) {
        return e.getResponseError().getCode() == org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode.ContentModified.getValue();
    }
}
