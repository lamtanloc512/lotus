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
 * The drawn title bar on Windows, to look at: the Editor and Agent views, the close button under the pointer, and the
 * Settings dialog with the caption buttons over its scrim, in light and dark. {@code main(dir)} writes them as PNG.
 */
final class CaptionShots {

    private CaptionShots() {
    }

    public static void main(String[] args) throws IOException {
        var out = Path.of(args.length > 0 ? args[0] : "target/caption-shots");
        Files.createDirectories(out);
        var root = Files.createTempDirectory("caption-shots").toRealPath();
        Files.writeString(root.resolve("App.java"), "class App {\n}\n");
        for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
            var suffix = theme.darkMode() ? "-dark" : "";
            try (var text = SkiaText.of(theme.fonts().sans())) {
                var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, new MentionPopupTest.Keeping());
                var app = Headless.start(Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.WINDOWS),
                        Size.of(1200, 520), text, Platform.WINDOWS, true)
                        .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
                write(out, "caption-editor" + suffix, app, text, theme);
                app.hover(1200 - 23, 20).settle();
                write(out, "caption-close-hover" + suffix, app, text, theme);
                app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
                write(out, "caption-agent" + suffix, app, text, theme);
                app.send(new Settings.Show(Settings.Section.MODEL)).settle();
                write(out, "caption-over-dialog" + suffix, app, text, theme);
            }
        }
    }

    private static void write(Path dir, String name, Headless<Pad.Model, Pad.Msg> app, SkiaText text, Theme theme)
            throws IOException {
        var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
        Files.write(dir.resolve(name + ".png"), Snapshot.png(app.overlay(), text, options));
        System.out.println("wrote " + dir.resolve(name + ".png"));
    }
}
