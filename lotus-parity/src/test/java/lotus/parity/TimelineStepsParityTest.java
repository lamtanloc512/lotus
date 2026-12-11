package lotus.parity;

import static lotus.parity.Finder.around;
import static lotus.parity.Finder.text;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import lotus.agent.Session;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Kit;
import lotus.kit.Look;
import lotus.kit.Theme;
import lotus.pad.PadParity;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.studio.domain.Message;
import lotus.studio.domain.agent.Agent;
import lotus.studio.domain.agent.TimelineMessage;
import lotus.studio.domain.agent.TimelinePanel;
import lotus.studio.ui.agent.TimelineView;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The Timeline's tab over a plan whose first task has steps and notes, in both apps, open and with
 * that task folded (ADR 0124). No session records steps yet, so neither app can be driven there;
 * the tab is drawn alone, at the right-hand panel's size, from the same plan in the same look, and
 * compared as {@link ParityTest} compares a region. Written under {@code target/parity/<look>/}.
 */
class TimelineStepsParityTest {

  private static final Size PANEL = Size.of(400, 560);

  @ParameterizedTest
  @ValueSource(strings = {"light", "dark"})
  void theTimelineWithStepsLooksTheSame(String look) throws Exception {
    var theme = Look.modern(look.equals("dark")).theme();
    var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
    var out = Path.of("target", "parity", look);
    Files.createDirectories(out);
    try (var skia = SkiaText.of(theme.fonts().sans())) {
      var pad =
          Headless.start(
                  PadParity.timeline(PadSteps.plan(), theme, PANEL), PANEL, skia, Platform.MAC)
              .settle();
      var studio = Headless.start(alone(theme, PANEL), PANEL, skia, Platform.MAC).settle();
      compare("agent-timeline-steps", pad, studio, skia, options, out);
      pad.send(PadParity.fold(Fixture.STEPPED_TASK)).settle();
      studio.send(fold()).settle();
      assertThat(pad.dump()).doesNotContain("Read paragraphs");
      assertThat(studio.dump()).doesNotContain("Read paragraphs");
      compare("agent-timeline-steps-folded", pad, studio, skia, options, out);
    }
  }

  private static void compare(
      String name,
      Headless<?, ?> pad,
      Headless<?, ?> studio,
      SkiaText skia,
      RenderOptions options,
      Path out)
      throws Exception {
    var a = Shot.of(pad, skia, options);
    var b = Shot.of(studio, skia, options);
    Files.write(out.resolve("window-" + name + "-pad.png"), a.png());
    Files.write(out.resolve("window-" + name + "-studio.png"), b.png());
    var body = around(text("Progress"), r -> r.height() > 300);
    var v =
        Pixels.compare(
            name, a.image(), body.find(a.root()), b.image(), body.find(b.root()), Shot.SCALE, out);
    assertThat(v.outcome()).as(name + ": " + v.detail()).isEqualTo(Pixels.Outcome.MATCH);
  }

  /** Folds or opens {@link Fixture#STEPPED_TASK} in Studio's tab alone. */
  static Message fold() {
    return new TimelineMessage.Fold(Fixture.STEPPED_TASK);
  }

  /**
   * Studio's tab alone over {@link Fixture#STEPPED}, {@code size} big, folding as its panel does.
   */
  static Program<Agent, Message> alone(Theme theme, Size size) {
    var plan = StudioSteps.plan();
    return Program.of(
        Agent.starting("", Session.Mode.ASK),
        (a, ui) ->
            ui.stack(
                ui.column(
                        TimelineView.body(
                            Optional.of(plan),
                            TimelinePanel.folded(a, a.session().id()),
                            new Kit<>(ui, theme)))
                    .size(size.width(), size.height())),
        (a, msg) ->
            Next.of(
                msg instanceof TimelineMessage.Fold(var key)
                    ? TimelinePanel.fold(a, a.session().id(), key)
                    : a));
  }
}
