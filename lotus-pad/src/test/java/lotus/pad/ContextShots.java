package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.Context;
import lotus.agent.Session;
import lotus.agent.claude.Control;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * Pictures of compaction and the context view to look at: the card offering a summary made in the
 * background, and the table of what a request carries. {@code main(dir)} writes them as PNG.
 */
final class ContextShots {

  private ContextShots() {}

  static final Context SAMPLE =
      new Context(
          List.of(
              part(
                  Context.Kind.SYSTEM,
                  "Lotuspad's prompt",
                  "Built in",
                  6_420,
                  Context.Sent.EVERY,
                  "How to work, the folder, the tools' rules"),
              part(
                  Context.Kind.INSTRUCTIONS,
                  "AGENTS.md",
                  "/Users/me/.lotuspad/AGENTS.md",
                  1_310,
                  Context.Sent.EVERY,
                  "Yours, for every project"),
              part(
                  Context.Kind.INSTRUCTIONS,
                  "CLAUDE.md",
                  "/Users/me/work/lotus-ui/CLAUDE.md",
                  32_180,
                  Context.Sent.EVERY,
                  "The project's; cut at 32000 characters of 118422"),
              part(
                  Context.Kind.INSTRUCTIONS,
                  "Subfolders' AGENTS.md",
                  "The project",
                  Context.UNMEASURED,
                  Context.Sent.ON_USE,
                  "With the agent's first read or edit in that folder"),
              part(
                  Context.Kind.MEMORY,
                  "None",
                  "Lotuspad's agent",
                  0,
                  Context.Sent.NEVER,
                  "Nothing is remembered between sessions but the instruction files"),
              part(
                  Context.Kind.SKILL,
                  "Their names and descriptions",
                  "Skill folders",
                  640,
                  Context.Sent.EVERY,
                  "3 skills"),
              part(
                  Context.Kind.SKILL,
                  "paradigm-choice",
                  ".claude/skills/paradigm-choice/SKILL.md",
                  3_900,
                  Context.Sent.ON_USE,
                  "Decide OOP vs FP for a new type, module or API"),
              part(
                  Context.Kind.SKILL,
                  "ui-architecture",
                  ".claude/skills/ui-architecture/SKILL.md",
                  14_200,
                  Context.Sent.ON_USE,
                  "The lotus-ui runtime model"),
              part(
                  Context.Kind.AGENT,
                  "Their names and descriptions",
                  "Agent files and general",
                  410,
                  Context.Sent.EVERY,
                  "2 subagents"),
              part(
                  Context.Kind.TOOL,
                  "read_file",
                  "Lotuspad",
                  980,
                  Context.Sent.EVERY,
                  "Read a file of the project"),
              part(
                  Context.Kind.TOOL,
                  "edit_file",
                  "Lotuspad",
                  1_240,
                  Context.Sent.EVERY,
                  "Replace text in a file"),
              part(
                  Context.Kind.TOOL,
                  "execute",
                  "Lotuspad",
                  1_120,
                  Context.Sent.EVERY,
                  "Run a shell command"),
              part(
                  Context.Kind.MCP,
                  "github",
                  "mcp.json",
                  8_830,
                  Context.Sent.EVERY,
                  "12 tools: create_issue, get_pull_request, list_commits, …"),
              part(
                  Context.Kind.PLUGIN,
                  "After edit: **/*.java",
                  "hooks.json",
                  0,
                  Context.Sent.NEVER,
                  "google-java-format -i {file}")),
          "The tools, the system prompt and the conversation up to the newest message are marked"
              + " for Anthropic's prompt cache.");

  private static Context.Part part(
      Context.Kind kind, String name, String source, int chars, Context.Sent sent, String note) {
    return new Context.Part(kind, name, source, chars, sent, note);
  }

