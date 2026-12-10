package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.scope.AgentOptions;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.api.Color;
import lotus.api.Drag;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Style;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Point;
import lotus.core.Rect;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.Excerpt;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.FloatRange;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The agent's conversation: Markdown drawn, tool cards that fold, the model menu, the panel's
 * numbers.
 */
class AgentChatTest {

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("chat");
    Files.writeString(
        root.resolve("Greeting.java"), "class Greeting {\n    String text = \"old\";\n}\n");
  }

  @AfterTry
  void clean() throws IOException {
    try (var files = Files.walk(root)) {
      files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  static final String REPLY =
      "## Plan\n\n"
          + "This is **bold**, *leaning* and `code`.\n\n"
          + "- one\n"
          + "- two\n\n"
          + "> a quote\n\n"
          + "| File | Lines |\n"
          + "|---|---|\n"
          + "| A.java | 3 |\n\n"
          + "```java\n"
          + "class A {}\n"
          + "```\n\n"
          + "See [the docs](https://example.com).";

  /**
   * A model that answers with {@link #reply}, after running {@link #tool} with {@link #output},
   * then edits a file.
   */
  class Port implements AgentPort {
    String reply = REPLY;
    String tool = "execute";
    String output = "ok";
    String path = "Greeting.java";
    boolean fail;
    boolean edit;
    List<Catalog.Entry> catalog = List.of();
    final List<AgentSettings> configured = new ArrayList<>();
    AgentSettings settings =
        new AgentSettings(
            AgentSettings.Provider.OPENAI, "k", "gpt-a", "https://api.example.com/v1");

    @Override
    public void run(
        Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
      emit.accept(
          new AgentEvent.ToolCall(
              "c1",
              tool,
              "{\"command\":\"ls -la\",\"path\":\"Greeting.java\"}",
              tool.equals("read_file") ? path : ""));
      emit.accept(
          new AgentEvent.ToolResult(
              "c1", output, fail ? AgentEvent.Outcome.FAILED : AgentEvent.Outcome.DONE));
      if (edit) {
        emit.accept(
            new AgentEvent.ToolCall(
                "c2",
                "edit_file",
                "{\"path\":\"Greeting.java\",\"old_string\":\"old\",\"new_string\":\"new\"}",
                "Greeting.java"));
        emit.accept(
            new AgentEvent.FileChanged(
                "Greeting.java",
                "class Greeting {\n    String text = \"old\";\n}\n",
                "class Greeting {\n    String text = \"new\";\n}\n"));
        emit.accept(new AgentEvent.ToolResult("c2", "Edited", AgentEvent.Outcome.DONE));
      }
      emit.accept(new AgentEvent.Text("b1", reply));
      emit.accept(new AgentEvent.Usage(42_000, 0, 300, 128_000));
      emit.accept(new AgentEvent.Finished("", false));
    }

    @Override
    public void answer(
        Path folder,
        String session,
        Map<String, Boolean> allowed,
        Session.Mode mode,
        Consumer<AgentEvent> emit) {}

    @Override
    public void stop(String session) {}

    @Override
    public boolean ready() {
      return true;
    }

    @Override
    public String model() {
      return settings.model();
    }

    @Override
    public AgentSettings settings() {
      return settings;
    }

    @Override
    public void configure(AgentSettings s, AgentOptions o) {
      configured.add(s);
      settings = s;
    }

    @Override
    public String saveKey(String key) {
      return "gpt-a";
    }

    @Override
    public List<Catalog.Entry> models(AgentSettings s) throws IOException {
      if (catalog.isEmpty()) {
        throw new IOException("offline");
      }
      return catalog;
    }
  }

  /** What the conversation asked the system to do: pages browsed, text copied. */
  final List<String> browsed = new ArrayList<>();

  final List<String> copied = new ArrayList<>();

  private Headless<Pad.Model, Pad.Msg> chat(Port port) {
    var shell =
        new Pad.Shell() {
          @Override
          public void reveal(Path file) {}

          @Override
          public void trash(Path file) {}

          @Override
          public void copy(String text) {
            copied.add(text);
          }

          @Override
          public void browse(String uri) {
            browsed.add(uri);
          }
        };
    var env =
        new Pad.Env(
            () -> {}, Optional::empty, p -> {}, port, p -> {}, Pad.Watcher.NONE, shell, List::of);
    return Headless.start(
            Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1300, 900),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle();
  }

  private Headless<Pad.Model, Pad.Msg> asked(Port port) {
    var app = chat(port);
    app.type("Look around").key("enter").settle();
    return app;
  }

  @Example
  void aReplyShowsItsMarkdownNotItsMarks() {
    var dump = asked(new Port()).dump();
    var lines = dump.lines().filter(l -> l.contains("text \"")).toList();
    assertThat(lines).anyMatch(l -> l.contains("text \"bold") && l.contains("weight=700"));
    assertThat(lines).anyMatch(l -> l.contains("text \"leaning") && l.contains("italic"));
    assertThat(lines).anyMatch(l -> l.contains("text \"Plan\"") && l.contains("weight=600"));
    assertThat(lines)
        .anyMatch(l -> l.contains("text \"A.java\""))
        .anyMatch(l -> l.contains("text \"a quote\""));
    assertThat(lines)
        .noneMatch(
            l -> l.contains("**") || l.contains("](") || l.contains("```") || l.contains("|---"));
    assertThat(dump).contains("class A {}").contains("readOnly");
  }

  @Example
  void aLinkOpensAndCodeCopies() {
    var app = asked(new Port());
    app.press("the ").settle();
    assertThat(browsed).containsExactly("https://example.com");
    var copies = new ArrayList<Rect>(Tooltips.boxes(app, "Copy")); // the request, the answer
    find(app.measured().root(), "Copy", copies); // the code block's labelled button
    copies.sort(Comparator.comparingDouble(Rect::y));
    assertThat(copies).hasSize(3); // the request, the code block, the turn's answer
    for (var at : copies) {
      app.click(at.center().x(), at.center().y()).settle();
    }
    assertThat(copied).containsExactly("Look around", "class A {}", REPLY);
    assertThat(app.state().toasts().shown()).extracting(Toasts.Toast::title).contains("Copied");
  }

  @Example
  void aMermaidBlockInAReplyIsCodeWhileWrittenAndADiagramOnceClosed() {
    var port = new Port();
    port.reply = "The flow:\n\n```mermaid\nflowchart LR\n    A[Ask] --> B[Answer]";
    var app = asked(port);
    assertThat(app.dump()).contains("flowchart LR").contains("readOnly").doesNotContain("drawing ");
    app.send(new Harness.Event("s1", new AgentEvent.Text("b1", "\n```\n\nDone."))).settle();
    assertThat(app.dump())
        .contains("drawing ")
        .contains("labels=\"Ask")
        .contains("text \"Done.\"")
        .doesNotContain("readOnly");
  }

  @Example
  void aReplyStreamingInKeepsItsNodesAndShowsCodeAsCode() {
    var port = new Port();
    port.reply = "Some **bold** text\n\n```java\nclass A";
    var app = asked(port);
    assertThat(app.dump()).contains("class A").contains("readOnly");
    assertThat(app.dump().lines().filter(l -> l.contains("text \"")).toList())
        .noneMatch(l -> l.contains("```"));
    var before = boundsOf(app, "Some ");
    app.send(new Harness.Event("s1", new AgentEvent.Text("b1", " {}\n```\n\nMore."))).settle();
    assertThat(app.dump()).contains("class A {}").contains("text \"More.\"");
    assertThat(boundsOf(app, "Some ")).isEqualTo(before);
  }

  @Example
  void aFinishedCardIsClosedAndOpensOnPress() {
    var port = new Port();
    port.output = "total 3\nGreeting.java";
    var app = asked(port);
    assertThat(app.dump())
        .contains("text \"Ran a command\"")
        .doesNotContain("Copy[text=ls -la]")
        .doesNotContain("text \"ls -la\"");
    app.press("Ran a command").settle(); // the group opens to a row for the call
    assertThat(app.dump())
        .contains("text \"Shell\"", "text \"ls -la\"")
        .doesNotContain("Copy[text=ls -la]");
    app.press("ls -la").settle(); // and the row to the call's detail
    assertThat(app.dump()).contains("onPress=Copy[text=ls -la]", "text \"total 3\nGreeting.java\"");
    app.press("ls -la").settle();
    assertThat(app.dump()).doesNotContain("Copy[text=ls -la]").contains("text \"ls -la\"");
    app.press("Ran a command").settle();
    assertThat(app.dump()).doesNotContain("text \"ls -la\"");
  }

  @Example
  void aFailedCardStaysOpen() {
    var port = new Port();
    port.fail = true;
    port.output = "no such file";
    assertThat(asked(port).dump()).contains("no such file");
  }

  @Example
  void longOutputIsClippedWithShowMore() {
    var port = new Port();
    port.tool = "read_file";
    var lines = new StringBuilder();
    for (int i = 1; i <= 40; i++) {
      lines.append("line ").append(i).append('\n');
    }
    port.output = lines.toString();
    var app = asked(port);
    app.press("Read Greeting.java")
        .settle(); // the group's line, then the call's row (the same words)
    var id = app.state().harness().session().id();
    app.send(new Harness.Flip(Chat.card(id, "c1"))).settle();
    assertThat(app.dump()).contains("line 12\n… 28 more lines").contains("Show all 40 lines");
    app.press("Show all 40 lines").settle();
    assertThat(app.dump()).contains("line 40").contains("Show less");
  }

  @Example
  void aReadShowsTheFilesLinesNumberedAndColouredWithoutTheirMarks() {
    var port = new Port();
    port.tool = "read_file";
    port.output =
        Excerpt.render(
            List.of(new Excerpt.Line(1, "class Greeting {"), new Excerpt.Line(2, "}")), '→');
    var app = asked(port);
    app.press("Read Greeting.java").settle();
    app.send(new Harness.Flip(Chat.card(app.state().harness().session().id(), "c1"))).settle();
    assertThat(app.dump()).contains("text \"class\"").contains("text \"2\"").doesNotContain("→");
  }

  @Example
  void aReadOfAPictureShowsThePicture() throws IOException {
    try (var out = Files.newOutputStream(root.resolve("shot.png"))) {
      ImageIO.write(new BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB), "png", out);
    }
    var port = new Port();
    port.tool = "read_file";
    port.path = "shot.png";
    port.output = "";
    var app = asked(port);
    app.press("Read shot.png").settle();
    app.send(new Harness.Flip(Chat.card(app.state().harness().session().id(), "c1"))).settle();
    assertThat(app.dump()).contains("picture png 40x20");
  }

  @Example
  void textInTheConversationSelectsAndCopies() {
    var port = new Port();
    port.reply = "Plain words to copy.";
    var app = asked(port);
    var box = boundsOf(app, "Plain words to copy.");
    app.down(box.x() + 1, box.y() + box.height() / 2).settle();
    app.hover(box.right() - 1, box.y() + box.height() / 2);
    app.up(box.right() - 1, box.y() + box.height() / 2).settle();
    assertThat(app.selectedText()).isEqualTo("Plain words to copy.");
    app.key("mod-c").settle();
    assertThat(app.clipboard()).isEqualTo("Plain words to copy.");
  }

  @Example
  void theModelMenuListsTheServicesModelsAndSwitches() {
    var port = new Port();
    port.catalog =
        List.of(
            new Catalog.Entry("gpt-a", "GPT A", 400_000, Catalog.Api.CHAT, ""),
            new Catalog.Entry("gpt-b", "GPT B", 200_000, Catalog.Api.CHAT, ""));
    var app = chat(port);
    app.clickOn(HarnessView.shownModel(app.state().harness())).settle();
    assertThat(app.dump())
        .contains("text \"GPT B\"")
        .contains("text \"Manage providers and keys…\"");
    app.clickOn("GPT B").settle();
    assertThat(port.configured).extracting(AgentSettings::model).containsExactly("gpt-b");
    assertThat(app.state().harness().model()).isEqualTo("gpt-b");
    assertThat(ContextUse.of(app.state().harness()).window()).isEqualTo(200_000);
    assertThat(app.state().menu()).isEmpty();
    assertThat(app.dump()).contains("text \"GPT B\""); // the chip names it as the service does
  }

  @Example
  void theModelMenuSaysWhenTheServiceCannotList() {
    var app = chat(new Port());
    app.clickOn(HarnessView.shownModel(app.state().harness())).settle();
    assertThat(app.dump())
        .contains("Could not list its models")
        .contains("text \"Manage providers and keys…\"");
  }

  @Example
  void thePanelShowsTheSessionsNumbers() {
    var port = new Port();
    port.edit = true;
    var app = asked(port);
    app.key("mod-alt-b").settle();
    var dump = app.dump();
    assertThat(dump)
        .contains("text \"1 request  ·  2 tool calls\"")
        .contains("text \"42K of 128K tokens  ·  33%\"")
        .contains("text \"1 changed  ·  +1 −1\"")
        .contains("text \"Commands\"")
        .contains("text \"Ask before edits\"");
    assertThat(dump).contains("text \"1 file changed\""); // the turn's own summary under the answer
  }

  @Example
  void thePanelListsTheNewestCommandFirst() {
    var app = asked(new Port());
    app.send(
            new Harness.Event(
                app.state().harness().session().id(),
                new AgentEvent.ToolCall("c9", "execute", "{\"command\":\"echo newest\"}", "")))
        .settle();
    app.key("mod-alt-b").settle();
    var dump = app.dump();
    assertThat(dump.indexOf("text \"echo newest\""))
        .isGreaterThan(0)
        .isLessThan(dump.indexOf("text \"ls -la\"", dump.indexOf("text \"Commands\"")));
  }

  @Example
  void theChangesSectionFoldsAndItsDividerDrags() {
    var port = new Port();
    port.edit = true;
    var app = asked(port);
    app.key("mod-alt-b").settle();
    assertThat(app.dump())
        .contains("text \"Greeting.java\"")
        .contains("key=grip"); // a short list's divider drags too
    assertThat(app.state().harness().layout().chat().placed()).isFalse();
    app.send(
            new Harness.SplitPanel(
                new Drag(Drag.Phase.MOVE, 0, 100, 0, 300, new Drag.Room(0, 0, 300, 1000))))
        .settle();
    assertThat(app.state().harness().layout().chat().split()).isEqualTo(0.3f);
    assertThat(app.dump()).containsPattern("key=changes column .*grow=0.7");
    app.send(new Harness.Fold(Chat.Section.CHANGES)).settle();
    assertThat(app.state().harness().layout().chat().folded())
        .containsExactly(Chat.Section.CHANGES);
  }

  @Example
  void aCardHeaderLightsUpUnderThePointer() {
    var app = asked(new Port());
    var at = boundsOf(app, "Ran a command").center();
    var before = pressableBackground(app, at);
    app.hover(at.x(), at.y()).idle();
    var after = pressableBackground(app, at);
    assertThat(after).isPresent().isNotEqualTo(before);
    assertThat(after.get())
        .isEqualTo(Kit.of(Theme.light()).hover()); // the veil that shows on the card too
  }

  @Example
  void theMenusStayOpenWhileTheClockTicks() {
    var app = chat(new Port());
    app.clickOn("Ask before edits").settle();
    assertThat(app.state().menu()).isPresent();
    app.send(new Harness.Second("s1", 1)).settle();
    assertThat(app.state().menu()).isPresent();
  }

  /** The background the nearest pressable box under {@code at} is drawn with now. */
  private static Optional<Color> pressableBackground(Headless<Pad.Model, Pad.Msg> app, Point at) {
    LayoutBox<?> best = null;
    Style style = null;
    for (var e : app.overlay().styles().entrySet()) {
      var b = e.getKey();
      if (b.bounds().contains(at)
          && b.node() instanceof Node.Box<?> box
          && !box.handlers().isEmpty()
          && (best == null
              || b.bounds().width() * b.bounds().height()
                  < best.bounds().width() * best.bounds().height())) {
        best = b;
        style = e.getValue();
      }
    }
    return style == null ? Optional.empty() : style.background();
  }

  private static final String STYLED =
      "Chạy `Lotuspad` rồi xem **internationalization** ở [trang này](https://example.com) nhé.";

  private static final String STYLED_SHOWN =
      "Chạy Lotuspad rồi xem internationalization ở trang này nhé.";

  private static final String PLAIN = "Đoạn thường không có gì cả.";

  private static String decomposed(String text) {
    return Normalizer.normalize(text, Normalizer.Form.NFD);
  }

  private static void clicks(Headless<Pad.Model, Pad.Msg> app, Point at, int count) {
    app.advance(Duration.ofSeconds(1));
    for (int i = 0; i < count; i++) {
      app.click(at.x(), at.y());
    }
    app.settle();
  }

  /**
   * A double click selects the word under the pointer and a triple click its paragraph, in a
   * paragraph drawn as one text and in one drawn word by word alike: around a code span, in bold,
   * in a link, in a word cut into fragments, with marks precomposed or decomposed, in a list item
   * and in the user's own message.
   */
  @Example
  void aDoubleClickSelectsTheWordAndATripleClickItsParagraph() {
    var port = new Port();
    port.reply =
        STYLED
            + "\n\n"
            + PLAIN
            + "\n\n"
            + decomposed("Đường dẫn tới **thư mục** này.")
            + "\n\n- mục có `mã` bên cạnh";
    var app = asked(port);
    for (var word : List.of("rồi ", "Lotuspad", "trang ", "nhé.")) {
      clicks(app, boundsOf(app, word).center(), 2);
      assertThat(app.selectedText()).isEqualTo(word.strip().replace(".", ""));
      clicks(app, boundsOf(app, word).center(), 3);
      assertThat(app.selectedText()).isEqualTo(STYLED_SHOWN);
    }
    clicks(app, boundsOf(app, "internatio").center(), 2);
    assertThat(app.selectedText()).isEqualTo("internationalization");

    var plain = boundsOf(app, PLAIN);
    var inPlain = Point.of(plain.x() + 7 * 7.5f, plain.center().y());
    clicks(app, inPlain, 2);
    assertThat(app.selectedText()).isEqualTo("thường");
    clicks(app, inPlain, 3);
    assertThat(app.selectedText()).isEqualTo(PLAIN);

    clicks(app, boundsOf(app, decomposed("dẫn ")).center(), 2);
    assertThat(app.selectedText()).isEqualTo(decomposed("dẫn"));
    clicks(app, boundsOf(app, decomposed("dẫn ")).center(), 3);
    assertThat(app.selectedText()).isEqualTo(decomposed("Đường dẫn tới thư mục này."));

    clicks(app, boundsOf(app, "bên ").center(), 2);
    assertThat(app.selectedText()).isEqualTo("bên");
    clicks(app, boundsOf(app, "bên ").center(), 3);
    assertThat(app.selectedText()).isEqualTo("mục có mã bên cạnh");

    var bubble = allBoundsOf(app, "Look around").getLast();
    var inBubble = Point.of(bubble.x() + 7 * 6.5f, bubble.center().y());
    clicks(app, inBubble, 2);
    assertThat(app.selectedText()).isEqualTo("around");
    clicks(app, inBubble, 3);
    assertThat(app.selectedText()).isEqualTo("Look around");
  }

  /** 0 for a character of a word, 1 for white space, 2 for anything else. */
  private static int kind(int cp) {
    int type = Character.getType(cp);
    return Character.isLetterOrDigit(cp)
            || type == Character.NON_SPACING_MARK
            || type == Character.COMBINING_SPACING_MARK
            || type == Character.CONNECTOR_PUNCTUATION
        ? 0
        : Character.isWhitespace(cp) ? 1 : 2;
  }

  /** Whether {@code run} stands in {@code text} as a whole run of one kind of character. */
  private static boolean wholeRun(String text, String run) {
    if (run.isEmpty() || run.codePoints().map(AgentChatTest::kind).distinct().count() != 1) {
      return false;
    }
    int kind = kind(run.codePointAt(0));
    for (int at = text.indexOf(run); at >= 0; at = text.indexOf(run, at + 1)) {
      int end = at + run.length();
      if ((at == 0 || kind(text.codePointBefore(at)) != kind)
          && (end == text.length() || kind(text.codePointAt(end)) != kind)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Law: wherever the pointer is on a text of a reply, a double click selects one whole word (or
   * one whole run of spaces or of punctuation) of the paragraph it is in, and a triple click that
   * paragraph, however the paragraph is drawn.
   */
  @Property(tries = 60)
  void aDoubleClickAnywhereSelectsAWholeWordOfItsParagraph(
      @ForAll @IntRange(min = 0, max = 10_000) int which,
      @ForAll @FloatRange(min = 0.02f, max = 0.98f) float across,
      @ForAll @FloatRange(min = 0.02f, max = 0.98f) float down) {
    var paragraphs =
        List.of("Tiêu đề đậm", STYLED_SHOWN, PLAIN, decomposed("Đường dẫn tới thư mục này."));
    var port = new Port();
    port.reply =
        "## Tiêu đề **đậm**\n\n"
            + STYLED
            + "\n\n"
            + PLAIN
            + "\n\n"
            + decomposed("Đường dẫn tới **thư mục** này.");
    var app = asked(port);
    var top = boundsOf(app, "Tiêu ");
    var bottom = boundsOf(app, decomposed("này."));
    var texts = new ArrayList<Rect>();
    textsIn(app.measured().root(), top.x(), top.y(), bottom.bottom(), texts);
    assertThat(texts).as("the reply's texts, word by word").hasSizeGreaterThan(12);
    var box = texts.get(which % texts.size());
    var at = Point.of(box.x() + box.width() * across, box.y() + box.height() * down);
    clicks(app, at, 3);
    var paragraph = app.selectedText();
    assertThat(paragraphs).contains(paragraph);
    clicks(app, at, 2);
    assertThat(wholeRun(paragraph, app.selectedText()))
        .as("\"%s\" in \"%s\"", app.selectedText(), paragraph)
        .isTrue();
  }

  private static void textsIn(
      LayoutBox<?> box, float left, float top, float bottom, List<Rect> found) {
    var r = box.bounds();
    if (box.content() instanceof Node.Text<?>
        && r.width() > 0
        && r.x() >= left
        && r.y() >= top
        && r.bottom() <= bottom + 1) {
      found.add(r);
    }
    for (var c : box.children()) {
      textsIn(c, left, top, bottom, found);
    }
  }

  private static List<Rect> allBoundsOf(Headless<Pad.Model, Pad.Msg> app, String label) {
    var found = new ArrayList<Rect>();
    find(app.measured().root(), label, found);
    return found;
  }

  private static Rect boundsOf(Headless<Pad.Model, Pad.Msg> app, String label) {
    var found = new ArrayList<Rect>();
    find(app.measured().root(), label, found);
    if (found.isEmpty()) {
      throw new AssertionError("no text " + label + "\n" + app.dump());
    }
    return found.getFirst();
  }

  private static void find(LayoutBox<?> box, String label, List<Rect> found) {
    if (box.content() instanceof Node.Text<?> t && t.content().equals(label)) {
      found.add(box.bounds());
    }
    for (var c : box.children()) {
      find(c, label, found);
    }
  }
}
