package lotus.parity;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import javax.imageio.ImageIO;
import lotus.agent.AgentEvent;
import lotus.agent.SavedSession;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Look;
import lotus.pad.PadParity;
import lotus.pad.agent.SessionFiles;
import lotus.process.Processes;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.Test;

/**
 * The Timeline (ADR 0124) drawn by both apps at 1920×1080, Lotuspad on the left and Studio on the
 * right, to look at by eye: the plan's pill over the composer, the Timeline opened by the pill, and
 * the tab alone over a plan with steps, open and folded. {@code -Dlotus.shots=dir} writes them;
 * skipped without it. A subclass names the look.
 */
abstract class TimelineShotsTest {

  private static final Size WINDOW = Size.of(1920, 1080);

  private static final Size PANEL = Size.of(400, 560);

  @Inject StudioHome home;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject Inbox inbox;

  /** {@code light} or {@code dark}. */
  abstract String look();

  @Test
  void shots() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    boolean dark = look().equals("dark");
    var theme = Look.modern(dark).theme();
    var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
    var root = Fixture.repository();
    try (var text = SkiaText.of(theme.fonts().sans());
        var processes = Processes.local()) {
      var store =
          new SessionFiles(root.resolveSibling("pad-sessions"), Fixture.NOW, () -> Fixture.NOW);
      var pad =
          Headless.start(
                  PadParity.program(root, dark, processes, home.keymap(), store),
                  WINDOW,
                  text,
                  Platform.MAC,
                  true)
              .settle();
      for (var msg : PadParity.showChat(Fixture.session("parity"), root)) {
        pad.send(msg).settle();
      }
      pad.send(PadParity.showAgent()).settle();
      var studio = Headless.start(programs.get(), WINDOW, text, Platform.MAC, true).settle();
      studio.send(new FilesMessage.Open(root)).settle();
      var id = studio.state().agent().session().id();
      var saved = new SavedSession(Fixture.session(id), root.toString(), 0);
      studio.send(new AgentMessage.Loaded(Optional.of(root), id, Result.ok(saved))).settle();
      studio.send(new WindowMessage.ShowAgent()).settle();

      pad.send(PadParity.plan(pad.state(), Fixture.PLAN)).settle();
      studio.send(new AgentMessage.Event(id, new AgentEvent.Todos(Fixture.PLAN))).settle();
      write(out, "pill", pad, studio, text, options);

      click(pad, "plan-pill");
      click(studio, "plan-pill");
      write(out, "timeline", pad, studio, text, options);

      var padSteps =
          Headless.start(
                  PadParity.timeline(PadSteps.plan(), theme, PANEL), PANEL, text, Platform.MAC)
              .settle();
      var studioSteps =
          Headless.start(TimelineStepsParityTest.alone(theme, PANEL), PANEL, text, Platform.MAC)
              .settle();
      write(out, "steps", padSteps, studioSteps, text, options);
      padSteps.send(PadParity.fold(Fixture.STEPPED_TASK)).settle();
      studioSteps.send(TimelineStepsParityTest.fold()).settle();
      write(out, "steps-folded", padSteps, studioSteps, text, options);
    } finally {
      ParityTest.wipe(root.getParent());
    }
  }

  /** Lets {@code app} settle, its animations run out and, for Studio, its inbox answered. */
  private void quiet(Headless<?, ?> app) {
    for (int i = 0; i < 6; i++) {
      if (app.state() instanceof Studio) {
        for (var m : inbox.drain()) {
          send(app, m);
        }
      }
      app.settle().advance(Duration.ofMillis(250)).settle();
    }
  }

  @SuppressWarnings("unchecked")
  private static void send(Headless<?, ?> studio, Message m) {
    ((Headless<Studio, Message>) studio).send(m);
  }

  private void click(Headless<?, ?> app, String key) {
    quiet(app);
    var at = Finder.key(key).find(app.measured().root()).orElseThrow().center();
    app.click(at.x(), at.y());
    quiet(app);
  }

  /** {@code pad} and {@code studio} side by side in {@code <name>-<look>.png}. */
  private void write(
      Path out,
      String name,
      Headless<?, ?> pad,
      Headless<?, ?> studio,
      SkiaText text,
      RenderOptions options)
      throws Exception {
    quiet(pad);
    quiet(studio);
    var a = ImageIO.read(new ByteArrayInputStream(Snapshot.png(pad.overlay(), text, options)));
    var b = ImageIO.read(new ByteArrayInputStream(Snapshot.png(studio.overlay(), text, options)));
    int gap = 24;
    var both =
        new BufferedImage(
            a.getWidth() + gap + b.getWidth(),
            Math.max(a.getHeight(), b.getHeight()),
            BufferedImage.TYPE_INT_ARGB);
    var g = both.createGraphics();
    g.drawImage(a, 0, 0, null);
    g.drawImage(b, a.getWidth() + gap, 0, null);
    g.dispose();
    ImageIO.write(both, "png", out.resolve(name + "-" + look() + ".png").toFile());
    ImageIO.write(a, "png", out.resolve(name + "-" + look() + "-pad.png").toFile());
    ImageIO.write(b, "png", out.resolve(name + "-" + look() + "-studio.png").toFile());
  }
}
