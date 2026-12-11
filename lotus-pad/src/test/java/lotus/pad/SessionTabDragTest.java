package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lotus.api.Drag;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Point;
import lotus.core.Scrolling;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * A session tab dragged along the tabs beside the code shows where it would land and, let go on
 * another pill, takes its place; a click still shows its session. The Agent view has no session
 * tabs: its sessions are in its sidebar (ADR 0124).
 */
class SessionTabDragTest {

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("session-tab-drag");
  }

  @AfterTry
  void clean() throws IOException {
    try (var files = Files.walk(root)) {
      files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Pad.Model, Pad.Msg> pad() {
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, new MentionPopupTest.Keeping());
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1400, 820),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle()
            .send(new Harness.ShowView(Harness.View.AGENT))
            .settle();
    app.send(new Harness.NewSession()).settle().send(new Harness.NewSession()).settle();
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    if (!app.state().harness().layout().right()) {
      app.send(new Harness.ToggleRight()).settle();
    }
    // a wide panel beside the code, so its strip shows every tab
    app.resize(Size.of(2000, 820)).settle();
    float x = 2000 - 411;
    app.down(x, 400).hover(x - 400, 400).hover(x - 700, 400).up(x - 700, 400).settle();
    return app;
  }

  /** The middle of the node keyed {@code key}, or of the shown tab's, keyed with ":shown". */
  static Point at(Headless<Pad.Model, Pad.Msg> app, String key) {
    return middle(Scrolling.copy(app.overlay().placed()).root(), key);
  }

  private static <M> Point middle(LayoutBox<M> placed, String key) {
    var box =
        find(placed, key)
            .or(() -> find(placed, key + ":shown"))
            .orElseThrow(() -> new AssertionError("no node keyed " + key));
    var b = box.bounds();
    return Point.of(b.x() + b.width() / 2, b.y() + b.height() / 2);
  }

  private static <M> Optional<LayoutBox<M>> find(LayoutBox<M> box, String key) {
    if (box.node() instanceof Node.Keyed<M> k && k.key().value().equals(key)) {
      return Optional.of(box);
    }
    for (var c : box.children()) {
      var f = find(c, key);
      if (f.isPresent()) {
        return f;
      }
    }
    return Optional.empty();
  }

  @Example
  void aTabDroppedOnAnotherTakesItsPlaceAndTheShownOneStaysShown() {
    var app = pad();
    var tabs = app.state().harness().layout().tabs();
    assertThat(tabs).hasSize(3);
    var shown = app.state().harness().session().id();
    var first = tabs.get(0);
    var last = tabs.get(2);

    var from = at(app, PadView.sessionKey(first));
    var onto = at(app, PadView.sessionKey(last));
    app.down(from.x(), from.y()).hover(from.x() + 20, from.y()).settle();
    assertThat(app.state().harness().drop()).contains(new Harness.TabDrop(first, Optional.empty()));
    app.hover(onto.x(), onto.y()).settle();
    assertThat(app.state().harness().drop())
        .contains(new Harness.TabDrop(first, Optional.of(last)));
    assertThat(app.dump()).contains("drop-" + PadView.sessionKey(last));
    app.up(onto.x(), onto.y()).settle();

    var h = app.state().harness();
    assertThat(h.drop()).isEmpty();
    assertThat(h.layout().tabs()).containsExactly(tabs.get(1), last, first);
    assertThat(h.session().id()).isEqualTo(shown);
    assertThat(app.dump()).doesNotContain("drop-session-tab-");
  }

  @Example
  void theSessionsBesideTheCodeDragToo() {
    var app = pad();
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    if (!app.state().harness().layout().right()) {
      app.send(new Harness.ToggleRight()).settle();
    }
    app.send(new Harness.PickSession(0)).settle();
    var tabs = app.state().harness().layout().tabs();
    var from = at(app, PadView.sessionKey(tabs.get(0)) + ":shown");
    var onto = at(app, PadView.sessionKey(tabs.get(1)));
    app.down(from.x(), from.y()).hover(from.x() + 20, from.y()).settle();
    app.hover(onto.x(), onto.y()).settle();
    assertThat(app.dump()).contains("drop-" + PadView.sessionKey(tabs.get(1)));
    app.up(onto.x(), onto.y()).settle();
    assertThat(app.state().harness().layout().tabs())
        .containsExactly(tabs.get(1), tabs.get(0), tabs.get(2));
    assertThat(app.state().harness().session().id()).isEqualTo(tabs.get(0));
  }

  @Example
  void aClickStillShowsItsSession() {
    var app = pad();
    var tabs = app.state().harness().layout().tabs();
    var p = at(app, PadView.sessionKey(tabs.get(0)));
    app.click(p.x(), p.y()).settle();
    assertThat(app.state().harness().session().id()).isEqualTo(tabs.get(0));
    assertThat(app.state().harness().layout().tabs()).isEqualTo(tabs);
    assertThat(app.state().harness().drop()).isEmpty();
  }

  @Example
  void aTabLetGoOverNoOtherPillStaysWhereItWas() {
    var app = pad();
    var tabs = List.copyOf(app.state().harness().layout().tabs());
    var from = at(app, PadView.sessionKey(tabs.get(1)));
    app.down(from.x(), from.y()).hover(from.x(), from.y() + 300).settle();
    app.up(from.x(), from.y() + 300).settle();
    assertThat(app.state().harness().layout().tabs()).isEqualTo(tabs);
    assertThat(app.state().harness().drop()).isEmpty();
  }

  @Example
  void aDragWhoseEndNeverCameIsOverOnceATabIsPickedOrClosed() {
    var app = pad();
    var tabs = List.copyOf(app.state().harness().layout().tabs());
    var moving =
        new Drag(
            Drag.Phase.MOVE,
            30,
            0,
            30,
            5,
            Drag.Room.NONE,
            List.of(PadView.sessionKey(tabs.get(1))));
    app.send(new Harness.DragSession(tabs.get(0), moving)).settle();
    assertThat(app.dump()).contains("drop-" + PadView.sessionKey(tabs.get(1)));
    app.send(new Harness.PickSession(1)).settle();
    assertThat(app.state().harness().drop()).isEmpty();
    assertThat(app.dump()).doesNotContain("drop-session-tab-");
    assertThat(app.state().harness().layout().tabs()).isEqualTo(tabs);

    app.send(new Harness.DragSession(tabs.get(0), moving)).settle();
    app.send(new Harness.CloseTab(tabs.get(2))).settle();
    assertThat(app.state().harness().drop()).isEmpty();
  }
}
