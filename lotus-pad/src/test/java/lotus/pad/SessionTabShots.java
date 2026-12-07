package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Pictures to look at: a session tab dragged over another in the Agent view's title bar and beside
 * the code, and the tabs once it is let go. {@code main(dir)} writes them as PNG.
 */
final class SessionTabShots {

  private SessionTabShots() {}

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/session-tab-shots");
    Files.createDirectories(out);
    var root = Files.createTempDirectory("session-tab-shots").toRealPath();
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      var suffix = theme.darkMode() ? "-dark" : "";
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, new MentionPopupTest.Keeping());
        var app =
            Headless.start(
                    Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
                    Size.of(1200, 520),
                    text,
                    Platform.MAC,
                    true)
                .send(new Harness.ShowView(Harness.View.AGENT))
                .settle();
        for (var request :
            new String[] {"Fix the build", "Write the release notes", "Review the parser"}) {
          if (!app.state().harness().session().items().isEmpty()) {
            app.send(new Harness.NewSession()).settle();
          }
          app.type(request).key("enter").settle();
        }
        var tabs = app.state().harness().layout().tabs();
        var from = SessionTabDragTest.at(app, PadView.sessionKey(tabs.get(0)));
        var onto = SessionTabDragTest.at(app, PadView.sessionKey(tabs.get(2)));
        app.down(from.x(), from.y())
            .hover(from.x() + 20, from.y())
            .settle()
            .hover(onto.x(), onto.y())
            .settle();
        write(out, "session-tab-drag" + suffix, app, text, theme);
        app.up(onto.x(), onto.y()).settle();
        write(out, "session-tab-dropped" + suffix, app, text, theme);

        app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
        if (!app.state().harness().layout().right()) {
          app.send(new Harness.ToggleRight()).settle();
        }
        tabs = app.state().harness().layout().tabs();
        app.send(
                new Harness.PickSession(
                    app.state()
                        .harness()
                        .sessions()
                        .indexOf(app.state().harness().byId(tabs.get(0)).orElseThrow())))
            .settle();
        var first = SessionTabDragTest.at(app, PadView.sessionKey(tabs.get(0)) + ":shown");
        var second = SessionTabDragTest.at(app, PadView.sessionKey(tabs.get(1)));
        app.down(first.x(), first.y())
            .hover(first.x() + 20, first.y())
            .settle()
            .hover(second.x(), second.y())
            .settle();
        write(out, "session-tab-drag-beside" + suffix, app, text, theme);
        app.up(second.x(), second.y()).settle();
      }
    }
  }

  private static void write(
      Path dir, String name, Headless<Pad.Model, Pad.Msg> app, SkiaText text, Theme theme)
      throws IOException {
    var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
    Files.write(dir.resolve(name + ".png"), Snapshot.png(app.overlay(), text, options));
    System.out.println("wrote " + dir.resolve(name + ".png"));
  }
}
