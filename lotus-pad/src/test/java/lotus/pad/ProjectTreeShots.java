package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;

/**
 * Pictures of the folder panel read as a project (ADR 0091), written only when {@code
 * -Dlotus.shots=<dir>} is given: a Maven project with a module, its roots, a compact package, the
 * pictures of its Java and Kotlin files in the tree and the tabs, in the light and dark looks, and
 * the panel's ⋯ menu.
 */
class ProjectTreeShots {

  private static final Size SIZE = Size.of(1100, 720);

  /** A Maven project like lotus-ui: a parent pom, a module, sources, tests and resources. */
  static Path project() throws IOException {
    var root = Files.createTempDirectory("tree-shots").toRealPath().resolve("lotus-ui");
    var module = root.resolve("lotus-pad");
    var pkg = module.resolve("src/main/java/lotus/pad");
    var tests = module.resolve("src/test/java/lotus/pad");
    Files.createDirectories(pkg.resolve("files"));
    Files.createDirectories(tests);
    Files.createDirectories(module.resolve("src/main/resources/lotus/pad"));
    Files.createDirectories(root.resolve("docs"));
    Files.writeString(
        root.resolve("pom.xml"),
        "<project><modelVersion>4.0.0</modelVersion><groupId>lotus</groupId>"
            + "<artifactId>lotus-parent</artifactId><modules><module>lotus-pad</module></modules>"
            + "</project>\n");
    Files.writeString(
        module.resolve("pom.xml"),
        "<project><parent><artifactId>lotus-parent</artifactId></parent>"
            + "<artifactId>lotus-pad</artifactId></project>\n");
    Files.writeString(root.resolve("README.md"), "# lotus-ui\n");
    Files.writeString(root.resolve("docs/adr.md"), "# ADRs\n");
    Files.writeString(pkg.resolve("Pad.java"), "package lotus.pad;\n\npublic final class Pad {}\n");
    Files.writeString(pkg.resolve("Msg.java"), "package lotus.pad;\n\nsealed interface Msg {}\n");
    Files.writeString(pkg.resolve("Row.java"), "package lotus.pad;\n\nrecord Row(int depth) {}\n");
    Files.writeString(pkg.resolve("Shape.java"), "package lotus.pad;\n\nenum Shape { PLAIN }\n");
    Files.writeString(pkg.resolve("Shown.java"), "package lotus.pad;\n\n@interface Shown {}\n");
    Files.writeString(
        pkg.resolve("Base.java"), "package lotus.pad;\n\npublic abstract class Base {}\n");
    Files.writeString(pkg.resolve("Main.kt"), "package lotus.pad\n\nobject Main\n");
    Files.writeString(pkg.resolve("files/Disk.java"), "package lotus.pad.files;\nclass Disk {}\n");
    Files.writeString(tests.resolve("PadTest.java"), "package lotus.pad;\n\nclass PadTest {}\n");
    Files.writeString(module.resolve("src/main/resources/lotus/pad/index.txt"), "a=b\n");
    return root;
  }

  static Pad.Env env() {
    return new Pad.Env(
        () -> {},
        Optional::empty,
        p -> {},
        AgentPort.NONE,
        p -> {},
        Pad.Watcher.NONE,
        Pad.Shell.NONE,
        List::of,
        LanguagePort.NONE,
        SessionStore.NONE);
  }

  /** The project's tree opened down to its package and its tests, three files in tabs. */
  static Headless<Pad.Model, Pad.Msg> opened(Path root, Theme theme, SkiaText text, Pad.Env env) {
    var module = root.resolve("lotus-pad");
    var app =
        Headless.start(
                Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
                SIZE,
                text,
                Platform.MAC,
                true)
            .send(new Harness.ShowView(Harness.View.EDITOR))
            .settle();
    for (var f :
        List.of(
            module,
            module.resolve("src"),
            module.resolve("src/main"),
            module.resolve("src/main/java"))) {
      app.send(new Pad.Toggle(f)).settle();
    }
    app.send(
            new Tree.ToggleChain(
                List.of(
                    module.resolve("src/main/java/lotus"),
                    module.resolve("src/main/java/lotus/pad"))))
        .settle();
    for (var f :
        List.of(
            module.resolve("src/test"),
            module.resolve("src/test/java"),
            module.resolve("src/test/java/lotus"),
            module.resolve("src/test/java/lotus/pad"))) {
      app.send(new Pad.Toggle(f)).settle();
    }
    var pkg = module.resolve("src/main/java/lotus/pad");
    app.send(new Pad.Open(pkg.resolve("Pad.java"), true))
        .settle()
        .send(new Pad.Open(pkg.resolve("Msg.java"), true))
        .settle()
        .send(new Pad.Open(root.resolve("README.md"), true))
        .settle()
        .send(new Pad.Open(pkg.resolve("Row.java"), true))
        .settle();
    return app;
  }

  /** Click the panel's ⋯ button, the one after Collapse All, as a user would. */
  static void options(Headless<Pad.Model, Pad.Msg> app) {
    var lines = app.dump().lines().toList();
    int at = 0;
    while (!lines.get(at).contains("onPress=CollapseAll[]")) {
      at++;
    }
    while (!lines.get(at).contains("onPressAt")) {
      at++;
    }
    var line = lines.get(at);
    var nums = line.substring(line.indexOf('[') + 1, line.indexOf(']')).split("[ ,x]+");
    app.click(Float.parseFloat(nums[0]) + 4, Float.parseFloat(nums[1]) + 4).settle();
  }

  @Example
  void pictures() throws IOException {
    var dir = System.getProperty("lotus.shots");
    Assume.that(dir != null);
    var out = Path.of(dir);
    Files.createDirectories(out);
    var root = project();
    for (var theme : List.of(Theme.light(), Theme.dark())) {
      var name = theme.darkMode() ? "dark" : "light";
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
        var app = opened(root, theme, text, env());
        Files.write(
            out.resolve("project-tree-" + name + ".png"),
            Snapshot.png(app.overlay(), text, options));
        options(app);
        Files.write(
            out.resolve("project-tree-menu-" + name + ".png"),
            Snapshot.png(app.overlay(), text, options));
      }
    }
  }
}
