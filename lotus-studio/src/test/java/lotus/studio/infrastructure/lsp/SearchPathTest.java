package lotus.studio.infrastructure.lsp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
import net.jqwik.api.constraints.NotBlank;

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

  /** What {@code reg query} prints reads back as the variables it names. */
  @Example
  void whatTheRegistryPrintsReadsBack() {
    var vars =
        SearchPath.registryVariables(
            "\nHKEY_CURRENT_USER\\Environment\n"
                + "    Path    REG_EXPAND_SZ    C:\\a b;%JAVA_HOME%\\bin\n"
                + "    JAVA_HOME    REG_EXPAND_SZ    C:\\jdk=17\n"
                + "    Count    REG_DWORD    0x2a\n"
                + "ERROR: not found\n");
    assertThat(vars)
        .containsEntry("Path", "C:\\a b;%JAVA_HOME%\\bin")
        .containsEntry("JAVA_HOME", "C:\\jdk=17")
        .containsEntry("Count", "0x2a")
        .doesNotContainKeys("HKEY_CURRENT_USER\\Environment", "ERROR:");
  }

  /** A saved Windows value expands the way a new process's does. */
  @Example
  void aSavedValueExpandsAgainstTheEnvironmentAndItself() {
    var env = Map.of("systemroot", "C:\\Windows", "JAVA_HOME", "%SystemRoot%\\jdk");
    assertThat(SearchPath.expandWindows("%JAVA_HOME%\\bin;%NOPE_XYZ%", env))
        .isEqualTo("C:\\Windows\\jdk\\bin;%NOPE_XYZ%");
    assertThat(SearchPath.expandWindows("plain;C:\\no vars", env)).isEqualTo("plain;C:\\no vars");
  }

  /** Whatever a value holds short of an expanding name, expansion never grows it unbounded. */
  @Property
  void expansionTerminates(@ForAll @NotBlank String value) {
    assertThat(SearchPath.expandWindows(value, Map.of("A", "%A%", "B", "%A%"))).isNotNull();
  }

  /**
   * A new Windows process gets the machine's {@code PATH} then the user's, the user replacing the
   * machine under other names, every value expanded.
   */
  @Example
  void windowsInheritsMachineThenUserSavedVariables() {
    var machine =
        "    Path    REG_EXPAND_SZ    %SystemRoot%\\system32;C:\\tools\n"
            + "    SHARED    REG_SZ    machine\n";
    var user =
        "    Path    REG_EXPAND_SZ    %JAVA_HOME%\\bin;C:\\mine\n"
            + "    JAVA_HOME    REG_SZ    C:\\jdk\n"
            + "    SHARED    REG_SZ    user\n";
    var env = SearchPath.windowsEnvironmentOf(machine, user, Map.of("SystemRoot", "C:\\Windows"));
    assertThat(env.get("Path")).isEqualTo("C:\\Windows\\system32;C:\\tools;C:\\jdk\\bin;C:\\mine");
    assertThat(env).containsEntry("SHARED", "user").containsEntry("JAVA_HOME", "C:\\jdk");
  }

  /** On Windows the managers' folders named by their variables are searched too. */
  @Example
  void windowsSearchesWhereTheOtherManagersPutPrograms() {
    var dirs =
        SearchPath.known(
            Platform.WINDOWS,
            Map.of(
                "ProgramFiles", "C:\\Program Files",
                "ProgramData", "C:\\ProgramData",
                "LOCALAPPDATA", "C:\\Users\\me\\AppData\\Local",
                "SCOOP", "D:\\scoop",
                "NVM_HOME", "C:\\nvm",
                "NVM_SYMLINK", "C:\\Program Files\\nodejs"),
            "C:\\Users\\me",
            List.of());
    assertThat(dirs)
        .contains(
            "C:\\Program Files\\nodejs",
            "C:\\Program Files\\Git\\bin",
            "C:\\ProgramData\\chocolatey\\bin",
            "D:\\scoop\\shims",
            "C:\\nvm",
            "C:\\Users\\me\\AppData\\Local\\Volta\\bin",
            "C:\\Users\\me\\AppData\\Local\\pnpm",
            "C:\\Users\\me\\AppData\\Local\\mise\\shims",
            "C:\\Users\\me\\AppData\\Local\\Microsoft\\WinGet\\Links",
            "C:\\Users\\me\\.deno\\bin");
  }

  /** A program is found by its Windows name in a folder, extension and all. */
  @Example
  void aWindowsShimIsFoundByItsBareName() throws Exception {
    assumeTrue(System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win"));
    var dir = Files.createTempDirectory("shim");
    var shim = dir.resolve("tool.cmd");
    Files.writeString(shim, "@echo off\r\n");
    assertThat(SearchPath.find(List.of(dir), "tool")).contains(shim);
    assertThat(SearchPath.find(List.of(dir), "absent")).isEmpty();
    assertThat(SearchPath.find(List.of(dir), "tool.cmd")).contains(shim);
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
