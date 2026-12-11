package lotus.pad;

import static lotus.pad.StepsFixtures.emit;
import static lotus.pad.StepsFixtures.id;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Node;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.render.SkiaText;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The agent's transcript as prose: a line for each run of steps that opens to a row per call,
 * replies without cards, requests as bubbles, and the live line while the agent works in the newest
 * run.
 */
class StepsViewTest {

  private static final Size SIZE = Size.of(1300, 1300);

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("steps");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Pad.Model, Pad.Msg> app(String request, int seconds) {
    return StepsFixtures.start(
        Theme.light(), TextMeasurer.monospace(), SIZE, root, request, seconds);
  }

  private static long count(Headless<Pad.Model, Pad.Msg> app, String text) {
    return app.dump().lines().filter(l -> l.strip().startsWith("text \"" + text + "\"")).count();
  }

  private static void flip(Headless<Pad.Model, Pad.Msg> app, String key) {
    app.send(new Harness.Flip(key)).settle();
  }

  @Example
  void aTurnReadsAsProseWithOneLineForEachRunOfSteps() {
    var app = app("can you make an impressive README for lotus?", 0);
    StepsFixtures.readme(app);
    var dump = app.dump();
    assertThat(dump)
        .contains("text \"Ran 4 commands, read README.md\"")
        .contains("text \"Ran 3 commands\"")
        .contains(
            "text \"Searched 2 patterns, read 2 files, edited README.md and overview.md, ran a"
                + " command\"")
        .contains("text \"1 failed\"");
    assertThat(dump).contains("I am surveying the repo").contains("One thing only you can decide");
    assertThat(dump)
        .doesNotContain("text \"ls -la\"")
        .doesNotContain("text \"git status --short\"");
    // the run with a failed call is open, and its failed call shows what went wrong
    assertThat(dump)
        .contains(
            "text \"mvn -q verify\"",
            "onPress=Copy[text=mvn -q verify]",
            "text \"[ERROR] Tests run: 3");
    assertThat(dump)
        .contains("text \"Edit\"")
        .doesNotContain("# Lotus"); // its other rows stay shut
  }

  @Example
  void aPressOpensTheGroupToItsRowsAndARowToItsDetail() {
    var app = app("go", 0);
    StepsFixtures.readme(app);
    app.press("Ran 4 commands, read README.md").settle();
    assertThat(app.dump())
        .contains("text \"ls -la\"")
        .contains("text \"Read\"")
        .containsPattern("(?m)^( +)key=rows column ")
        .doesNotContain("Copy[text=ls -la]");
    app.press("ls -la").settle();
    assertThat(app.dump())
        .contains("onPress=Copy[text=ls -la]", "text \"README.md\nLICENSE.txt")
        .containsPattern("(?m)^( +)key=c1 column .*\\R\\1  key=head row ");
    app.press("ls -la").settle();
    assertThat(app.dump()).doesNotContain("Copy[text=ls -la]");
    app.press("Ran 4 commands, read README.md").settle();
    assertThat(app.dump()).doesNotContain("text \"ls -la\"");
  }

  @Example
  void patchCardsCountTheirOwnLinesAndHideCountsWhenThePatchIsMissing() {
    var app = app("go", 0);
    emit(
        app,
        StepsFixtures.call(
            "c1",
            "edit_file",
            """
            {"path":"a.txt","patches":[
              {"kind":"update","diff":"@@ -1,2 +1,3 @@\\n context\\n-before\\n+after\\n+extra\\n"},
              {"kind":"add","diff":"another line\\n"},
              {"kind":"delete","diff":""}
            ]}
            """,
            "a.txt",
            "Done",
            AgentEvent.Outcome.DONE));
    emit(
        app,
        StepsFixtures.call(
            "c2", "edit_file", "{\"path\":\"b.txt\"}", "b.txt", "Done", AgentEvent.Outcome.DONE));
    flip(app, Chat.steps(id(app), "c1"));
    assertThat(app.dump())
        .contains("text \"+3\"", "text \"−1\"")
        .doesNotContain("text \"+0\"", "text \"−0\"");
  }

