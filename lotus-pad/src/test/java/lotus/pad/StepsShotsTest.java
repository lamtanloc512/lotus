package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;

/**
 * Pictures of the transcript of steps, written only when {@code -Dlotus.shots=<dir>} is given: a
 * turn with replies between runs of steps, one group open, a failed call, and a group that is
 * working, in the light and the dark look.
 */
class StepsShotsTest {

  private static final Size SIZE = Size.of(1100, 1250);

  @Example
  void pictures() throws IOException {
    var dir = System.getProperty("lotus.shots");
    Assume.that(dir != null);
    var out = Path.of(dir);
    Files.createDirectories(out);
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      var suffix = theme.darkMode() ? "-dark" : "";
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var root = Files.createTempDirectory("shots");
        var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
        var turn =
            StepsFixtures.start(
                theme, text, SIZE, root, "can you make an impressive README for lotus?", 0);
        StepsFixtures.readme(turn);
        turn.idle();
        Files.write(
            out.resolve("chat-steps" + suffix + ".png"),
            Snapshot.png(turn.overlay(), text, options));

        var id = StepsFixtures.id(turn);
        turn.send(new Harness.Flip(Chat.steps(id, "c1")))
            .send(new Harness.Flip(Chat.card(id, "c2")))
            .settle()
            .idle();
        Files.write(
            out.resolve("chat-steps-open" + suffix + ".png"),
            Snapshot.png(turn.overlay(), text, options));

        var live =
            StepsFixtures.start(
                theme,
                text,
                SIZE,
                root,
                "now write a Showcase that renders the transcript to PNG in both looks, add it to"
                    + " the gallery so the README can show it, and keep the code short",
                180);
        StepsFixtures.writing(live);
        live.idle();
        Files.write(
            out.resolve("chat-steps-live" + suffix + ".png"),
            Snapshot.png(live.overlay(), text, options));
      }
    }
  }
}
