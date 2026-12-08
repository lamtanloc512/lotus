package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.lsp.Lsp;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Pictures to look at: a Java file with a server's inlay hints (types after names, parameter names
 * before arguments) and its names coloured by what the server says they are. {@code main(dir)}
 * writes them as PNG.
 */
final class DecorShots {

  private DecorShots() {}

  private static final String MAIN =
      """
      package app;

      import java.util.List;

      class Greeter {
          private final String name;

          Greeter(String name) {
              this.name = name;
          }

          String greet(String greeting, int times) {
              var words = List.of(greeting, name);
              return String.join(" ", words).repeat(times);
          }

          static void main(String[] args) {
              var greeter = new Greeter("you");
              System.out.println(greeter.greet("Hello", 2));
          }
      }
      """;

  private static final List<String> LINES = MAIN.lines().toList();

  private static int col(int line, String needle, int nth) {
    int at = -1;
    for (int i = 0; i <= nth; i++) {
      at = LINES.get(line).indexOf(needle, at + 1);
    }
    return at;
  }

  private static Lsp.Hint hint(
      int line, String before, int nth, String label, Lsp.HintKind kind, boolean after) {
    int at = col(line, before, nth) + (after ? before.length() : 0);
    return new Lsp.Hint(new Lsp.Pos(line, at), label, kind, false, kind == Lsp.HintKind.PARAMETER);
  }

  private static Lsp.Token token(int line, String name, int nth, String type, String... modifiers) {
    return new Lsp.Token(line, col(line, name, nth), name.length(), type, List.of(modifiers));
  }

  static List<Lsp.Hint> hints() {
    return List.of(
        hint(12, "words", 0, ": List<String>", Lsp.HintKind.TYPE, true),
        hint(17, "greeter", 0, ": Greeter", Lsp.HintKind.TYPE, true),
        hint(17, "\"you\"", 0, "name:", Lsp.HintKind.PARAMETER, false),
        hint(18, "\"Hello\"", 0, "greeting:", Lsp.HintKind.PARAMETER, false),
        hint(18, "2", 0, "times:", Lsp.HintKind.PARAMETER, false));
  }

  static List<Lsp.Token> tokens() {
    var out =
        new ArrayList<>(
            List.of(
                token(4, "Greeter", 0, "class", "declaration"),
                token(5, "name", 0, "property", "declaration", "readonly"),
                token(7, "Greeter", 0, "method", "declaration"),
                token(7, "name", 0, "parameter", "declaration"),
                token(8, "name", 0, "property", "readonly"),
                token(8, "name", 1, "parameter"),
                token(11, "greet", 0, "method", "declaration"),
                token(11, "greeting", 0, "parameter", "declaration"),
                token(11, "times", 0, "parameter", "declaration"),
                token(12, "words", 0, "variable", "declaration"),
                token(12, "List", 0, "interface"),
                token(12, "of", 0, "method", "static"),
                token(12, "greeting", 0, "parameter"),
                token(12, "name", 0, "property", "readonly"),
                token(13, "join", 0, "method", "static"),
                token(13, "words", 0, "variable"),
                token(13, "repeat", 0, "method"),
                token(13, "times", 0, "parameter"),
                token(16, "main", 0, "method", "declaration", "static"),
                token(16, "args", 0, "parameter"),
                token(17, "greeter", 0, "variable", "declaration"),
                token(17, "Greeter", 0, "class"),
                token(18, "System", 0, "class"),
                token(18, "out", 0, "property", "static", "readonly"),
                token(18, "println", 0, "method"),
                token(18, "greeter", 0, "variable"),
                token(18, "greet", 1, "method")));
    out.sort(Comparator.comparingInt(Lsp.Token::line).thenComparingInt(Lsp.Token::character));
    return out;
  }

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/decor-shots");
    Files.createDirectories(out);
    var root = Files.createTempDirectory("decor-shots").toRealPath();
    var file = root.resolve("Greeter.java");
    Files.writeString(file, MAIN);
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      var suffix = theme.darkMode() ? "-dark" : "";
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var port = new DecorTest.Scripted();
        port.hints = hints();
        port.tokens = tokens();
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
                port);
        var app =
            Headless.start(
                    Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
                    Size.of(1100, 640),
                    text,
                    Platform.MAC,
                    true)
                .send(new Harness.ShowView(Harness.View.EDITOR))
                .settle();
        app.send(new Pad.Open(file, true)).settle().advance(Decor.REST).settle();
        app.send(new Code.GoTo(file, new Lsp.Span(new Lsp.Pos(12, 8), new Lsp.Pos(12, 8))))
            .settle();
        write(out, "inlay-hints" + suffix, app, text, theme);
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
