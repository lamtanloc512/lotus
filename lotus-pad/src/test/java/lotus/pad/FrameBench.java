package lotus.pad;

import com.sun.management.ThreadMXBean;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.PictureRecorder;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.types.Rect;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.ToLongFunction;
import lotus.agent.AgentEvent;
import lotus.agent.FileChange;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.api.Drag;
import lotus.api.Handler;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;
import lotus.core.Binds;
import lotus.core.Headless;
import lotus.core.Interaction;
import lotus.core.Layout;
import lotus.core.LayoutBox;
import lotus.core.Measured;
import lotus.core.Point;
import lotus.core.Pointer;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.core.TextSpec;
import lotus.core.Windows;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.files.Disk;
import lotus.pad.lsp.Lsp;
import lotus.render.Painter;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;

/**
 * Where a frame's time goes in Lotuspad, measured headless. Not a test: {@code mvn verify} never
 * runs it.
 *
 * <p>{@link Rig} draws frames as {@code lotus.desktop.Host} does (a Tick before every event, {@code
 * update} for every queued message (two in a row the program joins as one), one {@code view} and
 * one layout, the Refresh and Tick steps, the overlay, the painter, then {@code nextFrameAt}), but
 * times each stage, measures text with {@link SkiaText} and paints on a raster surface at scale 2.
 * Commands the updates return are counted, not run.
 *
 * <p>Run from the repository's root:
 *
 * <pre>
 * mvn -q test-compile dependency:build-classpath -Dmdep.outputFile=target/cp.txt -Dmdep.includeScope=test -pl lotus-pad -am
 * java --enable-native-access=ALL-UNNAMED -cp "lotus-pad/target/test-classes:lotus-pad/target/classes:$(cat lotus-pad/target/cp.txt)" lotus.pad.FrameBench [agent] [editor] [decorated] [folder] [idle] [resize] [big] [minified] [transcript] [refs] [review] [tabs]
 * </pre>
 */
final class FrameBench {

  private static final Size VIEWPORT = Size.of(1200, 800);
  private static final float SCALE = 2;
  private static final double VSYNC = 1.0 / 60;

  private static final ThreadMXBean THREADS = (ThreadMXBean) ManagementFactory.getThreadMXBean();

  /** Paints by recording a picture, as the macOS host does, instead of on a raster surface. */
  private static final boolean RECORD = Boolean.getBoolean("bench.record");

  private FrameBench() {}

  public static void main(String[] args) throws IOException {
    var which =
        args.length == 0
            ? List.of(
                "agent",
                "editor",
                "folder",
                "idle",
                "resize",
                "big",
                "minified",
                "transcript",
                "refs",
                "review",
                "tabs")
            : List.of(args);
    System.out.printf(
        Locale.ROOT,
        "machine: %s, %s %s, %d cores, Java %s%n",
        cpu(),
        System.getProperty("os.name"),
        System.getProperty("os.version"),
        Runtime.getRuntime().availableProcessors(),
        System.getProperty("java.version"));
    System.out.println(
        "times in ms, median / p95; viewport 1200x800 at scale 2, "
            + (RECORD ? "recorded paint" : "raster paint"));
    var theme = Theme.light();
    try (var skia = SkiaText.of(theme.fonts().sans())) {
      if (which.contains("agent")) {
        for (int n :
            Arrays.stream(System.getProperty("bench.items", "10,100,500").split(","))
                .mapToInt(Integer::parseInt)
                .toArray()) {
          agent(theme, skia, n);
        }
      }
      if (which.contains("beside")) {
        for (int n :
            Arrays.stream(System.getProperty("bench.items", "10,100,500").split(","))
                .mapToInt(Integer::parseInt)
                .toArray()) {
          beside(theme, skia, n);
        }
      }
      if (which.contains("editor")) {
        editor(theme, skia);
      }
      if (which.contains("decorated")) {
        decorated(theme, skia);
      }
      if (which.contains("folder")) {
        folder(theme, skia);
      }
      if (which.contains("idle")) {
        idle(theme, skia);
      }
      if (which.contains("resize")) {
        resize(theme, skia);
      }
      if (which.contains("references")) {
        references(theme, skia);
      }
      if (which.contains("big")) {
        big(theme, skia, false);
      }
      if (which.contains("big") || which.contains("bigwrapped")) {
        big(theme, skia, true);
      }
      if (which.contains("minified")) {
        minified(theme, skia, false);
      }
      if (which.contains("minified") || which.contains("wrapped")) {
        minified(theme, skia, true);
      }
      if (which.contains("transcript")) {
        heavyTranscript(theme, skia);
      }
      if (which.contains("review")) {
        review(theme, skia);
      }
      if (which.contains("tabs")) {
        tabs(theme, skia);
      }
    }
  }

  // ---- scenarios ------------------------------------------------------------------------------

