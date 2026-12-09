package lotus.pad;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import lotus.a2ui.Json;
import lotus.a2ui.Signal;
import lotus.agent.AgentEvent;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.agent.SessionCodec;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.core.Interaction;
import lotus.core.Layout;
import lotus.core.LayoutBox;
import lotus.core.Point;
import lotus.core.Pointer;
import lotus.core.Scrolling;
import lotus.git.Git;
import lotus.kit.Theme;
import lotus.render.SkiaText;

/**
 * What a long agent session costs, against its length: the time and the bytes allocated per frame,
 * per input event and per message, {@code Session.apply} per streamed delta, and what one save
 * encodes. Not a test: {@code mvn verify} never runs it. Modes {@code frames} ({@code
 * -Dbench.items=100,500,2000}), {@code apply}, {@code codec}, {@code grow} ({@code
 * -Dbench.grow=3000}), {@code clicks} (the press of a double and of a triple click that selects
 * rendered text), {@code review} (a session's review of {@code -Dbench.files=127} changed files of
 * 40 lines: opening it, a frame after a message, the wheel through it) and {@code panels} (the
 * wheel over the folder panel with {@code -Dbench.rows=2000} files, over the editor and over the
 * conversation beside it: a trackpad's exact amounts and a mouse wheel's notches, the cost of each
 * step and how far the content jumps between two frames), {@code blame} (a file of {@code
 * -Dbench.lines=3000} lines open with its blame known: what a view costs, one ask whether the
 * caret's line has a commit, and one tooltip that asks).
 *
 * <pre>
 * java --enable-native-access=ALL-UNNAMED -cp "lotus-pad/target/test-classes:lotus-pad/target/classes:$(cat lotus-pad/target/cp.txt)" lotus.pad.LongBench frames apply codec
 * </pre>
 */
