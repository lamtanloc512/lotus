package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** How a transcript is cut into steps and prose, and how a group of steps reads in one line. */
class StepsLawsTest {

  private static final Agent EMPTY = Agent.starting("", Session.Mode.ASK);

  private static final List<String> TOOLS =
      List.of(
          "execute",
          "read_file",
          "list_files",
          "grep_files",
          "glob_files",
          "edit_file",
          "multi_edit",
          "write_file",
          "web_fetch",
          "todo_write",
          "diagnostics",
          "general \u203a read_file");

  @Provide
  Arbitrary<Session.Tool> tools() {
    return Combinators.combine(
            Arbitraries.of("c1", "c2", "c3", "c4", "c5", "c6"),
            Arbitraries.of(TOOLS),
            Arbitraries.of("A.java", "src/B.java", "docs/C.md", ""),
            Arbitraries.of(Session.ToolState.values()))
        .as((call, name, path, state) ->
            new Session.Tool(
                call,
                name,
                "{\"pattern\":\"p" + call + "\",\"url\":\"https://h" + call + ".org/x\"}",
                path,
                state,
                ""));
  }

  @Provide
  Arbitrary<Session.Item> items() {
    var agent = Session.start("a", Session.Mode.ASK);
    return Arbitraries.oneOf(
        tools().map(t -> (Session.Item) t),
        tools().map(t -> (Session.Item) t),
        Arbitraries.strings().alpha().ofMaxLength(4).map(t -> (Session.Item) new Session.User(t)),
        Arbitraries.strings()
            .alpha()
            .ofMaxLength(4)
            .map(t -> (Session.Item) new Session.Steer("s-" + t, t, t.isEmpty())),
        Arbitraries.strings()
            .alpha()
            .ofMaxLength(4)
            .map(t -> (Session.Item) new Session.Reply("b", t)),
        Arbitraries.strings()
            .alpha()
            .ofMaxLength(4)
            .map(t -> (Session.Item) new Session.Thought("t", t)),
        Arbitraries.strings()
            .alpha()
            .ofMaxLength(4)
            .map(t -> (Session.Item) new Session.Notice(t, false)),
        Arbitraries.strings()
            .alpha()
            .ofMaxLength(4)
            .map(t -> (Session.Item) new Session.Summary(t)),
        Arbitraries.just((Session.Item) new Session.Plan(List.of())),
        Arbitraries.strings()
            .alpha()
            .ofMaxLength(4)
            .map(t -> (Session.Item) new Session.Checkpoint(t, "")),
        Arbitraries.of("a1", "a2")
            .map(id ->
                (Session.Item)
                    new Session.SubAgent(
                        id, "Ada", "", "", "", Session.AgentState.RUNNING, 0, agent)));
  }

  @Provide
  Arbitrary<List<Session.Item>> transcripts() {
    return items().list().ofMaxSize(24);
  }

  @Provide
  Arbitrary<List<Session.Tool>> someTools() {
    return tools().filter(t -> Steps.role(t) == Steps.Role.CALL).list().ofMinSize(1).ofMaxSize(12);
  }

  // ---- the partition
  // -------------------------------------------------------------------------------

  /**
   * Parts kept from lists cut before are the parts cut from nothing, and a list that grew keeps its
   * older parts.
   */
  @Property
  void keptPartsAreThePartsCutFromNothing(
      @ForAll("transcripts") List<Session.Item> items,
      @ForAll("transcripts") List<Session.Item> other,
      @ForAll("transcripts") List<Session.Item> more) {
    Steps.parts(other);
    var before = Steps.parts(items);
    assertThat(before).isEqualTo(Steps.cut(items));
    var grown = new ArrayList<>(items);
    grown.addAll(more);
    var after = Steps.parts(grown);
    assertThat(after).isEqualTo(Steps.cut(grown));
    for (int i = 0; i < before.size() - 1; i++) {
      assertThat(after.get(i)).isSameAs(before.get(i));
    }
    var changed = new ArrayList<>(grown);
    if (!changed.isEmpty()) {
      changed.set(changed.size() - 1, items.isEmpty() ? changed.getLast() : items.getFirst());
      assertThat(Steps.parts(changed)).isEqualTo(Steps.cut(changed));
    }
  }

