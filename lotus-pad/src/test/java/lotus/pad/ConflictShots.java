package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Look;
import lotus.kit.Theme;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Pictures of merge conflicts in the editor (a two-way conflict and a diff3 one, with their buttons
 * and the status bar's count) and of the Search page with its file filters, in the light and dark
 * looks. {@code main(dir)} writes them as PNG.
 */
final class ConflictShots {

  private ConflictShots() {}

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/conflict-shots");
    Files.createDirectories(out);
    var root = Files.createTempDirectory("conflict-shots");
    Files.createDirectories(root.resolve("src/main/java/shop"));
    Files.createDirectories(root.resolve("docs"));
    Files.writeString(
        root.resolve("src/main/java/shop/Cart.java"),
        """
        package shop;

        import java.util.ArrayList;
        import java.util.List;

        /** What a customer is about to buy. */
        final class Cart {

        <<<<<<< HEAD
          private final List<Item> items = new ArrayList<>();
          private int total;
        =======
          private final List<Line> lines = new ArrayList<>();
        >>>>>>> feature/lines

          void add(Item item) {
            items.add(item);
          }

          int total() {
        <<<<<<< HEAD
            return total + shipping();
        ||||||| merged common ancestors
            return total;
        =======
            int sum = 0;
            for (var l : lines) {
              sum += l.price() * l.count();
            }
            return sum;
        >>>>>>> feature/lines
          }
        }
        """);
    Files.writeString(
        root.resolve("src/main/java/shop/Order.java"),
        "package shop;\n\nfinal class Order {\n  Cart cart;\n  int total() { return cart.total(); }\n}\n");
    Files.writeString(root.resolve("docs/guide.md"), "# Guide\n\nThe cart's total.\n");
    Files.writeString(root.resolve("README.md"), "# Shop\n\nA small shop; total in cents.\n");
    for (boolean dark : new boolean[] {false, true}) {
      var theme = Look.modern(dark).theme();
      var suffix = dark ? "-dark" : "-light";
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var app =
            Headless.start(
                    Lotuspad.program(root, theme), Size.of(1920, 1080), text, Platform.MAC, true)
                .send(new Harness.ShowView(Harness.View.EDITOR))
                .settle();
        app.send(new Pad.Open(root.resolve("src/main/java/shop/Cart.java"), true)).settle();
        write(out, "conflicts" + suffix, app, text, theme);
        int id = app.state().doc().orElseThrow().id();
        app.send(new Merges.Compare(id, 20)).settle();
        write(out, "compare" + suffix, app, text, theme);
        app.send(new Harness.CloseDialog()).settle();
        app.send(new ProjectSearch.Show()).settle();
        app.send(new ProjectSearch.Query("total"))
            .send(new ProjectSearch.Include("src/**/*.java, *.md"))
            .send(new ProjectSearch.Exclude("docs"))
            .send(new ProjectSearch.Run())
            .settle();
        write(out, "search-filters" + suffix, app, text, theme);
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
