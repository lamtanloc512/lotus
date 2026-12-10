package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import net.jqwik.api.Example;

/**
 * The law of themes: views and the kit draw with theme tokens only. The only places that name a
 * colour are the tokens themselves ({@code Theme}, and the chat's {@code ChatLook}), the
 * bundled-theme defaults ({@code VsDefaults}), the terminal's ANSI palette and the lexers' kind
 * marks; everything else, including the hover and press veils and the scrims, is a black or white
 * veil with an alpha ({@code Color.rgba}), never a grey picked by hand.
 */
class NoColourLiteralsTest {

  private static final Pattern LITERAL =
      Pattern.compile("Color\\.(hex|oklch)\\(|Color\\.(WHITE|BLACK)\\b");
  private static final List<String> ALLOWED =
      List.of(
          "Theme.java",
          "ChatLook.java",
          "VsDefaults.java",
          "TermColors.java",
          "Hue.java",
          "Languages.java",
          "Colors.java",
          "VsTheme.java");

  private static List<Path> sources(String module) throws IOException {
    try (var walk = Files.walk(Path.of("..", module, "src", "main", "java"))) {
      return walk.filter(p -> p.toString().endsWith(".java")).toList();
    }
  }

  @Example
  void viewsAndTheKitNameNoColours() throws IOException {
    var offenders = new ArrayList<String>();
    for (var module : List.of("lotus-kit", "lotus-pad")) {
      for (var file : sources(module)) {
        if (ALLOWED.contains(file.getFileName().toString())) {
          continue;
        }
        var lines = Files.readAllLines(file);
        for (int i = 0; i < lines.size(); i++) {
          var line = lines.get(i);
          if (LITERAL.matcher(line).find()
              && !line.strip().startsWith("*")
              && !line.strip().startsWith("//")) {
            offenders.add(file.getFileName() + ":" + (i + 1) + ": " + line.strip());
          }
        }
      }
    }
    assertThat(offenders).isEmpty();
  }
}