  @Property
  void thePartsInOrderAreTheItems(@ForAll("transcripts") List<Session.Item> items) {
    var flat = new ArrayList<Session.Item>();
    int at = 0;
    for (var part : Steps.parts(items)) {
      assertThat(part.first()).isEqualTo(at);
      assertThat(part.items()).isNotEmpty();
      flat.addAll(part.items());
      at += part.items().size();
      assertThat(part.last()).isEqualTo(at - 1);
    }
    assertThat(flat).isEqualTo(items);
  }

  /**
   * A closed turn folds away only the agent's process: a part that folds holds no request, steer,
   * reply, notice, plan, summary or sub-agent, so every answer stays in sight.
   */
  @Property
  void aClosedTurnFoldsOnlyProcess(@ForAll("transcripts") List<Session.Item> items) {
    for (var part : Steps.parts(items)) {
      if (Steps.process(part)) {
        assertThat(part.items())
            .allSatisfy(item ->
                assertThat(Steps.role(item))
                    .isIn(Steps.Role.CALL, Steps.Role.THOUGHT, Steps.Role.SILENT));
      }
    }
  }

  /**
   * Every call of a transcript is in exactly one group's calls, once, in the transcript's order.
   */
  @Property
  void theGroupsHoldEveryCallOnceInOrder(@ForAll("transcripts") List<Session.Item> items) {
    var calls = new ArrayList<Session.Item>();
    for (var item : items) {
      if (item instanceof Session.Tool t && Steps.role(t) == Steps.Role.CALL) {
        calls.add(item);
      }
    }
    var grouped = new ArrayList<Session.Item>();
    for (var part : Steps.parts(items)) {
      if (part instanceof Steps.Group g) {
        grouped.addAll(g.tools());
      }
    }
    assertThat(grouped).containsExactlyElementsOf(calls);
  }

  /** A group's line counts every failed and every refused call once. */
  @Property
  void theSummaryCountsEveryFailedAndRefusedCall(@ForAll("someTools") List<Session.Tool> tools) {
    var sum = Steps.summary(tools);
    assertThat(sum.failed())
        .isEqualTo(tools.stream().filter(t -> t.state() == Session.ToolState.FAILED).count());
    assertThat(sum.denied())
        .isEqualTo(tools.stream().filter(t -> t.state() == Session.ToolState.DENIED).count());
  }

  @Property
  void aGroupHoldsOnlyCallsAndThinkingAndWhatIsNeverShown(
      @ForAll("transcripts") List<Session.Item> items) {
    for (var part : Steps.parts(items)) {
      if (part instanceof Steps.Group g) {
        assertThat(Steps.role(g.items().getFirst())).isEqualTo(Steps.Role.CALL);
        assertThat(g.items())
            .allSatisfy(i ->
                assertThat(Steps.role(i))
                    .isIn(Steps.Role.CALL, Steps.Role.THOUGHT, Steps.Role.SILENT));
        assertThat(g.items())
            .noneMatch(i ->
                i instanceof Session.User
                    || i instanceof Session.Steer
                    || i instanceof Session.Reply
                    || i instanceof Session.Notice
                    || i instanceof Session.Plan
                    || i instanceof Session.Summary
                    || i instanceof Session.SubAgent);
        assertThat(g.tools()).isNotEmpty();
      } else if (part instanceof Steps.Agents a) {
        assertThat(a.items())
            .allSatisfy(i -> assertThat(Steps.role(i)).isIn(Steps.Role.AGENT, Steps.Role.SILENT));
      } else if (part instanceof Steps.One one) {
        assertThat(Steps.role(one.item()))
            .isNotEqualTo(Steps.Role.CALL)
            .isNotEqualTo(Steps.Role.AGENT);
      }
    }
  }