  /**
   * A results tab of every place the symbol is written in 130 files: the most places it draws, then
   * fewer.
   */
  private static void references(Theme theme, SkiaText skia) throws IOException {
    var root = Files.createTempDirectory("bench-references").toRealPath();
    var fx = new ReferencesFixture(root).write(130, 20);
    var rig =
        Rig.start(
            root,
            theme,
            skia,
            fx.env(),
            h -> fx.searched(h.send(new Harness.ShowView(Harness.View.EDITOR)).settle()));
    var tab = References.newest(rig.state).orElseThrow();
    var shown = References.shown(tab.view());
    System.out.printf(
        Locale.ROOT,
        "references: %,d found, %,d drawn in %d files%n",
        tab.view().found(),
        shown.hits(),
        shown.files());
    rig.warm(20);
    System.out.printf(
        Locale.ROOT,
        "references: tab %s, %d nodes laid out%n",
        rig.state.tab().map(Pad.Tab::name),
        countNodes(rig.measured.root()));
    var scroll = new Stats("references scroll");
    for (int i = 0; i < 240; i++) {
      rig.now += VSYNC;
      rig.feed(new Interaction.Wheel(Point.of(600, 400), 0, (i / 30) % 2 == 0 ? -60 : 60));
      scroll.add(rig.frame());
    }
    scroll.print();
    var fold = new Stats("references fold");
    for (int i = 0; i < 60; i++) {
      rig.now += VSYNC * 6;
      rig.queue.add(new References.FoldAll(tab.id(), i % 2 == 0));
      fold.add(rig.frame());
    }
    fold.print();
    var typing = new Stats("references filter");
    for (int i = 0; i < 60; i++) {
      rig.now += VSYNC * 6;
      rig.queue.add(new References.Filter(tab.id(), i % 2 == 0 ? "handle1" : ""));
      typing.add(rig.frame());
    }
    typing.print();
    var move = new Stats("references move");
    for (int i = 0; i < 60; i++) {
      rig.now += VSYNC * 6;
      rig.queue.add(
          new References.Select(
              tab.id(), shown.groups().get(i % 10).hits().getFirst(), References.How.PEEK));
      move.add(rig.frame());
    }
    move.print();
    var compact = new Stats("references compact");
    for (int i = 0; i < 60; i++) {
      rig.now += VSYNC * 6;
      rig.queue.add(new References.Context(tab.id(), i % 2 == 0 ? 0 : References.CONTEXT));
      compact.add(rig.frame());
    }
    compact.print();
  }

  private static int countNodes(LayoutBox<?> box) {
    int n = 1;
    for (var c : box.children()) {
      n += countNodes(c);
    }
    return n;
  }

  private static void agent(Theme theme, SkiaText skia, int items) throws IOException {
    var root = Files.createTempDirectory("bench-agent");
    var rig = Rig.start(root, theme, skia, h -> {});
    var session = transcript(items, Session.Phase.RUNNING);
    rig.state = rig.state.harness(rig.state.harness().put(session));
    rig.queue.add(new Harness.Event("s1", new AgentEvent.Text("stream", "")));
    rig.warm(40);

    var rest = new Stats("agent " + items + " rest");
    for (int i = 0; i < 120; i++) {
      rig.now += 0.5; // the caret's blink: what draws while nothing happens
      rest.add(rig.frame());
    }
    rest.print();

    var scroll = new Stats("agent " + items + " scroll");
    for (int i = 0; i < 240; i++) {
      float dy = (i / 30) % 2 == 0 ? -40 : 40; // up a while, then down
      rig.now += VSYNC;
      rig.feed(new Interaction.Wheel(Point.of(500, 400), 0, dy));
      scroll.add(rig.frame());
    }
    scroll.print();

    var stream = new Stats("agent " + items + " stream");
    double due = rig.now;
    int deltas = 0;
    for (int i = 0; i < 240; i++) {
      rig.now += VSYNC;
      while (due <= rig.now) { // 80 deltas a second, a few characters each
        rig.queue.add(
            new Harness.Event("s1", new AgentEvent.Text("stream", DELTAS[deltas % DELTAS.length])));
        deltas++;
        due += 1.0 / 80;
      }
      stream.add(rig.frame());
    }
    stream.print();
    System.out.printf(
        Locale.ROOT,
        "  %d deltas: %d frames, each one view and one whole layout of %.0f text" + " measures%n",
        deltas,
        stream.frames(),
        stream.measuresPerLayout());
  }

  /**
   * The Editor view with a file open and the conversation beside it, a reply streaming in: what the
   * editor costs while only the transcript changes.
   */
  private static void beside(Theme theme, SkiaText skia, int items) throws IOException {
    var root = Files.createTempDirectory("bench-beside");
    var file = root.resolve("Step.java");
    Files.writeString(file, java(Integer.getInteger("bench.lines", 3_000)));
    var rig =
        Rig.start(
            root,
            theme,
            skia,
            h -> h.send(new Harness.ShowView(Harness.View.EDITOR)).send(new Pad.Open(file, true)));
    rig.state =
        rig.state.harness(rig.state.harness().put(transcript(items, Session.Phase.RUNNING)));
    if (!rig.state.harness().layout().right()) {
      rig.queue.add(new Harness.ToggleRight());
    }
    rig.queue.add(new Harness.Event("s1", new AgentEvent.Text("stream", "")));
    rig.warm(40);
    var stream = new Stats("beside " + items + " stream");
    double due = rig.now;
    int deltas = 0;
    for (int i = 0; i < 240; i++) {
      rig.now += VSYNC;
      while (due <= rig.now) {
        rig.queue.add(
            new Harness.Event("s1", new AgentEvent.Text("stream", DELTAS[deltas % DELTAS.length])));
        deltas++;
        due += 1.0 / 80;
      }
      stream.add(rig.frame());
    }
    stream.print();
    System.out.printf(
        Locale.ROOT,
        "  %d deltas: %d frames, %.0f text measures a layout, %d nodes in the tree%n",
        deltas,
        stream.frames(),
        stream.measuresPerLayout(),
        countNodes(rig.measured.root()));
  }

  private static void editor(Theme theme, SkiaText skia) throws IOException {
    var root = Files.createTempDirectory("bench-editor");
    var big = new StringBuilder();
    for (int i = 0; big.length() < 2_000_000; i++) {
      big.append(CODE[i % CODE.length].replace("N", String.valueOf(i))).append('\n');
    }
    var file = root.resolve("Big.java");
    Files.writeString(file, big);
    var rig =
        Rig.start(
            root,
            theme,
            skia,
            h -> h.send(new Harness.ShowView(Harness.View.EDITOR)).send(new Pad.Open(file, true)));
    rig.warm(20);
    System.out.printf(
        Locale.ROOT,
        "editor: %,d lines, %,d characters, focus %s%n",
        big.toString().lines().count(),
        big.length(),
        rig.input.focus().map(f -> f.id().toString()).orElse("none"));
    var typing = new Stats("editor typing");
    for (int i = 0; i < 200; i++) {
      rig.now += VSYNC * 6; // ten keys a second
      rig.feed(Interaction.TextInput.of(i % 10 == 9 ? " " : "x"));
      typing.add(rig.frame());
    }
    typing.print();
    var scroll = new Stats("editor scroll");
    for (int i = 0; i < 240; i++) {
      rig.now += VSYNC;
      rig.feed(new Interaction.Wheel(Point.of(600, 400), 0, (i / 30) % 2 == 0 ? 60 : -60));
      scroll.add(rig.frame());
    }
    scroll.print();
  }

