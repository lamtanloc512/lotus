package lotus.pad.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lotus.api.Platform;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * Reading the shell's {@code PATH} out of what an interactive shell prints, and where managers put
 * programs.
 */
class SearchPathTest {

  /**
   * Whatever an interactive shell prints around it, the marked {@code PATH} comes back as it was
   * (when the marks are the first two).
   */
  @Property
  void theMarkedPathSurvivesAnyNoise(
      @ForAll String before, @ForAll String path, @ForAll String after) {
    var m = SearchPath.MARK;
    var marked = before + m + path + m;
    int first = before.length();
    Assume.that(
        marked.indexOf(m) == first
            && marked.indexOf(m, first + m.length()) == first + m.length() + path.length());
    assertThat(SearchPath.between(before + m + path + m + after)).contains(path);
  }

  @Example
  void noMarksMeanNoPath() {
    assertThat(SearchPath.between("Welcome to zsh\n")).isEmpty();
    assertThat(SearchPath.between(SearchPath.MARK + "/usr/bin")).isEmpty();
  }

  /**
   * Law: what {@code env -0} prints for a set of variables reads back as those variables, whatever
   * their values hold short of NUL (line breaks, {@code =}).
   */
  @Property
  void whatEnvPrintsReadsBackAsTheVariables(
      @ForAll("names") List<String> names, @ForAll("values") List<String> values) {
    var env = new LinkedHashMap<String, String>();
    for (int i = 0; i < Math.min(names.size(), values.size()); i++) {
      env.put(names.get(i), values.get(i));
    }
    var printed = new StringBuilder();
    env.forEach((k, v) -> printed.append(k).append('=').append(v).append('\0'));
    assertThat(SearchPath.variables(printed.toString())).isEqualTo(env);
  }

  @Provide
  Arbitrary<List<String>> names() {
    return Arbitraries.strings()
        .withCharRange('A', 'Z')
        .withChars('_')
        .ofMinLength(1)
        .ofMaxLength(12)
        .list()
        .uniqueElements()
        .ofMaxSize(8);
  }

  @Provide
  Arbitrary<List<String>> values() {
    return Arbitraries.strings().all().excludeChars('\0').ofMaxLength(20).list().ofMaxSize(8);
  }

  @Example
  void aShellsOwnVariablesAreNotPassedOn() {
    var env =
        SearchPath.kept(
            SearchPath.variables(
                "JAVA_HOME=/sdk/java\0PWD=/tmp\0SHLVL=2\0_=/usr/bin/env\0TERM=dumb\0"
                    + "X=a=b\nc\0junk\0=empty\0"));
    assertThat(env).isEqualTo(Map.of("JAVA_HOME", "/sdk/java", "X", "a=b\nc"));
  }

  /** nvm's node versions come newest first, by number, not by name. */
  @Example
  void nvmVersionsComeNewestFirst() {
    var dirs =
        SearchPath.known(
            Platform.MAC,
            Map.of(),
            "/Users/me",
            List.of("v9.11.2", "v22.1.0", "v18.20.4", ".cache"));
    var nvm = dirs.stream().filter(d -> d.contains("/.nvm/")).toList();
    assertThat(nvm)
        .containsExactly(
            "/Users/me/.nvm/versions/node/v22.1.0/bin",
            "/Users/me/.nvm/versions/node/v18.20.4/bin",
            "/Users/me/.nvm/versions/node/v9.11.2/bin");
    assertThat(dirs)
        .contains("/Users/me/.volta/bin", "/opt/homebrew/bin", "/Users/me/.npm-global/bin");
    assertThat(dirs.getLast()).isEqualTo("/sbin");
  }

  /**
   * On Windows the installers' own folders are searched, which a running app's PATH lacks until a
   * restart.
   */
  @Example
  void windowsSearchesWhereTheAgentInstallersPutTheirPrograms() {
    var dirs =
        SearchPath.known(
            Platform.WINDOWS,
            Map.of(
                "LOCALAPPDATA",
                "C:\\Users\\me\\AppData\\Local",
                "APPDATA",
                "C:\\Users\\me\\AppData\\Roaming"),
            "C:\\Users\\me",
            List.of("v22.1.0"));
    assertThat(dirs)
        .contains(
            "C:\\Users\\me\\.local\\bin",
            "C:\\Users\\me\\AppData\\Local\\Programs\\OpenAI\\Codex\\bin",
            "C:\\Users\\me\\AppData\\Roaming\\npm");
    assertThat(dirs)
        .noneMatch(d -> d.startsWith("/") || d.contains("/.nvm/") || d.contains("Library"));
  }

  /** A variable Windows lacks names no folder; macOS and Linux never get Windows folders. */
  @Example
  void aMissingVariableNamesNoFolderAndUnixGetsNoWindowsFolder() {
    var dirs = SearchPath.known(Platform.WINDOWS, Map.of(), "C:\\Users\\me", List.of());
    assertThat(dirs)
        .noneMatch(d -> d.contains("Codex") || d.endsWith("\\npm") || d.startsWith("null"));
    for (var platform : List.of(Platform.MAC, Platform.LINUX)) {
      assertThat(
              SearchPath.known(
                  platform,
                  Map.of("LOCALAPPDATA", "C:\\L", "APPDATA", "C:\\R"),
                  "/home/me",
                  List.of()))
          .noneMatch(d -> d.contains("\\"));
    }
  }

  /** A higher version always sorts higher. */
  @Property
  void versionsOrderByNumber(
      @ForAll @IntRange(max = 998) int a,
      @ForAll @IntRange(max = 999) int b,
      @ForAll @IntRange(max = 999) int c) {
    assertThat(SearchPath.version("v" + (a + 1) + ".0.0"))
        .isGreaterThan(SearchPath.version("v" + a + "." + b + "." + c));
    assertThat(SearchPath.version("v" + a + "." + b + "." + c))
        .isEqualTo(a * 1_000_000L + b * 1000L + c);
  }
}
