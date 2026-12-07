package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Hooks read back as written, match by glob, and put the path in as one shell word. */
class HooksLawsTest {

  @Provide
  Arbitrary<List<Hooks.Hook>> hooks() {
    var text = Arbitraries.strings().ofMaxLength(20);
    return Combinators.combine(text, text.filter(s -> !s.isBlank()))
        .as(Hooks.Hook::new)
        .list()
        .ofMaxSize(4);
  }

  @Property(tries = 300)
  void theFileReadsBackAsWritten(@ForAll("hooks") List<Hooks.Hook> hooks) {
    var read = Hooks.parse(Hooks.render(hooks));
    assertThat(read.problems()).isEmpty();
    assertThat(read.afterEdit()).isEqualTo(hooks);
  }

  /**
   * Whatever the path holds, the shell sees it as one word: run through sh, it prints the path
   * back.
   */
  @Property(tries = 60)
  void aPathIsOneShellWord(@ForAll("names") String name) throws Exception {
    var command = "printf %s " + Hooks.quote(name);
    var p = new ProcessBuilder("/bin/sh", "-c", command).redirectErrorStream(true).start();
    var out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    p.waitFor();
    assertThat(out).isEqualTo(name);
  }

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.strings()
        .withChars("ab ;'\"$`\\|&()<>*?{}!#~")
        .ofMinLength(1)
        .ofMaxLength(16);
  }

  @Example
  void hooksMatchByGlob() {
    var hooks =
        List.of(
            new Hooks.Hook("*.ts", "prettier --write {file}"),
            new Hooks.Hook("src/**", "lint {file}"),
            new Hooks.Hook("", "echo {file}"));
    assertThat(Hooks.commandsFor(hooks, "web/app.ts"))
        .containsExactly("prettier --write 'web/app.ts'", "echo 'web/app.ts'");
    assertThat(Hooks.commandsFor(hooks, "src/a/B.java"))
        .containsExactly("lint 'src/a/B.java'", "echo 'src/a/B.java'");
    assertThat(Hooks.parse("{\"afterEdit\": [{\"match\": \"*.go\"}]}").problems())
        .containsExactly("afterEdit 1: needs a \"command\"");
  }
}
