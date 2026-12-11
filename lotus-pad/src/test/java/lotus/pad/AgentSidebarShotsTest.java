package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Point;
import lotus.core.Size;
import lotus.kit.Look;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;

/**
 * Pictures of the Agent view's sidebar at 1920×1080, light and dark: two projects with pinned,
 * running, waiting and unseen sessions and a parent with its started sessions open; the parent
 * folded; a search being typed; the filter menu; and a row's menu under the pointer. Written only
 * when {@code -Dlotus.shots=<dir>} is given.
 */
class AgentSidebarShotsTest {

  private static final long MINUTE = 60_000L;

  private static final long NOW = System.currentTimeMillis();

  @Example
  void pictures() throws IOException {
    var dir = System.getProperty("lotus.shots");
    Assume.that(dir != null);
    var out = Path.of(dir);
    Files.createDirectories(out);
    for (boolean dark : new boolean[] {false, true}) {
      var theme = Look.modern(dark).theme();
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var top = Files.createTempDirectory("sidebar-shots");
        var root = Files.createDirectories(top.resolve("acme-shop"));
        var docs = Files.createDirectories(top.resolve("acme-docs"));
        var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, new TabGroupsTest.Grouping());
        var base = Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN);
        var program =
            new Program<>(seeded(base.init(), docs), base.initCmd(), base.view(), base.update());
        var app = Headless.start(program, Size.of(1920, 1080), text, Platform.MAC, true).settle();
        app.send(new Harness.Clock(NOW)).settle();
        var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
        var suffix = dark ? "-dark.png" : "-light.png";

        Files.write(out.resolve("overview" + suffix), Snapshot.png(app.overlay(), text, options));

        app.send(new Sidebar.Fold("s1")).settle().frame();
        Files.write(out.resolve("folded" + suffix), Snapshot.png(app.overlay(), text, options));
        app.send(new Sidebar.Fold("s1")).settle();

        app.send(new Sidebar.Search(true)).settle();
        app.type("re").settle().frame();
        Files.write(out.resolve("search" + suffix), Snapshot.png(app.overlay(), text, options));
        app.key("escape").settle();

        var filter = access(app, "Filter Sessions");
        app.click(filter.x(), filter.y()).settle().frame();
        Files.write(
            out.resolve("filter-menu" + suffix), Snapshot.png(app.overlay(), text, options));
        app.key("escape").settle();

        var row = access(app, "Fix broken links, new reply");
        app.hover(row.x(), row.y()).settle().frame();
        Files.write(out.resolve("hover" + suffix), Snapshot.png(app.overlay(), text, options));
        var more = access(app, "More");
        app.click(more.x(), more.y()).settle().frame();
        Files.write(out.resolve("row-menu" + suffix), Snapshot.png(app.overlay(), text, options));
      }
    }
  }

  private static Point access(Headless<Pad.Model, Pad.Msg> app, String name) {
    return app.access().nodes().stream()
        .filter(n -> n.access().label().equals(Optional.of(name)))
        .map(n -> app.access().screen(n.id()).orElseThrow())
        .filter(r -> r.x() < 400)
        .findFirst()
        .orElseThrow(() -> new AssertionError("no " + name))
        .center();
  }

  /**
   * {@link TabGroupsTest#crew} with ages, and a second project, {@code docs}: a session running,
   * one with a reply not seen yet, one pinned and an older one.
   */
  static Pad.Model seeded(Pad.Model start, Path docs) {
    var m = TabGroupsTest.crew(start);
    long now = NOW;
    var h = m.harness();
    var lib = h.library().now(now);
    lib = lib.keptAt("s1", now - 2 * 60 * MINUTE).keptAt("s2", now - 4 * MINUTE);
    lib = lib.keptAt("s3", now - MINUTE).keptAt("s5", now - 3 * 24 * 60 * MINUTE);
    h = h.library(lib);
    var main = h.current();
    String[][] more = {
      {"Write the release notes", "run", "6"},
      {"Fix broken links", "done", "25"},
      {"Translate the guide", "done", "4000"},
      {"Spell check the API pages", "done", "9000"}
    };
    String unseen = "";
    String pinned = "";
    for (var x : more) {
      h = h.fresh(Session.Mode.AUTO);
      var s = h.session().titled(x[0]).ask(x[0]);
      if (x[1].equals("done")) {
        s =
            Session.apply(
                Session.apply(s, new AgentEvent.Text("b1", "Done.")),
                new AgentEvent.Finished("", false));
      }
      h = h.put(s);
      h = h.layout(h.layout().rooted(s.id(), docs));
      h = h.library(h.library().keptAt(s.id(), now - Long.parseLong(x[2]) * MINUTE));
      if (x[0].startsWith("Fix")) {
        unseen = s.id();
      }
      if (x[0].startsWith("Translate")) {
        pinned = s.id();
      }
    }
    var p = m.projects().with(docs);
    var side = p.sidebar().unseen(Set.of(unseen)).pins(Set.of(pinned, "s5"));
    return m.harness(h.current(main)).projects(p.sidebar(side));
  }
}
