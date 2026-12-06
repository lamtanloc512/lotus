package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Pictures of the editor to look at: several rows picked in the folder panel, Go to File, three columns, the
 * question asked before an edited tab closes, the right panel's Overview, and its conversation under the session tabs. {@code main(dir)} writes them as PNG.
 */
final class EditorShots {

    private EditorShots() {
    }

    public static void main(String[] args) throws IOException {
        var out = Path.of(args.length > 0 ? args[0] : "target/editor-shots");
        Files.createDirectories(out);
        var root = Files.createTempDirectory("editor-shots");
        Files.createDirectories(root.resolve("src/main/java/app"));
        Files.createDirectories(root.resolve("docs"));
        Files.writeString(root.resolve("src/main/java/app/Main.java"), "package app;\n\nclass Main {\n    void run() {}\n}\n");
        Files.writeString(root.resolve("src/main/java/app/Mailer.java"), "package app;\n\nclass Mailer {\n}\n");
        Files.writeString(root.resolve("docs/readme.md"), "# Readme\n\nNotes on the app.\n");
        Files.writeString(root.resolve("pom.xml"), "<project/>\n");
        Files.writeString(root.resolve("notes.txt"), "alpha\nbeta\n");
        for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
            var suffix = theme.darkMode() ? "-dark" : "";
            try (var text = SkiaText.of(theme.fonts().sans())) {
                var app = Headless.start(Lotuspad.program(root, theme), Size.of(1200, 760), text, Platform.MAC, true)
                        .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
                app.send(new Pad.Toggle(root.resolve("src"))).send(new Pad.Toggle(root.resolve("src/main")))
                        .send(new Pad.Toggle(root.resolve("src/main/java"))).send(new Pad.Toggle(root.resolve("src/main/java/app")))
                        .send(new Pad.Toggle(root.resolve("docs"))).settle();
                app.send(new Menus.PickOne(root.resolve("docs/readme.md"), new Pad.Open(root.resolve("docs/readme.md"), false)))
                        .send(new Menus.PickMore(root.resolve("notes.txt")))
                        .send(new Menus.PickMore(root.resolve("pom.xml"))).settle();
                write(out, "picked" + suffix, app, text, theme);
                app.send(new Pad.QuickShow()).settle().type("mai").settle();
                write(out, "go-to-file" + suffix, app, text, theme);
                app.key("escape").settle();
                app.send(new Pad.Open(root.resolve("src/main/java/app/Main.java"), true))
                        .send(new Pad.Open(root.resolve("src/main/java/app/Mailer.java"), true))
                        .send(new Pad.Open(root.resolve("notes.txt"), true)).settle();
                app.send(new Panes.Layout(3, lotus.api.Axis.ROW)).settle();
                write(out, "three-columns" + suffix, app, text, theme);
                app.send(new Panes.Layout(1, lotus.api.Axis.ROW)).settle();
                app.type("gamma ").settle().key("mod-w").settle();
                write(out, "unsaved" + suffix, app, text, theme);
                app.send(new Harness.CloseDialog()).send(new Harness.ShowBeside(true)).settle();
                write(out, "overview" + suffix, app, text, theme);
                app.send(new Harness.NewSession()).send(new Harness.NewSession()).send(new Harness.ShowBeside(false))
                        .settle();
                write(out, "beside" + suffix, app, text, theme);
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
