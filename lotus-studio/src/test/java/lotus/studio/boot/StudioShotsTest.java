package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import lotus.agent.AgentEvent;
import lotus.agent.Context;
import lotus.agent.McpStatus;
import lotus.agent.Questions;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.agent.setup.Import;
import lotus.agent.setup.Item;
import lotus.agent.setup.Ledger;
import lotus.agent.setup.Origin;
import lotus.api.Anchor;
import lotus.api.Axis;
import lotus.api.Drag;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;
import lotus.api.TextRange;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.git.Git;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import lotus.studio.Pngs;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Agent;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.agent.Overview;
import lotus.studio.domain.agent.QuestionCard;
import lotus.studio.domain.ai.Access;
import lotus.studio.domain.ai.AiMessage;
import lotus.studio.domain.bots.Bots;
import lotus.studio.domain.bots.BotsMessage;
import lotus.studio.domain.bots.CrewCall;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Panes;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.extensions.ExtensionsMessage;
import lotus.studio.domain.filegit.FileGitMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.Panel;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.git.Blamed;
import lotus.studio.domain.git.ChangesMessage;
import lotus.studio.domain.git.GitPage;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.git.HunkMessage;
import lotus.studio.domain.inline.InlineMessage;
import lotus.studio.domain.lsp.Goal;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.Managed;
import lotus.studio.domain.lsp.ReferencesMessage;
import lotus.studio.domain.lsp.ServersMessage;
import lotus.studio.domain.lsp.Trust;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.outline.OutlineMessage;
import lotus.studio.domain.panes.PanesMessage;
import lotus.studio.domain.pickers.PickerMessage;
import lotus.studio.domain.review.ReviewMessage;
import lotus.studio.domain.search.FindMessage;
import lotus.studio.domain.search.Phase;
import lotus.studio.domain.search.ProjectSearchMessage;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.setup.McpDraft;
import lotus.studio.domain.setup.SetupMessage;
import lotus.studio.domain.terminal.TermTab;
import lotus.studio.domain.terminal.TerminalMessage;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.domain.theme.ThemeMessage;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.infrastructure.agent.SessionStore;
import lotus.studio.infrastructure.lsp.FakeDownloads;
import org.junit.jupiter.api.Test;

/**
 * Lotus Studio drawn to PNG, to look at by eye: {@code -Dlotus.shots=dir} writes the window, the
 * picker open, a folder open with two folders unfolded, the command palette open and filtered, Go
 * to File empty and filtered, ⌘K waiting for its second stroke, and the picker after ↓ ↓ wearing
 * another theme, then a Java file in four looks, the status bar of a Windows 1252 file, its
 * encoding picker, a picture fitted and at its own size, a file changed on disk and gone, the find
 * bar finding and replacing, the Search page with results, Run Task listing a Makefile's targets,
 * and the terminal panel with a finished task's output. Skipped without the property.
 */
