package lotus.studio.domain.terminal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lotus.api.Platform;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The shell and environment a terminal gets: what {@code env -0} printed between the marks reads
 * back as the variables, without the shell's own; the terminal's variables win over the login
 * shell's, which win over nothing; a UTF-8 locale is added only when none is set.
 */
class ShellsTest {

  @Provide
  Arbitrary<Map<String, String>> variables() {
    var name = Arbitraries.strings().withCharRange('A', 'Z').ofMinLength(1).ofMaxLength(8);
    var value = Arbitraries.strings().ascii().excludeChars('\0').ofMaxLength(20);
    return Arbitraries.maps(name, value).ofMaxSize(10);
  }

  @Property
  void printedVariablesReadBackWithoutTheShellsOwn(@ForAll("variables") Map<String, String> env) {
    var printed = new StringBuilder("noise from .zshrc ").append(Shells.MARK);
    env.forEach((k, v) -> printed.append(k).append('=').append(v).append('\0'));
    printed.append("SHLVL=2\0PWD=/x\0").append(Shells.MARK).append(" more noise");
    var read = Shells.between(printed.toString()).map(Shells::variables).orElseThrow();
    var expected = new HashMap<>(env);
    expected.keySet().removeAll(Shells.OWN);
    assertThat(read).isEqualTo(expected);
  }

  @Property
  void theTerminalsVariablesWinOverTheLoginShells(
      @ForAll("variables") Map<String, String> login,
      @ForAll("variables") Map<String, String> inherited) {
    var env = Shells.environment(inherited, login);
    Shells.ENVIRONMENT.forEach((k, v) -> assertThat(env).containsEntry(k, v));
    login.forEach((k, v) -> {
      if (!Shells.ENVIRONMENT.containsKey(k)) {
        assertThat(env).containsEntry(k, v);
      }
    });
  }

  @Example
  void aLocaleIsAddedOnlyWhenNoneIsSet() {
    assertThat(Shells.environment(Map.of(), Map.of())).containsEntry("LANG", "en_US.UTF-8");
    assertThat(Shells.environment(Map.of("LC_ALL", "vi_VN.UTF-8"), Map.of()))
        .doesNotContainKey("LANG");
    assertThat(Shells.environment(Map.of(), Map.of("LANG", "fr_FR.UTF-8")))
        .containsEntry("LANG", "fr_FR.UTF-8");
  }

  @Example
  void aTaskRunsInTheUsersLoginShell() {
    assertThat(Shells.command("make", Map.of("SHELL", "/bin/fish"), Platform.LINUX))
        .isEqualTo(List.of("/bin/fish", "-lc", "make"));
    assertThat(Shells.command("make", Map.of(), Platform.MAC))
        .isEqualTo(List.of("/bin/zsh", "-lc", "make"));
    assertThat(Shells.command("make", Map.of(), Platform.WINDOWS))
        .isEqualTo(List.of("cmd.exe", "/c", "make"));
    assertThat(Shells.shell(Map.of(), Platform.LINUX)).isEqualTo(List.of("/bin/bash", "-l"));
  }

  @Example
  void aJavaHomeAddedPutsItsBinFirstOnThePath() {
    var env =
        Shells.environment(Map.of("PATH", "/usr/bin"), Map.of(), Map.of("JAVA_HOME", "/jdk/21"));
    assertThat(env)
        .containsEntry("JAVA_HOME", "/jdk/21")
        .containsEntry(
            "PATH", java.nio.file.Path.of("/jdk/21/bin") + java.io.File.pathSeparator + "/usr/bin");
    assertThat(Shells.environment(Map.of("PATH", "/usr/bin"), Map.of(), Map.of("A", "b")))
        .doesNotContainKey("PATH");
  }
}
