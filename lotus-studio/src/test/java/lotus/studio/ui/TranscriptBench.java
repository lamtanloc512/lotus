package lotus.studio.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Ui;
import lotus.core.Binds;
import lotus.core.Interaction;
import lotus.core.Layout;
import lotus.core.LayoutBox;
import lotus.core.Measured;
import lotus.core.Point;
import lotus.core.Pointer;
import lotus.core.Size;
import lotus.core.Windows;
import lotus.render.SkiaText;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.settings.Settings;

/**
 * What a long agent session costs Studio's Agent view, against its length: per streamed word the
 * update, the view, the layout and the refresh; per rest frame a tick; per event a pointer move and
 * a wheel step; and the wheel through the conversation, with how often it laid the tree out again.
 * Not a test: {@code mvn verify} never runs it. {@code -Dbench.items=100,1000,4000}.
 *
 * <pre>
 * java --enable-native-access=ALL-UNNAMED -Dlotus.platform=mac -cp "lotus-studio/target/test-classes:lotus-studio/target/classes:$(cat lotus-studio/target/cp.txt)" lotus.studio.ui.TranscriptBench
 * </pre>
 */
final class TranscriptBench {

  private static final Size VIEWPORT = Size.of(1920, 1080);

  private TranscriptBench() {}

  /** The times of one kind of call. */
  private static final class Acc {
    final String name;
    final List<Long> ns = new ArrayList<>();

    Acc(String name) {
      this.name = name;
    }

    void time(Runnable body) {
      long t0 = System.nanoTime();
      body.run();
      ns.add(System.nanoTime() - t0);
    }

    double max() {
      return Collections.max(ns) / 1e6;
    }

    @Override
    public String toString() {
      var s = new ArrayList<>(ns);
      Collections.sort(s);
      return String.format(
          Locale.ROOT,
          "%-16s %8.3f ms median %8.3f ms p95",
          name,
          s.get(s.size() / 2) / 1e6,
          s.get(Math.min(s.size() - 1, (int) (s.size() * 0.95))) / 1e6);
    }
  }

  /** The app as the window host runs it, without painting. */
  private static final class Rig {
    final SkiaText text;
    Studio state;
    Node<Message> tree;
    Binds.Table binds = Binds.Table.EMPTY;
    Measured<Message> measured;
    Interaction.State<Message> input = Interaction.initial(true);
    Windows windows = Windows.NONE;
    double now;
    int windowings;

    Rig(Studio state, SkiaText text) {
      this.state = state;
      this.text = text;
      this.tree = render();
      this.measured = Layout.measure(tree, VIEWPORT, text);
      feed(new Interaction.Refresh());
    }

    Node<Message> render() {
      var resolved = Binds.resolve(StudioView.view(state, Ui.of()), binds);
      binds = resolved.table();
      return resolved.tree();
    }

    void layout() {
      measured = Layout.measure(tree, VIEWPORT, text, measured, windows);
    }

    void feed(Interaction.Event event) {
      if (!(event instanceof Interaction.Tick)) {
        input =
            Interaction.step(input, new Interaction.Tick(now), measured, text, Platform.MAC)
                .state();
      }
      input = Interaction.step(input, event, measured, text, Platform.MAC).state();
      windows = Interaction.windows(input);
      if (!measured.covers(windows)) {
        windowings++;
        layout();
        feed(new Interaction.Refresh());
      }
    }

    void update(AgentEvent event) {
      var a = state.agent();
      state = state.agent(a.with(Session.apply(a.session(), event)));
    }
  }

  public static void main(String[] args) {
    for (var n : System.getProperty("bench.items", "100,1000,4000").split(",")) {
      run(Integer.parseInt(n.strip()));
    }
  }