final class LongBench {
  static final com.sun.management.ThreadMXBean TMX =
      (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

  static long alloc() {
    return TMX.getThreadAllocatedBytes(Thread.currentThread().threadId());
  }

  static final class Acc {
    final String name;
    final List<Long> ns = new ArrayList<>();
    long bytes;
    int n;

    Acc(String name) {
      this.name = name;
    }

    void add(long t, long b) {
      ns.add(t);
      bytes += b;
      n++;
    }

    double max() {
      return ns.stream().mapToLong(Long::longValue).max().orElse(0) / 1e6;
    }

    String toString2() {
      if (ns.isEmpty()) return name + " -";
      var s = new ArrayList<>(ns);
      Collections.sort(s);
      return String.format(
          Locale.ROOT,
          "%s %.2f/%.2f ms %,d KB",
          name,
          s.get(s.size() / 2) / 1e6,
          s.get(Math.min(s.size() - 1, (int) (s.size() * 0.95))) / 1e6,
          bytes / Math.max(1, n) / 1024);
    }
  }

  interface Body {
    void run();
  }

  static void time(Acc a, Body b) {
    long b0 = alloc(), t0 = System.nanoTime();
    b.run();
    a.add(System.nanoTime() - t0, alloc() - b0);
  }

  public static void main(String[] args) throws Exception {
    var which = List.of(args);
    var theme = Theme.light();
    if (which.contains("frames")) {
      try (var skia = SkiaText.of(theme.fonts().sans())) {
        for (var n : System.getProperty("bench.items", "100,500,2000").split(","))
          frames(theme, skia, Integer.parseInt(n));
      }
    }
    if (which.contains("clicks")) {
      try (var skia = SkiaText.of(theme.fonts().sans())) {
        for (var n : System.getProperty("bench.items", "100,500,2000").split(","))
          clicks(theme, skia, Integer.parseInt(n));
      }
    }
    if (which.contains("review")) {
      try (var skia = SkiaText.of(theme.fonts().sans())) {
        for (var n : System.getProperty("bench.files", "127").split(","))
          review(theme, skia, Integer.parseInt(n));
      }
    }
    if (which.contains("panels")) {
      try (var skia = SkiaText.of(theme.fonts().sans())) {
        panels(theme, skia, Integer.getInteger("bench.rows", 2000));
      }
    }
    if (which.contains("blame")) {
      try (var skia = SkiaText.of(theme.fonts().sans())) {
        for (var n : System.getProperty("bench.lines", "3000").split(","))
          blame(theme, skia, Integer.parseInt(n));
      }
    }
    if (which.contains("lsp")) {
      for (var n : System.getProperty("bench.lsp.lines", "5000").split(","))
        lsp(Integer.parseInt(n));
    }
    if (which.contains("minimap")) {
      try (var skia = SkiaText.of(theme.fonts().sans())) {
        for (var n : System.getProperty("bench.minimap.lines", "5000").split(","))
          minimap(theme, skia, Integer.parseInt(n));
      }
    }
    if (which.contains("apply")) apply();
    if (which.contains("answers")) answers();
    if (which.contains("codec")) codec();
    if (which.contains("grow")) {
      try (var skia = SkiaText.of(theme.fonts().sans())) {
        grow(theme, skia);
      }
    }
  }

  static void frames(Theme theme, SkiaText skia, int items) throws Exception {
    var root = Files.createTempDirectory("lb");
    var rig = FrameBench.Rig.start(root, theme, skia, h -> {});
    rig.paint = false;
    rig.state =
        rig.state.harness(
            rig.state.harness().put(FrameBench.transcript(items, Session.Phase.RUNNING)));
    rig.queue.add(new Harness.Event("s1", new AgentEvent.Text("stream", "")));
    rig.warm(30);
    int nodes = count(rig.measured.root());
    Acc tick = new Acc("tick"),
        overlay = new Acc("overlay"),
        next = new Acc("nextFrameAt"),
        move = new Acc("mouseMove(tick+move)"),
        wheel = new Acc("wheel(tick+wheel)"),
        update = new Acc("update"),
        view = new Acc("view"),
        layout = new Acc("layout"),
        refresh = new Acc("refresh(tick+refresh)");
    // rest frames: nothing happens (what a spinner or blink frame costs before paint)
    for (int i = 0; i < 60; i++) {
      rig.now += 1.0 / 60;
      time(
          tick,
          () ->
              rig.input =
                  Interaction.step(
                          rig.input,
                          new Interaction.Tick(rig.now),
                          rig.measured,
                          rig.text,
                          Platform.MAC)
                      .state());
      time(overlay, () -> Interaction.overlay(rig.input, rig.measured, rig.text, Platform.MAC));
      time(next, () -> Interaction.nextFrameAt(rig.input, rig.measured, Platform.MAC));
    }
    for (int i = 0; i < 60; i++) {
      rig.now += 1.0 / 60;
      int x = 300 + i * 5;
      time(
          move,
          () ->
              rig.feed(
                  new Interaction.PointerInput(new lotus.core.Pointer.Move(Point.of(x, 400)))));
    }
    for (int i = 0; i < 60; i++) {
      rig.now += 1.0 / 60;
      float dy = (i / 15) % 2 == 0 ? -40 : 40;
      time(wheel, () -> rig.feed(new Interaction.Wheel(Point.of(500, 400), 0, dy)));
      Interaction.overlay(rig.input, rig.measured, rig.text, Platform.MAC);
    }
    rig.queue.clear();
    for (int i = 0; i < 60; i++) {
      rig.now += 1.0 / 60;
      var msg = new Harness.Event("s1", new AgentEvent.Text("stream", "word "));
      time(update, () -> rig.state = rig.program.step(rig.state, msg).state());
      var node = new Object[1];
      time(view, () -> node[0] = rig.render());
      @SuppressWarnings("unchecked")
      var tree = (lotus.api.Node<Pad.Msg>) node[0];
      rig.tree = tree;
      time(
          layout,
          () ->
              rig.measured =
                  Layout.measure(
                      tree, lotus.core.Size.of(1200, 800), rig.text, rig.measured, rig.windows));
      time(refresh, () -> rig.feed(new Interaction.Refresh()));
      Interaction.overlay(rig.input, rig.measured, rig.text, Platform.MAC);
    }
    // the wheel through the conversation, a screen a second: up from its end, then back down
    var through = new Acc("wheel through (tick+wheel)");
    int windowed = rig.windowings;
    for (int i = 0; i < 240; i++) {
      rig.now += 1.0 / 60;
      float dy = i < 120 ? -60 : 60;
      time(through, () -> rig.feed(new Interaction.Wheel(Point.of(500, 400), 0, dy)));
      Interaction.overlay(rig.input, rig.measured, rig.text, Platform.MAC);
    }
    windowed = rig.windowings - windowed;
    System.gc();
    var heap =
        java.lang.management.ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
    System.out.printf(
        Locale.ROOT,
        "items %d, %,d layout boxes, heap after GC %,d MB (median/p95, alloc per call)%n",
        items,
        nodes,
        heap >> 20);
    for (var a : List.of(tick, overlay, next, move, wheel, update, view, layout, refresh, through))
      System.out.println("  " + a.toString2());
    System.out.printf(
        Locale.ROOT,
        "  laid out again for the windows %d times in %d wheel steps (max %.2f ms)%n",
        windowed,
        240,
        through.max());
  }

  /**
   * The wheel where the pointer rests: over the folder panel ({@code rows} files open in it), the
   * editor and the conversation beside it. A trackpad turns 6 px an event, a frame each; a mouse
   * wheel turns a 40 px notch every sixth frame. Per spot: what an event costs (Tick and Wheel),
   * what a frame costs (painted as macOS paints with {@code -Dbench.record=true}), and the largest
   * distance the content moves between two frames: a notch that jumps moves 40 px in one frame, one
   * that glides less.
   */
  static void panels(Theme theme, SkiaText skia, int rows) throws Exception {
    var root = Files.createTempDirectory("lb-panels");
    var dirs = new ArrayList<Path>();
    for (int d = 0; d < 10; d++) {
      var dir = Files.createDirectory(root.resolve("pkg" + d));
      dirs.add(dir);
      for (int f = 0; f < rows / 10; f++) {
        Files.writeString(dir.resolve("File" + f + ".java"), "");
      }
    }
    var file = Files.writeString(root.resolve("Step.java"), FrameBench.java(3_000));
    var rig =
        FrameBench.Rig.start(
            root,
            theme,
            skia,
            h -> {
              h.send(new Harness.ShowView(Harness.View.EDITOR)).send(new Pad.Open(file, true));
              h.settle();
              for (var dir : dirs) {
                h.send(new Pad.Toggle(dir)).settle();
              }
            });
    rig.state =
        rig.state.harness(rig.state.harness().put(FrameBench.transcript(500, Session.Phase.IDLE)));
    if (!rig.state.harness().layout().right()) {
      rig.queue.add(new Harness.ToggleRight());
    }
    rig.warm(40);
    System.out.printf(
        Locale.ROOT,
        "panels: %d files in the folder panel, %,d layout boxes (median/p95, alloc per call)%n",
        rows,
        count(rig.measured.root()));
    var spots = new LinkedHashMap<String, Point>();
    spots.put("folder", Point.of(120, 400));
    spots.put("editor", Point.of(600, 400));
    spots.put("beside", Point.of(1050, 400));
    for (var spot : spots.entrySet()) {
      var at = spot.getValue();
      rig.feed(new Interaction.PointerInput(new Pointer.Move(at)));
      rig.now += 1;
      rig.frame();
      for (boolean notches : List.of(false, true)) {
        String kind = notches ? "notch" : "trackpad";
        var event = new Acc(spot.getKey() + " " + kind + " event (tick+wheel)");
        var frame = new Acc(spot.getKey() + " " + kind + " frame");
        float jump = 0;
        int moved = 0;
        float last = position(rig);
        for (int i = 0; i < 240; i++) {
          rig.now += 1.0 / 60;
          float sign = i < 120 ? 1 : -1;
          if (!notches || i % 6 == 0) {
            var wheel = new Interaction.Wheel(at, 0, sign * (notches ? 40 : 6), notches);
            time(event, () -> rig.feed(wheel));
          }
          time(frame, rig::frame);
          float now = position(rig);
          jump = Math.max(jump, Math.abs(now - last));
          moved += now != last ? 1 : 0;
          last = now;
        }
        System.out.printf(
            Locale.ROOT,
            "  %s | %s | largest move in a frame %.1f px, %d of 240 frames moved%n",
            event.toString2(),
            frame.toString2(),
            jump,
            moved);
      }
    }
  }

  /** How far everything that scrolls has scrolled: every scrolling box's offset, every editor's. */
  private static float position(FrameBench.Rig rig) {
    float sum = 0;
    double now = rig.input.now();
    for (var id : Scrolling.boxes(rig.measured).keySet()) {
      var at = rig.input.scroll().get(id);
      if (at != null) {
        sum += (float) at.track().value(now);
      }
    }
    for (var area : rig.input.areas().values()) {
      sum += area.scrollY();
    }
    return sum;
  }

  /**
   * What converting between a document's positions and indices costs, on a file of {@code lines}
   * lines: a rope answers from its line index, and the protocol's counting from the text before the
   * place, so this is on the path of every decoration, hover and completion a frame draws.
   */
  static void lsp(int lines) {
    var text = new StringBuilder();
    for (int i = 0; i < lines; i++) {
      text.append("    var value").append(i).append(" = other").append(i).append("; // a line\n");
    }
    lotus.api.Rope rope = lotus.api.Rope.of(text.toString());
    var random = new java.util.Random(7);
    var positions = new Acc("1,000 Lsp.pos (a rope)");
    var indices = new Acc("1,000 Lsp.index (a rope)");
    for (int k = 0; k < 100; k++) {
      var at = new int[1000];
      var ps = new lotus.pad.lsp.Lsp.Pos[1000];
      for (int j = 0; j < 1000; j++) {
        at[j] = random.nextInt(rope.length());
        ps[j] = new lotus.pad.lsp.Lsp.Pos(random.nextInt(lines), random.nextInt(40));
      }
      time(
          positions,
          () -> {
            for (int j = 0; j < 1000; j++) {
              lotus.pad.lsp.Lsp.pos(rope, at[j]);
            }
          });
      time(
          indices,
          () -> {
            for (int j = 0; j < 1000; j++) {
              lotus.pad.lsp.Lsp.index(rope, ps[j]);
            }
          });
    }
    System.out.printf(
        Locale.ROOT,
        "lsp: %d lines%n  %s%n  %s%n",
        lines,
        positions.toString2(),
        indices.toString2());
  }

  /**
   * A file of {@code lines} lines open in an editor with its minimap and syntax colours: what a
   * frame's overlay costs while the file does not change, and what each step of a scroll costs.
   */
  static void minimap(Theme theme, SkiaText skia, int lines) throws Exception {
    var text = new StringBuilder();
    for (int i = 0; i < lines; i++) {
      text.append("    var value").append(i).append(" = other").append(i).append("; // a line\n");
    }
    var color = lotus.api.Style.empty().color(lotus.api.Color.hex(0x0000FF));
    lotus.api.Highlighter words =
        (line, state) -> {
          var tokens = new ArrayList<lotus.api.Highlighter.Token>();
          int i = 0;
          while (i < line.length()) {
            while (i < line.length() && !Character.isLetter(line.charAt(i))) {
              i++;
            }
            int start = i;
            while (i < line.length() && Character.isLetter(line.charAt(i))) {
              i++;
            }
            if (i - start >= 4) {
              tokens.add(new lotus.api.Highlighter.Token(start, i, color));
            }
          }
          return new lotus.api.Highlighter.Line(tokens, state);
        };
    lotus.api.Ui<Object> ui = lotus.api.Ui.of();
    lotus.api.Program<List<Object>, Object> program =
        lotus.api.Program.of(
            List.of(),
            lotus.api.Cmd.none(),
            (log, u) ->
                ui.column(
                        ui.editor(text.toString(), (Object t) -> t)
                            .minimap(true)
                            .highlight(words)
                            .grow(1))
                    .grow(1),
            (log, msg) -> lotus.api.Next.of(log));
    var app =
        lotus.core.Headless.start(program, lotus.core.Size.of(1200, 800), skia, Platform.MAC)
            .settle();
    var frame = new Acc("overlay (one frame)");
    var scroll = new Acc("overlay after a scroll step");
    for (int i = 0; i < 80; i++) {
      time(frame, () -> Interaction.overlay(app.interaction(), app.measured(), skia, Platform.MAC));
    }
    for (int i = 0; i < 80; i++) {
      app.scroll(500, 400, 60f);
      time(
          scroll, () -> Interaction.overlay(app.interaction(), app.measured(), skia, Platform.MAC));
    }
    var shown =
        Interaction.overlay(app.interaction(), app.measured(), skia, Platform.MAC)
            .editors()
            .values();
    var strip =
        shown.isEmpty()
            ? "no editor"
            : shown
                .iterator()
                .next()
                .minimap()
                .map(m -> m.blocks().size() + " blocks")
                .orElse("no mini");
    System.out.printf(
        Locale.ROOT,
        "minimap: %d lines (%s)%n  %s%n  %s%n",
        lines,
        strip,
        frame.toString2(),
        scroll.toString2());
  }

  /**
   * What a frame costs with a file of {@code lines} lines open and its blame known: the controls
   * that can show the caret's commit ask whether there is one each time they are drawn, so this is
   * on the path of every frame. Also the cost of one such ask and of one tooltip that asks.
   *
   * <p>At 3000 lines: the ask took 0.88 ms and a view 1.63 ms while {@code Blame.lineOf} walked the
   * text; reading the rope's line index instead, the ask takes 0.005 ms and a view 0.73 ms.
   */
  static void blame(Theme theme, SkiaText skia, int lines) throws Exception {
    var root = Files.createTempDirectory("lb-blame");
    var file = Files.writeString(root.resolve("Big.java"), FrameBench.java(lines));
    var rig =
        FrameBench.Rig.start(
            root,
            theme,
            skia,
            h -> {
              h.send(new Harness.ShowView(Harness.View.EDITOR)).send(new Pad.Open(file, true));
              h.settle();
            });
    rig.paint = false;
    var text = rig.state.doc().orElseThrow().text();
    rig.state =
        rig.program
            .step(rig.state, new Pad.Caret(new Position(lines, 1, text.length() - 1, 0)))
            .state();
    var at = java.time.Instant.parse("2026-01-01T00:00:00Z");
    var commits = new ArrayList<Git.Commit>(lines + 8);
    for (int i = 0; i < lines + 8; i++) {
      commits.add(new Git.Commit("0123456", "Ann", "ann@example.com", at, "Line " + i));
    }
    var changes = rig.state.projects().changes();
    var blame = new HashMap<>(changes.blame());
    blame.put(
        file,
        new Blame.Known(
            rig.state.doc().orElseThrow().text(),
            changes.repo().map(Changes.Repo::head).orElse("HEAD"),
            commits,
            at));
    rig.state = rig.state.projects(rig.state.projects().changes(changes.blame(blame)));
    rig.warm(40);
    var view = new Acc("view (program.render)");
    for (int i = 0; i < 120; i++) {
      time(view, () -> rig.program.render(rig.state));
    }
    var frame = new Acc("frame with blame known");
    for (int i = 0; i < 120; i++) {
      rig.now += 1.0 / 60;
      time(frame, rig::frame);
    }
    var ask = new Acc("hasLineCommit");
    for (int i = 0; i < 200; i++) {
      time(ask, () -> Blame.hasLineCommit(rig.state));
    }
    var tip = new Acc("Tips.of (Show Commit for Line)");
    for (int i = 0; i < 200; i++) {
      time(tip, () -> Tips.of(rig.state, new Blame.ShowLineCommit()));
    }
    System.out.printf(
        Locale.ROOT,
        "blame: %d lines%n  %s%n  %s%n  %s%n  %s%n",
        lines,
        view.toString2(),
        frame.toString2(),
        ask.toString2(),
        tip.toString2());
  }

  static void review(Theme theme, SkiaText skia, int files) throws Exception {
    var root = Files.createTempDirectory("lbr");
    var rig = FrameBench.Rig.start(root, theme, skia, h -> {});
    rig.paint = false;
    rig.state =
        rig.state.harness(rig.state.harness().put(FrameBench.transcript(10, Session.Phase.IDLE)));
    for (int f = 0; f < files; f++) {
      var after = new StringBuilder();
      for (int i = 0; i < 40; i++) {
        after
            .append("    int field")
            .append(i)
            .append(" = ")
            .append(f * 40 + i)
            .append("; // line ")
            .append(i)
            .append('\n');
      }
      rig.state =
          rig.program
              .step(
                  rig.state,
                  new Harness.Event(
                      "s1",
                      new AgentEvent.FileChanged(
                          "src/main/java/app/File" + f + ".java",
                          "",
                          "class File" + f + " {\n" + after + "}\n")))
              .state();
    }
    var open = new Acc("open: update");
    var openView = new Acc("open: view");
    var openLayout = new Acc("open: layout+refresh");
    time(open, () -> rig.state = rig.program.step(rig.state, new Review.Show()).state());
    time(openView, () -> rig.tree = rig.render());
    time(
        openLayout,
        () -> {
          rig.measured =
              Layout.measure(
                  rig.tree, lotus.core.Size.of(1200, 800), rig.text, rig.measured, rig.windows);
          rig.feed(new Interaction.Refresh());
        });
    rig.warm(10);
    int nodes = count(rig.measured.root());
    Acc view = new Acc("view"),
        layout = new Acc("layout"),
        refresh = new Acc("refresh(tick+refresh)"),
        wheel = new Acc("wheel(tick+wheel)");
    for (int i = 0; i < 60; i++) {
      rig.now += 1.0 / 60;
      rig.state =
          rig.program
              .step(rig.state, new Harness.ChooseMode(rig.state.harness().session().mode()))
              .state();
      var node = new Object[1];
      time(view, () -> node[0] = rig.render());
      @SuppressWarnings("unchecked")
      var tree = (lotus.api.Node<Pad.Msg>) node[0];
      rig.tree = tree;
      time(
          layout,
          () ->
              rig.measured =
                  Layout.measure(
                      tree, lotus.core.Size.of(1200, 800), rig.text, rig.measured, rig.windows));
      time(refresh, () -> rig.feed(new Interaction.Refresh()));
    }
    for (int i = 0; i < 120; i++) {
      rig.now += 1.0 / 60;
      time(wheel, () -> rig.feed(new Interaction.Wheel(Point.of(600, 400), 0, 80)));
      Interaction.overlay(rig.input, rig.measured, rig.text, Platform.MAC);
    }
    System.out.printf(
        Locale.ROOT,
        "review: %d files, %,d layout boxes, dialog %s (median/p95, alloc per call)%n",
        files,
        nodes,
        rig.state.harness().dialog().map(d -> d.getClass().getSimpleName()).orElse("none"));
    for (var a : List.of(open, openView, openLayout, view, layout, refresh, wheel))
      System.out.println("  " + a.toString2());
  }

  /**
   * A double and a triple click on rendered text against the transcript's length: the press that
   * selects (the second, the third), on a word of a paragraph drawn word by word and on a paragraph
   * drawn as one text.
   */
  static void clicks(Theme theme, SkiaText skia, int items) throws Exception {
    var root = Files.createTempDirectory("lb");
    var rig = FrameBench.Rig.start(root, theme, skia, h -> {});
    rig.paint = false;
    rig.state =
        rig.state.harness(
            rig.state.harness().put(FrameBench.transcript(items, Session.Phase.IDLE)));
    rig.warm(30);
    var onScreen = Scrolling.copy(Interaction.placed(rig.input, rig.measured));
    var word = new Point[1];
    var whole = new Point[1];
    spots(onScreen.root(), false, false, word, whole);
    if (word[0] == null || whole[0] == null) {
      throw new IllegalStateException("no selectable text on screen at " + items + " items");
    }
    System.out.printf(
        Locale.ROOT,
        "items %d, %,d layout boxes (median/p95 of the press that selects, alloc per call)%n",
        items,
        count(rig.measured.root()));
    for (var at : new Point[] {word[0], whole[0]}) {
      for (int count = 2; count <= 3; count++) {
        var acc =
            new Acc(
                (count == 2 ? "double" : "triple")
                    + " click, "
                    + (at == word[0] ? "word by word" : "one text"));
        int selected = 0;
        for (int i = 0; i < 200; i++) {
          rig.now += 1;
          rig.feed(new Interaction.PointerInput(new Pointer.Move(at)));
          for (int k = 1; k <= count; k++) {
            rig.now += 0.1;
            var down = new Interaction.PointerInput(new Pointer.Down(at));
            if (k == count) {
              time(acc, () -> rig.feed(down));
            } else {
              rig.feed(down);
            }
            rig.feed(new Interaction.PointerInput(new Pointer.Up(at)));
          }
          selected += rig.input.textSelection().isPresent() ? 1 : 0;
          rig.queue.clear();
        }
        var sorted = new ArrayList<>(acc.ns);
        Collections.sort(sorted);
        System.out.printf(
            Locale.ROOT,
            "  %s %.1f/%.1f us %,d bytes, %d of %d selected%n",
            acc.name,
            sorted.get(sorted.size() / 2) / 1e3,
            sorted.get((int) (sorted.size() * 0.95)) / 1e3,
            acc.bytes / acc.n,
            selected,
            acc.n);
      }
    }
  }

  /**
   * The middle of the first selectable text inside the window that flows in a row that wraps
   * ({@code word}) and of the first that flows in none and holds a space ({@code whole}).
   */
  private static void spots(
      LayoutBox<?> box, boolean selectable, boolean wraps, Point[] word, Point[] whole) {
    var r = box.bounds();
    if (box.content() instanceof Node.Box<?> b) {
      selectable = b.style().selectable().orElse(selectable);
      wraps |= b.style().wraps().orElse(false);
    }
    if (box.content() instanceof Node.Text<?> t
        && selectable
        && r.y() > 120
        && r.bottom() < 600
        && r.width() > 8) {
      if (wraps && word[0] == null && t.content().strip().length() > 2) {
        word[0] = r.center();
      } else if (!wraps && whole[0] == null && t.content().strip().contains(" ")) {
        whole[0] = Point.of(r.x() + 12, r.y() + 6);
      }
    }
    for (var c : box.children()) {
      spots(c, selectable, wraps, word, whole);
    }
  }

  static int count(lotus.core.LayoutBox<?> b) {
    int n = 1;
    for (var c : b.children()) n += count(c);
    return n;
  }

  /** Session.apply per streamed delta: against items and the streaming reply's length. */
  static void apply() {
    for (int items : new int[] {100, 1000, 5000}) {
      for (int len : new int[] {1_000, 20_000, 100_000}) {
        var s0 = FrameBench.transcript(items, Session.Phase.RUNNING);
        s0 = Session.apply(s0, new AgentEvent.Text("stream", "x".repeat(len)));
        var ev = new AgentEvent.Text("stream", "word ");
        var s = s0;
        for (int i = 0; i < 2000; i++) s = Session.apply(s, ev);
        s = s0;
        long b0 = alloc(), t0 = System.nanoTime();
        int n = 2000;
        for (int i = 0; i < n; i++) s = Session.apply(s, ev);
        System.out.printf(
            Locale.ROOT,
            "apply: %d items, reply %,d chars: %.1f us, %,d bytes per delta%n",
            items,
            len,
            (System.nanoTime() - t0) / 1e3 / n,
            (alloc() - b0) / n);
      }
    }
    // with files changed: the changes map is copied twice per event
    for (int files : new int[] {0, 50, 300}) {
      var s = FrameBench.transcript(1000, Session.Phase.RUNNING);
      for (int f = 0; f < files; f++)
        s = Session.apply(s, new AgentEvent.FileChanged("src/F" + f + ".java", "a\n", "b\n"));
      var ev = new AgentEvent.Text("stream", "word ");
      for (int i = 0; i < 2000; i++) Session.apply(s, ev);
      long b0 = alloc(), t0 = System.nanoTime();
      for (int i = 0; i < 2000; i++) Session.apply(s, ev);
      System.out.printf(
          Locale.ROOT,
          "apply: 1000 items, %d changed files: %.1f us, %,d bytes per delta%n",
          files,
          (System.nanoTime() - t0) / 1e3 / 2000,
          (alloc() - b0) / 2000);
    }
  }

  /**
   * What {@code Answers.of} costs a frame in a session of 1,000 to 100,000 items, one in ten
   * replies holding a UI block and one in ten requests an action: while the last reply streams,
   * while an item before the last changes (a sub-agent's words), and while a reply streams before a
   * steer.
   */
  static void answers() {
    for (int n : new int[] {1_000, 10_000, 100_000}) {
      var items = new ArrayList<Session.Item>();
      for (int i = 0; items.size() < n - 3; i++) {
        var surface = "s" + (i % 7);
        items.add(
            i % 10 == 5
                ? new Session.User(
                    GenUi.request(
                        new Signal.Acted(surface, "go", "ok", new Json.Obj(Map.of())),
                        "2026-12-08T10:00:00Z"))
                : new Session.User("Go on " + i));
        items.add(new Session.Thought("t", "Hmm " + i));
        items.add(
            new Session.Reply(
                "b",
                i % 10 == 0
                    ? "Here:\n\n```a2ui\n{\"surfaceId\":\""
                        + surface
                        + "\",\"components\":[{\"id\":\"root\",\"component\":\"Text\",\"text\":\"hi\"}]}\n```\n"
                    : "Plain words " + i));
      }
      answers(n, "stream", items, List.of(new Session.Reply("b", "")), 1);
      answers(
          n,
          "before last",
          items,
          List.of(new Session.Thought("agent", ""), new Session.Thought("t", "last")),
          2);
      answers(
          n,
          "steer waits",
          items,
          List.of(new Session.Reply("b", ""), new Session.Steer("s", "Also", false)),
          2);
    }
  }

  private static void answers(
      int n, String name, List<Session.Item> head, List<Session.Item> tail, int grown) {
    var start = Session.start("answers-" + name + n, Session.Mode.ASK);
    var items = new ArrayList<>(head);
    items.addAll(tail);
    int at = items.size() - grown;
    var acc = new Acc("answers " + name + " at " + n);
    for (int round = 0; round < 2; round++) {
      for (int i = 0; i < 400; i++) {
        var was = items.get(at);
        items.set(
            at,
            switch (was) {
              case Session.Reply r -> new Session.Reply(r.block(), r.text() + "word ");
              case Session.Thought t -> new Session.Thought(t.block(), t.text() + "word ");
              default -> was;
            });
        var s =
            new Session(
                start.id(),
                start.title(),
                List.copyOf(items),
                start.phase(),
                start.reply(),
                start.changes(),
                start.mode(),
                start.usage(),
                start.backend());
        if (round == 0) {
          Answers.of(s);
        } else {
          time(acc, () -> Answers.of(s));
        }
      }
    }
    var ns = new ArrayList<>(acc.ns);
    Collections.sort(ns);
    System.out.printf(
        Locale.ROOT,
        "%s: %.1f/%.1f us, %,d bytes per call%n",
        acc.name,
        ns.get(ns.size() / 2) / 1e3,
        ns.get((int) (ns.size() * 0.95)) / 1e3,
        acc.bytes / acc.n);
  }

  /** What one save writes: the whole session, at each turn end and each approval. */
  static void codec() {
    for (int items : new int[] {100, 1000, 5000}) {
      for (int files : new int[] {0, 100}) {
        var s = FrameBench.transcript(items, Session.Phase.IDLE);
        var file = FrameBench.java(400);
        for (int f = 0; f < files; f++) {
          // edited in 5 turns each: a checkpoint per turn holds the file's whole text before it
          for (int turn = 0; turn < 5; turn++) {
            s = s.ask("again");
            s =
                Session.apply(
                    s,
                    new AgentEvent.FileChanged(
                        "src/F" + f + ".java", file + turn, file + (turn + 1)));
            s = Session.apply(s, new AgentEvent.Finished("", false));
          }
        }
        var saved = new SavedSession(s, "/tmp/x", 0);
        String text = SessionCodec.encode(saved);
        for (int i = 0; i < 5; i++) SessionCodec.encode(saved);
        long b0 = alloc(), t0 = System.nanoTime();
        for (int i = 0; i < 5; i++) text = SessionCodec.encode(saved);
        double ms = (System.nanoTime() - t0) / 1e6 / 5;
        long by = (alloc() - b0) / 5;
        long t1 = System.nanoTime();
        SessionCodec.decode(text);
        double decode = (System.nanoTime() - t1) / 1e6;
        var written = SessionCodec.write(saved).written();
        var next =
            Session.apply(
                s.ask("one more"), new AgentEvent.FileChanged("src/F0.java", file + 5, file + 6));
        next = Session.apply(next, new AgentEvent.Finished("", false));
        var after = new SavedSession(next, "/tmp/x", 1);
        for (int i = 0; i < 5; i++) SessionCodec.append(written, after);
        long t2 = System.nanoTime();
        String block = "";
        for (int i = 0; i < 20; i++) block = SessionCodec.append(written, after).text();
        double append = (System.nanoTime() - t2) / 1e6 / 20;
        System.out.printf(
            Locale.ROOT,
            "codec: %d items, %d files x5 turns: file %,d KB, encode %.1f ms (%,d KB allocated),"
                + " decode %.1f ms; a turn's block %,d bytes in %.2f ms%n",
            s.items().size(),
            files,
            text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length / 1024,
            ms,
            by / 1024,
            decode,
            block.length(),
            append);
      }
    }
  }

  /** One session grown by events, as a long run does: the frame's cost and the heap as it grows. */
  static void grow(Theme theme, SkiaText skia) throws Exception {
    var root = Files.createTempDirectory("lb-grow");
    var rig = FrameBench.Rig.start(root, theme, skia, h -> {});
    rig.paint = false;
    rig.state =
        rig.state.harness(rig.state.harness().put(FrameBench.transcript(1, Session.Phase.RUNNING)));
    int target = Integer.getInteger("bench.grow", 4000);
    int turn = 0;
    int mark = 250;
    String out = FrameBench.lines("[INFO] line ", 200);
    while (true) {
      int items = rig.state.harness().byId("s1").orElseThrow().items().size();
      if (items >= mark) {
        var frame = new Acc("stream frame (update+view+layout+interaction, no paint)");
        var rest = new Acc("rest frame (interaction only)");
        var w0 = skia.work();
        for (int i = 0; i < 30; i++) {
          rig.now += 1.0 / 60;
          rig.queue.add(new Harness.Event("s1", new AgentEvent.Text("r" + turn, "word ")));
          time(frame, rig::frame);
        }
        for (int i = 0; i < 30; i++) {
          rig.now += 1.0 / 60;
          time(rest, rig::frame);
        }
        System.gc();
        long heap = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        var w = skia.work().since(w0);
        System.out.printf(
            Locale.ROOT,
            "grow: %d items, %,d boxes | %s | %s | heap %,d MB | shaped in 30 stream frames:"
                + " paragraphs %d shapes %d%n",
            items,
            count(rig.measured.root()),
            frame.toString2(),
            rest.toString2(),
            heap >> 20,
            w.paragraphs(),
            w.shapes());
        mark += mark < 1000 ? 250 : 1000;
        if (items >= target) break;
      }
      turn++;
      var evs = new ArrayList<AgentEvent>();
      evs.add(
          new AgentEvent.Thinking(
              "t" + turn, "Thinking about step " + turn + " and what to read first."));
      evs.add(
          new AgentEvent.Text(
              "a" + turn,
              FrameBench.transcript(3, Session.Phase.IDLE).items().get(2) instanceof Session.Reply r
                  ? r.text() + turn
                  : ""));
      evs.add(
          new AgentEvent.ToolCall(
              "x" + turn, "execute", "{\"command\":\"mvn -q test -pl step" + turn + "\"}", ""));
      evs.add(new AgentEvent.ToolResult("x" + turn, out + turn, AgentEvent.Outcome.DONE));
      evs.add(
          new AgentEvent.Text(
              "b" + turn, "Done with step " + turn + ". The tests pass.\n\n- one\n- two " + turn));
      for (var e : evs) rig.queue.add(new Harness.Event("s1", e));
      if (turn % 3 == 0) { // a request between
        rig.now += 1.0 / 60;
        rig.frame();
        var s = rig.state.harness().byId("s1").orElseThrow();
        var items2 = new ArrayList<>(s.items());
        items2.add(new Session.User("Now do step " + turn + " please."));
        rig.state =
            rig.state.harness(
                rig.state
                    .harness()
                    .put(
                        new Session(
                            s.id(),
                            s.title(),
                            items2,
                            s.phase(),
                            s.reply(),
                            s.changes(),
                            s.mode(),
                            s.usage())));
      }
      rig.now += 1.0 / 60;
      rig.frame();
    }
  }
}
