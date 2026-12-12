package lotus.studio.domain.setup;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The terminal sign-in's laws: a line is made exactly when the server's name is plain, Claude
 * Code's own settings name it and, on Windows, the program's path is safe for cmd; on POSIX the
 * line's words read back are the program, {@code mcp}, {@code login} and the server.
 */
class TerminalLoginLawsTest {

  @Provide
  Arbitrary<String> servers() {
    return Arbitraries.oneOf(
        Arbitraries.of("github", "plugin:acme:db", "my server", "a.b_c@x/y", "-rf", ""),
        Arbitraries.strings().withChars("ab -_.:@/ $`'\"\\;|&\n").ofMinLength(0).ofMaxLength(8));
  }

  @Provide
  Arbitrary<Optional<String>> programs() {
    return Arbitraries.of(
            "/usr/local/bin/claude",
            "/home/me/my tools/claude",
            "C:\\Program Files\\claude.exe",
            "C:\\100%\\claude.exe",
            "/odd/it's$here")
        .optional();
  }

  @Property
  void aLineIsMadeExactlyForAPlainListedName(
      @ForAll("programs") Optional<String> program,
      @ForAll("servers") String server,
      @ForAll boolean listed,
      @ForAll Platform platform) {
    var claude = program.orElse("claude");
    boolean expected =
        TerminalLogin.plainName(server)
            && listed
            && (platform != Platform.WINDOWS || TerminalLogin.cmdSafe(claude));

    assertThat(TerminalLogin.line(program, server, listed, platform).isOk()).isEqualTo(expected);
  }

  @Property
  void onPosixTheWordsReadBackAreTheCommand(
      @ForAll("programs") Optional<String> program, @ForAll("servers") String server) {
    for (var platform : List.of(Platform.MAC, Platform.LINUX)) {
      TerminalLogin.line(program, server, true, platform)
          .fold(
              line -> {
                assertThat(posixWords(line))
                    .containsExactly(program.orElse("claude"), "mcp", "login", server);
                return true;
              },
              why -> true);
    }
  }

  @Property
  void onWindowsTheLineIsQuotedOnceMoreForCmd(@ForAll("servers") String server) {
    TerminalLogin.line(Optional.of("C:\\Program Files\\claude.exe"), server, true, Platform.WINDOWS)
        .fold(
            line -> {
              assertThat(line).startsWith("\"\"C:\\Program Files\\claude.exe\" mcp login ");
              assertThat(line).endsWith("\"");
              return true;
            },
            why -> true);
  }

  /** The words a POSIX shell reads from {@code line}: backslash escapes and single quotes. */
  private static List<String> posixWords(String line) {
    var words = new ArrayList<String>();
    var word = new StringBuilder();
    boolean in = false;
    for (int i = 0; i < line.length(); i++) {
      char c = line.charAt(i);
      if (c == '\\') {
        word.append(line.charAt(++i));
        in = true;
      } else if (c == '\'') {
        int end = line.indexOf('\'', i + 1);
        word.append(line, i + 1, end);
        i = end;
        in = true;
      } else if (c == ' ') {
        if (in) {
          words.add(word.toString());
          word.setLength(0);
          in = false;
        }
      } else {
        word.append(c);
        in = true;
      }
    }
    if (in) {
      words.add(word.toString());
    }
    return words;
  }
}
