package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.api.Access;
import lotus.api.Color;
import lotus.api.Drag;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;
import lotus.api.Role;
import lotus.core.Headless;
import lotus.core.Rect;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Hue;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.pad.agent.Bots;
import lotus.pad.agent.CrewDesk;
import lotus.pad.agent.SessionStore;
import lotus.pad.agent.TabGroups;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Sessions an agent starts stand in a group with its tab; the group folds, moves, comes apart and
 * closes as one; a session whose worktree is gone is read-only and never moves the window.
 */
class TabGroupsTest {

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("groups");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  /** A backend whose task asks first when it says ASK, else answers and ends. */
  static final class Grouping extends CrewTest.Crewed {
    @Override
    public void run(
        Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
      requests.add(request);
      folders.add(folder);
      if (request.contains("ASK")) {
        emit.accept(
            new AgentEvent.ToolCall("c1", "bash", "{\"command\":\"mvn test\"}", "mvn test"));
        emit.accept(new AgentEvent.Approval("r1", List.of("c1")));
      } else {
        emit.accept(new AgentEvent.Text("b" + requests.size(), "Done."));
        emit.accept(new AgentEvent.Finished("", false));
      }
    }
  }

  private Headless<Pad.Model, Pad.Msg> pad(CrewTest.Crewed agent) {
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, agent);
    return Headless.start(
            Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1300, 820),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle();
  }

  private static String spawn(
      Headless<Pad.Model, Pad.Msg> app, String parent, String title, String prompt) {
    app.send(
            new Crews.Asked(
                new CrewDesk.Spawn(parent, "reviewer", title, prompt, new CompletableFuture<>())))
        .settle();
    var spawned = app.state().harness().layout().bots().spawned();
    return spawned.keySet().stream()
        .filter(id -> app.state().harness().byId(id).orElseThrow().title().equals(title))
        .findFirst()
        .orElseThrow();
  }

  /**
   * {@code app} with the sessions beside the code, where the tab strip and its groups are: the
   * Agent view lists the sessions in its sidebar (ADR 0124).
   */
  static Headless<Pad.Model, Pad.Msg> beside(Headless<Pad.Model, Pad.Msg> app) {
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    if (!app.state().harness().layout().right()) {
      app.send(new Harness.ToggleRight()).settle();
    }
    return app;
  }

  /**
   * {@code app} in a wider window with the panel beside the code dragged wider, so its tab strip
   * shows a whole group.
   */
  private static void wide(Headless<Pad.Model, Pad.Msg> app) {
    app.resize(Size.of(2000, 820)).settle();
    float x = 2000 - 411;
    app.down(x, 400).hover(x - 400, 400).hover(x - 700, 400).up(x - 700, 400).settle();
  }

  private static int index(Headless<Pad.Model, Pad.Msg> app, String id) {
    var h = app.state().harness();
    return h.sessions().indexOf(h.byId(id).orElseThrow());
  }

  private static List<TabGroups.Segment> segments(Headless<Pad.Model, Pad.Msg> app) {
    var layout = app.state().harness().layout();
    return layout.segments(layout.tabs());
  }

  /**
   * Started sessions join their starter's group, each placed after the group's last tab, not at the
   * strip's end.
   */
  @Example
  void startedSessionsJoinTheirStartersGroupAtItsEnd() {
    var app = pad(new Grouping());
    app.type("Ship the feature").key("enter").settle();
    var main = app.state().harness().session().id();
    app.send(new Harness.NewSession()).settle();
    var other = app.state().harness().session().id();
    app.send(new Harness.PickSession(index(app, main))).settle();

    var a = spawn(app, main, "Review", "Review the diff");
    var b = spawn(app, main, "Tests", "Run the tests");

    assertThat(app.state().harness().layout().tabs()).containsExactly(main, a, b, other);
    assertThat(segments(app))
        .containsExactly(
            new TabGroups.Group(main, List.of(main, a, b), false), new TabGroups.Plain(other));
    beside(app);
    assertThat(app.dump()).contains(PadView.groupKey(main)).contains("text \"Ship the feature\"");
  }

  /**
   * A window whose shown session {@code s1}, "Ship the feature", started three: {@code s2} waiting
   * for the user, {@code s3} at work and {@code s4} done, in a worktree since removed; {@code s5}
   * is a session of its own. Built as state, since a backend run headless ends its turn when its
   * run returns.
   */
  static Pad.Model crew(Pad.Model start) {
    var h = start.harness();
    var main =
        Session.apply(
            Session.apply(
                h.session().ask("Ship the feature"),
                new AgentEvent.Text("b1", "Splitting it across the bots.")),
            new AgentEvent.Finished("", false));
    h = h.put(main);
    String[][] kids = {
      {"Review the diff", "ask"}, {"Run the test suite", "work"}, {"Write the changelog", "done"}
    };
    var bots = h.layout().bots();
    for (var kid : kids) {
      h = h.fresh(Session.Mode.AUTO);
      var s = h.session().titled(kid[0]).ask(kid[0]);
      s =
          switch (kid[1]) {
            case "ask" ->
                Session.apply(
                    Session.apply(
                        s,
                        new AgentEvent.ToolCall(
                            "c1", "bash", "{\"command\":\"mvn test\"}", "mvn test")),
                    new AgentEvent.Approval("r1", List.of("c1")));
            case "work" -> s;
            default ->
                Session.apply(
                    Session.apply(s, new AgentEvent.Text("b1", "Done.")),
                    new AgentEvent.Finished("", false));
          };
      h = h.put(s);
      if (kid[1].equals("work")) {
        h = h.layout(h.layout().elapsed(s.id(), Optional.of(12)));
      }
      if (kid[1].equals("done")) { // its worktree, since removed
        h =
            h.layout(
                h.layout()
                    .rooted(
                        s.id(),
                        start.root().resolveSibling(start.root().getFileName() + "-notes")));
      }
      bots = bots.spawned(s.id(), new Bots.Spawned(main.id(), "reviewer"));
    }
    h = h.fresh(Session.Mode.AUTO);
    h = h.put(h.session().titled("Notes"));
    h = h.layout(h.layout().bots(bots));
    return start.harness(h.current(h.sessions().indexOf(h.byId(main.id()).orElseThrow())));
  }

  static Headless<Pad.Model, Pad.Msg> crewed(
      Path root, Theme theme, TextMeasurer text, CrewTest.Crewed agent) {
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, agent);
    var base = Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN);
    var program = new Program<>(crew(base.init()), base.initCmd(), base.view(), base.update());
    return Headless.start(program, Size.of(1300, 820), text, Platform.MAC, true).settle();
  }

  /** The seeded window holds one group of four tabs, then the session of its own. */
  @Example
  void theSeededCrewIsOneGroup() {
    var app = crewed(root, Theme.light(), TextMeasurer.monospace(), new Grouping());
    assertThat(segments(app))
        .containsExactly(
            new TabGroups.Group("s1", List.of("s1", "s2", "s3", "s4"), false),
            new TabGroups.Plain("s5"));
    var h = app.state().harness();
    assertThat(h.byId("s2").orElseThrow().phase()).isEqualTo(Session.Phase.ASKING);
    assertThat(h.byId("s3").orElseThrow().phase()).isEqualTo(Session.Phase.RUNNING);
  }

  /**
   * The chip folds the group to itself and the root's tab, counting what it hides, what works and
   * pulsing while one waits; showing a hidden session opens the group again.
   */
  @Example
  void aFoldedGroupCountsItsHiddenTabsAndOpensForOne() {
    var app = beside(crewed(root, Theme.light(), TextMeasurer.monospace(), new Grouping()));
    var main = "s1";
    var asking = "s2";
    var working = "s3";
    assertThat(app.dump()).contains(PadView.sessionKey(asking));

    app.send(new Harness.ToggleGroup(main)).settle();
    var group = (TabGroups.Group) segments(app).getFirst();
    assertThat(group.collapsed()).isTrue();
    assertThat(group.shown(app.state().harness().session().id())).containsExactly(main);
    var dump = app.dump();
    assertThat(dump)
        .contains("text \"+3\"")
        .contains("text \"1\"")
        .doesNotContain(PadView.sessionKey(asking))
        .doesNotContain(PadView.sessionKey(working));
    assertThat(dump).contains(" pulse");

    app.send(new Harness.PickSession(index(app, asking))).settle();
    assertThat(app.state().harness().session().id()).isEqualTo(asking);
    assertThat(app.state().harness().layout().groups().collapsed(main)).isFalse();
    assertThat(app.dump()).contains(PadView.sessionKey(asking));
  }

  /** Folding the group of the shown child shows the root instead. */
  @Example
  void foldingTheShownChildsGroupShowsItsRoot() {
    var app = pad(new Grouping());
    app.type("Ship the feature").key("enter").settle();
    var main = app.state().harness().session().id();
    var child = spawn(app, main, "Review", "Review the diff");
    app.send(new Harness.PickSession(index(app, child))).settle();
    app.send(new Harness.ToggleGroup(main)).settle();
    assertThat(app.state().harness().session().id()).isEqualTo(main);
  }

  @Example
  void aPinnedSessionStaysVisibleInAFoldedGroup() {
    var app = beside(crewed(root, Theme.light(), TextMeasurer.monospace(), new Grouping()));
    app.send(new Harness.PinSession("s2", true)).send(new Harness.ToggleGroup("s1")).settle();
    assertThat(app.state().harness().layout().groups().collapsed("s1")).isTrue();
    assertThat(app.dump())
        .contains(PadView.sessionKey("s2"), "text \"+2\"")
        .doesNotContain(PadView.sessionKey("s3"));
    app.send(new Harness.PinSession("s2", false)).settle();
    assertThat(app.dump()).doesNotContain(PadView.sessionKey("s2")).contains("text \"+3\"");
  }

  /**
   * Ungroup keeps the tabs as plain tabs; Remove from Group takes one out; both are kept in the
   * workspace.
   */
  @Example
  void ungroupAndRemoveFromGroupKeepTheTabs() {
    var app = pad(new Grouping());
    app.type("Ship the feature").key("enter").settle();
    var main = app.state().harness().session().id();
    var a = spawn(app, main, "Review", "Review the diff");
    var b = spawn(app, main, "Tests", "Run the tests");

    app.send(new Harness.RemoveFromGroup(a)).settle();
    assertThat(segments(app))
        .contains(new TabGroups.Plain(a))
        .contains(new TabGroups.Group(main, List.of(main, b), false));
    app.send(new Harness.Ungroup(main)).settle();
    assertThat(segments(app)).allMatch(s -> s instanceof TabGroups.Plain);
    assertThat(app.state().harness().layout().tabs()).contains(main, a, b);

    var w = Workspace.of(app.state(), SessionStore.NONE);
    assertThat(w.sessions()).filteredOn(Workspace.SessionTab::apart).hasSize(2);
  }

  /**
   * The chip's menu asks before Close Group; confirmed, the group's tabs close and their sessions
   * stay.
   */
  @Example
  void closeGroupAsksThenClosesTheTabsOnly() {
    var app = pad(new Grouping());
    app.type("Ship the feature").key("enter").settle();
    var main = app.state().harness().session().id();
    var a = spawn(app, main, "Review", "Review the diff");
    app.send(new Harness.NewSession()).settle();
    var other = app.state().harness().session().id();
    app.send(
            new Alerts.Ask(
                new Alerts.Alert(
                    "Close this group's tabs?", "", "Close Group", new Harness.CloseGroup(main))))
        .settle();
    assertThat(app.state().harness().layout().tabs()).contains(main, a);
    app.send(new Alerts.Confirm()).settle();
    assertThat(app.state().harness().layout().tabs()).containsExactly(other);
    assertThat(app.state().harness().byId(main)).isPresent();
    assertThat(app.state().harness().byId(a)).isPresent();
  }

  /**
   * Dragging the chip moves the whole group; dragging a tab out of its group leaves it at the
   * group's edge.
   */
  @Example
  void theChipMovesTheGroupAndATabStaysInIt() {
    var app = pad(new Grouping());
    app.type("Ship the feature").key("enter").settle();
    var main = app.state().harness().session().id();
    var a = spawn(app, main, "Review", "Review the diff");
    app.send(new Harness.NewSession()).settle();
    var other = app.state().harness().session().id();
    assertThat(app.state().harness().layout().tabs()).containsExactly(main, a, other);

    var h = app.state().harness();
    var moved =
        Harness.droppingGroup(
            h,
            main,
            new Drag(
                Drag.Phase.END, 0, 0, 0, 0, Drag.Room.NONE, List.of(PadView.sessionKey(other))));
    assertThat(moved.layout().tabs()).containsExactly(other, main, a);

    var dragged =
        Harness.dropping(
            moved,
            a,
            new Drag(
                Drag.Phase.END, 0, 0, 0, 0, Drag.Room.NONE, List.of(PadView.sessionKey(other))));
    assertThat(dragged.layout().tabs())
        .as("a drop left of its group lands at the group's left edge")
        .containsExactly(other, a, main);
  }

  /**
   * Law, by example: folded groups and sessions apart read back from the workspace; a file without
   * them loads.
   */
  @Example
  void theWorkspaceKeepsFoldedGroupsAndSessionsApart() {
    var tabs =
        List.of(
            new Workspace.SessionTab(
                Optional.of("a"), Optional.empty(), Map.of(), Optional.empty(), "", true, false),
            new Workspace.SessionTab(
                Optional.of("b"),
                Optional.empty(),
                Map.of(),
                Optional.of(new Workspace.By(0, "reviewer")),
                "",
                false,
                true));
    var w =
        new Workspace(
            true,
            true,
            Workspace.Page.FILES,
            false,
            tabs,
            0,
            List.of(),
            -1,
            Optional.empty(),
            false,
            List.of(),
            -1,
            Workspace.GitLook.DEFAULT);
    var text = Workspace.encode(w);
    assertThat(text).contains("session-group 0 collapsed").contains("session-group 1 apart");
    assertThat(Workspace.decode(text)).isEqualTo(Result.ok(w));
    var old =
        text.lines()
            .filter(l -> !l.startsWith("session-group"))
            .collect(Collectors.joining("\n", "", "\n"));
    var read = Workspace.decode(old).fold(x -> x, e -> null);
    assertThat(read).isNotNull();
    assertThat(read.sessions())
        .noneMatch(Workspace.SessionTab::collapsed)
        .noneMatch(Workspace.SessionTab::apart);
  }

  /**
   * A session whose worktree was removed: showing it leaves the window where it is, the composer
   * says why it is read-only, and neither the user's send nor its starter's message reaches the
   * agent.
   */
  @Example
  void aSessionWhoseWorktreeIsGoneIsReadOnly() throws IOException {
    var agent = new CrewTest.Crewed();
    agent.bots =
        List.of(
            new Bots.Bot(
                "reviewer",
                "Reviewer",
                "Reads a diff",
                "Be terse.",
                AgentSettings.Provider.CLAUDE_CODE,
                "",
                "claude-sonnet-4-6",
                AgentSettings.Effort.HIGH,
                Session.Mode.AUTO,
                true));
    var app = pad(agent);
    app.type("Ship the feature").key("enter").settle();
    var main = app.state().harness().session().id();
    var request =
        new CrewDesk.Spawn(
            main, "reviewer", "Review", "Review the diff", new CompletableFuture<>());
    app.send(new Crews.Asked(request)).settle();
    var child = app.state().harness().layout().tabs().getLast();
    var tree = Files.createDirectories(root.resolve("trees").resolve(child));
    app.send(new Crews.TreeMade(request, child, "reviewer", Result.ok(tree))).settle();
    Files.delete(tree);
    var before = agent.requests.size();

    app.send(new Harness.PickSession(index(app, child))).settle();

    assertThat(app.state().root()).isEqualTo(root.toAbsolutePath().normalize());
    assertThat(app.state().harness().session().id()).isEqualTo(child);
    assertThat(app.state().harness().layout().gone(child)).isTrue();
    assertThat(app.dump())
        .contains("worktree was removed (" + tree + ")")
        .doesNotContain("composer-text");

    app.send(new Harness.Draft(Optional.of(child), "Go on"))
        .send(new Harness.Send(Optional.of(child)))
        .settle();
    assertThat(agent.requests).hasSize(before);
    var answer = new CompletableFuture<String>();
    app.send(new Crews.Asked(new CrewDesk.Message(main, child, "Go on", answer))).settle();
    assertThat(answer.join()).contains("read-only");
    assertThat(agent.requests).hasSize(before);

    Files.createDirectories(tree);
    app.send(new Harness.PickSession(index(app, main))).settle();
    app.send(new Harness.PickSession(index(app, child))).settle();
    assertThat(app.state().harness().layout().gone(child)).as("checked again when shown").isFalse();
    assertThat(app.state().root()).isEqualTo(tree.toAbsolutePath().normalize());
  }

  static final class Summing extends CrewTest.Crewed {
    final List<Path> summed = new ArrayList<>();

    @Override
    public String summarize(Path folder, String prompt) {
      summed.add(folder);
      return "summary";
    }
  }

  private record Child(Headless<Pad.Model, Pad.Msg> app, String main, String child, Path tree) {}

  private Child spawnedInATree(CrewTest.Crewed agent) throws IOException {
    agent.bots =
        List.of(
            new Bots.Bot(
                "reviewer",
                "Reviewer",
                "Reads a diff",
                "Be terse.",
                AgentSettings.Provider.CLAUDE_CODE,
                "",
                "claude-sonnet-4-6",
                AgentSettings.Effort.HIGH,
                Session.Mode.AUTO,
                true));
    var app = pad(agent);
    app.type("Ship the feature").key("enter").settle();
    var main = app.state().harness().session().id();
    var request =
        new CrewDesk.Spawn(
            main, "reviewer", "Review", "Review the diff", new CompletableFuture<>());
    app.send(new Crews.Asked(request)).settle();
    var child = app.state().harness().layout().tabs().getLast();
    var tree = Files.createDirectories(root.resolve("trees").resolve(child));
    app.send(new Crews.TreeMade(request, child, "reviewer", Result.ok(tree))).settle();
    return new Child(app, main, child, tree);
  }

  /**
   * A session whose worktree is gone is read-only however it comes to be shown: here, by deleting
   * the shown one.
   */
  @Example
  void aGoneSessionShownByDeletingTheShownOneIsReadOnly() throws IOException {
    var agent = new CrewTest.Crewed();
    var c = spawnedInATree(agent);
    var app = c.app();
    Files.delete(c.tree());
    app.send(new Harness.NewSession()).settle();
    var h = app.state().harness();
    var other = h.session().id();
    var before = agent.requests.size();

    app.send(new Menus.DeleteSession(h.sessions().indexOf(h.byId(other).orElseThrow()))).settle();

    assertThat(app.state().harness().session().id()).isEqualTo(c.child());
    assertThat(app.state().harness().layout().gone(c.child())).isTrue();
    assertThat(app.dump()).contains("worktree was removed").doesNotContain("composer-text");
    app.send(new Harness.Draft(Optional.of(c.child()), "Go on"))
        .send(new Harness.Send(Optional.of(c.child())))
        .settle();
    assertThat(agent.requests).hasSize(before);
  }

  /**
   * A send whose folder went away after the session was shown never reaches the agent, and marks it
   * read-only.
   */
  @Example
  void aSendIntoAFolderGoneSinceItWasShownIsRefused() throws IOException {
    var agent = new CrewTest.Crewed();
    var c = spawnedInATree(agent);
    var app = c.app();
    app.send(new Harness.PickSession(index(app, c.child()))).settle();
    assertThat(app.state().harness().layout().gone(c.child())).isFalse();
    Files.delete(c.tree());
    var before = agent.requests.size();

    app.send(new Harness.Draft(Optional.of(c.child()), "Go on"))
        .send(new Harness.Send(Optional.of(c.child())))
        .settle();

    assertThat(agent.requests).hasSize(before);
    assertThat(app.state().harness().layout().gone(c.child())).isTrue();
    assertThat(app.dump()).contains("worktree was removed");
  }

  /** Compacting a read-only session asks no model for a summary. */
  @Example
  void aGoneSessionIsNotCompacted() throws IOException {
    var agent = new Summing();
    var c = spawnedInATree(agent);
    var app = c.app();
    Files.delete(c.tree());
    app.send(new Harness.PickSession(index(app, c.child()))).settle();
    assertThat(app.state().harness().layout().gone(c.child())).isTrue();

    app.send(new Harness.Compact()).settle();

    assertThat(agent.summed).isEmpty();
  }

  /**
   * Folding the shown child's group after its root's tab was closed keeps the child's tab in the
   * strip.
   */
  @Example
  void foldingAGroupWhoseRootIsClosedKeepsTheShownTab() {
    var app = beside(crewed(root, Theme.light(), TextMeasurer.monospace(), new Grouping()));
    app.send(new Harness.PickSession(index(app, "s2"))).settle();
    app.send(new Harness.CloseTab("s1")).settle();

    app.send(new Harness.ToggleGroup("s1")).settle();

    assertThat(app.state().harness().session().id()).isEqualTo("s2");
    assertThat(app.dump())
        .contains(PadView.sessionKey("s2"))
        .doesNotContain(PadView.sessionKey("s3"))
        .doesNotContain(PadView.sessionKey("s4"));
  }

  static final class Listing extends CrewTest.Crewed {
    final List<AgentSettings.Provider> listed = new CopyOnWriteArrayList<>();

    @Override
    public List<String> commands(Path root, AgentSettings.Provider provider) {
      listed.add(provider);
      return List.of();
    }
  }

  /**
   * The backend's own slash commands are read for the provider the shown session runs on, not the
   * global one.
   */
  @Example
  void slashCommandsAreReadForTheSessionsOwnProvider() throws IOException {
    var agent = new Listing();
    var c = spawnedInATree(agent);
    var app = c.app();
    assertThat(agent.settings().provider()).isNotEqualTo(AgentSettings.Provider.CLAUDE_CODE);
    app.send(new Harness.PickSession(index(app, c.child()))).settle();
    agent.listed.clear();

    app.send(new Harness.Draft(Optional.empty(), "/")).settle();

    assertThat(agent.listed).containsExactly(AgentSettings.Provider.CLAUDE_CODE);
  }

  /**
   * Edit Group… from the chip's menu opens a popover under the chip: the name typed replaces the
   * one selected and shows on the chip at once, a swatch colours the chip, Enter keeps both; Escape
   * gives the next edit up; an empty name goes back to the root's title.
   */
  @Example
  void theChipsMenuNamesAndColoursTheGroup() {
    var app = beside(crewed(root, Theme.light(), TextMeasurer.monospace(), new Grouping()));
    var k = Kit.<Pad.Msg>of(Theme.light());
    wide(app);
    var chip = chipBounds(app);
    app.rightClick(chip.center().x(), chip.center().y()).settle();
    app.press("Edit Group…").settle();

    var edit = (Harness.GroupEdit) app.state().harness().dialog().orElseThrow();
    assertThat(edit.root()).isEqualTo("s1");
    assertThat(edit.at().y()).isLessThanOrEqualTo(chip.y());
    assertThat(edit.at().y() + edit.at().spanY()).isGreaterThanOrEqualTo(chip.y() + chip.height());
    assertThat(edit.at().x()).isLessThanOrEqualTo(chip.x());
    assertThat(app.access().nodes())
        .anyMatch(n -> n.access().label().equals(Optional.of("Group name")));

    app.type("Docs pass").settle();
    assertThat(groupDump(app)).contains("\"Docs pass\"");
    clickNamed(app, "Pink");
    assertThat(groupDump(app)).contains(hex(k.hue(Hue.PINK)));
    assertThat(radio(app, "Pink")).contains(Access.Checked.ON);
    app.key("enter").settle();

    assertThat(app.state().harness().dialog()).isEmpty();
    var groups = app.state().harness().layout().groups();
    assertThat(groups.name("s1")).contains("Docs pass");
    assertThat(groups.hue("s1")).contains(Hue.PINK);
    var saved = Workspace.encode(Workspace.of(app.state(), SessionStore.NONE));
    assertThat(saved)
        .contains("session-group 0 name Docs pass")
        .contains("session-group 0 hue pink");

    chip = chipBounds(app);
    app.rightClick(chip.center().x(), chip.center().y()).settle();
    app.press("Edit Group…").settle();
    app.type("Other").settle();
    clickNamed(app, "Green");
    app.key("escape").settle();
    groups = app.state().harness().layout().groups();
    assertThat(groups.name("s1")).contains("Docs pass");
    assertThat(groups.hue("s1")).contains(Hue.PINK);
    assertThat(groupDump(app)).contains("\"Docs pass\"").contains(hex(k.hue(Hue.PINK)));

    app.send(new Harness.EditGroup("s1", edit.at())).settle();
    app.key("backspace").key("enter").settle();
    assertThat(app.state().harness().layout().groups().name("s1")).isEmpty();
    assertThat(groupDump(app)).contains("\"Ship the feature\"");
  }

  /** A group never edited is drawn in its hashed hue, as before groups could be coloured. */
  @Example
  void aGroupNeverEditedKeepsItsHashedHue() {
    var app = beside(crewed(root, Theme.dark(), TextMeasurer.monospace(), new Grouping()));
    var k = Kit.<Pad.Msg>of(Theme.dark());
    var key = app.state().harness().library().files().getOrDefault("s1", "s1");
    assertThat(groupDump(app)).contains(hex(TabGroups.hue(key, k.hues())));
  }

  static Rect chipBounds(Headless<Pad.Model, Pad.Msg> app) {
    return app.access().nodes().stream()
        .filter(n -> n.access().role().equals(Optional.of(Role.BUTTON)))
        .filter(n -> n.access().label().filter(l -> l.startsWith(chipName(app))).isPresent())
        .map(n -> app.access().screen(n.id()).orElseThrow())
        .findFirst()
        .orElseThrow();
  }

  private static String chipName(Headless<Pad.Model, Pad.Msg> app) {
    var groups = app.state().harness().layout().groups();
    return TabGroups.title(groups, "s1", "Ship the feature");
  }

  static void clickNamed(Headless<Pad.Model, Pad.Msg> app, String name) {
    var at =
        app.access().nodes().stream()
            .filter(n -> n.access().label().equals(Optional.of(name)))
            .map(n -> app.access().screen(n.id()).orElseThrow())
            .findFirst()
            .orElseThrow()
            .center();
    app.click(at.x(), at.y()).settle();
  }

  private static Optional<Access.Checked> radio(Headless<Pad.Model, Pad.Msg> app, String name) {
    return app.access().nodes().stream()
        .filter(n -> n.access().role().equals(Optional.of(Role.RADIO)))
        .filter(n -> n.access().label().equals(Optional.of(name)))
        .findFirst()
        .flatMap(n -> n.access().checked());
  }

  private static String hex(Color c) {
    return "background=" + String.format("#%08X", c.argb());
  }

  /** Deleting the root of a folded group forgets its fold. */
  @Example
  void deletingAFoldedGroupsRootForgetsTheFold() {
    var app = crewed(root, Theme.light(), TextMeasurer.monospace(), new Grouping());
    app.send(new Harness.ToggleGroup("s1")).settle();
    assertThat(app.state().harness().layout().groups().collapsed()).containsExactly("s1");

    app.send(new Menus.DeleteSession(index(app, "s1"))).settle();

    assertThat(app.state().harness().layout().groups().collapsed()).isEmpty();
  }

  /** With the shown tab outside a group, no member of the group curves: its line runs straight. */
  @Example
  void aGroupWithoutTheShownTabRunsStraight() {
    var app = beside(crewed(root, Theme.light(), TextMeasurer.monospace(), new Grouping()));
    app.send(new Harness.PickSession(index(app, "s2"))).settle();
    app.send(new Harness.CloseTab("s1")).settle();
    app.send(new Harness.CloseTab("s3")).settle();
    app.send(new Harness.CloseTab("s4")).settle();
    assertThat(groupDump(app)).contains("drawing");

    app.send(new Harness.PickSession(index(app, "s5"))).settle();

    assertThat(groupDump(app)).doesNotContain("drawing");
  }

  /**
   * Showing another tab, in a group or out of it, moves no tab: only the outline comes and goes.
   */
  @Example
  void showingATabMovesNone() {
    var app = crewed(root, Theme.light(), TextMeasurer.monospace(), new Grouping());
    app.send(new Harness.PickSession(index(app, "s5"))).settle();
    var places = tabPlaces(app);
    for (var id : List.of("s1", "s2", "s4", "s5")) {
      app.send(new Harness.PickSession(index(app, id))).settle();
      assertThat(tabPlaces(app)).as("showing " + id).isEqualTo(places);
    }
  }

  private static List<String> tabPlaces(Headless<Pad.Model, Pad.Msg> app) {
    return app.dump()
        .lines()
        .filter(l -> l.contains("key=session-tab-") || l.contains("key=group-chip-"))
        .map(l -> l.strip().replaceAll("^(key=\\S+) \\S+ (\\[[^]]*\\]).*", "$1 $2"))
        .toList();
  }

  private static String groupDump(Headless<Pad.Model, Pad.Msg> app) {
    var lines = app.dump().lines().toList();
    int from = 0;
    while (!lines.get(from).contains("key=session-group-s1")) {
      from++;
    }
    int depth = lines.get(from).indexOf("key=");
    var out = new StringBuilder();
    for (int i = from + 1;
        i < lines.size() && lines.get(i).indexOf(lines.get(i).strip()) > depth;
        i++) {
      out.append(lines.get(i)).append('\n');
    }
    return out.toString();
  }
}
