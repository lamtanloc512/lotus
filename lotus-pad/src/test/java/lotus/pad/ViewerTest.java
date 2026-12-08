package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import lotus.api.Anchor;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.MenuEntry;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.files.Disk;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Lotuspad opens pictures and files it cannot show in tabs of their own, headless, on a temporary
 * folder.
 */
class ViewerTest {

  private Path root;
  private final List<String> shell = new ArrayList<>();

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("lotuspad-viewer");
    Files.write(root.resolve("bands.png"), bands(60, 30));
    Files.write(
        root.resolve("lib.jar"),
        new byte[] {'P', 'K', 3, 4, 20, 0, 8, 0, 0, (byte) 0xFF, (byte) 0xFE, 0});
    Files.writeString(root.resolve("notes.txt"), "alpha\nbeta\n");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  /** A {@code w} by {@code h} PNG of three vertical bands: red, green, blue. */
  static byte[] bands(int w, int h) throws IOException {
    var picture = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
    int[] colours = {0xFFE03010, 0xFF20A040, 0xFF2050E0};
    for (int x = 0; x < w; x++) {
      for (int y = 0; y < h; y++) {
        picture.setRGB(x, y, colours[Math.min(2, x * 3 / w)]);
      }
    }
    var out = new ByteArrayOutputStream();
    ImageIO.write(picture, "png", out);
    return out.toByteArray();
  }

