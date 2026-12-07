package lotus.pad;

import java.nio.file.Files;
import java.util.Locale;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.kit.Theme;
import lotus.render.SkiaText;

/**
 * How many frames a host draws by itself while a session of 500 items runs and nothing arrives, and
 * what each costs before paint, with the waiting icon {@code -Dspin.icon} names (the default one if
 * unset). Not a test: {@code mvn verify} never runs it.
 */
final class SpinBench {
  public static void main(String[] args) throws Exception {
    var theme = Theme.light();
    try (var skia = SkiaText.of(theme.fonts().sans())) {
      for (var phase : new Session.Phase[] {Session.Phase.RUNNING, Session.Phase.IDLE}) {
        var rig = FrameBench.Rig.start(Files.createTempDirectory("spin"), theme, skia, h -> {});
        rig.paint = false;
        var s = FrameBench.transcript(500, phase);
        if (phase == Session.Phase.RUNNING) { // a command running: the live line
          s =
              Session.apply(
                  s,
                  new AgentEvent.ToolCall("live", "execute", "{\"command\":\"mvn verify\"}", ""));
        }
        rig.state = rig.state.harness(rig.state.harness().put(s));
        var icon = System.getProperty("spin.icon", GitAiSettings.SPINNER_DEFAULT);
        rig.state =
            rig.state.prefs(
                rig.state
                    .prefs()
                    .options(rig.state.prefs().options().with(GitAiSettings.SPINNER, icon)));
        rig.queue.add(new Harness.ChooseMode(Session.Mode.ASK));
        rig.warm(10);
        rig.idleFrames(3);
        long t = System.nanoTime();
        int frames = rig.idleFrames(5);
        System.out.printf(
            Locale.ROOT,
            "%s, %s, 500 items, no input, no events: %d frames in 5 s (%.1f ms of interaction each,"
                + " no paint)%n",
            phase,
            icon,
            frames,
            frames == 0 ? 0 : (System.nanoTime() - t) / 1e6 / frames);
      }
    }
  }
}