  /**
   * The editor's file with a server's answers about it: a parameter hint and two classed names on
   * every line, the answers carried through each typed key.
   */
  private static void decorated(Theme theme, SkiaText skia) throws IOException {
    var root = Files.createTempDirectory("bench-decorated");
    var big = new StringBuilder();
    for (int i = 0; big.length() < 2_000_000; i++) {
      big.append(CODE[i % CODE.length].replace("N", String.valueOf(i))).append('\n');
    }
    var file = root.resolve("Big.java");
    Files.writeString(file, big);
    var port = new DecorTest.Scripted();
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            new ReadyAgent(),
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            port);
    var rig =
        Rig.start(
            root,
            theme,
            skia,
            env,
            h -> {
              h.send(new Harness.ShowView(Harness.View.EDITOR))
                  .send(new Pad.Open(file, true))
                  .settle();
              var d = h.state().doc().orElseThrow();
              var hints = new ArrayList<Lsp.Hint>();
              var tokens = new ArrayList<Lsp.Token>();
              for (int line = 0; line < d.text().lineCount(); line++) {
                hints.add(
                    new Lsp.Hint(new Lsp.Pos(line, 4), "n:", Lsp.HintKind.PARAMETER, false, true));
                tokens.add(new Lsp.Token(line, 4, 3, "variable", List.of()));
                tokens.add(new Lsp.Token(line, 10, 4, "method", List.of()));
              }
              h.send(
                  new Decor.Answered(d.id(), d.text(), Result.ok(new Decor.Answer(hints, tokens))));
            });
    var d = rig.state.doc().orElseThrow();
    int lines = d.text().lineCount();
    rig.warm(20);
    var entry = Decor.state(rig.state).of(d.id()).orElseThrow();
    System.out.printf(
        Locale.ROOT,
        "decorated: %,d lines, %,d hints, %,d marks%n",
        lines,
        entry.hints().size(),
        entry.marks().size());
    var typing = new Stats("decorated typing");
    for (int i = 0; i < 200; i++) {
      rig.now += VSYNC * 6;
      rig.feed(Interaction.TextInput.of(i % 10 == 9 ? " " : "x"));
      typing.add(rig.frame());
    }
    typing.print();
    var scroll = new Stats("decorated scroll");
    for (int i = 0; i < 240; i++) {
      rig.now += VSYNC;
      rig.feed(new Interaction.Wheel(Point.of(600, 400), 0, (i / 30) % 2 == 0 ? 60 : -60));
      scroll.add(rig.frame());
    }
    scroll.print();
  }

  private static void folder(Theme theme, SkiaText skia) throws IOException {
    var root = Files.createTempDirectory("bench-folder");
    var dirs = new ArrayList<Path>();
    for (int d = 0; d < 20; d++) {
      var dir = Files.createDirectory(root.resolve("pkg" + d));
      dirs.add(dir);
      for (int f = 0; f < 150; f++) {
        Files.writeString(dir.resolve("File" + f + ".java"), "");
      }
    }
    for (int f = 0; f < 1000; f++) {
      Files.writeString(root.resolve("top" + f + ".txt"), "");
    }
    var rig =
        Rig.start(
            root,
            theme,
            skia,
            h -> {
              h.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
              for (var dir : dirs) {
                h.send(new Pad.Toggle(dir)).settle();
              }
            });
    rig.warm(20);
    var open = new Stats("folder 4000 files: toggle panel");
    for (int i = 0; i < 60; i++) {
      rig.now += VSYNC;
      rig.queue.add(new Pad.ToggleSidebar());
      open.add(rig.frame());
    }
    open.print();
    var scroll = new Stats("folder 4000 files: scroll");
    for (int i = 0; i < 240; i++) {
      rig.now += VSYNC;
      rig.feed(new Interaction.Wheel(Point.of(100, 400), 0, (i / 30) % 2 == 0 ? 60 : -60));
      scroll.add(rig.frame());
    }
    scroll.print();
  }

  /**
   * Dragging a splitter: the pointer goes down on it and moves 2 px at a time, 120 moves. Each move
   * is one frame of one message; the stats say what a move costs, and the counts say whether it
   * costs one view and no command.
   */
  private static void resize(Theme theme, SkiaText skia) throws IOException {
    var root = Files.createTempDirectory("bench-resize");
    var big = new StringBuilder();
    for (int i = 0; big.length() < 2_000_000; i++) {
      big.append(CODE[i % CODE.length].replace("N", String.valueOf(i))).append('\n');
    }
    var file = root.resolve("Big.java");
    Files.writeString(file, big);
    for (int f = 0; f < 300; f++) {
      Files.writeString(root.resolve("File" + f + ".java"), "");
    }
    var editor =
        Rig.start(
            root,
            theme,
            skia,
            h ->
                h.send(new Harness.ShowView(Harness.View.EDITOR))
                    .send(new Pad.Open(file, true))
                    .send(new Harness.ToggleRight()));
    editor.warm(20);
    drag(editor, "editor, 2 MB file: sidebar", Pad.ResizeSidebar.class);
    drag(editor, "editor, 2 MB file: right panel", Harness.ResizeRight.class);
    var agent = Rig.start(root, theme, skia, h -> {});
    agent.state =
        agent.state.harness(agent.state.harness().put(transcript(100, Session.Phase.IDLE)));
    agent.queue.add(new Harness.ToggleRight());
    agent.warm(20);
    drag(agent, "agent, 100 items: sidebar", Pad.ResizeSidebar.class);
    drag(agent, "agent, 100 items: right panel", Harness.ResizeRight.class);
  }

  private static void drag(Rig rig, String name, Class<?> splitter) {
    var grip =
        splitter(rig.measured.root(), splitter)
            .orElseThrow(() -> new IllegalStateException("no " + name));
    var at = Point.of(grip.bounds().x() + grip.bounds().width() / 2, 300);
    rig.feed(new Interaction.PointerInput(new Pointer.Move(at)));
    rig.feed(new Interaction.PointerInput(new Pointer.Down(at)));
    rig.frame();
    var stats = new Stats(name);
    int views = rig.views;
    int commands = rig.commands;
    int moves = 120;
    for (int i = 1; i <= moves; i++) {
      rig.now += VSYNC;
      float dx = (i < 60 ? i : 120 - i) * (splitter == Pad.ResizeSidebar.class ? 2 : -2);
      rig.feed(new Interaction.PointerInput(new Pointer.Move(Point.of(at.x() + dx, at.y()))));
      stats.add(rig.frame());
    }
    stats.print();
    System.out.printf(
        Locale.ROOT,
        "  per move: %.2f views, %.2f commands, %.0f text measures%n",
        (rig.views - views) / (double) moves,
        (rig.commands - commands) / (double) moves,
        stats.measuresPerLayout());
    rig.feed(new Interaction.PointerInput(new Pointer.Up(at)));
    rig.frame();
  }

  private static Optional<LayoutBox<Pad.Msg>> splitter(LayoutBox<Pad.Msg> box, Class<?> msg) {
    for (var h :
        box.content() instanceof Node.Box<Pad.Msg> b ? b.handlers() : List.<Handler<Pad.Msg>>of()) {
      if (h instanceof Handler.OnDrag<Pad.Msg> d
          && msg.isInstance(d.toMessage().apply(new Drag(Drag.Phase.MOVE, 0, 0, 0, 0)))) {
        return Optional.of(box);
      }
    }
    for (var c : box.children()) {
      var found = splitter(c, msg);
      if (found.isPresent()) {
        return found;
      }
    }
    return Optional.empty();
  }

  /** What the host would draw in ten idle seconds, with the composer focused and without focus. */
  private static void idle(Theme theme, SkiaText skia) throws IOException {
    var root = Files.createTempDirectory("bench-idle");
    var rig = Rig.start(root, theme, skia, h -> {});
    rig.state = rig.state.harness(rig.state.harness().put(transcript(100, Session.Phase.IDLE)));
    rig.queue.add(new Harness.ChooseMode(Session.Mode.ASK));
    rig.warm(5);
    System.out.printf(
        Locale.ROOT,
        "idle, focus %s: %d frames in the first 10 s, %d in the next 10 s%n",
        rig.input.focus().map(f -> f.id().toString()).orElse("none"),
        rig.idleFrames(10),
        rig.idleFrames(10));
    var blink = new Stats("idle: a caret blink's frame");
    for (int i = 0; i < 60; i++) {
      rig.now += 0.5;
      blink.add(rig.frame());
    }
    blink.print();
    rig.feed(new Interaction.PointerInput(new Pointer.Down(Point.of(600, 300))));
    rig.feed(new Interaction.PointerInput(new Pointer.Up(Point.of(600, 300))));
    rig.frame();
    System.out.printf(
        Locale.ROOT,
        "idle, focus %s: %d frames in 10 s%n",
        rig.input.focus().map(f -> f.id().toString()).orElse("none"),
        rig.idleFrames(10));
  }

  /** A file of {@code lines} lines of Java. */
  static String java(int lines) {
    var out = new StringBuilder();
    for (int i = 0; i < lines; i++) {
      out.append(CODE[i % CODE.length].replace("N", String.valueOf(i))).append('\n');
    }
    return out.toString();
  }

  /** One frame that opens {@code file}: its contents read beforehand, as the command would. */
  private static Sample open(Rig rig, Path file) throws IOException {
    rig.queue.add(new Pad.Opened(file, Result.ok(Disk.read(file)), true));
    rig.now += VSYNC;
    return rig.frame();
  }

  private static void typeAndScroll(Rig rig, String name, int keys, float wheel) {
    var typing = new Stats(name + ": typing");
    for (int i = 0; i < keys; i++) {
      rig.now += VSYNC * 6;
      rig.feed(Interaction.TextInput.of(i % 10 == 9 ? " " : "x"));
      typing.add(rig.frame());
    }
    typing.print();
    var scroll = new Stats(name + ": scroll");
    for (int i = 0; i < 240; i++) {
      rig.now += VSYNC;
      rig.feed(
          new Interaction.Wheel(
              Point.of(600, 400), (i / 30) % 2 == 0 ? wheel : 0, (i / 30) % 2 == 0 ? 60 : -60));
      scroll.add(rig.frame());
    }
    scroll.print();
  }

  /**
   * A Java file of {@code bench.lines} lines (30,000), with long lines wrapped or not: opening it,
   * typing at {@code bench.at} of its lines (0, the top), scrolling.
   */
  private static void big(Theme theme, SkiaText skia, boolean wrap) throws IOException {
    var root = Files.createTempDirectory("bench-big");
    int lines = Integer.getInteger("bench.lines", 30_000);
    var file = Files.writeString(root.resolve("Big.java"), java(lines));
    var rig =
        Rig.start(
            root,
            theme,
            skia,
            h -> {
              h.send(new Harness.ShowView(Harness.View.EDITOR));
              if (wrap != h.state().prefs().wrap()) {
                h.send(new Settings.ToggleWrap());
              }
            });
    rig.warm(5);
    var name = "java " + lines / 1000 + "k lines" + (wrap ? " wrapped" : "");
    var open = new Stats(name + ": open");
    open.add(open(rig, file));
    open.print();
    double at = Double.parseDouble(System.getProperty("bench.at", "0"));
    if (at > 0) {
      var line = new Lsp.Pos((int) (lines * at), 0);
      rig.queue.add(new Code.GoTo(file, new Lsp.Span(line, line)));
      name += " at " + (int) (at * 100) + "%";
    }
    rig.warm(5);
    typeAndScroll(rig, name, 200, 0);
  }

  /**
   * A file of one line of 300,000 characters (minified JavaScript), with long lines wrapped or not.
   */
  private static void minified(Theme theme, SkiaText skia, boolean wrap) throws IOException {
    var root = Files.createTempDirectory("bench-min");
    var line = new StringBuilder();
    for (int i = 0; line.length() < 300_000; i++) {
      line.append("function f")
          .append(i)
          .append("(a,b){return a.map(x=>x*")
          .append(i)
          .append(")+b.length};");
    }
    var file = Files.writeString(root.resolve("app.min.js"), line.append('\n'));
    var rig =
        Rig.start(
            root,
            theme,
            skia,
            h -> {
              h.send(new Harness.ShowView(Harness.View.EDITOR));
              if (wrap != h.state().prefs().wrap()) {
                h.send(new Settings.ToggleWrap());
              }
            });
    rig.warm(5);
    var name = "minified 300k" + (wrap ? " wrapped" : "");
    var open = new Stats(name + ": open");
    open.add(open(rig, file));
    open.print();
    rig.warm(5);
    typeAndScroll(rig, name, 60, 120);
  }

  /**
   * 300 items: replies, tool cards with 20,000-line outputs (some open, one shown whole), a file
   * written of 20,000 lines, sub-agents with their own conversations, and a reply streaming at the
   * end.
   */
  static Session heavy(int n) {
    var big = lines("out ", 20_000);
    var base = transcript(n, Session.Phase.RUNNING);
    var items = new ArrayList<Session.Item>();
    int i = 0;
    for (var item : base.items()) {
      if (item instanceof Session.Tool tool && tool.name().equals("execute")) {
        var state = i % 3 == 0 ? Session.ToolState.FAILED : Session.ToolState.DONE;
        items.add(
            new Session.Tool(tool.call(), tool.name(), tool.input(), tool.path(), state, big));
      } else if (item instanceof Session.Tool tool
          && tool.name().equals("read_file")
          && i % 4 == 0) {
        items.add(
            new Session.Tool(
                tool.call(),
                "write_file",
                "{\"path\":\"src/Gen"
                    + i
                    + ".java\","
                    + "\"content\":"
                    + json(lines("gen ", 20_000))
                    + "}",
                "src/Gen" + i + ".java",
                Session.ToolState.DONE,
                "Wrote it"));
      } else if (item instanceof Session.Thought && i % 5 == 0) {
        var inner = transcript(40, Session.Phase.IDLE);
        items.add(
            new Session.SubAgent(
                "agent" + i,
                "explorer" + i,
                "explore",
                "Find the callers of step " + i,
                "bench",
                i % 2 == 0 ? Session.AgentState.RUNNING : Session.AgentState.DONE,
                12,
                inner));
      } else {
        items.add(item);
      }
      i++;
    }
    return new Session(
        "s1",
        "Bench",
        items,
        Session.Phase.RUNNING,
        "",
        Map.of(),
        Session.Mode.ASK,
        Session.Usage.NONE);
  }

  private static void heavyTranscript(Theme theme, SkiaText skia) throws IOException {
    var root = Files.createTempDirectory("bench-heavy");
    var rig = Rig.start(root, theme, skia, h -> {});
    var session = heavy(300);
    var put = new Stats("heavy 300: first frame");
    long t = System.nanoTime();
    rig.state = rig.state.harness(rig.state.harness().put(session));
    rig.queue.add(new Harness.Event("s1", new AgentEvent.Text("stream", "")));
    rig.now += VSYNC;
    put.add(rig.frame());
    put.print();
    System.out.printf(Locale.ROOT, "  first frame %.1f ms%n", (System.nanoTime() - t) / 1e6);
    rig.warm(20);
    rig.queue.add(new Harness.Unclip(Chat.card("s1", "x0")));
    rig.warm(5);
    var rest = new Stats("heavy 300: rest");
    for (int k = 0; k < 60; k++) {
      rig.now += 0.5;
      rest.add(rig.frame());
    }
    rest.print();
    var scroll = new Stats("heavy 300: scroll");
    for (int k = 0; k < 240; k++) {
      rig.now += VSYNC;
      rig.feed(new Interaction.Wheel(Point.of(500, 400), 0, (k / 30) % 2 == 0 ? -400 : 400));
      scroll.add(rig.frame());
    }
    scroll.print();
    var stream = new Stats("heavy 300: stream");
    double due = rig.now;
    int deltas = 0;
    for (int k = 0; k < 240; k++) {
      rig.now += VSYNC;
      while (due <= rig.now) {
        rig.queue.add(
            new Harness.Event("s1", new AgentEvent.Text("stream", DELTAS[deltas % DELTAS.length])));
        deltas++;
        due += 1.0 / 80;
      }
      stream.add(rig.frame());
    }
    stream.print();
    var dialog = new Stats("heavy 300: sub-agent dialog");
    rig.queue.add(new Harness.OpenAgent("s1", "agent0"));
    rig.now += VSYNC;
    dialog.add(rig.frame());
    for (int k = 0; k < 30; k++) {
      rig.now += VSYNC;
      rig.feed(new Interaction.Wheel(Point.of(600, 400), 0, -200));
      dialog.add(rig.frame());
    }
    dialog.print();
  }

  /** The review dialog over a session that changed 80 files of 400 lines each. */
  private static void review(Theme theme, SkiaText skia) throws IOException {
    var root = Files.createTempDirectory("bench-review");
    var changes = new LinkedHashMap<String, FileChange>();
    for (int f = 0; f < 80; f++) {
      var before = java(400);
      var after =
          before
              .replace("fallback;", "fallback; // checked")
              .replace("static int value1", "int v1");
      var path = "src/pkg" + f / 10 + "/File" + f + ".java";
      changes.put(path, new FileChange(path, before, after, before));
    }
    var rig = Rig.start(root, theme, skia, h -> {});
    var s = transcript(40, Session.Phase.IDLE);
    s =
        new Session(
            s.id(), s.title(), s.items(), s.phase(), s.reply(), changes, s.mode(), s.usage());
    rig.state = rig.state.harness(rig.state.harness().put(s));
    rig.warm(10);
    var open = new Stats("review 80 files: open");
    rig.queue.add(new Review.Show());
    rig.now += VSYNC;
    open.add(rig.frame());
    open.print();
    rig.warm(5);
    var scroll = new Stats("review 80 files: scroll");
    for (int i = 0; i < 240; i++) {
      rig.now += VSYNC;
      rig.feed(new Interaction.Wheel(Point.of(600, 400), 0, (i / 30) % 2 == 0 ? -300 : 300));
      scroll.add(rig.frame());
    }
    scroll.print();
  }

  /** Sixty files open in tabs: switching between them, typing in one. */
  private static void tabs(Theme theme, SkiaText skia) throws IOException {
    var root = Files.createTempDirectory("bench-tabs");
    var files = new ArrayList<Path>();
    for (int f = 0; f < 60; f++) {
      files.add(Files.writeString(root.resolve("File" + f + ".java"), java(2000)));
    }
    var rig =
        Rig.start(
            root,
            theme,
            skia,
            h -> {
              h.send(new Harness.ShowView(Harness.View.EDITOR));
              for (var file : files) {
                h.send(new Pad.Open(file, true)).settle();
              }
            });
    rig.warm(5);
    System.out.printf(Locale.ROOT, "tabs: %d open%n", rig.state.docs().size());
    var show = new Stats("tabs 60: switch");
    for (int i = 0; i < 120; i++) {
      rig.now += VSYNC * 6;
      rig.queue.add(new Pad.Show(i * 7 % rig.state.docs().size()));
      show.add(rig.frame());
    }
    show.print();
    typeAndScroll(rig, "tabs 60", 100, 0);
  }

  // ---- the transcript -------------------------------------------------------------------------

  private static final String[] DELTAS = {
    "The ",
    "cha",
    "nge ",
    "keeps ",
    "the ",
    "old ",
    "beha",
    "viour; ",
    "`Foo",
    ".bar` ",
    "now ",
    "ret",
    "urns ",
    "a ",
    "value.\n",
    "\n- ",
    "one ",
    "item\n",
    "- two\n\n"
  };

  private static final String[] CODE = {
    "    /** Returns the Nth value, or the default when there is none. */",
    "    static int valueN(List<Integer> values, int fallback) {",
    "        return values.size() > N ? values.get(N) : fallback; // N",
    "    }",
    "",
  };

  private static String reply(int i) {
    return "I looked at `Session.apply` and the view. Here is what happens on turn "
        + i
        + ":\n\n"
        + "The transcript is rebuilt on every message, and each reply is split into paragraphs and"
        + " code blocks again. That is fine for short conversations, but it grows with the number"
        + " of items.\n\n"
        + "- the update copies the list of items\n"
        + "- the view walks every item\n"
        + "- layout measures every text\n"
        + "  - nested detail "
        + i
        + "\n1. first numbered\n2. second numbered\n\n"
        + "```java\nstatic int answer"
        + i
        + "() {\n    var list = new ArrayList<Integer>();\n"
        + "    for (int i = 0; i < 10; i++) {\n        list.add(i * "
        + i
        + ");\n    }\n"
        + "    return list.stream().mapToInt(Integer::intValue).sum();\n}\n```\n\n"
        + "After that change the numbers should look better; I'll run the tests next.";
  }

  static String lines(String prefix, int n) {
    var out = new StringBuilder();
    for (int i = 0; i < n; i++) {
      out.append(prefix).append(i).append(": ").append("x".repeat(i % 40)).append('\n');
    }
    return out.toString();
  }

  /**
   * {@code n} items of mixed kinds, oldest first, and when running a reply still streaming at the
   * end.
   */
  static Session transcript(int n, Session.Phase phase) {
    var items = new ArrayList<Session.Item>();
    for (int turn = 0; items.size() < n; turn++) {
      items.add(
          new Session.User(
              "Please change step "
                  + turn
                  + " so that it handles empty lists, and add a"
                  + " test for it."));
      items.add(
          new Session.Thought(
              "t" + turn,
              "The user wants empty lists handled. I should read the file"
                  + " first, then edit it, then run the tests."));
      items.add(new Session.Reply("a" + turn, reply(turn)));
      items.add(
          new Session.Tool(
              "r" + turn,
              "read_file",
              "{\"path\":\"src/Step" + turn + ".java\"}",
              "src/Step" + turn + ".java",
              Session.ToolState.DONE,
              lines("line ", 60)));
      items.add(
          new Session.Tool(
              "e" + turn,
              "edit_file",
              "{\"path\":\"src/Step"
                  + turn
                  + ".java\","
                  + "\"old_string\":"
                  + json(lines("old ", 20))
                  + ",\"new_string\":"
                  + json(lines("new ", 24))
                  + "}",
              "src/Step" + turn + ".java",
              Session.ToolState.DONE,
              "Edited src/Step" + turn + ".java"));
      items.add(
          new Session.Tool(
              "x" + turn,
              "execute",
              "{\"command\":\"mvn -q test -pl step" + turn + "\"}",
              "",
              Session.ToolState.DONE,
              lines("[INFO] test ", 40)));
      items.add(new Session.Reply("b" + turn, reply(turn + 1000)));
    }
    while (items.size() > n) {
      items.removeLast();
    }
    if (phase == Session.Phase.RUNNING) {
      items.add(new Session.Reply("stream", "Streaming starts here. "));
    }
    return new Session(
        "s1", "Bench", items, phase, "", Map.of(), Session.Mode.ASK, Session.Usage.NONE);
  }

  private static String json(String s) {
    return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
  }

  // ---- the rig --------------------------------------------------------------------------------

  /** One stage's times of one frame, in nanoseconds, with what it did. */
  record Sample(
      long input,
      long update,
      long view,
      long layout,
      long interaction,
      long paint,
      int messages,
      int measures,
      SkiaText.Work work,
      long allocated) {
    long total() {
      return input + update + view + layout + interaction + paint;
    }
  }

  /** A window's frames, drawn as {@code Host} draws them. */
  static final class Rig {
    final Program<Pad.Model, Pad.Msg> program;
    final SkiaText skia;
    final Counting text;
    final Surface surface;
    final PictureRecorder recorder = new PictureRecorder();
    final RenderOptions options;
    final ArrayDeque<Pad.Msg> queue = new ArrayDeque<>();
    Pad.Model state;
    Measured<Pad.Msg> measured;
    Node<Pad.Msg> tree;
    Binds.Table binds = Binds.Table.EMPTY;
    Windows windows = Windows.NONE;

    /** How often the tree was laid out again because the windows moved past what it placed. */
    int windowings;

    Interaction.State<Pad.Msg> input;
    double now;
    long pendingInput;
    int commands;
    int views;
    boolean changed;

    /** Whether frames are painted; a soak that draws thousands of frames paints some of them. */
    boolean paint = true;

    private Rig(
        Program<Pad.Model, Pad.Msg> program,
        SkiaText skia,
        Theme theme,
        Headless<Pad.Model, Pad.Msg> set) {
      this.program = program;
      this.skia = skia;
      this.text = new Counting(skia);
      this.surface =
          Surface.makeRaster(
              ImageInfo.makeN32Premul(
                  (int) (VIEWPORT.width() * SCALE), (int) (VIEWPORT.height() * SCALE)));
      this.options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), SCALE);
      this.state = set.state();
      this.input = set.interaction();
      this.now = set.clock();
      this.tree = render();
      this.measured = Layout.measure(tree, VIEWPORT, text);
    }

    static Rig start(
        Path root, Theme theme, SkiaText skia, Consumer<Headless<Pad.Model, Pad.Msg>> setUp) {
      return start(
          root,
          theme,
          skia,
          new Pad.Env(() -> {}, Optional::empty, p -> {}, new ReadyAgent()),
          setUp);
    }

    static Rig start(
        Path root,
        Theme theme,
        SkiaText skia,
        Pad.Env env,
        Consumer<Headless<Pad.Model, Pad.Msg>> setUp) {
      var program = Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.MAC);
      var h = Headless.start(program, VIEWPORT, skia, Platform.MAC).settle();
      setUp.accept(h);
      h.settle().advance(Duration.ofSeconds(1));
      return new Rig(program, skia, theme, h);
    }

    void warm(int frames) {
      for (int i = 0; i < frames; i++) {
        now += VSYNC;
        if (queue.isEmpty()) {
          queue.add(new Harness.ChooseMode(state.harness().session().mode()));
        }
        frame();
      }
    }

    /** As {@code Host.feed}: a Tick first, then the event; messages queue for the next frame. */
    void feed(Interaction.Event event) {
      long t = System.nanoTime();
      if (!(event instanceof Interaction.Tick)) {
        input =
            Interaction.step(input, new Interaction.Tick(now), measured, text, Platform.MAC)
                .state();
      }
      var step = Interaction.step(input, event, measured, text, Platform.MAC);
      changed |= !step.state().equals(input); // as the host asks, to know whether to draw
      input = step.state();
      for (var effect : step.effects()) {
        if (effect instanceof Interaction.Send<Pad.Msg>(var message)) {
          queue.add(message);
        }
      }
      pendingInput += System.nanoTime() - t;
      windows = Interaction.windows(input);
      if (!measured.covers(windows)) {
        windowings++;
        measured = Layout.measure(tree, VIEWPORT, text, measured, windows);
        feed(new Interaction.Refresh());
      }
    }

    /** The view of the current state with its binds replaced, as {@code Loop} draws it. */
    Node<Pad.Msg> render() {
      var resolved = Binds.resolve(program.render(state), binds);
      binds = resolved.table();
      return resolved.tree();
    }

    /** As {@code Host.paint}. */
    Sample frame() {
      long a0 = THREADS.getCurrentThreadAllocatedBytes();
      long t0 = System.nanoTime();
      int messages = queue.size();
      for (int i = 0; i < messages; i++) {
        var message = queue.poll();
        while (i + 1 < messages) {
          var joined = program.joined(message, queue.peek());
          if (joined.isEmpty()) {
            break;
          }
          queue.poll();
          i++;
          message = joined.get();
        }
        var next = program.step(state, message);
        state = next.state();
        commands += next.cmd().leaves().size();
      }
      long t1 = System.nanoTime();
      long t2 = t1;
      long t3 = t1;
      int before = text.calls;
      var work = skia.work();
      if (messages > 0) {
        var node = render();
        tree = node;
        views++;
        t2 = System.nanoTime();
        measured = Layout.measure(node, VIEWPORT, text, measured, windows);
        t3 = System.nanoTime();
      }
      int measures = text.calls - before;
      long fed = pendingInput;
      pendingInput = 0;
      if (messages > 0) {
        feed(new Interaction.Refresh());
      }
      feed(new Interaction.Tick(now));
      var overlay = Interaction.overlay(input, measured, text, Platform.MAC);
      long t4 = System.nanoTime();
      long refresh = pendingInput;
      pendingInput = 0;
      if (paint && RECORD) {
        var canvas =
            recorder.beginRecording(
                Rect.makeWH(VIEWPORT.width() * SCALE, VIEWPORT.height() * SCALE));
        canvas.clear(options.background().argb());
        int save = canvas.save();
        canvas.scale(SCALE, SCALE);
        Painter.paint(overlay, canvas, skia, options);
        canvas.restoreToCount(save);
        recorder.finishRecordingAsPicture().close();
      } else if (paint) {
        Canvas canvas = surface.getCanvas();
        canvas.clear(options.background().argb());
        int save = canvas.save();
        canvas.scale(SCALE, SCALE);
        Painter.paint(overlay, canvas, skia, options);
        canvas.restoreToCount(save);
      }
      long t5 = System.nanoTime();
      Interaction.nextFrameAt(input, measured, Platform.MAC);
      long t6 = System.nanoTime();
      return new Sample(
          fed,
          t1 - t0,
          t2 - t1,
          t3 - t2,
          (t4 - t3) + (t6 - t5),
          t5 - t4,
          messages,
          measures,
          skia.work().since(work),
          THREADS.getCurrentThreadAllocatedBytes() - a0);
    }

    /**
     * The frames a host would draw in {@code seconds} with no input, following {@code nextFrameAt}.
     */
    int idleFrames(double seconds) {
      double end = now + seconds;
      int frames = 0;
      while (true) {
        var next = Interaction.nextFrameAt(input, measured, Platform.MAC);
        if (next.isEmpty() || next.getAsDouble() > end) {
          return frames;
        }
        now = Math.max(next.getAsDouble(), now + VSYNC); // at most one frame a vsync
        frame();
        frames++;
      }
    }
  }

  /** Counts the text measures layout asks for. */
  static final class Counting implements TextMeasurer {
    private final TextMeasurer inner;
    int calls;

    Counting(TextMeasurer inner) {
      this.inner = inner;
    }

    @Override
    public Size measure(String text, TextSpec spec, float maxWidth) {
      calls++;
      return inner.measure(text, spec, maxWidth);
    }

    @Override
    public float minWidth(String text, TextSpec spec) {
      calls++;
      return inner.minWidth(text, spec);
    }

    @Override
    public float caretX(String text, TextSpec spec, int index) {
      return inner.caretX(text, spec, index);
    }

    @Override
    public int indexAt(String text, TextSpec spec, float x) {
      return inner.indexAt(text, spec, x);
    }
  }

  /** Medians and 95th percentiles of a run of frames. */
  static final class Stats {
    private final String name;
    private final List<Sample> samples = new ArrayList<>();

    Stats(String name) {
      this.name = name;
    }

    void add(Sample s) {
      samples.add(s);
    }

    int frames() {
      return (int) samples.stream().filter(s -> s.messages() > 0).count();
    }

    double measuresPerLayout() {
      return samples.stream()
          .filter(s -> s.messages() > 0)
          .mapToInt(Sample::measures)
          .average()
          .orElse(0);
    }

    void print() {
      System.out.printf(
          Locale.ROOT,
          "%-34s total %s max %.2f | input %s update %s view %s layout %s"
              + " interaction %s paint %s | alloc %.2f MB | shaped per frame: paragraphs %s inks %s shapes %s%n",
          name,
          q(Sample::total),
          samples.stream().mapToLong(Sample::total).max().orElse(0) / 1e6,
          q(Sample::input),
          q(Sample::update),
          q(Sample::view),
          q(Sample::layout),
          q(Sample::interaction),
          q(Sample::paint),
          median(Sample::allocated) / 1e6,
          n(s -> s.work().paragraphs()),
          n(s -> s.work().inks()),
          n(s -> s.work().shapes()));
    }

    private String q(ToLongFunction<Sample> f) {
      long[] v = samples.stream().mapToLong(f).sorted().toArray();
      return String.format(
          Locale.ROOT,
          "%.2f/%.2f",
          v[v.length / 2] / 1e6,
          v[Math.min(v.length - 1, (int) Math.ceil(v.length * 0.95) - 1)] / 1e6);
    }

    private long median(ToLongFunction<Sample> f) {
      long[] v = samples.stream().mapToLong(f).sorted().toArray();
      return v[v.length / 2];
    }

    /** Median and largest of a count. */
    private String n(ToLongFunction<Sample> f) {
      long[] v = samples.stream().mapToLong(f).sorted().toArray();
      return v[v.length / 2] + "/" + v[v.length - 1];
    }
  }

  /** An agent that is set up and does nothing: the transcript comes from the bench. */
  static final class ReadyAgent implements AgentPort {
    @Override
    public List<Catalog.Entry> models(AgentSettings s) {
      return List.of();
    }

    @Override
    public void run(
        Path root, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {}

    @Override
    public void answer(
        Path root,
        String session,
        Map<String, Boolean> allowed,
        Session.Mode mode,
        Consumer<AgentEvent> emit) {}

    @Override
    public void stop(String session) {}

    @Override
    public boolean ready() {
      return true;
    }

    @Override
    public String model() {
      return "bench";
    }

    @Override
    public String saveKey(String key) {
      return "bench";
    }
  }

  private static String cpu() {
    try {
      var p = new ProcessBuilder("sysctl", "-n", "machdep.cpu.brand_string").start();
      return new String(p.getInputStream().readAllBytes()).strip();
    } catch (IOException e) {
      return System.getProperty("os.arch");
    }
  }
}
