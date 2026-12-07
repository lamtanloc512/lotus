package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.Pad.Model;
import lotus.pad.Pad.Msg;
import net.jqwik.api.Example;

/**
 * A folder that goes away (a removed worktree, a deleted folder) leaves the panel quietly; only the
 * open folder itself going says so, once, and a notification's long message never pushes its close
 * button out of the card.
 */
class VanishedFolderTest {

  private static Headless<Model, Msg> start(Path root) {
    return Headless.start(
            Lotuspad.program(root, Theme.light()),
            Size.of(1200, 800),
            TextMeasurer.monospace(),
            Platform.MAC)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .settle();
  }

  private static void delete(Path p) throws Exception {
    try (Stream<Path> walk = Files.walk(p)) {
      walk.sorted(Comparator.reverseOrder()).forEach(x -> x.toFile().delete());
    }
  }

  @Example
  void aSubfolderThatGoesLeavesThePanelWithoutANotification() throws Exception {
    var root = Files.createTempDirectory("vanish");
    var sub = Files.createDirectories(root.resolve("gone/inner"));
    Files.writeString(sub.resolve("a.txt"), "a");
    var app = start(root);
    app.send(new Pad.Toggle(root.resolve("gone"))).settle();
    app.send(new Pad.Toggle(sub)).settle();
    assertThat(app.state().listings()).containsKeys(root.resolve("gone"), sub);
    delete(root.resolve("gone"));
    app.send(new Pad.Changed(java.util.Set.of(root, root.resolve("gone"), sub))).settle();
    assertThat(app.state().listings()).doesNotContainKeys(root.resolve("gone"), sub);
    assertThat(app.state().expanded()).noneMatch(p -> p.startsWith(root.resolve("gone")));
    assertThat(app.state().toasts().shown()).isEmpty();
    delete(root);
  }

  @Example
  void theOpenFolderGoingSaysSoOnceAsAWarning() throws Exception {
    var root = Files.createTempDirectory("vanish-root");
    Files.writeString(root.resolve("a.txt"), "a");
    var app = start(root);
    delete(root);
    app.send(new Pad.Changed(java.util.Set.of(root))).settle();
    app.send(new Pad.Changed(java.util.Set.of(root))).settle();
    assertThat(app.state().toasts().shown())
        .singleElement()
        .satisfies(t -> {
          assertThat(t.tone()).isEqualTo(lotus.kit.Kit.Tone.WARNING);
          assertThat(t.title()).isEqualTo(root.getFileName() + " is gone");
        });
  }

  @Example
  void aLongMessageKeepsTheCloseButtonInsideTheCard() throws Exception {
    var root = Files.createTempDirectory("toast");
    var app = start(root);
    var path =
        "EzyAbstractSocketServerBootstrapWithAVeryLongNameThatHasNoPlaceToBreakAtAll.java"; // one
    // word
    // wider
    // than
    // the
    // card
    var shown =
        Toasts.show(
                app.state(), lotus.kit.Kit.Tone.ERROR, "Cannot list integrate-open-source", path)
            .state();
    // measured by Skia, whose line breaker finds no break inside the long segment
    var skia = lotus.render.SkiaText.of(Theme.light().fonts().sans());
    var shot =
        Headless.start(
                new lotus.api.Program<Model, Msg>(
                    shown,
                    lotus.api.Cmd.none(),
                    (m, ui) -> PadView.view(m, ui, Theme.light(), PadView.Chrome.PLAIN),
                    (m, msg) -> lotus.api.Next.of(m)),
                Size.of(1200, 800),
                skia,
                Platform.MAC)
            .settle();
    // the card: the box with a set width that holds the close button
    java.util.function.Predicate<LayoutBox<Msg>> isClose =
        b ->
            b.content() instanceof lotus.api.Node.Box<?> x
                && x.handlers().stream()
                    .anyMatch(h ->
                        h instanceof lotus.api.Handler.OnPress<?> p
                            && p.message() instanceof Toasts.Close);
    var card =
        find(
                shot.measured().root(),
                b ->
                    b.content() instanceof lotus.api.Node.Box<?> x
                        && x.style().width().isPresent()
                        && x.style().width().getAsDouble() > 200
                        && b.children().stream().anyMatch(isClose))
            .orElseThrow();
    var close = card.children().stream().filter(isClose).findFirst().orElseThrow();
    var message =
        find(card, b -> b.content() instanceof lotus.api.Node.Text<?> t && t.content().equals(path))
            .orElseThrow();
    assertThat(message.bounds().x() + message.bounds().width())
        .isLessThanOrEqualTo(close.bounds().x());
    skia.close();
    assertThat(close.bounds().x() + close.bounds().width())
        .isLessThanOrEqualTo(card.bounds().x() + card.bounds().width());
    delete(root);
  }

  private static java.util.Optional<LayoutBox<Msg>> find(
      LayoutBox<Msg> b, java.util.function.Predicate<LayoutBox<Msg>> p) {
    if (p.test(b)) {
      return java.util.Optional.of(b);
    }
    for (var c : b.children()) {
      var f = find(c, p);
      if (f.isPresent()) {
        return f;
      }
    }
    return java.util.Optional.empty();
  }
}