  /** What Claude Code says its window holds, each part counted by it. */
  static final Context COUNTED =
      Control.context(
              """
              {"categories":[{"id":"system_prompt","tokens":3487,"kind":"used"},
               {"id":"system_tools","tokens":1072,"kind":"used"},
               {"id":"system_tools_deferred","tokens":14981,"kind":"deferred"},
               {"id":"mcp_instructions","tokens":1106,"kind":"used"},
               {"id":"custom_agents","tokens":189,"kind":"used"},
               {"id":"memory_files","tokens":10286,"kind":"used"},
               {"id":"skills","tokens":456,"kind":"used"},
               {"id":"messages","tokens":88204,"kind":"used"}],
               "totalTokens":104800,
               "memoryFiles":[{"path":"/Users/me/.claude/CLAUDE.md","type":"User","tokens":371},
                {"path":"/work/lotus-ui/CLAUDE.md","type":"Project","tokens":9915}],
               "mcpTools":[{"name":"mcp__icm__recall","serverName":"icm","tokens":158,"isLoaded":false}],
               "mcpInstructions":[{"serverName":"icm","tokens":366},{"serverName":"auvyx","tokens":740}],
               "agents":[{"agentType":"reviewer","path":"/work/.claude/agents/reviewer.md","tokens":189}],
               "slashCommands":{"totalCommands":41,"tokens":917},
               "skills":{"skillFrontmatter":[{"name":"tdd","path":"/Users/me/.claude/skills/tdd/SKILL.md","tokens":201},
                {"name":"performance","path":"/work/.claude/skills/performance/SKILL.md","tokens":255}]}}
              """)
          .orElseThrow();

  static final class Carrying extends WorkingStatusTest.IdleAgent {
    final Context carries;

    Carrying(Context carries) {
      this.carries = carries;
    }

    @Override
    public Context context(String session, Path folder) {
      return carries;
    }
  }

  public static void main(String[] args) throws IOException {
    var out = Path.of(args.length > 0 ? args[0] : "target/context-shots");
    Files.createDirectories(out);
    var root = Files.createTempDirectory("context-shots");
    for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
      var suffix = theme.darkMode() ? "-dark" : "";
      try (var text = SkiaText.of(theme.fonts().sans())) {
        var app = talked(root, theme, text, true);
        write(out, "compact-ready" + suffix, app, text, theme);
        app.send(new Harness.ShowSummary(app.state().harness().session().id())).settle();
        write(out, "compact-read" + suffix, app, text, theme);
        var id = app.state().harness().session().id();
        app.send(new Harness.ShowSummary(id)).send(new Harness.KeepConversation(id)).settle();
        write(out, "compact-kept" + suffix, app, text, theme);
        app.send(new Harness.UseSummary(id)).settle();
        write(out, "compact-taken" + suffix, app, text, theme);
        app = talked(root, theme, text, false);
        app.send(new Harness.ShowContext()).settle();
        write(out, "context-view" + suffix, app, text, theme);
        app = talked(root, theme, text, false, COUNTED);
        app.send(new Harness.ShowContext()).settle();
        write(out, "context-view-counted" + suffix, app, text, theme);
      }
    }
  }

  private static Headless<Pad.Model, Pad.Msg> talked(
      Path root, Theme theme, SkiaText text, boolean ready) {
    return talked(root, theme, text, ready, SAMPLE);
  }

  private static Headless<Pad.Model, Pad.Msg> talked(
      Path root, Theme theme, SkiaText text, boolean ready, Context carries) {
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, new Carrying(carries));
    var base = Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN);
    var start = base.init();
    var h = start.harness();
    var s = h.session().ask("Port the status bar to the new give-up ranks");
    s =
        Session.apply(
            s,
            new AgentEvent.Text(
                "b1", "Done: every item now has a rank, and the counts never leave."));
    s = Session.apply(s, new AgentEvent.Usage(104_800, 96_000, 2_100, 128_000));
    s = Session.apply(s, new AgentEvent.Finished("", false));
    var layout = h.layout();
    if (ready) {
      layout =
          layout.summary(
              s.id(),
              new Compaction.Ready(
                  s.items().size(),
                  s.items().getLast(),
                  Compaction.Reason.FULL,
                  "The user asked to port the status bar to give-up ranks. The agent gave every"
                      + " item a rank in StatusBar, kept the problem counts and the caret, and ran"
                      + " StatusBarTest, which passed.",
                  false));
    }
    var running = start.harness(h.put(s).layout(layout));
    var program = new Program<>(running, base.initCmd(), base.view(), base.update());
    return Headless.start(program, Size.of(1100, 760), text, Platform.MAC, true).settle();
  }

  private static void write(
      Path dir, String name, Headless<Pad.Model, Pad.Msg> app, SkiaText text, Theme theme)
      throws IOException {
    var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
    Files.write(dir.resolve(name + ".png"), Snapshot.png(app.overlay(), text, options));
    System.out.println("wrote " + dir.resolve(name + ".png"));
  }
}
