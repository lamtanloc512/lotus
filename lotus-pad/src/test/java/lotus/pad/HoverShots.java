package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Pictures to look at: the hover card over a call, with jdtls's Javadoc for {@code
 * String.isBlank()} as it reads once mended, its signature in the editor's syntax colours. {@code
 * main(dir)} writes them as PNG.
 */
final class HoverShots {

  private HoverShots() {}

  private static final String HOVER =
      """
      ```java
      boolean java.lang.String.isBlank()
      ```

      Returns `true` if the string is empty or contains only white space codepoints, otherwise `false`.

      * **Returns:**
        * `true` if the string is empty or contains only white space codepoints, otherwise `false`
      * **Since:**
        * 11
      * **See Also:**
        * [Character.isWhitespace(int)](https://docs.oracle.com/)

      Source: *[Java 25 (module: java.base)](https://docs.oracle.com/)*\
      """;

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/hover-shots");
    Files.createDirectories(out);
    var root = Files.createTempDirectory("hover-shots").toRealPath();
    Files.writeString(
        root.resolve("hover.py"), "import os\nvalue = os.path.join(a, b)\nprint(value)\n");
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      var suffix = theme.darkMode() ? "-dark" : "";
      var port = new CodeTest().new Scripted();
      port.hoverText = HOVER;
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var env =
            new Pad.Env(
                () -> {},
                Optional::empty,
                p -> {},
                AgentPort.NONE,
                p -> {},
                Pad.Watcher.NONE,
                Pad.Shell.NONE,
                List::of,
                port);
        var app =
            Headless.start(
                    Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
                    Size.of(1100, 640),
                    text,
                    Platform.MAC,
                    true)
                .send(new Harness.ShowView(Harness.View.EDITOR))
                .settle();
        app.doubleClick("hover.py").settle();
        var view = app.overlay().editors().values().iterator().next();
        var row = view.rows().stream().filter(r -> r.number() == 2).findFirst().orElseThrow();
        float x =
            view.left() + 2.5f * text.measure("x", view.spec(), Float.POSITIVE_INFINITY).width();
        float y = row.y() + view.lineHeight() / 2;
        app.hover(x, y).advance(Duration.ofMillis(600)).settle();
        var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
        var file = out.resolve("hover" + suffix + ".png");
        Files.write(file, Snapshot.png(app.overlay(), text, options));
        System.out.println("wrote " + file);
      }
    }
  }
}
