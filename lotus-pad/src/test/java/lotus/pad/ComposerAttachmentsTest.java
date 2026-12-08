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
import lotus.api.Handler;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Kit;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The composer shows a chip for each file its draft mentions: a picture itself, a file its name.
 */
class ComposerAttachmentsTest {

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("composer");
    Files.writeString(root.resolve("Greeting.java"), "class Greeting {\n}\n");
    Files.write(root.resolve("logo.png"), AgentFilesTest.PNG);
  }

  @AfterTry
  void clean() throws IOException {
    try (var files = Files.walk(root)) {
      files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Pad.Model, Pad.Msg> start() {
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            new AgentFilesTest.Making(),
            p -> {},
            Pad.Watcher.NONE,
            new Pad.Shell() {
              @Override
              public void reveal(Path file) {}

              @Override
              public void trash(Path file) {}

              @Override
              public void copy(String text) {}

              @Override
              public void browse(String uri) {}
            },
            List::of);
    return Headless.start(
            Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1500, 900),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle()
        .send(new Harness.ShowView(Harness.View.AGENT))
        .settle();
  }

  private static List<LayoutBox<Pad.Msg>> find(
      LayoutBox<Pad.Msg> box, Predicate<LayoutBox<Pad.Msg>> test) {
    var out = new ArrayList<LayoutBox<Pad.Msg>>();
    if (test.test(box)) {
      out.add(box);
    }
    for (var c : box.children()) {
      out.addAll(find(c, test));
    }
    return out;
  }

  /** The picture chips' thumbnails, 40×40: a file's glyph is a 16 wide picture too. */
  private static int thumbnails(Headless<Pad.Model, Pad.Msg> app) {
    return find(
            app.measured().root(),
            b ->
                b.content() instanceof Node.Picture<Pad.Msg> p
                    && p.fit() == Node.Picture.Fit.SCALE_DOWN
                    && p.style().width().orElse(0) == 40)
        .size();
  }

  /** The chips drawn in the composer's text: a pill behind each mention of a file. */
  private static int pills(Headless<Pad.Model, Pad.Msg> app) {
    return app.overlay().editors().values().stream().mapToInt(v -> v.pills().size()).sum();
  }

  /** The chips above the text: one pressable row per mention that leads to a file. */
  private static int chips(Headless<Pad.Model, Pad.Msg> app) {
    return find(
            app.measured().root(),
            b ->
                b.content() instanceof Node.Box<Pad.Msg> x
                    && x.handlers().stream()
                        .anyMatch(h ->
                            h instanceof Handler.OnPress<?> p
                                && p.message() instanceof Harness.OpenFile))
        .size();
  }

  @Example
  void aPictureIsAChipAboveTheTextAndAFileAChipInIt() {
    var app = start();
    app.type("@logo.png @Greeting.java ").settle();
    assertThat(app.state().harness().draft()).isEqualTo("@logo.png @Greeting.java ");
    assertThat(thumbnails(app)).isEqualTo(1);
    assertThat(chips(app)).isEqualTo(1);
    assertThat(composerText(app)).isEqualTo("@Greeting.java ");
    assertThat(pills(app)).isEqualTo(1);

    app.send(new Harness.Draft("@logo.png ")).settle();
    assertThat(thumbnails(app)).isEqualTo(1);
    assertThat(pills(app)).isZero();
  }

  @Example
  void pastedImageHasOnlyAThumbnailInTheComposerAndSurvivesTextEdits() throws IOException {
    var picture = Files.write(root.resolve("Pasted picture.png"), AgentFilesTest.PNG);
    var app = start();
    app.type("Compare ").settle().send(new Harness.PasteFiles(List.of(picture))).settle();
    assertThat(thumbnails(app)).isEqualTo(1);
    assertThat(composerText(app)).isEqualTo("Compare ");

    app.type("this ").settle().type("image").settle();
    assertThat(composerText(app)).isEqualTo("Compare this image");
    var request = Harness.request(app.state().harness().draft());
    assertThat(request).isEqualTo("Compare this image @\"Pasted picture.png\"");

    var remove =
        find(
                app.measured().root(),
                b ->
                    b.content() instanceof Node.Box<Pad.Msg> box
                        && box.handlers().stream()
                            .anyMatch(handler ->
                                handler instanceof Handler.OnPress<?> press
                                    && press
                                        .message()
                                        .equals(
                                            new Harness.Draft(
                                                app.state().harness().session().id(),
                                                "Compare this image"))))
            .getFirst()
            .bounds()
            .center();
    app.click(remove.x(), remove.y()).settle();
    assertThat(thumbnails(app)).isZero();
    assertThat(app.state().harness().draft()).isEqualTo("Compare this image");
  }

  @Example
  void aFileMentionStaysWhereItWasWrittenAsAChip() {
    var app = start();
    app.type("fix @Greeting.java ").settle();
    assertThat(chips(app)).isZero();
    assertThat(pills(app)).isEqualTo(1);
    assertThat(composerText(app)).isEqualTo("fix @Greeting.java ");
    app.type("now").settle().type("!").settle();
    assertThat(composerText(app)).isEqualTo("fix @Greeting.java now!");
    assertThat(Harness.request(app.state().harness().draft())).isEqualTo("fix @Greeting.java now!");
  }

  @Example
  void mentionsKeepTheOrderTheyWereWrittenIn() throws IOException {
    Files.writeString(root.resolve("README.md"), "read me\n");
    var app = start();
    app.type("bump @logo.png in @Greeting.java and @README.md ").settle();
    assertThat(composerText(app)).isEqualTo("bump in @Greeting.java and @README.md ");
    assertThat(pills(app)).isEqualTo(2);
  }

  @Example
  void aMentionOfNoFileIsNoChip() {
    var app = start();
    app.type("see @Nothing.java please").settle();
    assertThat(pills(app)).isZero();
    assertThat(composerText(app)).isEqualTo("see @Nothing.java please");
  }

  @Example
  void theBubbleShowsAMentionedFileWhereItWasWritten() {
    var said = HarnessView.said("fix @Greeting.java now", root, Kit.of(Theme.light()));
    var texts = new ArrayList<String>();
    collect(said, texts);
    assertThat(String.join("", texts)).contains("fix").contains("@Greeting.java").contains("now");
    assertThat(String.join("", texts)).doesNotContain("`");
  }

  private static void collect(Node<Pad.Msg> node, List<String> out) {
    switch (node) {
      case Node.Text<Pad.Msg> t -> out.add(t.content());
      case Node.Box<Pad.Msg> b -> b.children().forEach(c -> collect(c, out));
      case Node.Keyed<Pad.Msg> k -> collect(k.node(), out);
      default -> {}
    }
  }

  private static String composerText(Headless<Pad.Model, Pad.Msg> app) {
    var box =
        find(
                app.measured().root(),
                b ->
                    b.node() instanceof Node.Keyed<Pad.Msg> keyed
                        && keyed.key().value().toString().startsWith("composer-text"))
            .getFirst();
    return ((Node.Editor<Pad.Msg>) box.content()).text().toString();
  }
}