  private static void run(int items) {
    var start = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var session = transcript(start.agent().session().id(), items);
    var state = start.agent(start.agent().with(session).view(true));
    try (var text = SkiaText.of(state.look().theme().fonts().sans())) {
      var rig = new Rig(state, text);
      for (int i = 0; i < 40; i++) {
        rig.now += 1.0 / 60;
        word(rig, null, null, null, null);
      }
      var tick = new Acc("tick");
      var move = new Acc("pointer move");
      var wheel = new Acc("wheel step");
      var update = new Acc("update");
      var view = new Acc("view");
      var layout = new Acc("layout");
      var refresh = new Acc("refresh");
      for (int i = 0; i < 60; i++) {
        rig.now += 1.0 / 60;
        tick.time(() ->
            rig.input =
                Interaction.step(
                        rig.input,
                        new Interaction.Tick(rig.now),
                        rig.measured,
                        rig.text,
                        Platform.MAC)
                    .state());
      }
      for (int i = 0; i < 60; i++) {
        rig.now += 1.0 / 60;
        int x = 900 + i * 5;
        move.time(() -> rig.feed(new Interaction.PointerInput(new Pointer.Move(Point.of(x, 500)))));
      }
      for (int i = 0; i < 60; i++) {
        rig.now += 1.0 / 60;
        float dy = (i / 15) % 2 == 0 ? -40 : 40;
        wheel.time(() -> rig.feed(new Interaction.Wheel(Point.of(1000, 500), 0, dy)));
      }
      for (int i = 0; i < 120; i++) {
        rig.now += 1.0 / 60;
        word(rig, update, view, layout, refresh);
      }
      var through = new Acc("wheel through");
      int before = rig.windowings;
      for (int i = 0; i < 240; i++) {
        rig.now += 1.0 / 60;
        float dy = i < 120 ? -90 : 90;
        through.time(() -> rig.feed(new Interaction.Wheel(Point.of(1000, 500), 0, dy)));
      }
      System.out.printf(
          Locale.ROOT,
          "items %d (%d rows), %,d layout boxes%n",
          items,
          session.items().size(),
          count(rig.measured.root()));
      for (var a : List.of(update, view, layout, refresh, tick, move, wheel, through)) {
        System.out.println("  " + a);
      }
      System.out.printf(
          Locale.ROOT,
          "  laid out again for the windows %d times in 240 wheel steps (max %.2f ms)%n",
          rig.windowings - before,
          through.max());
    }
  }

  /** One streamed word as the host takes it: update, view, layout, then the runtime's refresh. */
  private static void word(Rig rig, Acc update, Acc view, Acc layout, Acc refresh) {
    var event = new AgentEvent.Text("stream", "word ");
    timed(update, () -> rig.update(event));
    timed(view, () -> rig.tree = rig.render());
    timed(layout, rig::layout);
    timed(refresh, () -> rig.feed(new Interaction.Refresh()));
  }

  private static void timed(Acc acc, Runnable body) {
    if (acc == null) {
      body.run();
    } else {
      acc.time(body);
    }
  }

  private static int count(LayoutBox<?> box) {
    int n = 1;
    for (var child : box.children()) {
      n += count(child);
    }
    return n;
  }

  /** {@code n} items of mixed kinds, oldest first, and a reply still streaming at the end. */
  private static Session transcript(String id, int n) {
    var items = new ArrayList<Session.Item>();
    for (int turn = 0; items.size() < n; turn++) {
      items.add(
          new Session.User(
              "Please change step " + turn + " so that it handles empty lists, and add a test."));
      items.add(
          new Session.Thought(
              "t" + turn,
              "The user wants empty lists handled. I should read the file first, then edit it."));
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
    items.add(new Session.Reply("stream", "Streaming starts here. "));
    return new Session(
        id,
        "Bench",
        items,
        Session.Phase.RUNNING,
        "",
        Map.of(),
        Session.Mode.ASK,
        Session.Usage.NONE);
  }

  private static String reply(int turn) {
    return "Step "
        + turn
        + " now returns early on an empty list. I added `emptyListGivesNothing` and the"
        + " suite passes.\n\n- `Step"
        + turn
        + ".java`: the guard\n- `Step"
        + turn
        + "Test.java`: the new test";
  }

  private static String lines(String prefix, int n) {
    var out = new StringBuilder();
    for (int i = 0; i < n; i++) {
      out.append(prefix).append(i).append('\n');
    }
    return out.toString();
  }
}
