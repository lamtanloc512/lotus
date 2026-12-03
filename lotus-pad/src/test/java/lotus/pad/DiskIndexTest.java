package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** The quick open index walks the project's own files: never build output, version control or a {@code node_modules}, and at most its limit. */
class DiskIndexTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("index");
        for (var dir : new String[] {"src", "node_modules/pkg/lib", "target/classes", ".git/objects", "build", ".hidden"}) {
            Files.createDirectories(root.resolve(dir));
            for (int i = 0; i < 30; i++) {
                Files.writeString(root.resolve(dir).resolve("f" + i + ".txt"), "");
            }
        }
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    @Example
    void onlyTheProjectsOwnFilesAreListed() throws IOException {
        var files = Disk.index(root, 20_000);
        assertThat(files).hasSize(30).allMatch(p -> p.startsWith(root.resolve("src")));
    }

    @Example
    void theWalkStopsAtTheLimit() throws IOException {
        assertThat(Disk.index(root, 7)).hasSize(7);
    }
}
