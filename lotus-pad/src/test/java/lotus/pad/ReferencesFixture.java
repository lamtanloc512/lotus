package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.api.Rope;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.lsp.LanguagePort;
import lotus.pad.lsp.Lsp;

/**
 * A project of Java files that use one class, and a language server that finds its uses by looking
 * for its name: the ground the results tab's tests and pictures stand on.
 */
final class ReferencesFixture {

  static final String SYMBOL = "EzyPacket";

  final Path root;
  final Port port = new Port();

  ReferencesFixture(Path root) {
    this.root = root;
  }

  /** One file of {@code uses} lines that mention the symbol, among others that do not. */
  static String source(String pkg, String name, int uses) {
    var out = new StringBuilder();
    out.append("package ").append(pkg).append(";\n\n");
    out.append("import com.tvd12.ezyfox.entity.").append(SYMBOL).append(";\n");
    out.append("import java.util.List;\n\n");
    out.append("public class ").append(name).append(" {\n\n");
    out.append("    private final ").append(SYMBOL).append(" packet;\n\n");
    for (int i = 0; i < uses; i++) {
      out.append("    public void handle")
          .append(i)
          .append("(")
          .append(SYMBOL)
          .append(" next) {\n");
      out.append("        // sends the packet to every session of the room\n");
      out.append("        String id = \"room-").append(i).append("\";\n");
      out.append("        if (next != null) {\n");
      out.append("            packet.send(id, next);\n");
      out.append("        }\n");
      out.append("    }\n\n");
    }
    out.append("}\n");
    return out.toString();
  }

  /**
   * Writes {@code files} files, {@code uses} uses in each; file 0 is the declaration, the last is a
   * test.
   */
  ReferencesFixture write(int files, int uses) throws IOException {
    var main = root.resolve("core/src/main/java/com/tvd12/ezyfox/core");
    var test = root.resolve("core/src/test/java/com/tvd12/ezyfox/core");
    Files.createDirectories(main);
    Files.createDirectories(test);
    Files.writeString(
        main.resolve(SYMBOL + ".java"),
        "package com.tvd12.ezyfox.core;\n\npublic interface "
            + SYMBOL
            + " {\n\n    void send(String id, "
            + SYMBOL
            + " next);\n}\n");
    for (int i = 1; i < files; i++) {
      boolean isTest = i == files - 1;
      var dir = isTest ? test : main;
      var name = isTest ? "EzyPacketTest" : "EzyAbstractResponseApi" + i;
      Files.writeString(dir.resolve(name + ".java"), source("com.tvd12.ezyfox.core", name, uses));
    }
    return this;
  }

  /** Every place a file under the root writes the symbol. */
  List<Lsp.Location> uses() throws IOException {
    var out = new ArrayList<Lsp.Location>();
    try (var walk = Files.walk(root)) {
      for (var file : walk.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
        var lines = Files.readAllLines(file);
        for (int n = 0; n < lines.size(); n++) {
          int at = 0;
          while ((at = lines.get(n).indexOf(SYMBOL, at)) >= 0) {
            out.add(
                new Lsp.Location(
                    file, new Lsp.Span(new Lsp.Pos(n, at), new Lsp.Pos(n, at + SYMBOL.length()))));
            at += SYMBOL.length();
          }
        }
      }
    }
    return out;
  }

  /**
   * The server: finds the symbol's uses, the same list for incoming calls; definitions answer
   * {@link #definitions}.
   */
  final class Port implements LanguagePort {
    final List<String> log = Collections.synchronizedList(new ArrayList<>());
    List<Lsp.Location> definitions = List.of();
    int references;
    boolean none;

    @Override
    public Optional<String> language(Path file) {
      return file.toString().endsWith(".java") ? Optional.of("java") : Optional.empty();
    }

    @Override
    public void open(Path r, Path file, String text, long seq) {}

    @Override
    public void change(Path r, Path file, Rope text, long seq) {}

    @Override
    public void save(Path file, long seq) {}

    @Override
    public void close(Path file, long seq) {}

    @Override
    public List<Lsp.Completion> complete(Path file, Lsp.Pos at) {
      return List.of();
    }

    @Override
    public Optional<String> hover(Path file, Lsp.Pos at) {
      return Optional.empty();
    }

    @Override
    public List<Lsp.Location> definition(Path file, Lsp.Pos at) {
      return definitions;
    }

    /** The type of a file and its {@code handle} methods, read from the file as it is on disk. */
    @Override
    public List<Lsp.Symbol> documentSymbols(Path file) throws IOException {
      var lines = Files.readAllLines(file);
      var out = new ArrayList<Lsp.Symbol>();
      int last = Math.max(0, lines.size() - 1);
      for (int n = 0; n < lines.size(); n++) {
        var line = lines.get(n);
        int type = Math.max(line.indexOf("class "), line.indexOf("interface "));
        if (type >= 0 && line.startsWith("public")) {
          int from = line.indexOf(' ', type) + 1;
          var name = line.substring(from, line.indexOf(' ', from));
          out.add(symbol(file, name, Lsp.SymbolKind.CLASS, n, from, 0, last));
        }
        int method = line.indexOf("void handle");
        if (method >= 0) {
          int from = method + 5;
          var name = line.substring(from, line.indexOf('(', from));
          int end = n;
          while (end < last && !lines.get(end).equals("    }")) {
            end++;
          }
          out.add(symbol(file, name + "(EzyPacket)", Lsp.SymbolKind.FUNCTION, n, from, 1, end));
        }
      }
      return out;
    }

