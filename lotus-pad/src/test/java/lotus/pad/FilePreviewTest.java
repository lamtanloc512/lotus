package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.offset;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Cursor;
import lotus.api.Handler;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Selection;
import lotus.api.Style;
import lotus.api.TextRange;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Point;
import lotus.core.Rect;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.FilePreview;
import lotus.pad.lsp.Lsp;
import lotus.pad.syntax.Languages;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import org.assertj.core.data.Offset;

/** The Agent view's right-hand panel shows the files opened in it, beside the conversation. */
class FilePreviewTest {

  private static final String GREETING = "class Greeting {\n    String text = \"old\";\n}\n";

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("filepreview");
    Files.writeString(root.resolve("Greeting.java"), GREETING);
    var lines = new StringBuilder();
    for (int i = 1; i <= 400; i++) {
      lines.append("line ").append(i).append('\n');
    }
    Files.writeString(root.resolve("Long.txt"), lines.toString());
    Files.write(root.resolve("logo.png"), AgentFilesTest.PNG);
  }

  @AfterTry
  void clean() throws IOException {
    try (var files = Files.walk(root)) {
      files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Pad.Model, Pad.Msg> start(AgentFilesTest.Making port, int width, int height) {
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            port,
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
            Size.of(width, height),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle();
  }

  private Headless<Pad.Model, Pad.Msg> start() {
    return start(new AgentFilesTest.Making(), 1500, 900);
  }

  private Headless<Pad.Model, Pad.Msg> asked(String reply) {
    var port = new AgentFilesTest.Making();
    port.reply = reply;
    return start(port, 1500, 900).type("Make Fresh").key("enter").settle();
  }

  private static FilePreview preview(Headless<Pad.Model, Pad.Msg> app) {
    var h = app.state().harness();
    return h.layout().chat().preview(h.session().id());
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

  private static Optional<LayoutBox<Pad.Msg>> viewerBox(Headless<Pad.Model, Pad.Msg> app) {
    return find(
            app.measured().root(),
            b -> b.content() instanceof Node.Editor<Pad.Msg> e && e.assist().readOnly())
        .stream()
        .findFirst();
  }

  /** The read-only editor the panel shows. */
  @SuppressWarnings("unchecked")
  static Node.Editor<Pad.Msg> editor(Headless<Pad.Model, Pad.Msg> app) {
    return (Node.Editor<Pad.Msg>)
        viewerBox(app)
            .orElseThrow(() -> new AssertionError("no viewer editor in the tree"))
            .content();
  }

  private static boolean shows(Headless<Pad.Model, Pad.Msg> app, String text) {
    return app.dump().contains("text \"" + text + "\"");
  }

  private static float panelWidth(Headless<Pad.Model, Pad.Msg> app) {
    var panels =
        find(
            app.measured().root(),
            b -> b.content() instanceof Node.Box<Pad.Msg> x && x.style().shrinkTo().isPresent());
    return panels.getLast().bounds().width();
  }

  private static float contentWidth(Headless<Pad.Model, Pad.Msg> app) {
    return find(
            app.measured().root(),
            b ->
                b.content() instanceof Node.Box<Pad.Msg> x
                    && x.style().width().isPresent()
                    && x.style().width().getAsDouble() == PadView.CONTENT_BASIS
                    && x.style().grow().orElse(0) > 0)
        .getFirst()
        .bounds()
        .width();
  }

  @Example
  void aLinkInAReplyOpensTheFileInATabAndTheConversationStays() {
    var app = asked("See [the greeting](Greeting.java).");
    assertThat(app.state().harness().layout().right()).isFalse();
    app.press("the ").settle();
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.AGENT);
    assertThat(app.state().harness().layout().right()).isTrue();
    assertThat(preview(app).tabs())
        .extracting(FilePreview.Tab::path)
        .containsExactly("Greeting.java");
    assertThat(shows(app, "Overview")).isTrue();
    assertThat(shows(app, "Greeting.java")).isTrue();
    assertThat(editor(app).text().toString()).startsWith("class Greeting {");
    assertThat(editor(app).assist().readOnly()).isTrue();
    assertThat(app.state().docs()).isEmpty();
  }

  /**
   * A command-click on a link opens its file in the editor with the element the link names
   * selected.
   */
  @Example
  void aCommandClickOnALinkOpensTheEditorWithTheElementSelected() {
    var app = asked("The field is [Greeting.text](Greeting.java:2).");
    app.holdCommand().press("Greeting.").release().settle(); // a fragment of the link
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
    var d = app.state().doc().orElseThrow();
    assertThat(d.name()).isEqualTo("Greeting.java");
    var found = app.state().found().orElseThrow();
    assertThat(d.text().toString().substring(found.start(), found.end())).isEqualTo("text");
    assertThat(Lsp.pos(d.text(), found.start()).line()).isEqualTo(1);
    // a plain click still shows it beside the conversation
    app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
    app.press("Greeting.").settle();
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.AGENT);
    assertThat(preview(app).tabs()).extracting(FilePreview.Tab::path).contains("Greeting.java");
  }

  /**
   * With the file open, the element is selected at once; a link with no line finds the name's first
   * use.
   */
  @Example
  void aLinkWithNoLineSelectsTheNamesFirstUse() {
    var app = start();
    app.send(new Harness.OpenChatLink("Greeting.java", "Greeting", true)).settle();
    var d = app.state().doc().orElseThrow();
    var found = app.state().found().orElseThrow();
    assertThat(d.text().toString().substring(found.start(), found.end())).isEqualTo("Greeting");
    app.send(new Harness.OpenChatLink("Greeting.java:3", "", true)).settle();
    found = app.state().found().orElseThrow();
    assertThat(
            app.state().doc().orElseThrow().text().toString().substring(found.start(), found.end()))
        .isEqualTo("}");
  }

  @Example
  void aCommandClickOnAFolderOpensItInTheFolderPanel() throws IOException {
    var deep = Files.createDirectories(root.resolve("src/main/app"));
    Files.writeString(deep.resolve("Main.java"), "class Main {}\n");
    var app = start();
    app.send(new Harness.OpenChatLink("src/main/app/", "app", true)).settle();
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
    assertThat(app.state().expanded())
        .contains(root.resolve("src"), root.resolve("src/main"), deep);
    assertThat(app.state().docs()).noneMatch(d -> d.path().filter(deep::equals).isPresent());
    assertThat(app.dump()).contains("text \"Main.java\"");
  }

  @Example
  void aLinkWithALineRevealsAndMarksItThenLetsGo() {
    var app = start();
    app.send(new Harness.OpenChatLink("Long.txt:12")).settle();
    var editor = editor(app);
    int start = editor.text().lineStart(11);
    assertThat(editor.select())
        .get()
        .extracting(Selection::range)
        .isEqualTo(new TextRange(start, start));
    assertThat(editor.marks()).containsExactly(new TextRange(start, editor.text().lineEnd(11)));
    app.advance(Previews.MARK.plusMillis(100)).settle();
    assertThat(editor(app).marks()).isEmpty();
    assertThat(preview(app).current().orElseThrow().line()).isEmpty();

    app.send(new Harness.OpenChatLink("Long.txt#L300")).settle(); // asked again: revealed again
    assertThat(editor(app).select().orElseThrow().range().start())
        .isEqualTo(editor(app).text().lineStart(299));
  }

  @Example
  void aChangedFileOpensOnItsDiffAndSwitchesToTheFileWithItsChangedLinesMarked() {
    var app = asked("Done.");
    app.send(new Settings.Set("buffer_font_family", "Menlo"))
        .send(new Settings.Set("buffer_font_size", "18"))
        .send(new Settings.Set("buffer_font_weight", "500"))
        .send(new Settings.Set("buffer_line_height", "standard"))
        .settle();
    app.press("Greeting.java").settle(); // the turn's chip
    assertThat(preview(app).current().orElseThrow().mode()).isEqualTo(FilePreview.Mode.DIFF);
    var syntax = app.state().colours(Theme.light());
    var expected =
        Languages.highlighter(Languages.of("Greeting.java"), syntax)
            .line("\"new\"", 0)
            .tokens()
            .getFirst()
            .style()
            .color();
    var token =
        find(
                app.measured().root(),
                b ->
                    b.content() instanceof Node.Text<Pad.Msg> text
                        && text.content().equals("\"new\"")
                        && text.style().color().equals(expected))
            .getFirst();
    var diffFont = ((Node.Text<?>) token.content()).style();
    assertThat(viewerBox(app)).isEmpty();
    app.press("File").settle();
    assertThat(preview(app).current().orElseThrow().mode()).isEqualTo(FilePreview.Mode.FILE);
    assertThat(editor(app).text().toString()).contains("\"new\"");
    var fileFont = editor(app).style();
    assertThat(fileFont.fontSize()).hasValue(18);
    assertThat(diffFont)
        .extracting(Style::fontFamily, Style::fontSize, Style::fontWeight, Style::lineHeight)
        .containsExactly(
            fileFont.fontFamily(),
            fileFont.fontSize(),
            fileFont.fontWeight(),
            fileFont.lineHeight());
    assertThat(app.dump()).contains("gutterMarks=1..2=");
    app.press("Diff").settle();
    assertThat(viewerBox(app)).isEmpty();
  }

  @Example
  void previewCommentsOpenAtTheirTargetsAndSendFromOneQueue() throws IOException {
    var app = asked("Done.");
    app.press("Greeting.java").settle();
    app.send(new Harness.Draft("my unsent draft")).settle();
    assertThat(app.dump()).doesNotContain("Accept all", "Reject all", "Comment on hunk");

    app.press("Comment on file").settle();
    assertThat(review(app).focus().orElseThrow().file()).isTrue();
    app.press("Cancel").settle();
    app.key("escape").settle();

    app.press("Open in Review").settle();
    var hunk = review(app).writing().orElseThrow();
    assertThat(Review.place(hunk)).isEqualTo("Greeting.java @@ -1,3 +1,3 @@");
    assertThat(hunk.quote()).contains("-    String text", "+    String text");
    assertThat(app.dump()).contains("All changes", "Add to Queue", "No comments queued");
    app.type("Use a constant").settle().press("Add to Queue").settle();
    assertThat(app.dump()).contains("1 comment queued");
    app.key("escape").settle();

    app.clickOn("\"old\"").settle();
    assertThat(review(app).writing().orElseThrow().removed()).isTrue();
    app.type("Keep the original value").settle().press("Add to Queue").settle();
    assertThat(app.dump()).contains("2 comments queued");
    var h = app.state().harness();
    assertThat(h.session().items().stream().filter(Session.User.class::isInstance)).hasSize(1);

    app.press("Send Queue to Agent").settle();
    h = app.state().harness();
    assertThat(h.dialog()).isEmpty();
    assertThat(h.layout().chat().review(h.session().id())).isEmpty();
    assertThat(h.draft()).isEqualTo("my unsent draft");
    assertThat(
            h.session().items().stream()
                .filter(Session.User.class::isInstance)
                .map(Session.User.class::cast)
                .map(Session.User::text)
                .toList()
                .getLast())
        .contains(
            "Greeting.java:2 (a line you removed)",
            "> String text = \"old\";",
            "Keep the original value",
            "Greeting.java @@ -1,3 +1,3 @@",
            "-    String text",
            "Use a constant");
    assertThat(preview(app).shown()).contains("Greeting.java");
    assertThat(Files.readString(root.resolve("Greeting.java"))).contains("\"new\"");
  }

  @Example
  void openInReviewFromTheSecondHunkShowsThatHunkAndCanReturnToAllChanges() throws IOException {
    var app = asked("Done.");
    var before = Files.readString(root.resolve("Long.txt"));
    var after =
        before.replace("line 4\n", "First change\n").replace("line 40\n", "Second change\n");
    Files.writeString(root.resolve("Long.txt"), after);
    var id = app.state().harness().session().id();
    app.send(new Harness.Event(id, new AgentEvent.FileChanged("Long.txt", before, after)))
        .send(new Harness.OpenDiff("Long.txt"))
        .settle();

    var links =
        find(
            app.measured().root(),
            b ->
                b.content() instanceof Node.Box<Pad.Msg> box
                    && box.handlers().stream()
                        .anyMatch(h ->
                            h instanceof Handler.OnPress<?> press
                                && press.message() instanceof Review.OpenAt at
                                && !at.target().range().isEmpty()));
    assertThat(links).hasSize(2);
    var second = links.getLast().bounds();
    app.click(second.x() + second.width() / 2, second.y() + second.height() / 2).settle();

    var target = review(app).writing().orElseThrow();
    assertThat(Review.place(target)).startsWith("Long.txt @@ -37,");
    assertThat(target.quote()).contains("Second change").doesNotContain("First change");
    var body =
        find(
                app.measured().root(),
                b ->
                    b.node() instanceof Node.Keyed<Pad.Msg> k
                        && k.key().value().equals(Review.place(target)))
            .getFirst();
    assertThat(
            find(
                body,
                b ->
                    b.content() instanceof Node.Text<Pad.Msg> t
                        && t.content().contains("First change")))
        .isEmpty();
    assertThat(
            find(
                body,
                b ->
                    b.content() instanceof Node.Text<Pad.Msg> t
                        && t.content().contains("Second change")))
        .isNotEmpty();
    app.press("All changes").settle();
    assertThat(review(app).focus()).isEmpty();
  }

  @Example
  void theFileOfAChangeOpensAtItsFirstChangedLine() throws IOException {
    var app = asked("Done.");
    var before = Files.readString(root.resolve("Long.txt"));
    var after =
        before.replace("line 40\n", "First change\n").replace("line 90\n", "Second change\n");
    Files.writeString(root.resolve("Long.txt"), after);
    var id = app.state().harness().session().id();
    app.send(new Harness.Event(id, new AgentEvent.FileChanged("Long.txt", before, after)))
        .send(new Harness.OpenFile("Long.txt"))
        .settle()
        .send(new Harness.PreviewMode("Long.txt", FilePreview.Mode.FILE))
        .settle();
    var editor = editor(app);
    assertThat(editor.select().orElseThrow().range().start())
        .isEqualTo(editor.text().lineStart(39));
  }

  private static Review.Open review(Headless<Pad.Model, Pad.Msg> app) {
    return (Review.Open) app.state().harness().dialog().orElseThrow();
  }

  @Example
  void aTabClosesAndTheOneBeforeItIsShown() {
    var app = start();
    app.send(new Harness.OpenFile("Greeting.java")).send(new Harness.OpenFile("Long.txt")).settle();
    assertThat(preview(app).shown()).contains("Long.txt");
    app.press("Long.txt").settle(); // its tab
    app.send(new Harness.PreviewClose("Long.txt")).settle();
    assertThat(preview(app).tabs())
        .extracting(FilePreview.Tab::path)
        .containsExactly("Greeting.java");
    assertThat(preview(app).shown()).contains("Greeting.java");
    app.send(new Harness.PreviewClose("Greeting.java")).settle();
    assertThat(preview(app).tabs()).isEmpty();
    assertThat(shows(app, "Context") || shows(app, "Session"))
        .isTrue(); // the overview, under its strip
    assertThat(shows(app, "Overview")).isTrue();
  }

  @Example
  void theTabsXClosesIt() {
    var app = start();
    app.send(new Harness.OpenFile("Greeting.java")).settle();
    var close =
        find(
                app.measured().root(),
                b ->
                    b.content() instanceof Node.Box<Pad.Msg> x
                        && x.handlers().stream()
                            .anyMatch(h ->
                                h instanceof Handler.OnPress<?> p
                                    && p.message() instanceof Harness.PreviewClose))
            .stream()
            .findFirst()
            .orElseThrow();
    app.click(
            close.bounds().x() + close.bounds().width() / 2,
            close.bounds().y() + close.bounds().height() / 2)
        .settle();
    assertThat(preview(app).tabs()).isEmpty();
  }

  @Example
  void nineFilesKeepEightTabsAndTheOldestShownGoes() {
    var app = start();
    for (int i = 1; i <= 9; i++) {
      app.send(new Harness.OpenFile("f" + i + ".txt"));
    }
    app.settle();
    assertThat(preview(app).tabs()).hasSize(FilePreview.MAX);
    assertThat(preview(app).tabs())
        .extracting(FilePreview.Tab::path)
        .doesNotContain("f1.txt")
        .contains("f9.txt");
    assertThat(preview(app).shown()).contains("f9.txt");
  }

  @Example
  void openInEditorLeavesTheConversationForTheFileAtTheLine() {
    var app = start();
    app.send(new Harness.OpenChatLink("Long.txt:20")).settle();
    app.press("Open in Editor").settle();
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
    assertThat(app.state().doc().orElseThrow().name()).isEqualTo("Long.txt");
    assertThat(app.state().doc().orElseThrow().caret().line()).isEqualTo(20);
  }

  @Example
  void aDoublePressOnATabOpensItInTheEditor() {
    var app = start();
    app.send(new Harness.OpenFile("Greeting.java")).settle();
    assertThat(app.dump()).contains("onDoublePress=PreviewEditor[path=Greeting.java");
    app.send(new Harness.PreviewEditor("Greeting.java", 0)).settle();
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
    assertThat(app.state().doc().orElseThrow().name()).isEqualTo("Greeting.java");
  }

  @Example
  void aPictureShowsAsAPictureAndAMissingFileSaysSo() {
    var app = start();
    app.send(new Harness.OpenFile("logo.png")).settle();
    assertThat(app.dump()).contains("picture png").contains("fit=scale-down");
    assertThat(viewerBox(app)).isEmpty();
    app.send(new Harness.OpenFile("nothing/here.txt")).settle();
    assertThat(shows(app, "This file is not there")).isTrue();
    assertThat(preview(app).current().orElseThrow().body()).isInstanceOf(FilePreview.Missing.class);
  }

  @Example
  void aFileItCannotShowSaysSoAndOffersTheFinder() throws IOException {
    Files.write(root.resolve("blob.bin"), new byte[] {0, 1, 2, (byte) 0xff, (byte) 0xfe, 0, 0, 9});
    var app = start();
    app.send(new Harness.OpenFile("blob.bin")).settle();
    assertThat(preview(app).current().orElseThrow().body()).isInstanceOf(FilePreview.Read.class);
    assertThat(app.dump()).contains("Reveal in Finder");
  }

  @Example
  void aFileOutsideTheFolderOpensReadOnlyUnderItsFullPath() throws IOException {
    var other = Files.createTempFile("outside", ".txt");
    try {
      Files.writeString(other, "elsewhere\n");
      var app = start();
      app.send(new Harness.OpenChatLink(other.toString())).settle();
      assertThat(preview(app).shown()).contains(other.toAbsolutePath().normalize().toString());
      assertThat(editor(app).text().toString()).isEqualTo("elsewhere\n");
    } finally {
      Files.deleteIfExists(other);
    }
  }

  @Example
  void theViewerFollowsTheFileAsTheAgentEditsIt() {
    var app = start();
    app.send(new Harness.OpenFile("Greeting.java")).settle();
    assertThat(editor(app).text().toString()).contains("\"old\"");
    app.type("Make Fresh")
        .key("enter")
        .settle(); // the scripted agent edits Greeting.java and writes Fresh.java
    assertThat(editor(app).text().toString()).contains("\"new\"").doesNotContain("\"old\"");
    assertThat(app.dump()).contains("gutterMarks=1..2="); // and now its changed line is marked
  }

  @Example
  void aDeletedFileSaysSoWhenItGoes() throws IOException {
    var app = start();
    app.send(new Harness.OpenFile("Long.txt")).settle();
    Files.delete(root.resolve("Long.txt"));
    app.type("Make Fresh").key("enter").settle(); // a turn ends: every open file is read again
    assertThat(preview(app).current().orElseThrow().body()).isInstanceOf(FilePreview.Missing.class);
    assertThat(shows(app, "This file is not there")).isTrue();
  }

  @Example
  void anOpenDocumentsUnsavedEditsShow() {
    var app = start();
    app.send(new Harness.ShowView(Harness.View.EDITOR))
        .send(new Pad.Open(root.resolve("Greeting.java")))
        .settle();
    app.type("// unsaved\n").settle();
    app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
    app.send(new Harness.OpenFile("Greeting.java")).settle();
    assertThat(editor(app).text().toString()).startsWith("// unsaved\n");
    assertThat(Files.exists(root.resolve("Greeting.java"))).isTrue();
  }

  @Example
  void thePanelKeepsOneWidthForTheOverviewAndAFile() {
    var app = start();
    app.send(new Harness.ToggleRight()).settle();
    float overview = panelWidth(app);
    float content = contentWidth(app);
    app.send(new Harness.OpenFile("Greeting.java")).settle();
    assertThat(panelWidth(app)).isEqualTo(overview);
    assertThat(contentWidth(app)).isEqualTo(content);
    app.press("Overview").settle();
    assertThat(panelWidth(app)).isEqualTo(overview);
    app.press("Greeting.java").settle();
    assertThat(panelWidth(app)).isEqualTo(overview);
  }

  @Example
  void aNarrowWindowKeepsTheConversationItsRoom() {
    var app = start(new AgentFilesTest.Making(), 900, 700);
    app.send(new Harness.OpenFile("Greeting.java")).settle();
    assertThat(contentWidth(app)).isGreaterThanOrEqualTo(PadView.CONTENT_BASIS - 0.5f);
    assertThat(panelWidth(app))
        .isBetween((float) Prefs.PANEL_MIN - 0.5f, (float) app.state().prefs().panel() + 0.5f);
  }

  @Example
  void draggingTheSplitterWhileAFileShowsSetsTheOneWidthTheOverviewKeeps() {
    var app = start();
    app.send(new Harness.ToggleRight()).settle();
    int before = app.state().prefs().panel();
    app.send(new Harness.OpenFile("Greeting.java")).settle();
    var splitter =
        find(
                app.measured().root(),
                b ->
                    b.content() instanceof Node.Box<Pad.Msg> x
                        && x.style().width().isPresent()
                        && x.style().width().getAsDouble() == Pad.SPLITTER
                        && x.handlers().stream().anyMatch(h -> h instanceof Handler.OnDrag<?>))
            .getLast(); // the right panel's
    float x = splitter.bounds().x() + splitter.bounds().width() / 2;
    float y = splitter.bounds().y() + 100;
    app.feedDrag(x, y, x - 120, y).settle();
    assertThat(app.state().prefs().panel()).isEqualTo(before + 120);
    assertThat(panelWidth(app)).isEqualTo(before + 120, Offset.offset(0.5f));
    app.press("Overview").settle();
    assertThat(panelWidth(app)).isEqualTo(before + 120, Offset.offset(0.5f));
  }

  @Example
  void eachSessionKeepsItsOwnTabs() {
    var app = start();
    app.send(new Harness.OpenFile("Greeting.java")).settle();
    app.send(new Harness.NewSession()).settle();
    assertThat(preview(app).tabs()).isEmpty();
    app.send(new Harness.OpenFile("Long.txt")).settle();
    assertThat(preview(app).shown()).contains("Long.txt");
    app.send(new Harness.PickSession(0)).settle();
    assertThat(preview(app).tabs())
        .extracting(FilePreview.Tab::path)
        .containsExactly("Greeting.java");
    assertThat(editor(app).text().toString()).isEqualTo(GREETING);
    app.send(new Harness.PickSession(1)).settle();
    assertThat(preview(app).shown()).contains("Long.txt");
  }

  @Example
  void aSessionThatIsGoneTakesItsTabsWithIt() {
    var state = Harness.State.initial(true, "m");
    var opened =
        state.layout().chat().preview("s1", FilePreview.EMPTY.open("a", FilePreview.Mode.FILE, 0));
    var h = state.layout(state.layout().chat(opened)).fresh(Session.Mode.ASK);
    assertThat(h.layout().chat().preview("s1").tabs()).hasSize(1);
    var without = h.without(0, Session.Mode.ASK);
    assertThat(without.layout().chat().previews()).isEmpty();
  }

  @Example
  void escapeInTheViewerReturnsTheKeyboardToTheComposer() {
    var app = start();
    app.send(new Harness.OpenChatLink("Long.txt:3")).settle();
    var box = viewerBox(app).orElseThrow();
    app.click(box.bounds().x() + 120, box.bounds().y() + 60).settle();
    assertThat(app.focused().map(Object::toString).orElse("")).contains("viewer-Long.txt");
    app.key("escape").settle();
    assertThat(app.focused().map(Object::toString).orElse("")).contains("composer-text");
    assertThat(viewerBox(app)).isPresent(); // the file stays
    assertThat(editor(app).text().toString()).startsWith("line 1\n");
  }

  @Example
  void commandWClosesTheShownFileAndSoDoesTheCommand() {
    var app = start();
    app.send(new Harness.OpenFile("Greeting.java")).send(new Harness.OpenFile("Long.txt")).settle();
    app.key("mod-w").settle();
    assertThat(preview(app).tabs())
        .extracting(FilePreview.Tab::path)
        .containsExactly("Greeting.java");
    app.key("mod-shift-p").type("Close File Preview").settle().key("enter").settle();
    assertThat(preview(app).tabs()).isEmpty();
    app.key("mod-w")
        .settle(); // nothing open in the panel: Close Tab as before, which is nothing here
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.AGENT);
  }

  @Example
  void aLinkFromASubAgentsDialogClosesTheDialogAndOpensTheFile() {
    var app = start();
    app.send(new Harness.OpenAgent("s1", "a1")).settle();
    app.send(new Harness.OpenChatLink("Greeting.java")).settle();
    assertThat(app.state().harness().dialog()).isEmpty();
    assertThat(preview(app).shown()).contains("Greeting.java");
  }

  /**
   * A reply that names files by their absolute paths shows them short, and a plain press opens
   * them: a code span and a path in prose alike.
   */
  @Example
  void anAbsolutePathInAReplyReadsShortAndAPressOpensIt() {
    var app =
        asked(
            "Changed `"
                + root.resolve("Greeting.java")
                + ":2` and read "
                + root.resolve("Long.txt")
                + ".");
    var dump = app.dump();
    assertThat(dump)
        .contains("text \"Greeting.\"") // the span, cut where a narrow line may break it
        .contains("text \"Long.txt\"")
        .contains("OpenChatLink[target=" + root.resolve("Long.txt")); // it leads to the whole path
    assertThat(dump.lines().filter(l -> l.contains("text \"")))
        .noneMatch(l -> l.contains(root.toString()));
    app.press("Greeting.").settle();
    assertThat(preview(app).shown()).contains("Greeting.java");
    app.press("Long.txt").settle();
    assertThat(preview(app).shown()).contains("Long.txt");
  }

  @Example
  void aLinkToNothingSaysSo() {
    var app = start();
    app.send(new Harness.OpenChatLink(root.resolve("gone/Missing.java").toString(), "", true))
        .settle();
    assertThat(app.state().toasts().shown())
        .extracting(Toasts.Toast::title)
        .contains("Nothing at Missing.java");
  }

  @Example
  void aPlainPressOnALinkToNothingSaysSoAndOpensNoTab() {
    var app = start();
    app.send(new Harness.OpenChatLink(root.resolve("gone/Missing.java").toString())).settle();
    assertThat(app.state().toasts().shown())
        .extracting(Toasts.Toast::title)
        .contains("Nothing at Missing.java");
    assertThat(preview(app).tabs()).isEmpty();
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.AGENT);
  }

  @Example
  void aPlainPressOnAFolderInTheProjectOpensItInTheFolderPanel() throws IOException {
    var deep = Files.createDirectories(root.resolve("src/main/app"));
    Files.writeString(deep.resolve("Main.java"), "class Main {}\n");
    var app = start();
    app.send(new Harness.OpenChatLink(deep + "/")).settle();
    assertThat(preview(app).tabs()).isEmpty();
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
    assertThat(app.state().expanded()).contains(deep);
  }

  @Example
  void aFolderOutsideTheProjectIsRevealedInTheFileManagerAndNeverLaunched() throws IOException {
    var outside = Files.createTempDirectory("elsewhere");
    var bundle = Files.createDirectories(outside.resolve("Tool.app"));
    var revealed = new ArrayList<Path>();
    var opened = new ArrayList<Path>();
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
              public void reveal(Path file) {
                revealed.add(file);
              }

              @Override
              public void trash(Path file) {}

              @Override
              public void copy(String text) {}

              @Override
              public void open(Path file) {
                opened.add(file);
              }
            },
            List::of);
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1500, 900),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle();
    app.send(new Harness.OpenChatLink(outside + "/", "elsewhere", true)).settle();
    app.send(new Harness.OpenChatLink(bundle + "/")).settle();
    assertThat(revealed).containsExactly(outside, bundle);
    assertThat(opened).isEmpty();
    assertThat(preview(app).tabs()).isEmpty();
    Files.delete(bundle);
    Files.delete(outside);
  }

  /**
   * A code span that is the absolute path of an app bundle outside the project and the home folder
   * is a link as it stands: the pointing hand over it, and a plain press reveals the bundle in the
   * file manager.
   */
  @Example
  void aCodeSpanNamingABundleOutsideTheProjectIsALinkAPressReveals() throws IOException {
    var outside = Files.createTempDirectory("elsewhere");
    var bundle = Files.createDirectories(outside.resolve("Tool.app"));
    var revealed = new ArrayList<Path>();
    var port = new AgentFilesTest.Making();
    port.reply = "Installed in `" + bundle + "`, built today.";
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            port,
            p -> {},
            Pad.Watcher.NONE,
            new Pad.Shell() {
              @Override
              public void reveal(Path file) {
                revealed.add(file);
              }

              @Override
              public void trash(Path file) {}

              @Override
              public void copy(String text) {}
            },
            List::of);
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1500, 900),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle()
            .type("Make Fresh")
            .key("enter")
            .settle();
    var name =
        find(
                app.measured().root(),
                b -> b.content() instanceof Node.Text<Pad.Msg> t && t.content().equals("Tool."))
            .getFirst()
            .bounds()
            .center();
    app.hover(name.x(), name.y());
    assertThat(app.cursor()).isEqualTo(Cursor.HAND);
    app.click(name.x(), name.y()).settle();
    assertThat(revealed).containsExactly(bundle);
    assertThat(preview(app).tabs()).isEmpty();
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.AGENT);
    Files.delete(bundle);
    Files.delete(outside);
  }

  /**
   * A path too long for one piece is drawn as several, and the pointer on any of them fades them
   * all: the whole link answers, not the piece under the pointer.
   */
  @Example
  void theWholeOfALongPathLinkFadesUnderThePointer() {
    var app = asked("See (`ModelExecutionContext.java:286`) for it.");
    var grouped =
        find(
            app.measured().root(),
            b ->
                b.content() instanceof Node.Box<Pad.Msg> box
                    && box.style().hoverGroup().isPresent());
    assertThat(grouped).as("the path is drawn in several pieces").hasSizeGreaterThan(1);
    assertThat(grouped.stream().map(b -> ((Node.Box<Pad.Msg>) b.content()).style().hoverGroup()))
        .as("one group")
        .containsOnly(((Node.Box<Pad.Msg>) grouped.getFirst().content()).style().hoverGroup());
    var first = grouped.getFirst().bounds().center();
    app.hover(first.x(), first.y());
    var overlay = app.overlay();
    for (var b : grouped) {
      var own = ((Node.Box<Pad.Msg>) b.content()).style();
      assertThat(overlay.styleOf(b, own).opacity()).hasValueCloseTo(0.7, offset(1e-6));
    }
  }

  @Example
  void aLinkToTheWebStillGoesToTheBrowser() {
    var opened = new ArrayList<String>();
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
              public void browse(String uri) {
                opened.add(uri);
              }
            },
            List::of);
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1500, 900),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle();
    app.send(new Harness.OpenChatLink("https://example.com/x")).settle();
    assertThat(opened).containsExactly("https://example.com/x");
    assertThat(preview(app).tabs()).isEmpty();
  }

  @Example
  void aBigFileCostsAFewLinesOfTheTree() throws IOException {
    var big = new StringBuilder();
    for (int i = 0; i < 200_000; i++) {
      big.append("int v").append(i).append(" = ").append(i).append(";\n");
    }
    Files.writeString(root.resolve("Big.java"), big.toString());
    var app = start();
    app.send(new Harness.OpenFile("Big.java")).settle();
    assertThat(editor(app).text().lineCount()).isGreaterThan(200_000);
    assertThat(app.dump().lines().count())
        .isLessThan(2_000); // the editor is one node, whatever its size
  }

  /**
   * A path in a code span is a link to its file: a press shows it beside, a command-click opens it
   * in the editor, in the folder or by its name alone.
   */
  @Example
  void aCommandClickOnAPathInACodeSpanOpensIt() throws IOException {
    Files.createDirectories(root.resolve("src/deep"));
    Files.writeString(root.resolve("src/deep/Deep.java"), "class Deep {\n}\n");
    var app = asked("See `Greeting.java:2`, then `Deep.java`; run `mvn -q test`.");
    app.click(at(app, "Greeting.").x(), at(app, "Greeting.").y()).settle();
    assertThat(app.state().harness().view())
        .as("a plain press shows it beside")
        .isEqualTo(Harness.View.AGENT);
    assertThat(preview(app).tabs()).extracting(FilePreview.Tab::path).contains("Greeting.java");
    var greeting = at(app, "Greeting.");
    app.holdCommand().click(greeting.x(), greeting.y()).release().settle();
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
    assertThat(app.state().doc().orElseThrow().name()).isEqualTo("Greeting.java");
    app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
    var deep = at(app, "Deep.java");
    app.click(deep.x(), deep.y()).settle();
    assertThat(preview(app).tabs())
        .extracting(FilePreview.Tab::path)
        .contains("src/deep/Deep.java");
    deep = at(app, "Deep.java");
    app.holdCommand().click(deep.x(), deep.y()).release().settle();
    assertThat(app.state().doc().orElseThrow().path()).contains(root.resolve("src/deep/Deep.java"));
  }

  @Example
  void aNameWithALineRangeIsFoundInTheProject() throws IOException {
    Files.createDirectories(root.resolve("src/deep"));
    Files.writeString(root.resolve("src/deep/Deep.java"), "class Deep {\n  int a;\n}\n");
    var app = start();
    app.send(new Harness.OpenChatLink("Deep.java:2-3")).settle();
    assertThat(preview(app).tabs())
        .extracting(FilePreview.Tab::path)
        .containsExactly("src/deep/Deep.java");
  }

  /** The centre of the text {@code label} shows, wherever it is laid out. */
  private static Point at(Headless<Pad.Model, Pad.Msg> app, String label) {
    var found = new ArrayList<Rect>();
    find(app.measured().root(), label, found);
    return found.getFirst().center();
  }

  private static void find(LayoutBox<?> box, String label, List<Rect> found) {
    if (box.content() instanceof Node.Text<?> t && t.content().equals(label)) {
      found.add(box.bounds());
    }
    for (var c : box.children()) {
      find(c, label, found);
    }
  }

  @Example
  void whatReadsAsAPath() {
    assertThat(
            List.of(
                "~/.lotuspad/limits.tsv",
                "src/A.java",
                "./run.sh",
                "Harness.java:12",
                "Harness.java:12-20",
                "README.md#L3",
                "README.md#L3-L9",
                ".gitignore"))
        .allMatch(Harness::pathLike);
    assertThat(
            List.of("mvn -q test", "--fresh", "https://example.com/a", "a=b", "Session", "x()", ""))
        .noneMatch(Harness::pathLike);
    assertThat(Harness.chatLink(Path.of("/work"), Path.of("/home/me"), "~/.lotuspad/limits.tsv"))
        .isEqualTo(Path.of("/home/me/.lotuspad/limits.tsv").toUri().toString());
    assertThat(
            Harness.named(
                List.of(Path.of("/w/a/b/X.java"), Path.of("/w/c/X.java"), Path.of("/w/Y.java")),
                Path.of("/w"),
                "X.java"))
        .contains(Path.of("/w/c/X.java"));
  }
}