  @Example
  void aLongCommandIsCutToOneLineWithoutPushingItsStatusPastTheFrame() {
    var theme = Theme.dark();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app = StepsFixtures.start(theme, text, Size.of(900, 1000), root, "go", 0);
      var command = "mvn -Dtest=" + "LongClassName".repeat(25) + " verify";
      emit(
          app,
          StepsFixtures.call(
              "c1",
              "execute",
              "{\"command\":\"" + command + "\"}",
              "",
              "Build failed",
              AgentEvent.Outcome.FAILED));

      var head =
          boxes(app.measured().root())
              .filter(box ->
                  box.children().stream()
                      .anyMatch(child ->
                          child.content() instanceof Node.Text<Pad.Msg> label
                              && label.content().equals(command)))
              .findFirst()
              .orElseThrow();
      var verb = head.children().get(1).bounds();
      var label = head.children().get(3).bounds();
      var status = head.children().getLast().bounds();
      assertThat(status.right()).isLessThan(head.bounds().right());
      assertThat(label.right()).isLessThan(status.x());
      assertThat(label.height()).isLessThan(verb.height());
      assertThat(app.dump()).contains("onPress=Copy[text=" + command + "]");

      var caption = (Node.Text<?>) head.children().get(3).content();
      var detail =
          boxes(app.measured().root())
              .map(LayoutBox::content)
              .filter(node -> node instanceof Node.Editor<?>)
              .map(node -> (Node.Editor<?>) node)
              .filter(editor -> editor.text().toString().equals(command))
              .findFirst()
              .orElseThrow();
      assertThat(detail.style().fontSize()).isEqualTo(caption.style().fontSize());
    }
  }

  private static Stream<LayoutBox<Pad.Msg>> boxes(LayoutBox<Pad.Msg> box) {
    return Stream.concat(Stream.of(box), box.children().stream().flatMap(StepsViewTest::boxes));
  }

  @Example
  void aRunTheUserOpenedStaysOpenWhenMoreStepsArriveAndKeepsItsKey() {
    var app = app("go", 0);
    emit(
        app,
        StepsFixtures.call(
            "c1", "execute", "{\"command\":\"ls\"}", "", "a", AgentEvent.Outcome.DONE));
    var key = "key=" + id(app) + ":steps:c1 ";
    assertThat(app.dump().lines().filter(l -> l.strip().startsWith(key))).hasSize(1);
    flip(app, Chat.steps(id(app), "c1"));
    assertThat(app.dump()).contains("text \"ls\"");
    emit(
        app,
        StepsFixtures.call(
            "c2", "execute", "{\"command\":\"pwd\"}", "", "/", AgentEvent.Outcome.DONE));
    emit(app, new AgentEvent.ToolCall("c3", "read_file", "{\"path\":\"A.java\"}", "A.java"));
    assertThat(app.dump().lines().filter(l -> l.strip().startsWith(key))).hasSize(1);
    assertThat(app.dump())
        .contains("text \"ls\"", "text \"pwd\"", "text \"Read\"", "text \"A.java\"");
    emit(app, new AgentEvent.Text("b", "Done."));
    assertThat(app.dump())
        .contains("text \"ls\"")
        .contains("text \"Ran 2 commands, reading A.java\"");
  }

  @Example
  void whileTheAgentWorksInTheNewestRunItsLineIsTheLiveLine() {
    var app = app("go", 65);
    assertThat(count(app, "Waiting for the model…")).isEqualTo(1);
    assertThat(app.dump()).contains("key=working");
    emit(app, new AgentEvent.ToolCall("c1", "execute", "{\"command\":\"mvn -q verify\"}", ""));
    assertThat(count(app, "Running mvn -q verify…")).isEqualTo(1);
    assertThat(count(app, "1m 05s")).isEqualTo(1);
    assertThat(app.dump()).doesNotContain("key=working").doesNotContain("Waiting for the model");
    assertThat(app.dump()).contains("icon chevron-right");

    emit(
        app,
        new AgentEvent.ToolResult("c1", "ok", AgentEvent.Outcome.DONE),
        new AgentEvent.Text("b", "It passes."));
    assertThat(count(app, "Ran a command")).isEqualTo(1); // the run ended, and reads as its summary
    assertThat(count(app, "Writing the answer…")).isEqualTo(1); // between runs, the line at the end
    assertThat(app.dump()).contains("key=working");

    emit(app, new AgentEvent.Finished("", false));
    assertThat(app.dump()).doesNotContain("key=working").doesNotContain("Writing the answer");
    assertThat(count(app, "Ran a command")).isEqualTo(1);
  }

  @Example
  void theLiveLineOpensToItsRowsToo() {
    var app = app("go", 0);
    emit(
        app,
        StepsFixtures.call(
            "c1", "read_file", "{\"path\":\"A.java\"}", "A.java", "x", AgentEvent.Outcome.DONE));
    emit(app, new AgentEvent.ToolCall("c2", "execute", "{\"command\":\"make\"}", ""));
    assertThat(app.dump()).doesNotContain("text \"A.java\"");
    app.press("Running make…").settle();
    assertThat(app.dump()).contains("text \"A.java\"", "text \"Shell\"", "text \"make\"");
  }

  @Example
  void aPictureTheRequestMentionsShowsInItsBubbleAndItsPathDoesNot() throws IOException {
    Files.write(root.resolve("shot.png"), AgentFilesTest.PNG);
    var app = app("make it look like this @shot.png", 0);
    var dump = app.dump();
    assertThat(dump)
        .contains("picture png")
        .contains("text \"make it look like this\""); // the title keeps the path
    assertThat(
            StepsFixtures.start(
                    Theme.light(), TextMeasurer.monospace(), SIZE, root, "see @gone.png", 0)
                .dump())
        .contains("see @gone.png")
        .doesNotContain("picture png");
  }

  @Example
  void aCallThatWaitsForAnAnswerOpensItsGroup() {
    var app = app("go", 0);
    emit(
        app,
        new AgentEvent.ToolCall("c1", "execute", "{\"command\":\"rm -rf build\"}", ""),
        new AgentEvent.Approval("r1", List.of("c1")));
    var dump = app.dump();
    assertThat(dump)
        .contains("The agent wants to:")
        .contains("text \"Needs your OK\"")
        .contains("text \"Shell\"", "text \"rm -rf build\"");
    assertThat(dump).doesNotContain("Waiting for the model").doesNotContain("key=working");
  }

  @Example
  void aRequestIsABubbleOnTheRightAtMostTwoThirdsOfTheColumn() {
    var long_ =
        ("Please read the whole repository and then write a README that explains what Lotus is, who"
                + " it is for, how to build it, and what the modules do, with screenshots of each view"
                + " and a short note on the licence. ")
            .repeat(2)
            .strip();
    var app = app(long_, 0);
    emit(app, new AgentEvent.Finished("", false));
    var width = widthOf(app, long_.substring(0, 20));
    assertThat(width).isLessThanOrEqualTo(2f / 3f * HarnessView.COLUMN);
    assertThat(width).isGreaterThan(0.4f * HarnessView.COLUMN);
    var shortApp =
        StepsFixtures.start(Theme.light(), TextMeasurer.monospace(), SIZE, root, "short one", 0);
    emit(shortApp, new AgentEvent.Finished("", false));
    assertThat(widthOf(shortApp, "short one")).isLessThan(120f);
    assertThat(Tooltips.boxes(shortApp, "Copy")).isNotEmpty();
    assertThat(Tooltips.boxes(shortApp, HarnessView.REVERT)).hasSize(1);
  }

  private static float widthOf(Headless<Pad.Model, Pad.Msg> app, String start) {
    var m =
        Pattern.compile(
                "text \""
                    + Pattern.quote(start)
                    + "[^\\n]*? \\[(-?[\\d.]+),(-?[\\d.]+) ([\\d.]+)x([\\d.]+)\\]")
            .matcher(app.dump());
    String width =
        null; // the last text that starts so is the one in the transcript, after the tab's and the
    // header's
    while (m.find()) {
      width = m.group(3);
    }
    assertThat(width).as(start).isNotNull();
    return Float.parseFloat(width);
  }

  @Example
  void aRequestSentWhileTheAgentWorksEndsTheRunAndStartsAnother() {
    var app =
        StepsFixtures.start(
            Theme.light(),
            TextMeasurer.monospace(),
            SIZE,
            root,
            s -> {
              var first =
                  Session.apply(
                      s.ask("go"),
                      new AgentEvent.ToolCall("c1", "execute", "{\"command\":\"ls\"}", ""));
              first =
                  Session.apply(
                      first, new AgentEvent.ToolResult("c1", "a", AgentEvent.Outcome.DONE));
              var steered =
                  Session.apply(
                      first.ask("and also this"),
                      new AgentEvent.ToolCall("c2", "execute", "{\"command\":\"pwd\"}", ""));
              return steered;
            },
            3);
    var dump = app.dump();
    assertThat(count(app, "Ran a command")).isEqualTo(1);
    assertThat(count(app, "Running pwd…")).isEqualTo(1);
    assertThat(dump.indexOf("text \"Ran a command\""))
        .isLessThan(dump.indexOf("text \"and also this\""));
    assertThat(dump.indexOf("text \"and also this\""))
        .isLessThan(dump.indexOf("text \"Running pwd…\""));
  }

  @Example
  void subAgentsKeepTheirOwnCardAndAreNotFolded() {
    var app =
        StepsFixtures.start(
            Theme.light(),
            TextMeasurer.monospace(),
            SIZE,
            root,
            s -> {
              var t =
                  Session.apply(
                      s.ask("go"),
                      new AgentEvent.ToolCall("c1", "execute", "{\"command\":\"ls\"}", ""));
              t = Session.apply(t, new AgentEvent.ToolResult("c1", "a", AgentEvent.Outcome.DONE));
              t =
                  Session.apply(
                      t,
                      new AgentEvent.SubAgent(
                          "a1",
                          "Ada",
                          "worker",
                          "Write a file",
                          "",
                          Session.AgentState.RUNNING,
                          ""));
              return Session.apply(
                  t, new AgentEvent.ToolCall("c2", "read_file", "{\"path\":\"A.java\"}", "A.java"));
            },
            0);
    assertThat(app.dump()).contains("text \"Subagents\"").contains("text \"Ada\"");
    assertThat(count(app, "Ran a command")).isEqualTo(1);
    assertThat(count(app, "Reading A.java…")).isEqualTo(1);
  }

  @Example
  void theLiveGroupIsTheNewestPartOfARunningSession() {
    var s = Session.start("s", Session.Mode.ASK).ask("go");
    assertThat(HarnessView.lives(s)).isFalse();
    s = Session.apply(s, new AgentEvent.ToolCall("c1", "execute", "{}", ""));
    assertThat(HarnessView.lives(s)).isTrue();
    s = Session.apply(s, new AgentEvent.Text("b", "so"));
    assertThat(HarnessView.lives(s)).isFalse();
    s = Session.apply(s, new AgentEvent.ToolCall("c2", "execute", "{}", ""));
    assertThat(HarnessView.lives(s)).isTrue();
    assertThat(HarnessView.lives(Session.apply(s, new AgentEvent.Finished("", false)))).isFalse();
  }
}
