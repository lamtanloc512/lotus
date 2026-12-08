package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Rect;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.Pad.Model;
import lotus.pad.Pad.Msg;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.lifecycle.AfterContainer;

/**
 * Law: each view keeps its own split. The sidebar, the content and the right-hand panel, as the
 * user dragged them in one view, come back as wide when the user returns from the other view, where
 * they were dragged another way.
 */
class ViewSwitchLayoutTest {

  private static final Path ROOT = folder();

  private static Path folder() {
    try {
      var root = Files.createTempDirectory("lotuspad-views");
      Files.writeString(root.resolve("A.java"), "class A {}\n");
      return root;
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @AfterContainer
  static void clean() throws IOException {
    try (var walk = Files.walk(ROOT)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private static Headless<Model, Msg> start(int window) {
    var app =
        Headless.start(
                Lotuspad.program(
                    ROOT,
                    Theme.light(),
                    Optional.empty(),
                    Pad.Env.quitting(() -> {}),
                    PadView.Chrome.PLAIN,
                    Prefs.DEFAULT),
                Size.of(window, 700),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle()
            .send(new Harness.ShowView(Harness.View.AGENT))
            .settle();
    if (!app.state().sidebar()) {
      app.send(new Pad.ToggleSidebar()).settle();
    }
    return app;
  }

  /** The sidebar, the content and the right-hand panel, as drawn, left to right. */
  private static List<Rect> split(Headless<Model, Msg> app) {
    var out = new ArrayList<Rect>();
    var panels = shrinking(app);
    out.add(panels.getFirst().bounds());
    out.add(
        find(
                app.measured().root(),
                b ->
                    b.content() instanceof Node.Box<Msg> x
                        && x.style().width().isPresent()
                        && x.style().width().getAsDouble() == PadView.CONTENT_BASIS
                        && x.style().grow().orElse(0) > 0)
            .getFirst()
            .bounds());
    out.add(panels.getLast().bounds());
    return out;
  }

  private static List<LayoutBox<Msg>> shrinking(Headless<Model, Msg> app) {
    return find(
        app.measured().root(),
        b -> b.content() instanceof Node.Box<Msg> x && x.style().shrinkTo().isPresent());
  }

  private static List<LayoutBox<Msg>> find(LayoutBox<Msg> box, Predicate<LayoutBox<Msg>> test) {
    var out = new ArrayList<LayoutBox<Msg>>();
    if (test.test(box)) {
      out.add(box);
    }
    for (var c : box.children()) {
      out.addAll(find(c, test));
    }
    return out;
  }

  /**
   * The pointer drags the sidebar's divider by {@code sidebar} and the right-hand panel's by {@code
   * panel}, in the view shown, its right-hand panel opened first.
   */
  private static void drag(Headless<Model, Msg> app, float sidebar, float panel) {
    if (!app.state().harness().layout().right()) {
      app.send(new Harness.ToggleRight()).settle();
    }
    var side = shrinking(app).getFirst().bounds();
    float x = side.x() + side.width() + Pad.SPLITTER / 2;
    float y = side.y() + side.height() / 2;
    app.feedDrag(x, y, x + sidebar, y).settle();
    var right = shrinking(app).getLast().bounds();
    x = right.x() - Pad.SPLITTER / 2;
    app.feedDrag(x, y, x + panel, y).settle();
  }

  /**
   * The user splits the Agent view one way and the Editor view another: each view comes back split
   * as it was left, the sidebar, the content and the right-hand panel each as wide as before.
   */
  @Property(tries = 20)
  void eachViewComesBackSplitAsItWasLeft(
      @ForAll @IntRange(min = 1500, max = 2400) int window,
      @ForAll @IntRange(min = -100, max = 150) int agentSidebar,
      @ForAll @IntRange(min = -200, max = 100) int agentPanel,
      @ForAll @IntRange(min = -100, max = 150) int editorSidebar,
      @ForAll @IntRange(min = -200, max = 100) int editorPanel) {
    var app = start(window);
    drag(app, agentSidebar, agentPanel);
    var agent = split(app);
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    drag(app, editorSidebar, editorPanel);
    var editor = split(app);
    app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
    assertThat(split(app)).as("the Agent view, back").isEqualTo(agent);
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    assertThat(split(app)).as("the Editor view, back").isEqualTo(editor);
  }
}