  /** What the streaming agent does: an item is added at the end, and nothing above it moves. */
  @Property
  void addingAnItemChangesOnlyTheNewestPartAndNeverItsKey(
      @ForAll("transcripts") List<Session.Item> items, @ForAll("items") Session.Item next) {
    var before = Steps.parts(items);
    var more = new ArrayList<>(items);
    more.add(next);
    var after = Steps.parts(more);
    if (before.isEmpty()) {
      assertThat(after).hasSize(1);
      return;
    }
    int last = before.size() - 1;
    assertThat(after.subList(0, last)).isEqualTo(before.subList(0, last));
    assertThat(after.size()).isIn(before.size(), before.size() + 1);
    switch (before.get(last)) {
      case Steps.Group g -> {
        if (after.get(last) instanceof Steps.Group h) {
          assertThat(h.key()).isEqualTo(g.key());
          assertThat(h.first()).isEqualTo(g.first());
          assertThat(h.items().subList(0, g.items().size())).isEqualTo(g.items());
        } else {
          assertThat(after.get(last)).isEqualTo(g);
        }
      }
      case Steps.Agents a -> {
        if (after.get(last) instanceof Steps.Agents b) {
          assertThat(b.items().subList(0, a.items().size())).isEqualTo(a.items());
        } else {
          assertThat(after.get(last)).isEqualTo(a);
        }
      }
      case Steps.One one -> assertThat(after.get(last)).isEqualTo(one);
    }
  }

  @Example
  void aRequestInTheMiddleOfATurnEndsTheGroup() {
    var items =
        List.<Session.Item>of(
            new Session.User("go"),
            tool("c1", "execute"),
            tool("c2", "read_file"),
            new Session.User("also this"),
            tool("c3", "execute"));
    var parts = Steps.parts(items);
    assertThat(parts).hasSize(4);
    assertThat(parts.get(1))
        .isInstanceOfSatisfying(Steps.Group.class, g -> assertThat(g.key()).isEqualTo("c1"));
    assertThat(parts.get(3))
        .isInstanceOfSatisfying(Steps.Group.class, g -> assertThat(g.key()).isEqualTo("c3"));
  }

  @Example
  void aSteerInTheMiddleOfATurnEndsTheGroupLikeARequest() {
    var items =
        List.<Session.Item>of(
            new Session.User("go"),
            tool("c1", "execute"),
            new Session.Steer("steer-1", "also this", true),
            tool("c2", "execute"));
    var parts = Steps.parts(items);
    assertThat(parts).hasSize(4);
    assertThat(parts.get(2)).isInstanceOf(Steps.One.class);
    assertThat(parts.get(3))
        .isInstanceOfSatisfying(Steps.Group.class, g -> assertThat(g.key()).isEqualTo("c2"));
  }

  @Example
  void thinkingAndCheckpointsBetweenCallsStayInTheGroupAndThinkingBeforeItsFirstCallDoesNot() {
    var items =
        List.<Session.Item>of(
            new Session.Thought("t0", "first"),
            tool("c1", "execute"),
            new Session.Thought("t1", "then"),
            new Session.Checkpoint("A.java", ""),
            tool("c2", "edit_file"),
            new Session.Reply("b", "done"));
    var parts = Steps.parts(items);
    assertThat(parts).hasSize(3);
    assertThat(parts.get(0)).isInstanceOf(Steps.One.class);
    assertThat(parts.get(1).items()).hasSize(4);
    assertThat(parts.get(2)).isInstanceOf(Steps.One.class);
  }

  @Example
  void subAgentsAreNotFoldedIntoAGroupAndTheirOwnCallsKeepTheirCards() {
    var agent =
        new Session.SubAgent(
            "a1",
            "Ada",
            "",
            "",
            "",
            Session.AgentState.RUNNING,
            0,
            Session.start("a", Session.Mode.ASK));
    var items =
        List.<Session.Item>of(
            tool("c1", "execute"),
            agent,
            tool("c2", "general \u203a read_file"),
            tool("c3", "execute"));
    var parts = Steps.parts(items);
    assertThat(parts)
        .extracting(p -> p.getClass().getSimpleName())
        .containsExactly("Group", "Agents", "One", "Group");
  }

