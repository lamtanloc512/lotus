package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.pad.lsp.Lsp;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/** Pictures to look at: the Problems tab, light and dark. {@code main(dir)} writes them as PNG. */
final class ProblemsShots {

  private ProblemsShots() {}

  private static Lsp.Diagnostic problem(
      int line, int from, int to, Lsp.Severity level, String message) {
    return new Lsp.Diagnostic(
        new Lsp.Span(new Lsp.Pos(line, from), new Lsp.Pos(line, to)), level, message, "javac");
  }

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/problems-shots");
    Files.createDirectories(out);
    var root = Files.createTempDirectory("problems-shots").toRealPath();
    var fx = new ReferencesFixture(root).write(4, 2);
    var dir = root.resolve("core/src/main/java/com/tvd12/ezyfox/core");
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var app = fx.pad(theme, Size.of(1280, 760), text);
        app.send(new Pad.Open(dir.resolve("EzyPacket.java"), true)).settle();
        app.send(
                new Code.Event(
                    new Lsp.Diagnostics(
                        dir.resolve("EzyAbstractResponseApi1.java"),
                        List.of(
                            problem(
                                9,
                                24,
                                33,
                                Lsp.Severity.ERROR,
                                "cannot find symbol\n"
                                    + "  symbol:   class EzyPacket\n"
                                    + "  location: class EzyAbstractResponseApi1"),
                            problem(
                                11,
                                15,
                                17,
                                Lsp.Severity.WARNING,
                                "The value of the local variable id is not used")))))
            .settle();
        app.send(
                new Code.Event(
                    new Lsp.Diagnostics(
                        dir.resolve("EzyAbstractResponseApi2.java"),
                        List.of(
                            problem(
                                7,
                                18,
                                27,
                                Lsp.Severity.ERROR,
                                "incompatible types: EzyPacket cannot be converted to String")))))
            .settle();
        app.send(new Code.ShowProblems()).settle();
        var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
        var name = "problems" + (theme.darkMode() ? "-dark" : "") + ".png";
        Files.write(out.resolve(name), Snapshot.png(app.overlay(), text, options));
        System.out.println("wrote " + out.resolve(name));
      }
    }
  }
}