  private Headless<Pad.Model, Pad.Msg> pad() {
    var recording =
        new Pad.Shell() {
          @Override
          public void reveal(Path file) {
            shell.add("reveal " + file.getFileName());
          }

          @Override
          public void trash(Path file) {}

          @Override
          public void copy(String text) {}

          @Override
          public void open(Path file) {
            shell.add("open " + file.getFileName());
          }
        };
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            recording,
            List::of);
    return Headless.start(
            Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1200, 800),
            TextMeasurer.monospace(),
            Platform.MAC)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .settle();
  }

  private static Pad.Picture picture(Headless<Pad.Model, Pad.Msg> app) {
    return (Pad.Picture) app.state().tab().orElseThrow();
  }

  @Example
  void aPictureOpensInATabAndTheStatusBarSaysWhatIsTrueOfIt() throws IOException {
    var app = pad().press("bands.png").settle();
    var dump = app.dump();
    assertThat(dump).contains("picture png 60x30 fit=scale-down").doesNotContain("editor ");
    assertThat(dump)
        .contains(
            "text \"60 \u00d7 30 pixels\"",
            "text \"PNG\"",
            "text \"" + PadView.size(Files.size(root.resolve("bands.png"))) + "\"");
    assertThat(dump).doesNotContain("text \"UTF-8\"", "text \"LF\"", "text \"1:1\"", "Spaces:");
    assertThat(app.state().toasts().shown()).isEmpty();
    assertThat(app.state().doc()).as("no text to edit").isEmpty();
    assertThat(app.state().tab().orElseThrow().preview()).as("one click: the preview tab").isTrue();
  }

  @Example
  void aFileLotuspadCannotShowSaysSoAndOffersTheSystemsAppAndTheFinder() {
    var app = pad().press("lib.jar").settle();
    var dump = app.dump();
    assertThat(app.state().toasts().shown()).as("no error notification").isEmpty();
    assertThat(dump)
        .contains(
            "text \"lib.jar\"",
            "text \"" + Disk.CANNOT_SHOW + "\"",
            "text \"12 bytes\"",
            "text \"Open with Default App\"");
    var finder = Platform.current() == Platform.MAC ? "Reveal in Finder" : "Show in Folder";
    assertThat(dump).contains("text \"" + finder + "\"");
    app.press("Open with Default App").settle().press(finder).settle();
    assertThat(shell).containsExactly("open lib.jar", "reveal lib.jar");
    assertThat(app.dump()).contains("text \"12 bytes\"").doesNotContain("text \"UTF-8\"");
  }

  @Example
  void whatAFileHoldsDecidesNotItsName() throws IOException {
    Files.writeString(root.resolve("fake.png"), "not a picture\n");
    Files.write(root.resolve("picture.txt"), bands(9, 6));
    Files.writeString(
        root.resolve("icon.svg"),
        "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"8\" height=\"8\"/>\n");
    var app = pad().send(new Pad.Open(root.resolve("fake.png"), true)).settle();
    assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("not a picture\n");
    app.send(new Pad.Open(root.resolve("picture.txt"), true)).settle();
    assertThat(app.dump()).contains("picture png 9x6");
    app.send(new Pad.Open(root.resolve("icon.svg"), true)).settle();
    assertThat(app.state().doc()).as("an SVG is text").isPresent();
    assertThat(app.dump()).contains("text \"1:1\"");
  }

  @Example
  void aPictureChangedOnDiskIsShownAgainAndAnUnchangedOneKeepsItsImage() throws IOException {
    var app = pad().send(new Pad.Open(root.resolve("bands.png"), true)).settle();
    var before = picture(app).image();
    app.send(new Pad.Changed(Set.of(root))).settle(); // a sibling changed: the bytes are the same
    assertThat(picture(app).image())
        .as("the same instance: its pixels stay decoded")
        .isSameAs(before);
    Files.write(root.resolve("bands.png"), bands(20, 10));
    app.send(new Pad.Changed(Set.of(root))).settle();
    assertThat(app.dump()).contains("picture png 20x10").contains("text \"20 \u00d7 10 pixels\"");
    assertThat(picture(app).preview()).as("still a kept tab").isFalse();
    Files.writeString(root.resolve("bands.png"), "now text\n");
    app.send(new Pad.Changed(Set.of(root))).settle();
    assertThat(app.state().doc().orElseThrow().text().toString())
        .as("a file that became text opens as text")
        .isEqualTo("now text\n");
  }

  @Example
  void saveFindGoToLineAndFormatLeaveAPictureAlone() throws IOException {
    var bytes = Files.readAllBytes(root.resolve("bands.png"));
    var app = pad().send(new Pad.Open(root.resolve("bands.png"), true)).settle();
    app.key("mod-s").settle().key("mod-shift-s").settle();
    assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
    app.key("mod-f").frame();
    assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
    app.key(TestKeys.of("go.line")).frame();
    assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
    app.key(TestKeys.of("code.format")).settle().key("mod-shift-o").settle();
    app.send(Pad.Edit.of("typed into nothing"))
        .send(new Pad.FindNext())
        .send(new Pad.ReplaceAll())
        .settle();
    assertThat(Files.readAllBytes(root.resolve("bands.png"))).isEqualTo(bytes);
    assertThat(app.state().toasts().shown()).isEmpty();
    assertThat(app.state().tab().orElseThrow()).isInstanceOf(Pad.Picture.class);
    assertThat(app.state().notice()).doesNotContain("Saving", "Saved");
  }

  @Example
  void aFindBarOpenOnTextHidesOverAPicture() {
    var app =
        pad().send(new Pad.Open(root.resolve("notes.txt"), true)).settle().key("mod-f").frame();
    assertThat(app.dump()).contains("placeholder=\"Find\"");
    app.send(new Pad.Open(root.resolve("bands.png"), true)).settle();
    assertThat(app.dump()).doesNotContain("placeholder=\"Find\"");
  }

  @Example
  void tabsOfPicturesCloseSwitchPinAndQuitLikeAnyOther() {
    var quits = new AtomicInteger();
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.light(), quits::incrementAndGet),
                Size.of(1200, 800),
                TextMeasurer.monospace(),
                Platform.MAC)
            .send(new Harness.ShowView(Harness.View.EDITOR))
            .settle();
    app.send(new Pad.Open(root.resolve("notes.txt"), true))
        .send(new Pad.Open(root.resolve("bands.png"), true))
        .send(new Pad.Open(root.resolve("lib.jar"), true))
        .settle();
    assertThat(app.state().docs())
        .extracting(Pad.Tab::name)
        .containsExactly("notes.txt", "bands.png", "lib.jar");
    app.key(TestKeys.of("view.tab-1")).frame();
    assertThat(app.dump()).contains("editor ");
    app.key(TestKeys.of("view.tab-2")).frame();
    assertThat(app.dump()).contains("picture png");
    app.send(new Menus.Pin(1, true)).settle();
    assertThat(app.state().docs().getFirst().name()).isEqualTo("bands.png");
    assertThat(app.state().docs().getFirst().pinned()).isTrue();
    var menu =
        Menus.entries(app.state(), new Menus.Menu(new Anchor(10, 10, 1200, 800), new Menus.Tab(0)));
    assertThat(menu)
        .filteredOn(e -> e instanceof MenuEntry.Item<Pad.Msg>)
        .extracting(e -> ((MenuEntry.Item<Pad.Msg>) e).label())
        .contains(
            "Close",
            "Close Others",
            "Copy Path",
            "Unpin Tab",
            Platform.current() == Platform.MAC ? "Reveal in Finder" : "Show in Folder");
    app.send(new Menus.CloseAll()).settle();
    assertThat(app.state().docs()).extracting(Pad.Tab::name).containsExactly("bands.png");
    app.key("mod-w").settle();
    assertThat(app.state().docs()).isEmpty();
    app.send(new Pad.Open(root.resolve("bands.png"), true)).settle().key("mod-q").settle();
    assertThat(quits.get()).as("a picture has nothing unsaved").isEqualTo(1);
  }

  @Example
  void aClosedPictureIsNoLongerHeldSoItsPixelsCanBeFreed() throws Exception {
    var app = pad().send(new Pad.Open(root.resolve("bands.png"), true)).settle();
    var held = new WeakReference<>(picture(app).image());
    app.key("mod-w").settle().frame();
    assertThat(app.state().docs()).isEmpty();
    assertThat(app.dump())
        .doesNotContain("picture png 60x30"); // the panel's file icons are pictures too
    for (int i = 0; i < 100 && held.get() != null; i++) {
      System.gc();
      Thread.sleep(10);
    }
    assertThat(held.get()).as("nothing in the app holds the closed picture").isNull();
    app.send(new Pad.Open(root.resolve("bands.png"), true)).settle();
    assertThat(app.dump()).contains("picture png 60x30");
  }

  @Example
  void aPictureOverTheLimitSaysSoInsteadOfOpening() throws IOException {
    var header =
        ByteBuffer.allocate(64)
            .put(
                new byte[] {
                  (byte) 0x89,
                  'P',
                  'N',
                  'G',
                  '\r',
                  '\n',
                  0x1A,
                  '\n',
                  0,
                  0,
                  0,
                  13,
                  'I',
                  'H',
                  'D',
                  'R'
                })
            .putInt(10_000)
            .putInt(10_000)
            .array();
    Files.write(root.resolve("huge.png"), header);
    var app = pad().send(new Pad.Open(root.resolve("huge.png"), true)).settle();
    assertThat(app.state().tab().orElseThrow()).isInstanceOf(Pad.Other.class);
    assertThat(app.dump())
        .contains("10000 \u00d7 10000 pixels, more than the 50 million Lotuspad shows.");
  }

  @Example
  void aFileThatCannotBeReadStillReportsTheError() {
    var app = pad().send(new Pad.Open(root.resolve("gone.png"), true)).settle();
    assertThat(app.state().docs()).isEmpty();
    assertThat(app.state().toasts().shown())
        .extracting(Toasts.Toast::title)
        .containsExactly("Could not open gone.png");
  }

  @Example
  void sizesReadAsPeopleSayThem() {
    assertThat(PadView.size(1)).isEqualTo("1 byte");
    assertThat(PadView.size(812)).isEqualTo("812 bytes");
    assertThat(PadView.size(4300)).isEqualTo("4.2 KB");
    assertThat(PadView.size(52L << 20)).isEqualTo("52 MB");
    assertThat(PadView.size(3L << 30)).isEqualTo("3.0 GB");
  }
}
