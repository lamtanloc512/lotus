package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.api.Cmd;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.Dispatcher;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Panes;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.terminal.TermPaths;
import lotus.studio.domain.terminal.TermTab;
import lotus.studio.domain.terminal.TerminalRules;
import lotus.studio.domain.terminal.Terminals;
import lotus.studio.ui.StudioView;
import org.junit.jupiter.api.Test;

/**
 * Terminal tabs dragged with the pointer, end to end through the window's drag and the dispatcher:
 * a panel tab dropped on the editor's tab strip becomes a tab there and leaves the panel, and that
 * tab dropped back on the panel's strip goes back, its program left as it was. The terminals here
 * run no program: the state holds them, as a window's would once their shells started.
 */
@QuarkusTest
class StudioTerminalDockTest {

  @Inject Dispatcher dispatcher;

  private static final Pattern BOX =
      Pattern.compile("\\[([\\d.]+),([\\d.]+) ([\\d.]+)x([\\d.]+)\\]");

  private Headless<Studio, Message> withTwoShells() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var t = s.terminals();
    t = TerminalRules.started(t, "alpha-shell", Optional.empty(), Optional.empty());
    t = TerminalRules.started(t, "beta-shell", Optional.empty(), Optional.empty());
    var program =
        Program.<Studio, Message>of(s.terminals(t), Cmd.none(), StudioView::view, dispatcher::run);
    return Headless.start(program, Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
        .settle();
  }

  /** The middle of the first node the dump keys {@code key}. */
  private static float[] centre(Headless<Studio, Message> app, String key) {
    for (var line : app.dump().split("\n")) {
      if (line.contains("key=" + key + " ") || line.endsWith("key=" + key)) {
        var m = BOX.matcher(line);
        if (m.find()) {
          float x = Float.parseFloat(m.group(1));
          float y = Float.parseFloat(m.group(2));
          return new float[] {
            x + Float.parseFloat(m.group(3)) / 2, y + Float.parseFloat(m.group(4)) / 2
          };
        }
      }
    }
    throw new AssertionError("no node keyed " + key + " in\n" + app.dump());
  }

  private static void drag(Headless<Studio, Message> app, float[] from, float[] to) {
    app.down(from[0], from[1]).hover(from[0] + 8, from[1]).settle();
    app.hover((from[0] + to[0]) / 2, (from[1] + to[1]) / 2).settle();
    app.hover(to[0], to[1]).settle();
    app.up(to[0], to[1]).settle();
  }

  @Test
  void aPanelTabDraggedToTheEditorBecomesItsTabAndComesBackTheSameWay() {
    var app = withTwoShells();
    assertThat(app.state().terminals().open()).isTrue();
    var leaf = app.state().editors().panes().focusedLeaf().id();

    drag(app, centre(app, new Terminals.PillKey(2).toString()), new float[] {800, 250});
    var s = app.state();
    assertThat(s.terminals().docked()).containsExactly(2);
    assertThat(s.editors().current()).contains(Tab.Term.of(2));
    assertThat(s.terminals().panel()).extracting(TermTab::id).containsExactly(1);
    assertThat(s.terminals().drop()).isEmpty();
    assertThat(s.editors().panes().drop()).isEmpty();
    assertThat(app.dump()).contains("beta-shell", "alpha-shell");

    drag(
        app,
        centre(app, new Panes.TabKey(leaf, TermPaths.path(2)).toString()),
        centre(app, new Terminals.PillKey(1).toString()));
    s = app.state();
    assertThat(s.terminals().docked()).isEmpty();
    assertThat(app.state().editors().tabs()).isEmpty();
    assertThat(s.editors().tab(TermPaths.path(2))).isEmpty();
    assertThat(s.terminals().tabs()).extracting(TermTab::id).containsExactly(2, 1);
    assertThat(s.terminals().shown().map(TermTab::id)).contains(2);
  }

  /**
   * With {@code -Dlotus.shots=dir}: a terminal dragged toward the editor with the drop marked, one
   * shown in the editor area beside the panel's, and one dragged back over the panel's strip.
   */
  @Test
  void shots() throws Exception {
    var dir = System.getProperty("lotus.shots");
    org.junit.jupiter.api.Assumptions.assumeTrue(dir != null);
    var out = java.nio.file.Files.createDirectories(java.nio.file.Path.of(dir));
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var t = s.terminals();
    t = TerminalRules.started(t, "alpha-shell", Optional.empty(), Optional.empty());
    t = TerminalRules.started(t, "beta-shell", Optional.empty(), Optional.empty());
    var program =
        Program.<Studio, Message>of(s.terminals(t), Cmd.none(), StudioView::view, dispatcher::run);
    try (var text = lotus.render.SkiaText.of(s.look().theme().fonts().sans())) {
      var app = Headless.start(program, Size.of(1200, 800), text, Platform.MAC).settle();
      var from = centre(app, new Terminals.PillKey(2).toString());
      app.down(from[0], from[1]).hover(from[0] + 8, from[1]).settle();
      app.hover(800, 250).settle().hover(801, 251).settle();
      write(out, "studio-terminal-drag-to-editor", app, text);
      app.up(801, 251).settle();
      write(out, "studio-terminal-in-editor", app, text);
      var leaf = app.state().editors().panes().focusedLeaf().id();
      var tab = centre(app, new Panes.TabKey(leaf, TermPaths.path(2)).toString());
      var pill = centre(app, new Terminals.PillKey(1).toString());
      app.down(tab[0], tab[1]).hover(tab[0] + 8, tab[1]).settle();
      app.hover(pill[0], pill[1]).settle().hover(pill[0] + 1, pill[1]).settle();
      write(out, "studio-terminal-drag-to-panel", app, text);
      app.up(pill[0] + 1, pill[1]).settle();
    }
  }

  private static void write(
      java.nio.file.Path dir,
      String name,
      Headless<Studio, Message> app,
      lotus.render.SkiaText text)
      throws java.io.IOException {
    var t = app.state().look().theme();
    var options = new lotus.render.RenderOptions(t.background(), t.foreground(), t.ring(), 2);
    java.nio.file.Files.write(
        dir.resolve(name + ".png"), lotus.render.Snapshot.png(app.overlay(), text, options));
  }
}
