package lotus.pad;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.kit.Theme;
import lotus.render.SkiaText;

/**
 * What the Trajectory and Statistics tabs cost against a session's length: deriving the rows and
 * the turns from nothing, the frame that shows a tab (first with nothing derived, then again), and
 * one streamed word while a tab is open, beside the same word with no tab (the baseline). Not a
 * test: {@code mvn verify} never runs it. {@code -Dbench.steps=500,5000}.
 */
final class TrajectoryBench {

  private TrajectoryBench() {}

  private static final com.sun.management.ThreadMXBean TMX =
      (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

  private static long alloc() {
    return TMX.getThreadAllocatedBytes(Thread.currentThread().threadId());
  }

  /** Median and p95 of {@code ns}, in milliseconds. */
  private static String stats(List<Long> ns, long bytes) {
    var sorted = new ArrayList<>(ns);
    Collections.sort(sorted);
    double median = sorted.get(sorted.size() / 2) / 1e6;
    double p95 =
        sorted.get((int) Math.min(sorted.size() - 1, Math.round(sorted.size() * 0.95))) / 1e6;
    return String.format(
        Locale.ROOT, "%.3f / %.3f ms, %,d KB", median, p95, bytes / ns.size() / 1024);
  }

  public static void main(String[] args) throws Exception {
    var theme = Theme.light();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      for (var n : System.getProperty("bench.steps", "500,5000").split(",")) {
        run(Integer.parseInt(n.strip()), theme, text);
      }
    }
  }

  private static void run(int steps, Theme theme, SkiaText text) throws Exception {
    var session = TrajectoryFixtures.longRun(steps);
    System.out.printf(Locale.ROOT, "%n%,d steps, %,d items%n", steps, session.items().size());
    for (int i = 0; i < 3; i++) {
      Trajectory.fresh(session.items());
      Statistics.fresh(session);
    }
    long t0 = System.nanoTime();
    var rows = Trajectory.fresh(session.items());
    long t1 = System.nanoTime();
    var turns = Statistics.fresh(session);
    long t2 = System.nanoTime();
    System.out.printf(
        Locale.ROOT,
        "derive from nothing: rows %.2f ms (%,d rows), turns %.2f ms (%d turns)%n",
        (t1 - t0) / 1e6,
        rows.size(),
        (t2 - t1) / 1e6,
        turns.size());
    System.out.printf(
        Locale.ROOT, "derivations per streamed word: %s%n", derivations(session, 300));
    for (var tab : List.of(TrajectoryFixtures.Tab.TRAJECTORY, TrajectoryFixtures.Tab.STATISTICS)) {
      var shown = new TrajectoryFixtures.Tab[] {TrajectoryFixtures.Tab.NONE};
      var app =
          TrajectoryFixtures.launch(fresh(session), () -> shown[0], theme, text, Optional.empty());
      shown[0] = tab;
      long b0 = alloc();
      long s0 = System.nanoTime();
      app.send(new TrajectoryView.Search(" ")).settle();
      long first = System.nanoTime() - s0;
      long firstBytes = alloc() - b0;
      shown[0] = TrajectoryFixtures.Tab.NONE;
      app.send(new TrajectoryView.Search("")).settle();
      shown[0] = tab;
      s0 = System.nanoTime();
      app.send(new TrajectoryView.Search(" ")).settle();
      long again = System.nanoTime() - s0;
      System.out.printf(
          Locale.ROOT,
          "%s: show %.1f ms (%,d KB) with nothing derived, %.1f ms again; %,d layout boxes%n",
          tab,
          first / 1e6,
          firstBytes / 1024,
          again / 1e6,
          count(app));
      if (tab == TrajectoryFixtures.Tab.STATISTICS) {
        var id = app.state().harness().session().id();
        s0 = System.nanoTime();
        app.send(new StatisticsView.ExpandAll(id, true)).settle();
        System.out.printf(
            Locale.ROOT,
            "STATISTICS: expand all %.1f ms; %,d layout boxes%n",
            (System.nanoTime() - s0) / 1e6,
            count(app));
      }
      System.out.printf(Locale.ROOT, "  streamed word, tab open: %s%n", words(app, 300));
      shown[0] = TrajectoryFixtures.Tab.NONE;
      app.send(new TrajectoryView.Search("")).settle();
      System.out.printf(Locale.ROOT, "  streamed word, no tab:   %s%n", words(app, 300));
      shown[0] = TrajectoryFixtures.Tab.CHAT;
      app.send(new TrajectoryView.Search(" ")).settle();
      System.out.printf(Locale.ROOT, "  streamed word, the chat: %s%n", words(app, 300));
    }
  }

  /**
   * Median and p95 of what the tabs derive for one streamed word: the rows, the strip, the filter
   * (a search on), the counts and the turns.
   */
  private static String derivations(Session start, int n) {
    var s = TrajectoryFixtures.session(new ArrayList<>(start.items()), true, 0, 0);
    var filter = new Trajectory.Filter(EnumSet.allOf(Trajectory.Kind.class), "check");
    var ns = new ArrayList<Long>(n);
    long bytes = 0;
    for (int i = 0; i < n + 50; i++) {
      s = Session.apply(s, new AgentEvent.Text("derive", "word "));
      long b0 = alloc();
      long t0 = System.nanoTime();
      var rows = Trajectory.of(s.items());
      Trajectory.strip(rows);
      Trajectory.filter(rows, filter);
      Statistics.of(s);
      if (i >= 50) {
        ns.add(System.nanoTime() - t0);
        bytes += alloc() - b0;
      }
    }
    return stats(ns, bytes);
  }

  /** The session as a new list of the same items, so nothing derived from it is kept. */
  private static Session fresh(Session s) {
    return TrajectoryFixtures.session(new ArrayList<>(s.items()), true, 150_000, 140_000);
  }

  /** Median and p95 of one streamed word: the event, the update, the view and the layout. */
  private static String words(Headless<Pad.Model, Pad.Msg> app, int n) {
    var id = app.state().harness().session().id();
    var block = "w" + System.nanoTime();
    for (int i = 0; i < 50; i++) {
      app.send(new Harness.Event(id, new AgentEvent.Text(block, "warm "))).settle();
    }
    var ns = new ArrayList<Long>(n);
    long bytes = 0;
    for (int i = 0; i < n; i++) {
      long b0 = alloc();
      long t0 = System.nanoTime();
      app.send(new Harness.Event(id, new AgentEvent.Text(block, "word "))).settle();
      ns.add(System.nanoTime() - t0);
      bytes += alloc() - b0;
    }
    return stats(ns, bytes);
  }

  private static int count(Headless<Pad.Model, Pad.Msg> app) {
    var stack = new ArrayList<LayoutBox<Pad.Msg>>();
    stack.add(app.measured().root());
    int n = 0;
    while (!stack.isEmpty()) {
      var b = stack.removeLast();
      n++;
      stack.addAll(b.children());
    }
    return n;
  }
}
