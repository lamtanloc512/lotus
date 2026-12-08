package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Platform;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Files pasted into a terminal, written as its shell reads them. */
class ShellWordsLawsTest {

  @Provide
  Arbitrary<List<String>> paths() {
    return Arbitraries.strings()
        .withChars("aZ09.-_:\\/ \t'\"$`!&*()[]{}<>|;?~#%^=+,@é\n\r\u0001\u001b\u007f")
        .ofMinLength(0)
        .ofMaxLength(24)
        .list()
        .ofMinSize(1)
        .ofMaxSize(3);
  }

  /**
   * Law: paths written for Windows, read back by Windows' rules for a command line, are the paths.
   */
  @Property
  void windowsWordsReadBackAsThePaths(@ForAll("paths") List<String> paths) {
    assertThat(windowsArgs(Interaction.shellWords(paths, Platform.WINDOWS))).isEqualTo(paths);
  }

  /** Law: paths written for a POSIX shell, read back by its rules, are the paths. */
  @Property
  void posixWordsReadBackAsThePaths(@ForAll("paths") List<String> paths) {
    var named = paths.stream().filter(p -> !p.isEmpty()).toList();
    if (named.isEmpty()) {
      return;
    }
    assertThat(posixArgs(Interaction.shellWords(named, Platform.MAC))).isEqualTo(named);
    assertThat(Interaction.shellWords(named, Platform.LINUX))
        .isEqualTo(Interaction.shellWords(named, Platform.MAC));
  }

  @Example
  void aWindowsPathKeepsItsBackslashesAndIsQuotedOnlyWhenItMustBe() {
    assertThat(
            Interaction.shellWords(
                List.of("C:\\Users\\me\\My Shot.png", "C:\\tmp\\a.txt"), Platform.WINDOWS))
        .isEqualTo("\"C:\\Users\\me\\My Shot.png\" C:\\tmp\\a.txt");
    assertThat(Interaction.shellWords(List.of("C:\\My Dir\\"), Platform.WINDOWS))
        .isEqualTo("\"C:\\My Dir\\\\\"");
  }

  /** Arguments as the Microsoft C runtime splits a command line ({@code CommandLineToArgvW}). */
  static List<String> windowsArgs(String line) {
    var out = new ArrayList<String>();
    int i = 0;
    int n = line.length();
    while (i < n) {
      while (i < n && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
        i++;
      }
      if (i >= n) {
        break;
      }
      var arg = new StringBuilder();
      boolean quoted = false;
      while (i < n && (quoted || line.charAt(i) != ' ' && line.charAt(i) != '\t')) {
        int slashes = 0;
        while (i < n && line.charAt(i) == '\\') {
          slashes++;
          i++;
        }
        if (i < n && line.charAt(i) == '"') {
          arg.append("\\".repeat(slashes / 2));
          if (slashes % 2 == 1) {
            arg.append('"');
          } else {
            quoted = !quoted;
          }
          i++;
        } else {
          arg.append("\\".repeat(slashes));
          if (i < n && (quoted || line.charAt(i) != ' ' && line.charAt(i) != '\t')) {
            arg.append(line.charAt(i));
            i++;
          }
        }
      }
      out.add(arg.toString());
    }
    return out;
  }

  /**
   * Words as a POSIX shell splits text: a backslash keeps the next character (never a line break,
   * which it would drop), single quotes keep what they hold, blanks part words, and no character
   * the shell would act on, nor any control character, stands bare.
   */
  static List<String> posixArgs(String line) {
    var out = new ArrayList<String>();
    var arg = new StringBuilder();
    boolean any = false;
    for (int i = 0; i < line.length(); i++) {
      char c = line.charAt(i);
      if (c == '\\' && i + 1 < line.length()) {
        assertThat(line.charAt(i + 1))
            .as("a backslash before a line break, which the shell drops, in %s", line)
            .isNotIn('\n', '\r');
        arg.append(line.charAt(++i));
        any = true;
      } else if (c == '\'') {
        int close = line.indexOf('\'', i + 1);
        assertThat(close).as("an unclosed quote in %s", line).isPositive();
        arg.append(line, i + 1, close);
        i = close;
        any = true;
      } else if (c == ' ' || c == '\t') {
        if (any) {
          out.add(arg.toString());
          arg.setLength(0);
          any = false;
        }
      } else {
        assertThat("'\"\\$`!&*()[]{}<>|;?~#")
            .as("an unescaped %s in %s", c, line)
            .doesNotContain(String.valueOf(c));
        assertThat(Character.isISOControl(c)).as("a bare control character in %s", line).isFalse();
        arg.append(c);
        any = true;
      }
    }
    if (any) {
      out.add(arg.toString());
    }
    return out;
  }
}