    private static Lsp.Symbol symbol(
        Path file, String name, Lsp.SymbolKind kind, int line, int from, int depth, int last) {
      var at = new Lsp.Span(new Lsp.Pos(line, from), new Lsp.Pos(line, from + name.length()));
      return new Lsp.Symbol(
          name,
          kind,
          "",
          new Lsp.Location(file, at),
          depth,
          new Lsp.Span(new Lsp.Pos(line, 0), new Lsp.Pos(last, 5)));
    }

    @Override
    public List<Lsp.Location> references(Path file, Lsp.Pos at) throws IOException {
      references++;
      log.add("references " + file.getFileName());
      return none ? List.of() : uses();
    }

    @Override
    public List<Lsp.Call> incomingCalls(Path file, Lsp.Pos at) throws IOException {
      var calls = new ArrayList<Lsp.Call>();
      for (var u : uses()) {
        if (u.span().start().line() > 6) {
          calls.add(new Lsp.Call("handle", u));
        }
      }
      return calls;
    }

    @Override
    public List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) {
      return List.of();
    }

    @Override
    public void events(Consumer<Lsp.Event> emit) {}
  }

  Pad.Env env() {
    return new Pad.Env(
        () -> {},
        Optional::empty,
        p -> {},
        AgentPort.NONE,
        p -> {},
        Pad.Watcher.NONE,
        Pad.Shell.NONE,
        List::of,
        port);
  }

  /**
   * Lotuspad on the folder, the editor shown, {@code file} open with the caret on the symbol's
   * first mention.
   */
  Headless<Pad.Model, Pad.Msg> pad(Theme theme, Size size, TextMeasurer text) {
    return Headless.start(
            Lotuspad.program(root, theme, Optional.empty(), env(), PadView.Chrome.PLAIN),
            size,
            text,
            Platform.MAC)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .settle();
  }

  Headless<Pad.Model, Pad.Msg> pad() {
    return pad(Theme.light(), Size.of(1200, 800), TextMeasurer.monospace());
  }

  /** Opens the file with the symbol's declaration and asks for its references. */
  Headless<Pad.Model, Pad.Msg> searched(Headless<Pad.Model, Pad.Msg> app) {
    app.send(new Pad.Open(root.resolve("core/src/main/java/com/tvd12/ezyfox/core/EzyPacket.java")))
        .settle();
    // the caret on the name in the declaration
    var d = app.state().doc().orElseThrow();
    int at = d.text().toString().indexOf(SYMBOL);
    app.send(new Pad.Caret(new Position(3, 18, at, 0))).settle();
    app.send(new Code.FindReferences()).settle();
    return app;
  }

  // ---- reading the picture ---------------------------------------------------------------------

  private static final Pattern GRID =
      Pattern.compile(
          "^\\s*grid (\\d+)x(\\d+) \\[([\\d.]+),([\\d.-]+) ([\\d.]+)x([\\d.]+)\\] keys text=(.*)$");

  /** One grid in the tree dump: its place and its rows' text. */
  record Grid(float x, float y, float width, float height, int rows, List<String> lines) {
    float cell() {
      return height / rows;
    }

    /** The centre of row {@code r}. */
    float[] at(int r) {
      return new float[] {x + Math.min(width, 120), y + (r + 0.5f) * cell()};
    }
  }

  /** The grids in the dump, top to bottom. */
  static List<Grid> grids(Headless<Pad.Model, Pad.Msg> app) {
    var out = new ArrayList<Grid>();
    for (var line : app.dump().split("\n")) {
      var m = GRID.matcher(line);
      if (m.matches()) {
        out.add(
            new Grid(
                Float.parseFloat(m.group(3)),
                Float.parseFloat(m.group(4)),
                Float.parseFloat(m.group(5)),
                Float.parseFloat(m.group(6)),
                Integer.parseInt(m.group(2)),
                List.of(m.group(7).split("\\\\\\\\n", -1))));
      }
    }
    return out;
  }

  /** The first grid with a row holding {@code text}, and that row. */
  static float[] spot(Headless<Pad.Model, Pad.Msg> app, String text) {
    for (var g : grids(app)) {
      for (int r = 0; r < g.lines().size(); r++) {
        if (g.lines().get(r).contains(text)) {
          return g.at(r);
        }
      }
    }
    throw new AssertionError("no row with " + text + " in\n" + app.dump());
  }

  /**
   * A peek at the first place whose line holds {@code text}, as the arrows peek: shown beside the
   * results, the keyboard left on the list.
   */
  static Headless<Pad.Model, Pad.Msg> peekRow(Headless<Pad.Model, Pad.Msg> app, String text) {
    var results = References.newest(app.state()).orElseThrow();
    var view = results.view();
    var hit =
        view.groups().stream()
            .flatMap(g -> g.hits().stream())
            .filter(h -> References.lineOf(view.texts(), h).contains(text))
            .findFirst()
            .orElseThrow(() -> new AssertionError("no place with " + text));
    return app.send(new References.Select(results.id(), hit, References.How.PEEK)).settle();
  }

  /** A click on the first row that holds {@code text}. */
  static Headless<Pad.Model, Pad.Msg> clickRow(Headless<Pad.Model, Pad.Msg> app, String text) {
    var at = spot(app, text);
    return app.click(at[0], at[1]).settle();
  }
}
