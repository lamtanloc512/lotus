package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Scrolling;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Pictures to look at: the usages popup at the caret, and the breadcrumbs' folder and symbol lists,
 * in Lotus Light and Lotus Dark. {@code main(dir)} writes them as PNG.
 */
final class NavigationShots {

  private NavigationShots() {}

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/navigation-shots");
    Files.createDirectories(out);
    var root = Files.createTempDirectory("navigation-shots").toRealPath();
    var fx = new ReferencesFixture(root).write(6, 3);
    var file =
        root.resolve("core/src/main/java/com/tvd12/ezyfox/core/EzyAbstractResponseApi1.java");
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      var suffix = theme.darkMode() ? "-dark" : "-light";
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var app =
            Headless.start(
                    Lotuspad.program(root, theme, Optional.empty(), fx.env(), PadView.Chrome.PLAIN),
                    Size.of(1200, 760),
                    text,
                    Platform.MAC,
                    true)
                .send(new Harness.ShowView(Harness.View.EDITOR))
                .send(new Pad.ToggleSidebar())
                .settle();
        app.send(new Pad.Open(file, true)).settle();
        app.click(300, 228).settle();
        app.key("mod-alt-f7").settle().key("down").key("down").settle();
        write(out, "usages" + suffix, app, text, theme);
        app.key("escape").settle();
        app.click(300, 607).settle().advance(Outline.REST.plus(Outline.REST)).settle();
        write(out, "breadcrumbs" + suffix, app, text, theme);
        clickText(app, "core");
        write(out, "breadcrumbs-folder" + suffix, app, text, theme);
        app.key("escape").settle();
        clickText(app, "handle2(EzyPacket)");
        write(out, "breadcrumbs-symbols" + suffix, app, text, theme);
        app.key("escape").settle();
      }
    }
  }

  private static LayoutBox<?> text(LayoutBox<?> box, String content) {
    if (box.content() instanceof Node.Text<?> node && node.content().equals(content)) {
      return box;
    }
    for (var child : box.children()) {
      var found = text(child, content);
      if (found != null) {
        return found;
      }
    }
    return null;
  }

  private static void clickText(Headless<Pad.Model, Pad.Msg> app, String content) {
    var at = text(Scrolling.copy(app.overlay().placed()).root(), content).bounds().center();
    app.click(at.x(), at.y()).settle();
  }

  static void write(
      Path dir, String name, Headless<Pad.Model, Pad.Msg> app, SkiaText text, Theme theme)
      throws IOException {
    var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
    Files.write(dir.resolve(name + ".png"), Snapshot.png(app.overlay(), text, options));
    System.out.println("wrote " + dir.resolve(name + ".png"));
  }
}