@QuarkusTest
class StudioShotsTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject Inbox inbox;
  @Inject SessionStore sessions;

  @Test
  void agent() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app = Headless.start(program, WIDE, text, Platform.MAC).settle();
      app.send(new FilesMessage.Open(Path.of("").toAbsolutePath())).settle();
      app.send(new AgentMessage.Show(true)).settle();
      app.send(new AgentMessage.Draft("Rename the tab's text field")).settle();
      write(out, "studio-agent-empty", app, text);
      app.send(new AgentMessage.Send()).settle();
      app.send(
              new AgentMessage.Event(
                  "s1", new AgentEvent.Text("b1", "I will start with the tab record.")))
          .settle();
      app.send(
              new AgentMessage.Event(
                  "s1",
                  new AgentEvent.ToolCall(
                      "c1", "read_file", "{\"path\":\"Pad.java\"}", "Pad.java")))
          .settle();
      app.send(
              new AgentMessage.Event(
                  "s1", new AgentEvent.ToolResult("c1", "12 lines", AgentEvent.Outcome.DONE)))
          .settle();
      write(out, "studio-agent", app, text);
      app.send(
              new AgentMessage.Event(
                  "s1",
                  new AgentEvent.Text(
                      "b2",
                      """
                      ## What the tab needs

                      The record holds the text and the field; the field's width comes from the
                      theme.

                      - read `Pad.Tab`
                      - move the title into a field
                      - reuse `TextField`

                      ```java
                      record Tab(String title) {}
                      ```

                      The guide is at [the docs](https://example.com).
                      """)))
          .settle();
      write(out, "studio-agent-markdown", app, text);
      app.send(new AgentMessage.Event("s1", new AgentEvent.Usage(742_000, 0, 0, 1_000_000)))
          .settle();
      app.send(new MenuMessage.Show(new ContextMenu.Plus(), anchor(app, "plus"))).settle();
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-agent-plus", app, text);
      app.send(new MenuMessage.Show(new ContextMenu.Usage(), anchor(app, "ring"))).settle();
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-agent-usage", app, text);
      app.send(new MenuMessage.Close()).settle();
      app.send(
              new AgentMessage.Event(
                  "s1", new AgentEvent.ToolCall("c2", "run_command", "mvn verify", "")))
          .settle();
      app.send(new AgentMessage.Event("s1", new AgentEvent.Approval("r1", List.of("c2")))).settle();
      write(out, "studio-agent-asking", app, text);
      app.send(new AgentMessage.Allow(true)).settle();
      app.send(
              new AgentMessage.Event(
                  "s1",
                  new AgentEvent.ToolCall(
                      "c3",
                      Questions.TOOL,
                      "{\"questions\":[{\"header\":\"Where\",\"question\":\"Which file holds"
                          + " the tabs?\",\"options\":[{\"label\":\"Panes.java\",\"description\":\"the"
                          + " split panes\"},{\"label\":\"Editors.java\",\"description\":\"the open"
                          + " tabs\"}]},{\"header\":\"Also\",\"question\":\"What else"
                          + " moves?\",\"multiSelect\":true,\"options\":[{\"label\":\"The"
                          + " tests\",\"description\":\"\"},{\"label\":\"The"
                          + " docs\",\"description\":\"\"}]}]}",
                      "")))
          .settle();
      app.send(new AgentMessage.Event("s1", new AgentEvent.Approval("r2", List.of("c3")))).settle();
      app.send(new AgentMessage.Asking("c3", new QuestionCard.Toggle(0, 1))).settle();
      app.send(new AgentMessage.Asking("c3", new QuestionCard.Toggle(1, 0))).settle();
      app.send(new AgentMessage.Asking("c3", new QuestionCard.Typed(1, "the ADR"))).settle();
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-agent-question", app, text);
    }
  }

  /**
   * A finished turn of the agent's conversation: its head, its thinking, a read and a command in
   * one group, and the answer with its end; then the group and the thinking opened, then the turn
   * folded to its request and answer.
   */
  @Test
  void agentChat() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    var root = Path.of("").toAbsolutePath();
    var session = buildCheck();
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app = Headless.start(program, WIDE, text, Platform.MAC).settle();
      app.send(new FilesMessage.Open(root)).settle();
      app.send(
              new AgentMessage.Loaded(
                  Optional.of(root),
                  "s1",
                  Result.ok(new SavedSession(session, root.toString(), 0))))
          .settle();
      app.send(new AgentMessage.Show(true)).settle();
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-agent-chat", app, text);
      app.send(new AgentMessage.Flip(Agent.steps("s1", "c1"))).settle();
      app.send(new AgentMessage.Flip(Agent.thought("s1", 1))).settle();
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-agent-chat-open", app, text);
      app.send(new AgentMessage.Flip(Agent.turn("s1", 0))).settle();
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-agent-chat-folded", app, text);
    }
  }

  /**
   * A finished turn of session {@code s1}, "Build check": a request, the model's thinking, a read
   * and a command, and the answer, with the context it used.
   */
  private static Session buildCheck() {
    var items =
        List.<Session.Item>of(
            new Session.User("Why does the build fail on a clean checkout?"),
            new Session.Thought(
                "b1",
                "The build target only echoes a line. I should read the app, then run the build"
                    + " to see what it prints."),
            new Session.Tool(
                "c1",
                "read_file",
                "{\"path\":\"src/demo/App.java\"}",
                "src/demo/App.java",
                Session.ToolState.DONE,
                "package demo;\n"),
            new Session.Tool(
                "c2",
                "execute",
                "{\"command\":\"make build\",\"description\":\"Run the build\"}",
                "",
                Session.ToolState.DONE,
                "built\n"),
            new Session.Reply(
                "r1", "The build does not fail: `make build` prints **built** and exits with 0."));
    return new Session(
        "s1",
        "Build check",
        items,
        Session.Phase.IDLE,
        "",
        Map.of(),
        Session.Mode.ASK,
        new Session.Usage(12_400, 9_800, 420, 200_000),
        Session.Backend.NONE);
  }

  /**
   * The Agent view (ADR 0114): the conversation across the content card under its header, the
   * composer under it; its group and thinking opened; the overview opened at the right; the Rename
   * Session dialog; the same in a dark look; then the Editor view again, with the chat beside the
   * editor as it was left.
   */
  @Test
  void agentView() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    var root = Path.of("").toAbsolutePath();
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app = Headless.start(program, WIDE, text, Platform.MAC).settle();
      app.send(new FilesMessage.Open(root)).settle();
      app.send(
              new AgentMessage.Loaded(
                  Optional.of(root),
                  "s1",
                  Result.ok(new SavedSession(buildCheck(), root.toString(), 0))))
          .settle();
      app.send(new AgentMessage.Show(true)).settle();
      app.send(new WindowMessage.ShowAgent()).settle();
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-agent-view", app, text);
      app.send(new AgentMessage.Flip(Agent.steps("s1", "c1"))).settle();
      app.send(new AgentMessage.Flip(Agent.thought("s1", 1))).settle();
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-agent-view-open", app, text);
      app.send(new WindowMessage.ShowRight()).settle();
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-agent-view-overview", app, text);
      var busy = buildCheck();
      for (var e :
          List.<AgentEvent>of(
              new AgentEvent.ToolCall("x1", "execute", "{\"command\":\"mvn -q verify\"}", ""),
              new AgentEvent.ToolResult("x1", "BUILD SUCCESS", AgentEvent.Outcome.DONE),
              new AgentEvent.ToolCall("x2", "execute", "{\"command\":\"git status --short\"}", ""),
              new AgentEvent.ToolResult("x2", " M README.md", AgentEvent.Outcome.DONE),
              new AgentEvent.ToolCall(
                  "x3",
                  "start_background",
                  "{\"name\":\"server\",\"command\":\"npm run dev\"}",
                  ""),
              new AgentEvent.ToolResult("x3", "server is running", AgentEvent.Outcome.DONE),
              new AgentEvent.SubAgent(
                  "a1",
                  "Explore",
                  "explore",
                  "Find where the build is set up",
                  "",
                  Session.AgentState.DONE,
                  ""),
              new AgentEvent.SubAgent(
                  "a2",
                  "Tests",
                  "general",
                  "Run the tests and report failures",
                  "",
                  Session.AgentState.RUNNING,
                  ""),
              new AgentEvent.FileChanged("README.md", "# Demo\n", "# Demo\n\nBuilt.\n"),
              new AgentEvent.FileChanged(
                  "src/Main.java", "class Main {}\n", "class Main {\n  int x;\n}\n"),
              new AgentEvent.FileChanged(
                  "../demo-tests/src/MainTest.java", "", "class MainTest {}\n"))) {
        busy = Session.apply(busy, e);
      }
      app.send(
              new AgentMessage.Loaded(
                  Optional.of(root), "s1", Result.ok(new SavedSession(busy, root.toString(), 0))))
          .settle();
      app.send(
              new PickerMessage.Joined(
                  root,
                  Result.ok(
                      List.of(
                          new Git.Worktree(root, "4f2a9c1e", "main", false, false),
                          new Git.Worktree(
                              root.resolveSibling("demo-tests"),
                              "9b03d7aa",
                              "lotus/20261212-0930",
                              false,
                              false)))))
          .settle();
      app.send(new AgentMessage.Flip(Overview.key("s1", Overview.Section.SESSION))).settle();
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-agent-view-overview-full", app, text);
      app.send(
              new BotsMessage.Read(
                  Result.ok(
                      List.of(
                          new Bots.Bot(
                              "reviewer",
                              "Reviewer",
                              "Reads a diff and points out mistakes",
                              "Read the diff.\nSay each problem with its path:line.",
                              AgentSettings.Provider.ANTHROPIC,
                              "",
                              "claude-opus-5-5",
                              AgentSettings.Effort.HIGH,
                              Session.Mode.PLAN,
                              true)))))
          .settle();
      app.send(new BotsMessage.Open("reviewer")).settle();
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-bot-dialog", app, text);
      app.send(new BotsMessage.Discard()).settle();
      app.send(
              new BotsMessage.Asked(
                  1,
                  "s1",
                  new CrewCall.SaveBot(
                      Map.of(
                          "name",
                          "Test writer",
                          "role",
                          "Writes the tests a change is missing",
                          "instructions",
                          "Write tests first.\nRun them before you answer.",
                          "provider",
                          "Claude Code",
                          "model",
                          "sonnet",
                          "mode",
                          "edits"))))
          .settle();
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-bot-dialog-proposed", app, text);
      app.send(new BotsMessage.Discard()).settle();
      app.send(
              new BotsMessage.Change(
                  "s1", "reviewer", Bots.Override.NONE.model(Optional.of("claude-sonnet-5-5"))))
          .settle();
      var folded =
          List.of(
              Overview.Section.AGENTS,
              Overview.Section.BACKGROUND,
              Overview.Section.CUSTOMIZE,
              Overview.Section.COMMANDS);
      for (var section : folded) {
        app.send(new AgentMessage.Flip(Overview.key("s1", section))).settle();
      }
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-agent-view-overview-bots", app, text);
      for (var section : folded) {
        app.send(new AgentMessage.Flip(Overview.key("s1", section))).settle();
      }
      app.send(new AgentMessage.Flip(Overview.key("s1", Overview.Section.SESSION))).settle();
      app.send(new AgentMessage.Rename("s1")).settle();
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-agent-view-rename", app, text);
      app.send(new AgentMessage.CancelRename()).settle();
      look(app, "dark-modern");
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-agent-view-dark", app, text);
      look(app, "light-modern");
      app.send(new WindowMessage.ShowEditor()).settle();
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-agent-view-editor", app, text);
    }
  }

  /** {@code app} in the bundled look {@code name}, chosen as Select Color Theme chooses it. */
  private static void look(Headless<Studio, Message> app, String name) {
    app.send(new ThemeMessage.Show()).settle();
    app.send(new ThemeMessage.Pick(new ThemeChoice.Bundled(name))).settle();
    app.send(new ThemeMessage.Confirm()).settle();
  }

  /**
   * The agent's sessions brought back from the last launch: their tabs, the one shown with the
   * transcript it had, and the request typed and not sent in its composer; then one put away and
   * listed in History under the day it was written, and the panel showing the overview.
   */
  @Test
  void agentRestored() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    var project = Files.createTempDirectory("studio-restore").toRealPath();
    sessions.save(
        Optional.of(project),
        "s4",
        session(
            "s4",
            "Why is the sidebar too narrow?",
            "It holds the file's path, so it grew with the longest one."));
    sessions.save(
        Optional.of(project),
        "s7",
        session(
            "s7",
            "Rename the tab's text field",
            "Done: `Tab.Doc` names it `title` now, as `Pad` does."));
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var left =
          Headless.start(program, WIDE, text, Platform.MAC)
              .settle()
              .send(new FilesMessage.Open(project))
              .settle()
              .send(new AgentMessage.Show(true))
              .settle()
              .send(new AgentMessage.Draft("and the composer beside it"))
              .settle();
      left.key("mod-q").settle();
      var right = Headless.start(programs.get(), WIDE, text, Platform.MAC).settle();
      write(out, "studio-agent-restored", right, text);
      right.send(new AgentMessage.NewSession()).settle();
      right.send(new AgentMessage.PutAway("s4")).settle();
      right
          .send(new MenuMessage.Show(new ContextMenu.History(), anchor(right, "history")))
          .settle();
      right.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-agent-history", right, text);
      right.send(new MenuMessage.Close()).settle();
      right.send(new AgentMessage.ShowBeside(true)).settle();
      write(out, "studio-agent-beside-overview", right, text);
      right.send(new AgentMessage.ShowBeside(false)).settle();
      right.send(new AgentMessage.ShowContext()).frame().settle();
      right.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-agent-context-read", right, text);
      var shown = right.state().agent().session().id();
      right
          .send(new AgentMessage.ContextRead(shown, Result.ok(carried())))
          .advance(Duration.ofSeconds(1))
          .frame()
          .settle();
      write(out, "studio-agent-context", right, text);
    }
  }

  /**
   * What a request might carry: a system prompt, an instruction file, skills, tools and a server.
   */
  private static Context carried() {
    var every = Context.Sent.EVERY;
    return new Context(
        List.of(
            new Context.Part(Context.Kind.SYSTEM, "Harness prompt", "Studio", 9_200, every, ""),
            new Context.Part(
                Context.Kind.INSTRUCTIONS, "CLAUDE.md", "~/project/CLAUDE.md", 14_400, every, ""),
            new Context.Part(
                Context.Kind.SKILL,
                "performance",
                "~/project/.claude/skills/performance",
                380,
                every,
                "Its name and description; the body when read"),
            new Context.Part(
                Context.Kind.SKILL,
                "performance (body)",
                "~/project/.claude/skills/performance/SKILL.md",
                6_800,
                Context.Sent.ON_USE,
                ""),
            new Context.Part(Context.Kind.TOOL, "read_file", "Studio", 1_100, every, ""),
            new Context.Part(Context.Kind.TOOL, "edit_file", "Studio", 1_600, every, ""),
            new Context.Part(Context.Kind.TOOL, "run_command", "Studio", 2_000, every, ""),
            new Context.Part(
                Context.Kind.MCP, "github", "~/.lotus-studio/mcp.json", 8_400, every, "26 tools")),
        "The tools, the system prompt and the conversation up to the newest message are marked"
            + " for the prompt cache.");
  }

  /**
   * Inline Assist over a Java file: ⌃↩ opens its bar on the caret's line, the words typed; then the
   * model's lines shown as a diff to accept; ⌘↩ puts them in.
   */
  @Test
  void inlineAssist() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    var project = Files.createTempDirectory("studio-inline").toRealPath();
    var file = project.resolve("Totals.java");
    Files.writeString(
        file,
        """
        class Totals {
          int sum(int[] xs) {
            int total = 0;
            for (int i = 0; i < xs.length; i++) {
              total += xs[i];
            }
            return total;
          }
        }
        """);
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app =
          Headless.start(program, WIDE, text, Platform.MAC)
              .settle()
              .send(new FilesMessage.Open(project))
              .settle()
              .send(new EditorMessage.Open(file))
              .settle();
      app.key("down").key("down").key("down").key("shift-down").key("shift-down").key("shift-down");
      app.key("ctrl-enter").settle().type("use a for-each loop").settle();
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-inline-typing", app, text);
      app.send(new AgentMessage.Readiness(true))
          .send(new InlineMessage.Ask())
          .send(
              new InlineMessage.Answered(
                  Result.ok("    for (int x : xs) {\n      total += x;\n    }\n")))
          .settle()
          .advance(Duration.ofSeconds(1))
          .frame()
          .settle();
      write(out, "studio-inline-proposed", app, text);
      app.key("mod-enter").settle().advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-inline-accepted", app, text);
      assertThat(app.state().inline()).isEmpty();
      assertThat(app.state().editors().current().orElseThrow())
          .isInstanceOfSatisfying(
              Tab.Doc.class, d -> assertThat(d.text().toString()).contains("for (int x : xs) {"));
      var before = Files.readString(file);
      app.key("mod-z").settle();
      assertThat(app.state().editors().current().orElseThrow())
          .isInstanceOfSatisfying(
              Tab.Doc.class, d -> assertThat(d.text().toString()).isEqualTo(before));
    }
  }

  /**
   * The Agent view's sidebar (ADR 0114): the New Session button, the folder's sessions under its
   * project with their ages, the one shown selected, the latest eight and Show more; then with more
   * shown.
   */
  @Test
  void agentSidebar() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    var project = Files.createTempDirectory("studio-sidebar").toRealPath();
    long now = System.currentTimeMillis();
    var asks =
        List.of(
            "Tidy the imports",
            "Draft the release notes",
            "Split the parser in two",
            "Why is the sidebar too narrow?",
            "Upgrade the build plugin",
            "Add a section to the README",
            "Rename the config keys",
            "Fix the flaky test",
            "Make the composer wrap long lines",
            "Rename the tab's text field");
    long[] ago = {
      900 * 86_400_000L,
      800 * 86_400_000L,
      120 * 86_400_000L,
      15 * 86_400_000L,
      2 * 86_400_000L,
      3 * 3_600_000L,
      40 * 60_000L,
      5 * 60_000L,
      2 * 60_000L,
      30_000L
    };
    for (int i = 0; i < asks.size(); i++) {
      var id = "s" + (11 + i);
      var clock = InstantSource.fixed(Instant.ofEpochMilli(now - ago[i]));
      new SessionStore(folder, clock)
          .save(Optional.of(project), id, session(id, asks.get(i), "Done."));
    }
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app =
          Headless.start(program, WIDE, text, Platform.MAC)
              .settle()
              .send(new FilesMessage.Open(project))
              .settle()
              .send(new AgentMessage.Restore(Optional.of(project), List.of("s20"), 0, Map.of()))
              .settle()
              .send(new WindowMessage.ShowAgent())
              .settle();
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-agent-sidebar", app, text);
      app.send(new AgentMessage.Flip(Agent.sessions(project))).settle();
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-agent-sidebar-more", app, text);
    }
  }

  /** The window the agent's shots are taken in. */
  private static final Size WIDE = Size.of(1920, 1080);

  /** Where the box keyed {@code key} stands in {@code app}'s window, as a menu opens from it. */
  private static Anchor anchor(Headless<Studio, Message> app, String key) {
    var box = keyed(app.laidOut().root(), key).orElseThrow();
    var r = box.bounds();
    return new Anchor(r.x(), r.y(), WIDE.width(), WIDE.height(), r.width(), r.height());
  }

  /** The first box under {@code box}, in reading order, keyed {@code key}. */
  private static Optional<LayoutBox<?>> keyed(LayoutBox<?> box, String key) {
    if (box.node() instanceof Node.Keyed<?> k && key.equals(String.valueOf(k.key().value()))) {
      return Optional.of(box);
    }
    for (var child : box.children()) {
      var found = keyed(child, key);
      if (found.isPresent()) {
        return found;
      }
    }
    return Optional.empty();
  }

  /** Session {@code id} that asked {@code request} and was answered, as its file holds it. */
  private static Session session(String id, String request, String reply) {
    var s = Session.start(id, Session.Mode.ASK).ask(request);
    s = Session.apply(s, new AgentEvent.Text("b1", reply));
    return Session.apply(s, new AgentEvent.Finished("", false));
  }

  @Test
  void shots() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    if (Files.exists(folder.root())) {
      try (var walk = Files.walk(folder.root())) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app = Headless.start(program, Size.of(1000, 700), text, Platform.MAC).settle();
      write(out, "studio", app, text);
      var here = Path.of("").toAbsolutePath();
      app.send(new FilesMessage.Open(here)).settle();
      app.send(new FilesMessage.Toggle(here.resolve("src"))).settle();
      app.send(new FilesMessage.Toggle(here.resolve("src/main"))).settle();
      app.send(new FilesMessage.Select(here.resolve("pom.xml"))).settle();
      write(out, "studio-folder", app, text);
      app.type("<!-- edited -->").key("mod-w").settle();
      write(out, "studio-asking", app, text);
      app.key("escape").settle();
      app.key("mod-shift-p").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-palette", app, text);
      app.type("s").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-palette-typed", app, text);
      app.key("escape").settle().advance(Duration.ofSeconds(1)).settle();
      app.key("mod-p").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-quick-open", app, text);
      app.type("stdview").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-quick-open-typed", app, text);
      app.key("escape").settle().advance(Duration.ofSeconds(1)).settle();
      app.key("mod-k").settle();
      write(out, "studio-chord", app, text);
      app.key("mod-t").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-picker", app, text);
      app.key("down").key("down").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-picker-worn", app, text);
      app.send(new ThemeMessage.Close()).settle();
      app.send(
              new EditorMessage.Open(here.resolve("src/main/java/lotus/studio/domain/Studio.java")))
          .settle();
      for (var look : List.of("light-modern", "dark-modern", "lotus-light", "lotus-dark")) {
        app.send(new ThemeMessage.Show())
            .settle()
            .send(new ThemeMessage.Pick(new ThemeChoice.Bundled(look)))
            .settle()
            .advance(Duration.ofSeconds(1))
            .settle();
        write(out, "studio-java-" + look, app, text);
      }
      var scratch = Files.createTempDirectory("studio-shots");
      var latin = scratch.resolve("latin.txt");
      Files.write(latin, "café\r\nnaïve\r\n".getBytes(Charset.forName("windows-1252")));
      var png = scratch.resolve("gradient.png");
      Files.write(png, Pngs.png(320, 200));
      app.send(new ThemeMessage.Show())
          .settle()
          .send(new ThemeMessage.Pick(new ThemeChoice.Bundled("light-modern")))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      app.send(
              new EditorMessage.Open(here.resolve("src/main/java/lotus/studio/domain/Studio.java")))
          .settle();
      app.key("mod-f").settle().type("notice").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-find", app, text);
      app.key("mod-g").settle().key("mod-alt-f").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-find-replace", app, text);
      app.key("escape").settle();
      app.key("mod-shift-f").settle().type("Finding").key("enter").settle();
      var searched = Instant.now().plus(Duration.ofSeconds(30));
      while (!(app.state().find().project().phase() instanceof Phase.Done)
          && Instant.now().isBefore(searched)) {
        for (var m : inbox.drain()) {
          app.send(m);
        }
        app.settle();
        Thread.sleep(20);
      }
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-search", app, text);
      app.send(new ProjectSearchMessage.Hide()).settle();
      app.send(new EditorMessage.Open(latin)).settle().key("down").key("end").settle();
      write(out, "studio-status", app, text);
      app.clickOn("Windows 1252").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-encoding", app, text);
      app.key("escape").settle().advance(Duration.ofSeconds(1)).settle();
      app.send(new EditorMessage.Open(png)).settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-picture", app, text);
      app.clickOn("100%").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-picture-100", app, text);
      var notes = scratch.resolve("notes.txt");
      Files.writeString(notes, "first line\nsecond line\n");
      app.send(new EditorMessage.Open(notes)).settle().type("mine: ").settle();
      Files.writeString(notes, "first line\nchanged by someone else\n");
      app.send(new FilesMessage.Changed(Set.of(scratch))).settle();
      write(out, "studio-changed-on-disk", app, text);
      app.clickOn("Keep Mine").settle();
      Files.delete(notes);
      app.send(new FilesMessage.Changed(Set.of(scratch))).settle();
      write(out, "studio-gone", app, text);
      Files.writeString(
          scratch.resolve("Makefile"), "build:\n\t@echo built\ntest:\n\t@echo tested\n");
      app.send(new FilesMessage.Open(scratch)).settle();
      app.key("mod-shift-r").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-run-task", app, text);
      app.key("escape").settle().advance(Duration.ofSeconds(1)).settle();
      app.send(
              new TerminalMessage.Run(
                  "make: build",
                  "printf 'Compiling 12 files\\n\\033[32mBUILD SUCCESS\\033[0m\\n'; ls"))
          .settle();
      var deadline = Instant.now().plus(Duration.ofSeconds(30));
      while (app.state().terminals().shown().map(TermTab::running).orElse(true)
          && Instant.now().isBefore(deadline)) {
        for (var m : inbox.drain()) {
          app.send(m);
        }
        app.settle();
        Thread.sleep(50);
      }
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-terminal", app, text);
      try (var walk = Files.walk(scratch)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /**
   * The folder panel read as a project: this module's tree with its source roots and a compacted
   * package, a file's menu, the name field, the alert before a delete, and a Node project's
   * External Libraries open.
   */
  @Test
  void treeShots() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app = Headless.start(program, Size.of(1000, 700), text, Platform.MAC).settle();
      var here = Path.of("").toAbsolutePath();
      app.send(new FilesMessage.Open(here)).settle();
      for (var d : List.of("src", "src/main", "src/main/java", "src/test", "src/test/java")) {
        app.send(new FilesMessage.Toggle(here.resolve(d))).settle();
      }
      app.send(new EditorMessage.Open(here.resolve("pom.xml"))).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-tree", app, text);
      PanelRows.rightClick(app, "pom.xml").advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-tree-menu", app, text);
      app.clickOn("Rename…").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-tree-rename", app, text);
      app.key("escape").settle();
      PanelRows.rightClick(app, "pom.xml").clickOn("Delete…").settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-tree-delete", app, text);
      app.clickOn("Cancel").settle().advance(Duration.ofSeconds(1)).settle();
      var node = Files.createTempDirectory("studio-node").toRealPath();
      Files.writeString(
          node.resolve("package.json"),
          "{\"dependencies\":{\"react\":\"^18.0.0\",\"@types/node\":\"^20.0.0\"},"
              + "\"devDependencies\":{\"vitest\":\"^1.0.0\"}}");
      for (var p : List.of("react", "@types/node")) {
        var lib = Files.createDirectories(node.resolve("node_modules").resolve(p));
        Files.writeString(lib.resolve("package.json"), "{\"version\":\"18.3.1\"}");
        Files.writeString(lib.resolve("index.js"), "module.exports = {};\n");
      }
      Files.createDirectories(node.resolve("src"));
      Files.writeString(node.resolve("src/main.ts"), "export {};\n");
      app.send(new FilesMessage.Open(node)).settle();
      app.clickOn("External Libraries").settle();
      app.clickOn("dependencies").settle();
      app.clickOn("devDependencies").settle();
      app.clickOn("@types").settle();
      app.clickOn("react").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-tree-libraries", app, text);
      app.clickOn("External Libraries").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-tree-projects", app, text);
      app.send(new PanelMessage.Fold(Panel.Section.ROOT)).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-tree-root-folded", app, text);
      try (var walk = Files.walk(node)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /**
   * A Java project's External Libraries (ADR 0100), with {@link FakeLanguages} as its Java server:
   * the JDK and a Maven jar opened down to a type, which is open read-only beside.
   */
  @Test
  void jvmLibrariesShots() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    servers.reset();
    var project = Files.createTempDirectory("studio-jvm-shots").toRealPath();
    Files.writeString(
        project.resolve("pom.xml"), "<project><artifactId>app</artifactId></project>");
    Files.createDirectories(project.resolve("src/main/java"));
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var jvm = new JvmProject();
        var text = SkiaText.of(theme.fonts().sans())) {
      jvm.serve(servers, project);
      var app = Headless.start(program, Size.of(1000, 700), text, Platform.MAC).settle();
      app.send(new FilesMessage.Open(project)).settle();
      app.send(new LspMessage.Event(Lsp.Status.ready("java", "jdtls"))).settle();
      clickWhenShown(app, "External Libraries");
      clickWhenShown(app, "JDK 25.0.1");
      clickWhenShown(app, "Maven");
      clickWhenShown(app, JvmProject.GSON);
      clickWhenShown(app, "com");
      clickWhenShown(app, "google");
      clickWhenShown(app, "gson");
      clickWhenShown(app, "Gson.java");
      var deadline = Instant.now().plus(Duration.ofSeconds(10));
      while (app.state().editors().shown().isEmpty() && Instant.now().isBefore(deadline)) {
        for (var m : inbox.drain()) {
          app.send(m);
        }
        app.settle().advance(Duration.ofMillis(100)).settle();
        Thread.sleep(20);
      }
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-tree-jvm", app, text);
      app.send(new EditorMessage.Save()).settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-tree-jvm-readonly", app, text);
    } finally {
      servers.reset();
      try (var walk = Files.walk(project)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /**
   * The Settings page: General, Editor with trimming on, Panels in a dark look, and a search; then
   * the window as a quit left it, brought back at the next launch with its unsaved file.
   */
  @Test
  void settingsShots() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    if (Files.exists(folder.root())) {
      try (var walk = Files.walk(folder.root())) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app = Headless.start(program, Size.of(1000, 700), text, Platform.MAC).settle();
      var here = Path.of("").toAbsolutePath();
      app.send(new FilesMessage.Open(here)).settle();
      app.send(new EditorMessage.Open(here.resolve("pom.xml"))).settle();
      app.key("mod-comma").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-settings", app, text);
      app.clickOn("Reset").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-settings-reset", app, text);
      app.send(new SettingsMessage.Reset(false)).settle();
      app.clickOn("Editor").settle();
      app.send(new SettingsMessage.Set("remove_trailing_whitespace_on_save", "true")).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-settings-editor", app, text);
      app.send(new ThemeMessage.Show()).settle();
      app.send(new ThemeMessage.Pick(new ThemeChoice.Bundled("dark-modern"))).settle();
      app.clickOn("Panels").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-settings-panels-dark", app, text);
      app.send(new SettingsMessage.Search("save")).settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-settings-search", app, text);
      app.send(new SettingsMessage.Search("")).settle();
      app.send(new SettingsMessage.Pick(Setting.Section.MODEL)).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-settings-ai", app, text);
      app.send(
              new AiMessage.Checked(
                  AgentSettings.Provider.ANTHROPIC,
                  Result.ok(new Access(AgentSettings.Provider.ANTHROPIC, true, "No key kept", ""))))
          .settle();
      app.scroll(700, 450, 600).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-settings-ai-suggested", app, text);
      app.clickOn("Connect").settle();
      app.send(new AiMessage.TypeKey("sk-ant-")).settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-settings-ai-key", app, text);
      app.key("escape").settle();
      app.send(
              new AiMessage.Checked(
                  AgentSettings.Provider.ANTHROPIC,
                  Result.ok(
                      new Access(
                          AgentSettings.Provider.ANTHROPIC,
                          true,
                          "Key kept in Lotuspad's folder",
                          Access.masked("sk-ant-api03-shot-key-wxyz"),
                          List.of(
                              "claude-opus-4-1",
                              "claude-sonnet-4-5",
                              "claude-haiku-4-5",
                              "claude-3-7-sonnet-latest")))))
          .settle();
      app.send(new SettingsMessage.Set(Model.MODEL, "claude-sonnet-4-5")).settle();
      app.scroll(700, 450, 600).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-settings-ai-models", app, text);
      app.send(new SettingsMessage.Set(Model.PROVIDER, "opencode")).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      app.send(
              new AiMessage.Checked(
                  AgentSettings.Provider.OPENCODE,
                  Result.ok(
                      new Access(
                          AgentSettings.Provider.OPENCODE,
                          true,
                          "Signed in (Personal)",
                          "",
                          List.of(
                              "opencode/gpt-5",
                              "opencode/claude-sonnet-4-5",
                              "anthropic/claude-sonnet-4-5",
                              "openai/gpt-5-codex")))))
          .settle();
      app.send(new SettingsMessage.Set(Model.MODEL, "opencode/gpt-5")).settle();
      app.scroll(700, 450, 600).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-settings-ai-opencode", app, text);
      app.send(new SettingsMessage.Set(Model.PROVIDER, "anthropic")).settle();
      app.send(new SettingsMessage.Pick(Setting.Section.AGENT)).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-settings-agent", app, text);
      app.key("escape").settle();
      var scratch = Files.createTempDirectory("studio-left").toRealPath();
      var notes = scratch.resolve("notes.md");
      Files.writeString(notes, "# Notes\n\nkept across launches\n");
      app.send(new FilesMessage.Open(scratch)).settle();
      app.send(new FilesMessage.Select(notes)).settle();
      app.key("down").key("down").type("Unsaved: ").settle();
      app.key("mod-q").settle();
      var next =
          Headless.start(programs.get(), Size.of(1000, 700), text, Platform.MAC)
              .settle()
              .advance(Duration.ofSeconds(1))
              .settle();
      write(out, "studio-restored", next, text);
      try (var walk = Files.walk(scratch)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /**
   * What the Settings page promises: a project's settings file setting the folder panel's compact
   * packages over the user's, the page's Panels section saying so, an untitled document typed in,
   * and Save As's bar asking for its path.
   */
  @Test
  void promisesShots() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    var program = programs.get();
    var theme = program.init().look().theme();
    var scratch = Files.createTempDirectory("studio-promises").toRealPath();
    Files.createDirectories(scratch.resolve(".lotuspad"));
    Files.writeString(
        scratch.resolve(".lotuspad/settings.json"),
        "{\"project_panel\": {\"compact_packages\": false}}\n");
    Files.createDirectories(scratch.resolve("src/main/java/app"));
    Files.writeString(scratch.resolve("src/main/java/app/Main.java"), "package app;\n");
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app = Headless.start(program, Size.of(1000, 700), text, Platform.MAC).settle();
      app.send(new FilesMessage.Open(scratch)).settle();
      app.key("mod-comma").settle();
      app.clickOn("Panels").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-settings-project", app, text);
      app.key("escape").settle();
      app.send(new EditorMessage.New()).settle();
      app.type("A note not saved yet").settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-untitled", app, text);
      app.key("mod-s").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-save-as", app, text);
    } finally {
      try (var walk = Files.walk(scratch)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /**
   * Split panes: a Java file beside itself, then a third pane below the right one, a divider
   * dragged, a tab being dragged onto a pane's edge, and the panes in a dark look.
   */
  @Test
  void panesShots() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    if (Files.exists(folder.root())) {
      try (var walk = Files.walk(folder.root())) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app = Headless.start(program, Size.of(1200, 760), text, Platform.MAC).settle();
      var here = Path.of("").toAbsolutePath();
      var java = here.resolve("src/main/java/lotus/studio/domain/editor/Panes.java");
      app.send(new FilesMessage.Open(here)).settle();
      app.send(new EditorMessage.Open(here.resolve("pom.xml"))).settle();
      app.send(new EditorMessage.Open(java)).settle();
      app.key("mod-backslash").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-panes-split", app, text);
      app.send(new EditorMessage.Open(here.resolve("pom.xml"))).settle();
      app.key("mod-k").key("down").settle();
      var split = app.state().editors().panes().splits().getFirst();
      app.send(
              new PanesMessage.Resize(
                  split.id(),
                  split.axis(),
                  new Drag(
                      Drag.Phase.MOVE, 0, 0, 261 + 939 * 0.4f, 0, new Drag.Room(261, 0, 939, 734))))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-panes-three", app, text);
      var p = app.state().editors().panes();
      var first = p.leaves().getFirst();
      app.send(
              new PanesMessage.DragTab(
                  first.id(),
                  java,
                  new Drag(
                      Drag.Phase.MOVE,
                      0,
                      0,
                      0,
                      0,
                      Drag.Room.NONE,
                      List.of(new Panes.Target(first.id(), Panes.Zone.BOTTOM)))))
          .settle();
      write(out, "studio-panes-dragging", app, text);
      app.send(
              new PanesMessage.DragTab(
                  first.id(),
                  java,
                  new Drag(Drag.Phase.END, 0, 0, 0, 0, Drag.Room.NONE, List.of())))
          .settle();
      app.send(new ThemeMessage.Show()).settle();
      app.send(new ThemeMessage.Pick(new ThemeChoice.Bundled("dark-modern"))).settle();
      app.key("escape").settle();
      write(out, "studio-panes-dark", app, text);
    }
  }

  /**
   * Lotuspad's editor commands: Go to Line with a place typed, the editor's right-click menu, a
   * tab's menu, the Editor Layout menu, three columns, and the code zoomed in and wrapped. Skipped
   * without the property.
   */
  @Test
  void commandsShots() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    if (Files.exists(folder.root())) {
      try (var walk = Files.walk(folder.root())) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app = Headless.start(program, Size.of(1200, 760), text, Platform.MAC).settle();
      var here = Path.of("").toAbsolutePath();
      var java = here.resolve("src/main/java/lotus/studio/domain/editor/Panes.java");
      app.send(new FilesMessage.Open(here)).settle();
      app.send(new EditorMessage.Open(here.resolve("pom.xml"))).settle();
      app.send(new EditorMessage.Open(java)).settle();
      app.key("ctrl-g").settle();
      app.type("42:7").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-commands-go-to-line", app, text);
      app.key("enter").settle().advance(Duration.ofSeconds(1)).settle();
      app.send(new MenuMessage.Show(new ContextMenu.Text(), new Anchor(520, 300, 1200, 760)))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-commands-text-menu", app, text);
      app.send(new MenuMessage.Close()).settle();
      app.send(new MenuMessage.Show(new ContextMenu.OnTab(java), new Anchor(500, 40, 1200, 760)))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-commands-tab-menu", app, text);
      app.send(new MenuMessage.Close()).settle();
      app.send(new MenuMessage.Show(new ContextMenu.Layout(), new Anchor(1080, 36, 1200, 760)))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-commands-layout-menu", app, text);
      app.send(new MenuMessage.Pick(new PanesMessage.Layout(3, Axis.ROW)))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-commands-three-columns", app, text);
      app.send(new PanesMessage.Layout(1, Axis.ROW)).settle();
      app.key("mod-equal").key("mod-equal").key("mod-equal").settle();
      app.key("mod-k").key("z").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-commands-zoomed-wrapped", app, text);
      app.key("mod-0").key("mod-k").key("z").settle();
    }
  }

  /**
   * Settings › Skills &amp; MCP: the store read for a folder with three MCP servers, a skill, a
   * command and a subagent, the switches every project shares, the project's own layer, and the
   * dialog adding a server (a command, then an address), and the question before a removal. Skipped
   * without the property.
   */
  @Test
  void setupShots() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    if (Files.exists(folder.root())) {
      try (var walk = Files.walk(folder.root())) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
    var home = Files.createDirectories(folder.root());
    Files.writeString(
        home.resolve("mcp.json"),
        "{\"mcpServers\": {"
            + "\"github\": {\"command\": \"npx\", \"args\": [\"-y\","
            + " \"@modelcontextprotocol/server-github\"], \"env\": {\"GITHUB_TOKEN\":"
            + " \"${secret:user/github/GITHUB_TOKEN}\"}}, "
            + "\"context7\": {\"type\": \"http\", \"url\": \"https://mcp.context7.com/mcp\"}, "
            + "\"postgres\": {\"command\": \"uvx\", \"args\": [\"mcp-server-postgres\"]}}}");
    Files.writeString(
        home.resolve("setup.json"),
        "{\"switches\": {\"mcp:context7\": {\"codex\": false}, \"mcp:postgres\":"
            + " {\"claude_code\": false}}}");
    var skill = Files.createDirectories(home.resolve("skills/review"));
    Files.writeString(
        skill.resolve("SKILL.md"),
        "---\nname: review\ndescription: Review a diff before it lands\n---\n\nRead it.\n");
    Files.createDirectories(home.resolve("commands"));
    Files.writeString(
        home.resolve("commands/ship.md"), "---\ndescription: Ship the worktree\n---\n\nShip.\n");
    Files.createDirectories(home.resolve("agents"));
    Files.writeString(
        home.resolve("agents/tester.md"), "---\ndescription: Test it\n---\n\nTest.\n");
    var project = Files.createTempDirectory("studio-setup-shots").toRealPath();
    Files.writeString(
        project.resolve(".mcp.json"),
        "{\"mcpServers\": {\"local-db\": {\"command\": \"node\", \"args\":" + " [\"db.js\"]}}}");
    Files.createDirectories(project.resolve(".lotuspad"));
    Files.writeString(
        project.resolve(".lotuspad/setup.json"),
        "{\"switches\": {\"skill:review\": {\"lotus\": true}}}");
    inbox.drain();
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app = Headless.start(program, Size.of(1100, 760), text, Platform.MAC).settle();
      app.send(new FilesMessage.Open(project)).settle();
      app.key("mod-comma").settle().advance(Duration.ofSeconds(1)).settle();
      app.clickOn("Skills & MCP").settle();
      pump(app, () -> !app.state().setup().reading() && !app.state().setup().rows().isEmpty());
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-setup", app, text);
      app.send(new SetupMessage.ScopePicked(true)).settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-setup-project", app, text);
      app.send(new SetupMessage.ScopePicked(false)).settle();
      app.send(new SetupMessage.Add()).settle();
      pump(app, () -> app.state().setup().form().isPresent());
      app.advance(Duration.ofSeconds(1)).settle();
      app.type(
              "GITHUB_TOKEN=ghp_abcdefghijklmnopqrstuvwxyz012345 npx -y"
                  + " @modelcontextprotocol/server-github")
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-setup-add", app, text);
      app.send(new SetupMessage.Transport(McpDraft.Transport.REMOTE))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-setup-remote", app, text);
      app.send(new SetupMessage.Cancel()).settle().advance(Duration.ofSeconds(1)).settle();
      app.send(new SetupMessage.AskRemove("github"))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-setup-remove", app, text);
      app.send(new SetupMessage.Remove(false)).settle();
      app.send(
              new SetupMessage.PlanImported(
                  Result.ok(
                      new Import.Plan(
                          List.of(
                              Import.Found.of(Origin.CLAUDE_CODE, Item.skill("review")),
                              Import.Found.of(Origin.CLAUDE_CODE, Item.command("release")),
                              Import.Found.of(Origin.CLAUDE_CODE, Item.agent("helper")),
                              Import.Found.of(Origin.CLAUDE_CODE, Item.mcp("sentry")),
                              Import.Found.of(Origin.CLAUDE_CODE, Item.plugin("acme@official")),
                              Import.Found.of(Origin.CODEX, Item.skill("plan")),
                              Import.Found.of(Origin.CODEX, Item.mcp("context7"))),
                          Ledger.EMPTY))))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-setup-import", app, text);
      app.send(new SetupMessage.CancelImport()).settle();
      app.send(
              new SetupMessage.SignInsChecked(
                  Result.ok(
                      Optional.of(
                          List.of(
                              new McpStatus("sentry", McpStatus.State.NEEDS_AUTH, ""),
                              new McpStatus("linear", McpStatus.State.NEEDS_AUTH, ""),
                              new McpStatus("github", McpStatus.State.CONNECTED, ""))))))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-setup-signin", app, text);
      app.send(new SetupMessage.SignedIn("sentry", Result.ok(Optional.empty()))).settle();
    } finally {
      try (var walk = Files.walk(project)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /** Sends every message the inbox holds, and those that arrive, until {@code done}. */
  private void pump(Headless<Studio, Message> app, BooleanSupplier done)
      throws InterruptedException {
    var deadline = Instant.now().plus(Duration.ofSeconds(20));
    while (!done.getAsBoolean() && Instant.now().isBefore(deadline)) {
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle();
      Thread.sleep(20);
    }
    for (var m : inbox.drain()) {
      app.send(m);
    }
    app.settle();
  }

  @Inject FakeLanguages servers;

  /**
   * The servers Lotus Studio fetches itself, with {@link FakeLanguages} and the network faked: a
   * fetch under way in a pinned notification and the status bar, the server ready, the Language
   * servers page, a language with none installed offered with its install line and named in the
   * status bar, the servers' menu, and the question before a project's settings run a program.
   * Skipped without the property.
   */
  @Test
  void serversShots() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    if (Files.exists(folder.root())) {
      try (var walk = Files.walk(folder.root())) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
    servers.reset();
    servers.javaFetchedThrough(FakeDownloads.jdtls(folder.root(), "1.64.0-202612022318"));
    var project = Files.createTempDirectory("studio-servers-shots").toRealPath();
    var main = project.resolve("Main.java");
    Files.writeString(main, "package app;\n\nclass Main {}\n");
    var kt = project.resolve("Main.kt");
    Files.writeString(kt, "fun main() {}\n");
    inbox.drain();
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var held =
          new Program<Studio, Message>(
              program.init(),
              program.initCmd(),
              program.view(),
              (s, m) -> {
                var next = program.update().apply(s, m);
                return m instanceof ServersMessage.Install ? Next.of(next.state()) : next;
              },
              program.faults(),
              program.joins());
      var fetching = Headless.start(held, Size.of(1100, 700), text, Platform.MAC).settle();
      fetching.send(new FilesMessage.Open(project)).settle();
      fetching.send(new ServersMessage.Install("scala")).settle();
      fetching
          .send(
              new ServersMessage.Advanced(
                  "scala", "Metals", new Managed.Progress(Managed.Phase.DOWNLOADING, 42, 100)))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-servers-installing", fetching, text);
      var app = Headless.start(program, Size.of(1100, 700), text, Platform.MAC).settle();
      app.send(new FilesMessage.Open(project)).settle();
      app.send(new EditorMessage.Open(main)).settle();
      var deadline = Instant.now().plus(Duration.ofSeconds(10));
      while (!(app.state().lsp().installs().of("java") instanceof Managed.Installed)
          && Instant.now().isBefore(deadline)) {
        for (var m : inbox.drain()) {
          app.send(m);
        }
        app.settle();
        Thread.sleep(20);
      }
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-servers-ready", app, text);
      app.send(new LspMessage.ShowServers()).settle();
      deadline = Instant.now().plus(Duration.ofSeconds(10));
      while (app.state().lsp().installs().inventory().entries().isEmpty()
          && Instant.now().isBefore(deadline)) {
        Thread.sleep(20);
        app.settle();
      }
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-settings-servers", app, text);
      app.key("escape").settle();
      app.advance(Duration.ofSeconds(10)).settle();
      app.send(new EditorMessage.Open(kt)).settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-servers-missing", app, text);
      app.clickOn("Kotlin server").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-servers-menu", app, text);
      app.send(new LspMessage.CloseServerMenu()).settle().advance(Duration.ofSeconds(10)).settle();
      var file = project.resolve(".lotuspad/servers.json");
      var says = "{\"java\": {\"command\": [\"./tools/jdtls\", \"--serve\"]}}";
      app.send(
              new LspMessage.Event(
                  new Lsp.Untrusted(
                      new Trust.Question(
                          Trust.Source.of(file, says),
                          List.of(new Trust.Program("java", "./tools/jdtls --serve"))))))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-trust", app, text);
    }
    servers.reset();
    try (var walk = Files.walk(project)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  /**
   * Language servers, with {@link FakeLanguages}: a Java file with an error underlined and counted
   * in the status bar with its message, the completion list with the chosen row's documentation,
   * and a hover card. Skipped without the property.
   */
  @Test
  void lspShots() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    if (Files.exists(folder.root())) {
      try (var walk = Files.walk(folder.root())) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
    servers.reset();
    var project = Files.createTempDirectory("studio-lsp-shots").toRealPath();
    var main = project.resolve("Main.java");
    Files.writeString(
        main,
        "package app;\n\nclass Main {\n  public static void main(String[] args) {\n"
            + "    int count = \"three\";\n    System.out.println(count);\n  }\n}\n");
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app = Headless.start(program, Size.of(1100, 700), text, Platform.MAC).settle();
      app.send(new FilesMessage.Open(project)).settle();
      app.send(new EditorMessage.Open(main)).settle();
      app.send(new LspMessage.Event(Lsp.Status.ready("java", "JDT LS"))).settle();
      app.send(
              new LspMessage.Event(
                  new Lsp.Diagnostics(
                      main,
                      List.of(
                          new Lsp.Diagnostic(
                              new Lsp.Span(new Lsp.Pos(4, 16), new Lsp.Pos(4, 23)),
                              Lsp.Severity.ERROR,
                              "Type mismatch: cannot convert from String to int",
                              "Java"),
                          new Lsp.Diagnostic(
                              new Lsp.Span(new Lsp.Pos(4, 8), new Lsp.Pos(4, 13)),
                              Lsp.Severity.WARNING,
                              "The value of the local variable count is not used",
                              "Java")))))
          .settle();
      app.send(new FindMessage.Reveal(main, new TextRange(70, 70))).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-lsp-problems", app, text);
      servers.completions(
          List.of(
              new Lsp.Completion(
                  "println(String x)",
                  "void",
                  "println",
                  Lsp.Kind.METHOD,
                  Optional.empty(),
                  "a",
                  List.of(),
                  "Prints a String and then terminates the line.",
                  0),
              new Lsp.Completion(
                  "print(String s)", "void", "print", Lsp.Kind.METHOD, Optional.empty(), "b"),
              new Lsp.Completion(
                  "printf(String format, Object... args)",
                  "PrintStream",
                  "printf",
                  Lsp.Kind.METHOD,
                  Optional.empty(),
                  "c")));
      app.send(new LspMessage.CaretAt(new Anchor(380, 180, 1100, 700, 8, 18))).settle();
      app.send(new LspMessage.Complete()).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-lsp-completions", app, text);
      app.key("escape").settle();
      servers.hover(
          "```java\nvoid java.io.PrintStream.println(String x)\n```\n"
              + "Prints a String and then terminates the line. See `print(String)`.");
      app.send(new LspMessage.Hovered(111, new Anchor(420, 190, 1100, 700, 8, 18))).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-lsp-hover", app, text);
      app.send(new LspMessage.Hovered(-2, new Anchor(0, 0, 1100, 700))).settle();
      servers.references(
          List.of(
              new Lsp.Location(main, new Lsp.Span(new Lsp.Pos(4, 8), new Lsp.Pos(4, 13))),
              new Lsp.Location(main, new Lsp.Span(new Lsp.Pos(5, 23), new Lsp.Pos(5, 28)))));
      app.send(new LspMessage.Find(Goal.REFERENCES)).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-lsp-references", app, text);
      app.key("escape").settle();
      app.send(new FindMessage.Reveal(main, new TextRange(70, 70))).settle();
      app.send(new ReferencesMessage.ShowUsages()).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-lsp-usages", app, text);
      app.send(new LspMessage.Dismiss()).settle();
      servers.definitions(
          List.of(
              new Lsp.Location(main, new Lsp.Span(new Lsp.Pos(4, 8), new Lsp.Pos(4, 13))),
              new Lsp.Location(main, new Lsp.Span(new Lsp.Pos(5, 23), new Lsp.Pos(5, 28)))));
      app.send(new LspMessage.Find(Goal.DEFINITION)).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-lsp-choice", app, text);
      app.send(new LspMessage.Dismiss()).settle();
      app.send(new ReferencesMessage.ShowProblems()).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-lsp-problems-tab", app, text);
      app.send(new EditorMessage.Show(main)).settle();
      app.send(new FindMessage.Reveal(main, new TextRange(80, 80))).settle();
      servers.actions(
          List.of(
              new Lsp.Action(
                  "Change type of 'count' to 'String'", "quickfix", Optional.empty(), false, 0),
              new Lsp.Action("Remove 'count'", "quickfix", Optional.empty(), false, 0),
              new Lsp.Action(
                  "Extract to constant", "refactor.extract", Optional.empty(), false, 0)));
      app.key("mod-period").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-lsp-actions", app, text);
      app.key("escape").settle();
      app.key("f2").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-lsp-rename", app, text);
      app.send(new LspMessage.RenameCancel()).settle();
      servers.symbols(
          List.of(
              new Lsp.Symbol(
                  "Main",
                  Lsp.SymbolKind.CLASS,
                  "app",
                  new Lsp.Location(main, new Lsp.Span(new Lsp.Pos(2, 6), new Lsp.Pos(2, 10))),
                  0),
              new Lsp.Symbol(
                  "main(String[])",
                  Lsp.SymbolKind.FUNCTION,
                  "Main",
                  new Lsp.Location(main, new Lsp.Span(new Lsp.Pos(3, 21), new Lsp.Pos(3, 25))),
                  1),
              new Lsp.Symbol(
                  "count",
                  Lsp.SymbolKind.VARIABLE,
                  "main(String[])",
                  new Lsp.Location(main, new Lsp.Span(new Lsp.Pos(4, 8), new Lsp.Pos(4, 13))),
                  2)));
      app.send(new LspMessage.Symbols(false)).settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-lsp-symbols", app, text);
      app.send(new LspMessage.SymbolsClose()).settle();
      app.type(" ");
      app.settle().advance(Duration.ofSeconds(1)).settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-breadcrumbs", app, text);
      app.send(new OutlineMessage.Show()).settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-outline", app, text);
    }
    servers.reset();
  }

  /**
   * The Markdown preview beside a README with headings, a list, a table, a quote, code and links,
   * in a light and a dark look; then an extension installed from a folder: Select Color Theme
   * offering and wearing its theme, the installed list, and Open VSX's themes when the network
   * answers.
   */
  @Test
  void markdownShots() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    if (Files.exists(folder.root())) {
      try (var walk = Files.walk(folder.root())) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
    var scratch = Files.createTempDirectory("studio-md").toRealPath();
    var readme = scratch.resolve("README.md");
    Files.writeString(
        readme,
        """
        # Lotus Studio

        A declarative UI framework for **Java 25**: the UI is a *pure function* of state, drawn \
        on the GPU. See the [guide](docs/guide.md) or [the website](https://lotus.auvyx.org/).

        ## Build

        - Install a JDK 25
        - Run `mvn -q verify`
          - then open a window

        | Module | Role |
        |---|---|
        | `lotus.api` | Public types |
        | `lotus.core` | Layout and runtime |

        > Cost stays flat with the session's length.

        ```java
        record Counter(int count) {
          Counter next() { return new Counter(count + 1); }
        }
        ```
        """);
    var ext = Files.createDirectories(scratch.resolve("midnight/themes"));
    Files.writeString(
        ext.getParent().resolve("package.json"),
        """
        {"name": "midnight", "publisher": "acme", "displayName": "Acme Midnight",
         "version": "1.2.0", "contributes": {"themes": [
           {"label": "Midnight Blue", "uiTheme": "vs-dark", "path": "./themes/blue.json"}]}}
        """);
    Files.writeString(
        ext.resolve("blue.json"),
        """
        {"name": "Midnight Blue", "type": "dark",
         "colors": {"editor.background": "#0b1a33", "editor.foreground": "#d6deeb",
                    "sideBar.background": "#08142a", "activityBar.background": "#08142a"},
         "tokenColors": [
           {"scope": "comment", "settings": {"foreground": "#637777"}},
           {"scope": "keyword", "settings": {"foreground": "#c792ea"}},
           {"scope": "string", "settings": {"foreground": "#ecc48d"}}]}
        """);
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app = Headless.start(program, Size.of(1400, 860), text, Platform.MAC).settle();
      app.send(new ThemeMessage.Show())
          .settle()
          .send(new ThemeMessage.Pick(new ThemeChoice.Bundled("light-modern")))
          .settle();
      app.send(new FilesMessage.Open(scratch)).settle();
      app.send(new EditorMessage.Open(readme)).settle();
      app.key("mod-k").key("v").settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-markdown-preview", app, text);
      app.send(new ThemeMessage.Show())
          .settle()
          .send(new ThemeMessage.Pick(new ThemeChoice.Bundled("dark-modern")))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-markdown-preview-dark", app, text);
      app.send(new ExtensionsMessage.Chosen(Result.ok(Optional.of(ext.getParent())))).settle();
      app.send(new ThemeMessage.Typed("Midnight")).settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-extension-theme", app, text);
      app.key("enter").settle();
      app.send(new ExtensionsMessage.Manage()).settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-extensions-installed", app, text);
      app.key("escape").settle();
      app.send(new ExtensionsMessage.Browse()).settle();
      var asked = Instant.now().plus(Duration.ofSeconds(20));
      while (app.state().extensions().flatMap(p -> p.found()).isEmpty()
          && Instant.now().isBefore(asked)) {
        app.settle();
        Thread.sleep(100);
      }
      app.settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-extensions-browse", app, text);
    }
    try (var walk = Files.walk(scratch)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  /** Clicks the row named {@code text} once the program, its commands and the clock show it. */
  private void clickWhenShown(Headless<Studio, Message> app, String text) throws Exception {
    var deadline = Instant.now().plus(Duration.ofSeconds(10));
    while (!app.dump().contains("text \"" + text + "\"") && Instant.now().isBefore(deadline)) {
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle().advance(Duration.ofMillis(100)).settle();
      Thread.sleep(20);
    }
    app.advance(Duration.ofSeconds(1)).settle().press(text).settle();
  }

  private static void write(Path dir, String name, Headless<Studio, Message> app, SkiaText text)
      throws IOException {
    var t = app.state().look().theme();
    var options = new RenderOptions(t.background(), t.foreground(), t.ring(), 2);
    Files.write(dir.resolve(name + ".png"), Snapshot.png(app.overlay(), text, options));
  }

  /**
   * Git on a repository made for the shots: the folder panel's tints with a changed file's gutter
   * marks and the caret line's blame, the Git page as a list and as a tree with a message typed,
   * the diff dialog, Compare with HEAD, the branch menu, and the history with a commit open.
   * Skipped without the property or without git.
   */
  @Test
  void gitShots() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    var repo = Files.createTempDirectory("studio-repo").toRealPath();
    assumeTrue(run(repo, "git", "init", "-q", "-b", "main") == 0);
    run(repo, "git", "config", "user.name", "Ada Lovelace");
    run(repo, "git", "config", "user.email", "ada@example.com");
    run(repo, "git", "config", "commit.gpgsign", "false");
    Files.createDirectories(repo.resolve("src/app"));
    Files.createDirectories(repo.resolve("docs"));
    Files.writeString(repo.resolve(".gitignore"), "build/\n");
    Files.writeString(
        repo.resolve("src/app/Main.java"),
        "package app;\n\nclass Main {\n  public static void main(String[] args) {\n"
            + "    System.out.println(\"hello\");\n  }\n\n  static int twice(int x) {\n"
            + "    return x * 2;\n  }\n}\n");
    Files.writeString(repo.resolve("README.md"), "# Demo\n\nA small project.\n");
    Files.writeString(repo.resolve("docs/guide.md"), "# Guide\n");
    run(repo, "git", "add", "-A");
    run(repo, "git", "commit", "-q", "-m", "Start the demo");
    Files.writeString(repo.resolve("docs/guide.md"), "# Guide\n\nRead me first.\n");
    run(repo, "git", "commit", "-qam", "Write the guide");
    Files.writeString(
        repo.resolve("src/app/Main.java"),
        "package app;\n\nclass Main {\n  public static void main(String[] args) {\n"
            + "    System.out.println(\"hello, world\");\n    System.out.println(twice(21));\n"
            + "  }\n\n  static int twice(int x) {\n    return x * 2;\n  }\n}\n");
    Files.writeString(repo.resolve("README.md"), "# Demo\n\nA small project, staged.\n");
    run(repo, "git", "add", "README.md");
    Files.writeString(repo.resolve("src/app/Util.java"), "package app;\n\nclass Util {}\n");
    Files.createDirectories(repo.resolve("build"));
    Files.writeString(repo.resolve("build/out.txt"), "built\n");
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app = Headless.start(program, Size.of(1100, 700), text, Platform.MAC).settle();
      app.send(new ThemeMessage.Show())
          .settle()
          .send(new ThemeMessage.Pick(new ThemeChoice.Bundled("light-modern")))
          .settle();
      app.send(new FilesMessage.Open(repo)).settle();
      for (var d : List.of("src", "src/app", "docs", "build")) {
        app.send(new FilesMessage.Toggle(repo.resolve(d))).settle();
      }
      var main = repo.resolve("src/app/Main.java");
      app.send(new EditorMessage.Open(main)).settle();
      app.key("down").key("down").settle();
      var deadline = Instant.now().plus(Duration.ofSeconds(20));
      while (!(app.state().git().blame().get(main) instanceof Blamed.Known)
          && Instant.now().isBefore(deadline)) {
        for (var m : inbox.drain()) {
          app.send(m);
        }
        app.settle().advance(Duration.ofMillis(300)).settle();
        Thread.sleep(50);
      }
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-git-tints", app, text);
      app.send(new GitPageMessage.Show(true)).settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-git-page", app, text);
      app.send(new GitPageMessage.SetListing(GitPage.Listing.TREE)).settle();
      app.send(new GitPageMessage.Typed("Greet the world\n\nAnd print twice 21.")).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-git-tree", app, text);
      app.send(new GitPageMessage.OpenDiff("src/app/Main.java", false))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-git-diff", app, text);
      app.send(lotus.studio.domain.git.DiffView.layout(true)).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-git-diff-split", app, text);
      app.send(lotus.studio.domain.git.DiffView.layout(false)).settle();
      app.send(new ChangesMessage.CloseDiff()).settle().advance(Duration.ofSeconds(1)).settle();
      app.send(new ChangesMessage.CompareWithHead())
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-git-compare", app, text);
      app.send(new ChangesMessage.CloseDiff()).settle().advance(Duration.ofSeconds(1)).settle();
      app.send(new GitPageMessage.ShowBranches(new Anchor(60, 100, 1100, 700, 230, 30)))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-git-branches", app, text);
      app.send(new GitPageMessage.CloseMenu()).settle();
      app.send(new GitPageMessage.ShowTab(GitPage.Tab.HISTORY)).settle();
      var log = app.state().git().page().log().orElseThrow();
      app.send(new GitPageMessage.Expand(log.getFirst().oid()))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-git-history", app, text);
      app.send(new GitPageMessage.ShowTab(GitPage.Tab.CHANGES)).settle();
      app.send(
              new GitPageMessage.ShowMenu(
                  new GitPage.OnFile(
                      new Anchor(120, 220, 1100, 700),
                      "src/app/Main.java",
                      false,
                      false,
                      false,
                      false,
                      true)))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-git-file-menu", app, text);
      app.send(new GitPageMessage.CloseMenu()).settle();
      app.send(new HunkMessage.ExpandAll()).settle().advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-git-inline-change", app, text);
      app.send(new HunkMessage.CollapseAll()).settle();
      app.send(new FileGitMessage.ShowHistory()).settle();
      for (int i = 0; i < 50 && app.state().history().isEmpty(); i++) {
        Thread.sleep(40);
        for (var m : inbox.drain()) {
          app.send(m);
        }
        app.settle();
      }
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-git-file-history", app, text);
      var first = app.state().history().orElseThrow();
      app.send(new FileGitMessage.OpenCommit(first.top(), first.path(), first.commits().getFirst()))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-git-commit", app, text);
      app.send(new ChangesMessage.CloseDiff()).settle();
      app.send(new FileGitMessage.CloseHistory()).settle();
      app.send(new ThemeMessage.Show())
          .settle()
          .send(new ThemeMessage.Pick(new ThemeChoice.Bundled("dark-modern")))
          .settle();
      app.send(new GitPageMessage.ShowTab(GitPage.Tab.CHANGES))
          .settle()
          .advance(Duration.ofSeconds(1))
          .settle();
      write(out, "studio-git-dark", app, text);
    } finally {
      try (var walk = Files.walk(repo)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /**
   * The review of a session's changes on a repository made for the shot: the files the agent
   * changed on the left with the boxes that take them into the commit, the shown file's diff on the
   * right with its hunk and line numbers, a line picked, and the message with the Commit button.
   * Skipped without the property or without git.
   */
  @Test
  void reviewShots() throws Exception {
    var dir = System.getProperty("lotus.shots");
    assumeTrue(dir != null);
    var out = Files.createDirectories(Path.of(dir));
    var repo = Files.createTempDirectory("studio-review-shot").toRealPath();
    assumeTrue(run(repo, "git", "init", "-q", "-b", "main") == 0);
    run(repo, "git", "config", "user.name", "Ada Lovelace");
    run(repo, "git", "config", "user.email", "ada@example.com");
    run(repo, "git", "config", "commit.gpgsign", "false");
    Files.createDirectories(repo.resolve("src/app"));
    Files.writeString(
        repo.resolve("src/app/Main.java"),
        "package app;\n\nclass Main {\n  public static void main(String[] args) {\n"
            + "    System.out.println(\"hello\");\n  }\n\n  static int twice(int x) {\n"
            + "    return x * 2;\n  }\n}\n");
    Files.writeString(repo.resolve("README.md"), "# Demo\n\nA small project.\n");
    run(repo, "git", "add", "-A");
    run(repo, "git", "commit", "-q", "-m", "Start the demo");
    Files.writeString(
        repo.resolve("src/app/Main.java"),
        "package app;\n\nclass Main {\n  public static void main(String[] args) {\n"
            + "    System.out.println(\"hello, world\");\n    System.out.println(twice(21));\n"
            + "  }\n\n  static int twice(int x) {\n    return x << 1;\n  }\n}\n");
    Files.writeString(repo.resolve("README.md"), "# Demo\n\nA small project, reviewed.\n");
    Files.writeString(repo.resolve("OPS.md"), "# Runbook\n\nHow to run it.\n");
    var program = programs.get();
    var theme = program.init().look().theme();
    try (var text = SkiaText.of(theme.fonts().sans())) {
      var app = Headless.start(program, Size.of(1100, 700), text, Platform.MAC).settle();
      app.send(new ThemeMessage.Show())
          .settle()
          .send(new ThemeMessage.Pick(new ThemeChoice.Bundled("light-modern")))
          .settle();
      app.send(new FilesMessage.Open(repo)).settle();
      app.send(new AgentMessage.Show(true)).settle();
      for (var file : List.of("src/app/Main.java", "README.md", "OPS.md")) {
        app.send(
                new AgentMessage.Event(
                    "s1",
                    new AgentEvent.FileChanged(file, "", Files.readString(repo.resolve(file)))))
            .settle();
      }
      app.send(new ReviewMessage.Open("s1")).settle();
      var deadline = Instant.now().plus(Duration.ofSeconds(20));
      while (!(app.state().review().flatMap(r -> r.patch()).isPresent())
          && Instant.now().isBefore(deadline)) {
        for (var m : inbox.drain()) {
          app.send(m);
        }
        app.settle().advance(Duration.ofMillis(300)).settle();
        Thread.sleep(50);
      }
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-review", app, text);
      app.send(new ReviewMessage.ChooseSpot(0, 4)).settle();
      app.send(new ReviewMessage.CommentTyped("Say which language it is, not just \"world\"."))
          .settle();
      app.send(new ReviewMessage.Typed("Greet the world, and double it with a shift\n\n")).settle();
      app.send(new ReviewMessage.Toggle("OPS.md")).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-review-chosen", app, text);
      app.send(lotus.studio.domain.git.DiffView.layout(true)).settle();
      app.advance(Duration.ofSeconds(1)).settle();
      write(out, "studio-review-split", app, text);
      app.send(lotus.studio.domain.git.DiffView.layout(false)).settle();
      app.send(
              new ReviewMessage.Reviewed(
                  Result.ok(
                      "The change greets the world and prints `twice(21)`, and doubles with a"
                          + " shift.\n\n"
                          + "- `src/app/Main.java:10` — `x << 1` overflows the same way `x * 2`"
                          + " does, but reads as a bit trick: keep `x * 2` unless speed was"
                          + " measured.\n"
                          + "- `OPS.md:3` — the runbook says how to run it but not how to build"
                          + " it; add the Maven line.\n\n"
                          + "Smaller: the README's new sentence could say what was reviewed.")))
          .frame()
          .settle();
      app.advance(Duration.ofSeconds(1)).frame().settle();
      write(out, "studio-review-model", app, text);
    } finally {
      try (var walk = Files.walk(repo)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private static int run(Path in, String... command) throws InterruptedException {
    try {
      var p = new ProcessBuilder(command).directory(in.toFile()).redirectErrorStream(true).start();
      p.getInputStream().readAllBytes();
      return p.waitFor();
    } catch (IOException missing) {
      return -1;
    }
  }
}
