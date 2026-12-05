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
 * The real rust-analyzer, when it is installed: it answers inlay hints (parameter names and an inferred type) and
 * semantic tokens of its own legend, read as Lotuspad reads them. Skipped otherwise, or with
 * {@code -Dlotus.skipRealServers=true}.
 */
@Tag("real-server")
class RustAnalyzerDecorTest {

    private static final String MAIN = """
            fn add(left: i32, right: i32) -> i32 {
                left + right
            }

            fn main() {
                let sum = add(1, 2);
                println!("{}", sum);
            }
            """;

    @Test
    void hintsAndTokensComeBackFromTheServer() throws Exception {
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
            var whole = new Lsp.Span(new Lsp.Pos(0, 0), Lsp.pos(MAIN, MAIN.length()));
            long until = System.nanoTime() + Duration.ofMinutes(2).toNanos();
            List<Lsp.Hint> hints = List.of();
            List<Lsp.Token> tokens = List.of();
            while ((hints.isEmpty() || tokens.isEmpty()) && System.nanoTime() < until) {
                try {
                    hints = clients.inlayHints(main, whole);
                    tokens = clients.semanticTokens(main);
                } catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException e) {
                    hints = List.of();
                } catch (org.eclipse.lsp4j.jsonrpc.ResponseErrorException e) {
                    if (!RustAnalyzerLibraryTest.busy(e)) {
                        throw e;
                    }
                }
                if (hints.isEmpty() || tokens.isEmpty()) {
                    Thread.sleep(1000);
                }
            }
            assertThat(hints).extracting(Lsp.Hint::kind).contains(Lsp.HintKind.PARAMETER, Lsp.HintKind.TYPE);
            assertThat(hints).extracting(Lsp.Hint::label).anyMatch(l -> l.contains("left"));
            assertThat(tokens).extracting(Lsp.Token::type).contains("function", "parameter");
            var placed = Decor.placed(lotus.api.Rope.of(MAIN), new Decor.Answer(hints, tokens));
            assertThat(placed.marks()).anyMatch(k -> MAIN.substring(k.start(), k.end()).equals("add")
                    && k.scope().equals("entity.name.function"));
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
}
