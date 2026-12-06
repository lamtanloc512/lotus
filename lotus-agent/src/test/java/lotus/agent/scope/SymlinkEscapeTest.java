package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.agentscope.core.agent.RuntimeContext;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.jqwik.api.Example;

/** A symbolic link inside the project never lets a file tool reach outside it. */
class SymlinkEscapeTest {

    private static RuntimeContext ctx() {
        return RuntimeContext.builder().userId("u").sessionId("s").build();
    }

    private static boolean link(Path link, Path target) {
        try {
            Files.createSymbolicLink(link, target);
            return true;
        } catch (IOException | UnsupportedOperationException e) {
            return false;
        }
    }

    @Example
    void linksOutOfTheProjectAreRefused() throws Exception {
        var base = Files.createTempDirectory("symlinks");
        var root = Files.createDirectories(base.resolve("project"));
        var outside = Files.createDirectories(base.resolve("outside"));
        Files.writeString(outside.resolve("secret.txt"), "secret\n");
        if (!link(root.resolve("docs"), outside) || !link(root.resolve("secret-link"), outside.resolve("secret.txt"))
                || !link(root.resolve("dangling"), outside.resolve("new.txt"))) {
            return;
        }
        Files.writeString(root.resolve("ok.txt"), "fine\n");
        Files.createDirectories(root.resolve("real"));
        assertThat(link(root.resolve("inside-link"), root.resolve("real"))).isTrue();
        var tools = new ProjectTools(root);
        assertThatThrownBy(() -> tools.resolve("docs/secret.txt")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("outside the project folder");
        assertThatThrownBy(() -> tools.resolve("docs/authorized_keys")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tools.resolve("docs/deep/new.txt")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tools.resolve("secret-link")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tools.resolve("dangling")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tools.readFile(ctx(), "docs/secret.txt", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tools.listFiles("docs")).isInstanceOf(IllegalArgumentException.class);
        assertThat(tools.resolve("ok.txt")).isEqualTo(root.toAbsolutePath().normalize().resolve("ok.txt"));
        assertThat(tools.resolve("inside-link/new.txt")).isNotNull();
        assertThat(tools.resolve("not/yet/there.txt")).isNotNull();
        assertThat(tools.globFiles("*.txt")).contains("ok.txt").doesNotContain("secret");
        assertThat(tools.grepFiles("secret", null)).doesNotContain("secret.txt");
        assertThat(outside.resolve("new.txt")).doesNotExist();
    }
}
