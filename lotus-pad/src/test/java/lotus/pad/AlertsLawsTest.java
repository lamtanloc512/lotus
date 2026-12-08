package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitPort;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * An alert asks before what is hard to undo: confirming closes it and sends its action once,
 * cancelling closes it and sends nothing, neither does anything with no alert open, and a new alert
 * takes the place of the one open.
 */
class AlertsLawsTest {

  private static final class Started {
    private static final Pad.Model MODEL = start();

    private static Pad.Model start() {
      try {
        return app(Files.createTempDirectory("alerts")).state();
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
  }

  private static Headless<Pad.Model, Pad.Msg> app(Path root) {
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
            LanguagePort.NONE,
            SessionStore.NONE,
            GitPort.NONE,
            new TerminalsTest.Recorded());
    return Headless.start(
            Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1200, 800),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle();
  }

  @Provide
  Arbitrary<List<Alerts.Msg>> answers() {
    var ask =
        Arbitraries.integers()
            .between(0, 3)
            .map(n ->
                (Alerts.Msg)
                    new Alerts.Ask(
                        new Alerts.Alert("Delete " + n + "?", "", "Delete", new Toasts.Close(n))));
    return Arbitraries.oneOf(ask, Arbitraries.of(new Alerts.Confirm(), new Alerts.Cancel()))
        .list()
        .ofMaxSize(12);
  }

  @Property(tries = 300)
  void anAlertSendsItsActionOnlyWhenConfirmedAndOnce(@ForAll("answers") List<Alerts.Msg> answers) {
    var m = Started.MODEL;
    for (var a : answers) {
      var open = m.toasts().alert();
      var answered = Alerts.answer(m, a);
      switch (a) {
        case Alerts.Ask(var alert) -> {
          assertThat(answered.model().toasts().alert()).contains(alert);
          assertThat(answered.run()).isEmpty();
        }
        case Alerts.Confirm() -> {
          assertThat(answered.model().toasts().alert()).isEmpty();
          assertThat(answered.run()).isEqualTo(open.map(Alerts.Alert::action));
        }
        case Alerts.Cancel() -> {
          assertThat(answered.model().toasts().alert()).isEmpty();
          assertThat(answered.run()).isEmpty();
        }
      }
      if (open.isEmpty() && !(a instanceof Alerts.Ask)) {
        assertThat(answered.model()).isSameAs(m);
      }
      assertThat(answered.model().toasts().shown()).isEqualTo(m.toasts().shown());
      m = answered.model();
    }
  }

  @Example
  void deletingAFileAsksFirstAndEscapeKeepsIt() throws Exception {
    var root = Files.createTempDirectory("alerts-delete");
    var file = Files.writeString(root.resolve("notes.txt"), "mine\n");
    var app = app(root);
    app.send(new Menus.DeleteAsk(file)).settle().idle();
    assertThat(app.dump()).contains("Delete notes.txt?");
    assertThat(file).exists();
    app.key("escape").settle().idle();
    assertThat(app.state().toasts().alert()).isEmpty();
    assertThat(file).exists();

    app.send(new Menus.DeleteAsk(file)).settle().idle();
    app.key("enter").settle();
    assertThat(file).exists(); // Enter never runs what an alert guards
    app.clickOn("Delete").settle().idle();
    assertThat(app.state().toasts().alert()).isEmpty();
    assertThat(file).doesNotExist();
  }

  @Example
  void anAlertShowsOverAnOpenDialog() throws Exception {
    var app = app(Files.createTempDirectory("alerts-dialog"));
    app.send(new Settings.Show(Settings.Section.GENERAL)).settle();
    app.send(
            new Alerts.Ask(
                new Alerts.Alert("Reset all settings?", "", "Reset", new Settings.ResetAll())))
        .settle()
        .idle();
    var layers =
        app.measured().root().children().stream()
            .map(b -> b.node() instanceof Node.Keyed<Pad.Msg> k ? k.key().value() : "")
            .toList();
    assertThat(layers).contains("dialog", "alert");
    assertThat(layers.indexOf("alert")).isGreaterThan(layers.indexOf("dialog"));
    app.clickOn("Cancel").settle().idle();
    assertThat(app.state().harness().dialog()).isPresent();
    assertThat(app.state().toasts().alert()).isEmpty();
  }

  @Example
  void drawsAnAlertWhenAskedTo() throws Exception {
    var dir = System.getenv("LOTUS_SHOTS");
    if (dir == null || dir.isBlank()) {
      return;
    }
    var out = Files.createDirectories(Path.of(dir));
    var root = Files.createTempDirectory("alerts-shot");
    var file = Files.writeString(root.resolve("notes.txt"), "mine\n");
    for (var theme : List.of(Theme.light(), Theme.dark())) {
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
                LanguagePort.NONE,
                SessionStore.NONE,
                GitPort.NONE,
                new TerminalsTest.Recorded());
        var app =
            Headless.start(
                    Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
                    Size.of(1200, 760),
                    text,
                    Platform.MAC)
                .settle();
        app.send(new Menus.DeleteAsk(file)).settle().idle();
        var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
        Files.write(
            out.resolve("alert" + (theme.darkMode() ? "-dark" : "") + ".png"),
            Snapshot.png(app.overlay(), text, options));
      }
    }
  }
}
