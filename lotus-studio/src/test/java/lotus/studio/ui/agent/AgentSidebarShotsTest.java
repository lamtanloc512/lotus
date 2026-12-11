package lotus.studio.ui.agent;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Point;
import lotus.core.Size;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.SidebarMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.domain.theme.ThemeMessage;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.Test;

/**
 * Pictures of the Agent view's sidebar at 1920×1080, light and dark, as Lotuspad's {@code
 * AgentSidebarShotsTest} takes them: {@link AgentSidebarTest#crew} with ages and four more sessions
 * (one running, one with a reply not seen, one pinned and an older one) with the parent's started
 * sessions open; the parent folded; a search being typed; the filter menu; and a row's menu under
 * the pointer. Written only when {@code -Dlotus.shots=<dir>} is given. Studio lists the open
 * folder's sessions only, so the four sit in the same project as the crew.
 */
@QuarkusTest
class AgentSidebarShotsTest {

  private static final long MINUTE = 60_000L;

  @Inject StudioHome home;
  @Inject Instance<Program<Studio, Message>> programs;

  @Test
  void pictures() throws IOException {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    for (boolean dark : new boolean[] {false, true}) {
      wipe(home.root());
      var top = Files.createTempDirectory("sidebar-shots").toRealPath();
      var root = Files.createDirectories(top.resolve("acme-shop"));
      var program = programs.get();
      var theme = program.init().look().theme();
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var app = Headless.start(program, Size.of(1920, 1080), text, Platform.MAC, true).settle();
        app.send(new FilesMessage.Open(root)).settle();
        app.send(new WindowMessage.ShowAgent()).settle();
        app.send(new ThemeMessage.Show()).settle();
        app.send(
                new ThemeMessage.Pick(
                    new ThemeChoice.Bundled(dark ? "dark-modern" : "light-modern")))
            .settle();
        app.send(new ThemeMessage.Confirm()).settle();
        seed(app, root);
        var suffix = dark ? "-dark" : "-light";

        write(out, "overview" + suffix, app, text);

        app.send(new SidebarMessage.Fold("s1")).settle();
        write(out, "folded" + suffix, app, text);
        app.send(new SidebarMessage.Fold("s1")).settle();

        app.send(new SidebarMessage.Search(true)).settle();
        app.type("re").settle();
        write(out, "search" + suffix, app, text);
        app.key("escape").settle();

        var filter = access(app, "Filter Sessions");
        app.click(filter.x(), filter.y()).settle();
        write(out, "filter-menu" + suffix, app, text);
        app.key("escape").settle();

        var row = access(app, "Fix broken links, new reply");
        app.hover(row.x(), row.y()).settle();
        write(out, "hover" + suffix, app, text);
        var more = access(app, "More");
        app.click(more.x(), more.y()).settle();
        write(out, "row-menu" + suffix, app, text);
      }
    }
  }

  /**
   * The crew with ages, and four more: one running, one with a reply not seen, one pinned and an
   * older one; "Notes" pinned too. The clock reads now.
   */
  private static void seed(Headless<Studio, Message> app, Path root) {
    for (var m : AgentSidebarTest.crew(root)) {
      app.send(m).settle();
    }
    long now = System.currentTimeMillis();
    var folder = Optional.of(root);
    String[][] more = {
      {"Write the release notes", "run", "6"},
      {"Fix broken links", "done", "25"},
      {"Translate the guide", "done", "4000"},
      {"Spell check the API pages", "done", "9000"}
    };
    for (var x : more) {
      app.send(new AgentMessage.NewSession()).settle();
      var id = app.state().agent().session().id();
      var s = Session.start(id, Session.Mode.AUTO).titled(x[0]).ask(x[0]);
      if (x[1].equals("done") && !x[0].startsWith("Fix")) {
        s =
            Session.apply(
                Session.apply(s, new AgentEvent.Text("b1", "Done.")),
                new AgentEvent.Finished("", false));
      }
      app.send(
              new AgentMessage.Loaded(
                  folder, id, Result.ok(new SavedSession(s, root.toString(), 0))))
          .settle();
      if (x[0].startsWith("Translate")) {
        app.send(new SidebarMessage.Pin(id, true)).settle();
      }
    }
    app.send(new AgentMessage.Select("s1")).settle();
    var fix = id(app, "Fix broken links");
    app.send(new AgentMessage.Event(fix, new AgentEvent.Text("b1", "Done."))).settle();
    app.send(new AgentMessage.Event(fix, new AgentEvent.Finished("", false))).settle();
    app.send(new SidebarMessage.Pin("s4", true)).settle();
    String[][] ages = {
      {"Ship the feature", "120"},
      {"Review the diff", "4"},
      {"Run the test suite", "1"},
      {"Notes", "4320"},
      {"Write the release notes", "6"},
      {"Fix broken links", "25"},
      {"Translate the guide", "4000"},
      {"Spell check the API pages", "9000"}
    };
    for (var a : ages) {
      long at = now - Long.parseLong(a[1]) * MINUTE;
      app.send(new AgentMessage.Saved(id(app, a[0]), Result.ok(at))).settle();
    }
    app.send(new AgentMessage.Clock(Result.ok(now), false)).settle();
  }

  private static void wipe(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private static String id(Headless<Studio, Message> app, String title) {
    return app.state().agent().sessions().stream()
        .filter(s -> s.title().equals(title))
        .findFirst()
        .orElseThrow()
        .id();
  }

  private static Point access(Headless<Studio, Message> app, String name) {
    return app.access().nodes().stream()
        .filter(n -> n.access().label().equals(Optional.of(name)))
        .map(n -> app.access().screen(n.id()).orElseThrow())
        .filter(r -> r.x() < 400)
        .findFirst()
        .orElseThrow(() -> new AssertionError("no " + name))
        .center();
  }

  private static void write(Path dir, String name, Headless<Studio, Message> app, SkiaText text)
      throws IOException {
    app.frame();
    var t = app.state().look().theme();
    var options = new RenderOptions(t.background(), t.foreground(), t.ring(), 2);
    Files.write(dir.resolve(name + ".png"), Snapshot.png(app.overlay(), text, options));
  }
}
