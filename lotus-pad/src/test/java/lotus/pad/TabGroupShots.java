package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.kit.Look;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Renders the session tab groups to PNG, light and dark: a group open, the group folded while a
 * hidden session waits for the user, a session whose worktree is gone, the group folded with its
 * root's tab closed and a child shown, and the popover that names and colours a group, open and
 * then closed. A tool, not a test.
 */
final class TabGroupShots {

  private TabGroupShots() {}

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/tab-groups");
    Files.createDirectories(out);
    for (boolean dark : new boolean[] {false, true}) {
      var look = Look.modern(dark);
      var theme = look.theme();
      try (var skia = SkiaText.of(theme.fonts().sans())) {
        var root =
            Files.createDirectories(Files.createTempDirectory("groups").resolve("acme-shop"));
        var app = TabGroupsTest.crewed(root, theme, skia, new TabGroupsTest.Grouping());
        var options = new RenderOptions(theme.background(), theme.foreground(), 2);
        var suffix = dark ? "-dark" : "-light";
        Files.write(
            out.resolve("group-open" + suffix + ".png"),
            Snapshot.png(app.overlay(), skia, options));
        app.send(new Harness.ToggleGroup("s1")).settle().frame();
        Files.write(
            out.resolve("group-folded" + suffix + ".png"),
            Snapshot.png(app.overlay(), skia, options));
        app.send(new Harness.ToggleGroup("s1")).settle();
        var h = app.state().harness();
        app.send(new Harness.PickSession(h.sessions().indexOf(h.byId("s4").orElseThrow())))
            .settle()
            .frame();
        Files.write(
            out.resolve("read-only" + suffix + ".png"), Snapshot.png(app.overlay(), skia, options));
        h = app.state().harness();
        app.send(new Harness.PickSession(h.sessions().indexOf(h.byId("s2").orElseThrow())))
            .settle();
        app.send(new Harness.CloseTab("s1")).settle();
        app.send(new Harness.ToggleGroup("s1")).settle().frame();
        Files.write(
            out.resolve("folded-root-closed" + suffix + ".png"),
            Snapshot.png(app.overlay(), skia, options));
        app.send(new Harness.ToggleGroup("s1")).settle();
        app.send(new Harness.PickSession(0)).settle();
        var chip = TabGroupsTest.chipBounds(app);
        app.rightClick(chip.center().x(), chip.center().y()).settle();
        app.press("Edit Group…").settle();
        app.type("Docs pass").settle();
        TabGroupsTest.clickNamed(app, "Pink");
        app.settle().frame();
        Files.write(
            out.resolve("group-edit" + suffix + ".png"),
            Snapshot.png(app.overlay(), skia, options));
        app.key("enter").settle().frame();
        Files.write(
            out.resolve("group-edited" + suffix + ".png"),
            Snapshot.png(app.overlay(), skia, options));
      }
    }
    System.out.println("wrote " + out.toAbsolutePath());
  }
}