  @Example
  void theTodoToolIsKeptButNeverStartsAGroup() {
    var parts = Steps.parts(List.of(tool("c1", "todo_write"), tool("c2", "execute")));
    assertThat(parts).extracting(p -> p.getClass().getSimpleName()).containsExactly("One", "Group");
  }

  // ---- when a group is open
  // --------------------------------------------------------------------------

  @Property
  void aGroupIsOpenWhenACallWaitsOrFailed(@ForAll("someTools") List<Session.Tool> tools) {
    var group = new Steps.Group(0, new ArrayList<Session.Item>(tools));
    assertThat(Steps.openByDefault(group))
        .isEqualTo(
            tools.stream()
                .anyMatch(t ->
                    t.state() == Session.ToolState.ASKING
                        || t.state() == Session.ToolState.FAILED));
    var key = Agent.steps("s", group.key());
    assertThat(EMPTY.open(key, Steps.openByDefault(group))).isEqualTo(Steps.openByDefault(group));
    assertThat(EMPTY.flip(key).open(key, Steps.openByDefault(group)))
        .isEqualTo(!Steps.openByDefault(group));
  }

  @Property
  void aPressOnAGroupDoesNotTouchAnyOtherPart(
      @ForAll("someTools") List<Session.Tool> tools,
      @ForAll("someTools") List<Session.Tool> others) {
    var a = Agent.steps("s", tools.getFirst().call());
    var b = Agent.call("s", others.getFirst().call());
    var chat = EMPTY.flip(b);
    assertThat(chat.flip(a).open(b, false)).isEqualTo(chat.open(b, false));
    assertThat(a).isNotEqualTo(b);
  }

  // ---- the summary line
  // ------------------------------------------------------------------------------

  private static Session.Tool tool(String call, String name) {
    return new Session.Tool(call, name, "{}", "", Session.ToolState.DONE, "");
  }

  private static Session.Tool tool(
      String name, String path, String input, Session.ToolState state) {
    return new Session.Tool("c", name, input, path, state, "");
  }

  @Example
  void kindsAreCountedInTheOrderTheyFirstAppear() {
    var done = Session.ToolState.DONE;
    var tools = new ArrayList<Session.Tool>();
    for (int i = 0; i < 4; i++) {
      tools.add(tool("execute", "", "{\"command\":\"ls\"}", done));
    }
    tools.add(tool("read_file", "README.md", "{}", done));
    assertThat(Steps.summary(tools).text()).isEqualTo("Ran 4 commands, read README.md");
    assertThat(
            Steps.summary(
                    List.of(
                        tool("read_file", "a/A", "{}", done),
                        tool("read_file", "B", "{}", done),
                        tool("read_file", "C", "{}", done)))
                .text())
        .isEqualTo("Read 3 files");
    assertThat(
            Steps.summary(
                    List.of(
                        tool("edit_file", "src/Pad.java", "{}", done),
                        tool("write_file", "X.java", "{}", done),
                        tool("edit_file", "A.java", "{}", done),
                        tool("edit_file", "B.java", "{}", done)))
                .text())
        .isEqualTo("Edited Pad.java and 2 more, wrote X.java");
    assertThat(
            Steps.summary(
                    List.of(
                        tool("grep_files", "", "{\"pattern\":\"a\"}", done),
                        tool("glob_files", "", "{\"pattern\":\"*.md\"}", done)))
                .text())
        .isEqualTo("Searched 2 patterns");
    assertThat(
            Steps.summary(
                    List.of(tool("web_fetch", "", "{\"url\":\"https://github.com/a/b\"}", done)))
                .text())
        .isEqualTo("Fetched github.com");
    assertThat(Steps.summary(List.of(tool("execute", "", "{}", done))).text())
        .isEqualTo("Ran a command");
    assertThat(
            Steps.summary(
                    List.of(
                        tool("edit_file", "A.java", "{}", done),
                        tool("edit_file", "src/A.java", "{}", done)))
                .text())
        .isEqualTo("Edited A.java");
    assertThat(
            Steps.summary(
                    List.of(
                        tool("diagnostics", "", "{}", done), tool("diagnostics", "", "{}", done)))
                .text())
        .isEqualTo("Used diagnostics 2 times");
  }

