package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lotus.api.Anchor;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Menus, the palette, dialogs and notifications come in with a quick fade and leave the same way,
 * quicker.
 */
class LayersMotionTest {

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("layers");
    Files.writeString(root.resolve("A.java"), "class A {}\n");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Pad.Model, Pad.Msg> app(boolean reduce) {
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, new WorkingStatusTest.IdleAgent());
    return Headless.start(
            Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1300, 820),
            TextMeasurer.monospace(),
            Platform.MAC,
            reduce)
        .settle();
  }

  private static List<String> lines(Headless<Pad.Model, Pad.Msg> app, String start, String inside) {
    return app.dump().lines().filter(l -> l.startsWith(start) && l.contains(inside)).toList();
  }

  @Example
  void aMenuPopsInAndFadesOut() {
    var app = app(false);
    app.send(new Menus.ShowMenu(new Menus.Plus(), new Anchor(300, 300, 1300, 820))).settle();
    assertThat(lines(app, "layer", "key:menu"))
        .singleElement()
        .satisfies(l ->
            assertThat(l)
                .matches(".*opacity=0 offset=-[0-9.]+,-[0-9.]+ scale=0\\.97")); // grows from its
    // top-left corner
    app.advance(Duration.ofMillis(60));
    assertThat(lines(app, "layer", "key:menu"))
        .singleElement()
        .satisfies(l -> assertThat(l).doesNotContain("opacity=0 "));
    app.idle();
    assertThat(lines(app, "layer", "key:menu")).isEmpty();
    app.send(new Menus.CloseMenu()).settle();
    assertThat(app.state().menu()).isEmpty();
    assertThat(lines(app, "ghost", "key:menu")).singleElement();
    app.idle();
    assertThat(lines(app, "ghost", "")).isEmpty();
  }

  @Example
  void thePaletteAndADialogComeInAndGo() {
    var app = app(false);
    app.key("shift-mod-p").settle();
    assertThat(lines(app, "layer", "key:palette")).anyMatch(l -> l.contains("scale=0.97"));
    app.key("escape").settle().idle();
    app.send(new Settings.Show(Settings.Section.MODEL)).settle();
    assertThat(lines(app, "layer", "key:dialog")).hasSize(2); // the scrim and the panel
    app.idle().send(new Harness.CloseDialog()).settle();
    assertThat(lines(app, "ghost", "key:dialog")).hasSize(2);
    app.idle();
    assertThat(lines(app, "ghost", "")).isEmpty();
  }

  @Example
  void aNotificationSlidesInFromTheRight() {
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            new WorkingStatusTest.IdleAgent() {
              @Override
              public boolean ready() {
                return false;
              }
            });
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 820),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle();
    app.type("hello").key("enter").settle();
    assertThat(app.dump()).contains("Set up a model first");
    assertThat(lines(app, "layer", "key:toasts"))
        .singleElement()
        .satisfies(l -> assertThat(l).endsWith("opacity=0 offset=16,0"));
    app.idle();
    assertThat(lines(app, "layer", "key:toasts")).isEmpty();
  }

  @Example
  void withReducedMotionLayersAppearAndGoAtOnce() {
    var app = app(true);
    app.send(new Menus.ShowMenu(new Menus.Plus(), new Anchor(300, 300, 1300, 820))).settle();
    assertThat(lines(app, "layer", "key:menu")).isEmpty();
    app.send(new Menus.CloseMenu()).settle();
    assertThat(lines(app, "ghost", "")).isEmpty();
  }
}