  @Example
  void aFailedOrRefusedCallIsCountedApart() {
    var s =
        Steps.summary(
            List.of(
                tool("execute", "", "{}", Session.ToolState.FAILED),
                tool("execute", "", "{}", Session.ToolState.DONE),
                tool("edit_file", "A.java", "{}", Session.ToolState.DENIED)));
    assertThat(s.text()).isEqualTo("Ran 2 commands, edited A.java");
    assertThat(s.failed()).isEqualTo(1);
    assertThat(s.denied()).isEqualTo(1);
  }

  @Property
  void theSummaryNamesEachKindOnceInTheOrderItFirstAppears(
      @ForAll("someTools") List<Session.Tool> tools) {
    var kinds = tools.stream().map(Steps::kind).distinct().toList();
    var summary = Steps.summary(tools);
    // a phrase may hold a comma only through a file name or a pattern, which the generators keep
    // free of one
    var phrases = List.of(summary.text().split(", "));
    assertThat(phrases).hasSize(kinds.size());
    assertThat(Character.isUpperCase(summary.text().charAt(0))).isTrue();
    assertThat(summary.failed())
        .isEqualTo((int) tools.stream().filter(t -> t.state() == Session.ToolState.FAILED).count());
    assertThat(summary.denied())
        .isEqualTo((int) tools.stream().filter(t -> t.state() == Session.ToolState.DENIED).count());
    var verbs =
        kinds.stream()
            .map(k -> {
              var forms = k.startsWith("use ") ? List.of("used", "using", "use") : VERBS.get(k);
              var tense =
                  Steps.Tense.of(tools.stream().filter(c -> Steps.kind(c).equals(k)).toList());
              return tense.verb(forms.get(0), forms.get(1), forms.get(2));
            })
            .toList();
    var said = new ArrayList<String>();
    for (var phrase : phrases) {
      said.add(phrase.split(" ")[0].toLowerCase());
    }
    assertThat(said).isEqualTo(verbs);
  }

  private static final Map<String, List<String>> VERBS =
      Map.of(
          "command",
          List.of("ran", "running", "run"),
          "read",
          List.of("read", "reading", "read"),
          "list",
          List.of("listed", "listing", "list"),
          "search",
          List.of("searched", "searching", "search"),
          "edit",
          List.of("edited", "editing", "edit"),
          "write",
          List.of("wrote", "writing", "write"),
          "fetch",
          List.of("fetched", "fetching", "fetch"));

  @Property
  void theSummaryOfMoreCallsOfTheSameKindsHasTheSameKindsInTheSameOrder(
      @ForAll("someTools") List<Session.Tool> tools, @ForAll("someTools") List<Session.Tool> more) {
    var all = new ArrayList<>(tools);
    all.addAll(more);
    var base = tools.stream().map(Steps::kind).distinct().toList();
    var grown = all.stream().map(Steps::kind).distinct().toList();
    assertThat(grown.subList(0, base.size())).isEqualTo(base);
  }

  @Property
  void namesAreOneTwoOrTheFirstAndACount(@ForAll("someTools") List<Session.Tool> tools) {
    var names = tools.stream().map(Session.Tool::call).distinct().toList();
    var text = Steps.names(names);
    assertThat(text).startsWith(names.getFirst());
    if (names.size() >= 3) {
      assertThat(text).endsWith(" and " + (names.size() - 1) + " more");
    }
  }
}
