package lotus.pad;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lotus.a2ui.Json;
import lotus.a2ui.Surface;
import lotus.agent.Attachments;
import lotus.agent.CellEdit;
import lotus.agent.Diff;
import lotus.agent.FileChange;
import lotus.agent.Permissions;
import lotus.agent.PlanReview;
import lotus.agent.Questions;
import lotus.agent.Session;
import lotus.agent.Skills;
import lotus.agent.Todo;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.codex.Codex;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Color;
import lotus.api.Cursor;
import lotus.api.FontWeight;
import lotus.api.Icon;
import lotus.api.Image;
import lotus.api.Indent;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Offstage;
import lotus.api.Paints;
import lotus.api.Platform;
import lotus.api.Role;
import lotus.api.ScrollAnchor;
import lotus.api.Style;
import lotus.api.TextRange;
import lotus.kit.ChatLook;
import lotus.kit.Colors;
import lotus.kit.Hue;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Motion;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.pad.agent.BackgroundTasks;
import lotus.pad.agent.Excerpt;
import lotus.pad.agent.Mentions;
import lotus.pad.agent.Recall;
import lotus.pad.agent.Spending;
import lotus.pad.commands.Keymap;
import lotus.pad.diff.Diffs;
import lotus.pad.files.Disk;
import lotus.pad.markdown.Markdown;
import lotus.pad.markdown.Mermaid;
import lotus.pad.syntax.Languages;
import lotus.pad.text.Memo;

/**
 * The harness's views: the sessions and changes in the side panel, the conversation with tool cards
 * and approvals, the composer, the model setup card, and the file and diff dialogs. Pure functions
 * of the state, built from the Auvyx kit only.
 */
final class HarnessView {

  private HarnessView() {}

  // ---- side panel
  // --------------------------------------------------------------------------------

  /** The height and corners of the sidebar's New Session button. */
  static final float NEW_SESSION_HEIGHT = 36, NEW_SESSION_RADIUS = 10;

  /**
   * The Agent view's sidebar (ADR 0114): a New Session button, then the projects, each with its
   * branch, its worktrees when opened, and its sessions under it ({@link ProjectSessions}), then
   * the bots. It lies on {@link ChatLook#sidebar}, which {@link PadView} gives its panel.
   */
  static Node<Pad.Msg> sidebar(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var start =
        k.item(
                Kit.Size.LG,
                false,
                List.of(
                    ui.spacer(),
                    k.icon(Icons.CIRCLE_PLUS, 16).color(look.ink()),
                    k.text("New Session", Type.SM)
                        .fontWeight(FontWeight.MEDIUM)
                        .color(look.ink())
                        .noWrap(),
                    ui.spacer()))
            .height(NEW_SESSION_HEIGHT * t.textScale())
            .radius(NEW_SESSION_RADIUS)
            .border(1, t.border())
            .background(look.page())
            .onPress(new Harness.NewSession())
            .access(Access.of(Role.BUTTON).label("New Session"));
    var header =
        ui.row(
                section(k, "Projects"),
                ui.spacer(),
                k.iconButton(Icons.PLUS, new Projects.Add(), Kit.Size.XS, "Add Project"))
            .align(Align.CENTER)
            .height(t.space(9))
            .padding(Insets.of(t.space(2), t.space(2), 0, t.space(3)));
    var list =
        ui.column(projects(m, k)).gap(t.space(0.25f)).padding(Insets.symmetric(0, t.space(2)));
    var botsHeader =
        ui.row(
                section(k, "Bots"),
                ui.spacer(),
                k.iconButton(Icons.PLUS, new Crews.NewBot(), Kit.Size.XS, "New bot"))
            .align(Align.CENTER)
            .height(t.space(9))
            .padding(Insets.of(t.space(2), t.space(2), 0, t.space(3)));
    var bots =
        ui.column(Crews.panel(m, k)).gap(t.space(0.25f)).padding(Insets.symmetric(0, t.space(2)));
    return ui.column(
            ui.column(start).padding(Insets.of(t.space(3), t.space(3), 0, t.space(3))),
            header,
            ui.column(list, botsHeader, bots).grow(1).scrollY())
        .width(m.prefs().sidebar(m.harness().view()))
        .background(look.sidebar());
  }

  /**
   * The projects: each folder with its branch when it is a git repository, and its other worktrees
   * under it when opened. The folder the editor and new sessions work in is the selected row.
   */
  private static List<Node.Keyed<Pad.Msg>> projects(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var p = m.projects();
    var activeProject = p.owner(m.root()).orElse(m.root());
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var root : p.roots()) {
      var git = Optional.ofNullable(p.git().get(root));
      boolean several = git.map(g -> g.worktrees().size() > 1).orElse(false);
      boolean open = p.expanded().contains(root);
      var name = root.getFileName() == null ? root.toString() : root.getFileName().toString();
      Node<Pad.Msg> lead =
          several
              ? k.iconButton(
                  open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT,
                  new Projects.Toggle(root),
                  Kit.Size.XS)
              : k.slot(k.icon(Icons.FOLDER, 14).color(t.mutedForeground()));
      var branch = git.map(g -> g.at(root).label()).orElse("");
      boolean selected = m.root().equals(root) || !open && activeProject.equals(root);
      rows.add(projectRow(k, lead, name, branch, selected, root, true).key(root.toString()));
      var sessions = ProjectSessions.rows(m, root, k);
      if (several && open) {
        for (var w : git.get().worktrees()) {
          if (w.path().equals(root)) {
            continue;
          }
          var wname =
              w.path().getFileName() == null
                  ? w.path().toString()
                  : w.path().getFileName().toString();
          var indent = k.slot(k.icon(Icons.GIT_BRANCH, 13).color(t.mutedForeground()));
          rows.add(
              ui.row(
                      ui.row().width(t.space(4)),
                      projectRow(
                              k,
                              indent,
                              wname,
                              w.label(),
                              m.root().equals(w.path()),
                              w.path(),
                              false)
                          .grow(1))
                  .key("worktree:" + w.path()));
        }
      }
      rows.addAll(sessions);
    }
    return rows;
  }

  private static Node.Box<Pad.Msg> projectRow(
      Kit<Pad.Msg> k,
      Node<Pad.Msg> lead,
      String name,
      String branch,
      boolean selected,
      Path folder,
      boolean root) {
    var ui = k.ui();
    var t = k.theme();
    var label =
        k.text(name, Type.SM).color(selected ? t.foreground() : t.mutedForeground()).maxLines(1);
    Node<Pad.Msg> chip =
        branch.isEmpty()
            ? ui.row() // the branch, in the code font, after the name
            : ui.row(
                    k.icon(Icons.GIT_BRANCH, 12).color(t.mutedForeground()),
                    k.text(branch, Type.XS)
                        .color(t.mutedForeground())
                        .fontFamily(t.fonts().mono())
                        .maxLines(1)
                        .maxWidth(t.space(30))) // a long branch gives way to the folder's name
                .gap(t.space(1))
                .align(Align.CENTER);
    return ProjectSessions.shaped(
            k.item(
                Kit.Size.DEFAULT,
                false,
                List.of(
                    lead, (selected ? label.fontWeight(FontWeight.MEDIUM) : label).grow(1), chip)),
            k)
        .onPress(new Projects.Open(folder))
        .onContextMenu(a -> new Menus.ShowMenu(new Menus.Project(folder, root), a));
  }

  private static Node<Pad.Msg> section(Kit<Pad.Msg> k, String name) {
    return k.text(name, Type.SM).color(ChatLook.of(k.theme()).muted());
  }

  private static String totals(List<FileChange> changes) {
    int a = 0;
    int r = 0;
    for (var c : changes) {
      var n = Diffs.counts(c);
      a += n[0];
      r += n[1];
    }
    return "+" + a + " −" + r;
  }

  private static Node<Pad.Msg> changeRow(Kit<Pad.Msg> k, FileChange c) {
    var ui = k.ui();
    var t = k.theme();
    var n = Diffs.counts(c);
    var name =
        c.path().contains("/") ? c.path().substring(c.path().lastIndexOf('/') + 1) : c.path();
    return k.item(
            Kit.Size.DEFAULT,
            false,
            List.of(
                PadView.fileGlyph(k, name, PadView.GLYPH),
                k.text(c.path(), Type.SM).color(t.foreground()).maxLines(1).grow(1),
                k.text("+" + n[0], Type.XS).color(t.success()),
                k.text("−" + n[1], Type.XS).color(t.destructive())))
        .onPress(new Harness.OpenDiff(c.path()));
  }

  // ---- the conversation -------------------------------------------------------------------------

  /** The widest the conversation's column is. */
  static final float COLUMN = 880;

  /** The widest the composer is, a little wider than the column it sits under. */
  static final float COMPOSER_WIDE = 912;

  /** The space between the parts of the conversation. */
  private static final float GAP = 12;

  /** The chat's line height for its 14 px text, 24 px, as a multiple of the size. */
  static final float LEADING = 24f / 14f;

  static Node<Pad.Msg> main(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var h = m.harness();
    var s = h.session();
    // each part keyed by what it is, never by its place: a new item is new to the runtime (it
    // enters) and an
    // item that grows (a reply streaming in) or a status line that moves down stays the same node
    var keyed = new ArrayList<Node.Keyed<Pad.Msg>>();
    if (!h.ready() && !Connect.asking(m)) {
      keyed.add(setup(h, k).key("setup"));
    }
    if (s.items().isEmpty()) {
      var root = h.layout().root(s.id(), m.root());
      var folder = root.getFileName() == null ? root.toString() : root.getFileName().toString();
      keyed.add(
          ui.column(
                  k.heading("What should the agent do in " + folder + "?", Type.XL),
                  k.muted(
                      "It reads the folder, edits files and runs commands there. You review every"
                          + " change as a diff, and approve edits and commands as the mode below"
                          + " says."))
              .gap(t.space(2))
              .padding(Insets.of(t.space(16), 0, 0, 0))
              .key("empty"));
    }
    if (h.library().reopened().contains(s.id()) && !s.items().isEmpty() && !s.backend().known()) {
      keyed.add(k.text(REOPENED, Type.SM).color(t.mutedForeground()).key("reopened"));
    }
    var children = new ArrayList<Node<Pad.Msg>>(keyed);
    children.add(rows(m, s, h.layout().elapsed(s.id()), h.layout().status(s.id()), k));
    keyed.clear();
    summary(m, s, k).ifPresent(card -> keyed.add(entering(card, k).key("summary")));
    if (h.layout().asksGit(s.id())) {
      keyed.add(entering(gitAsk(m, s, k), k).key("git-ask"));
    }
    McpSignIns.card(s, h.layout().root(s.id(), m.root()), h.layout().chat().signIns(), k)
        .ifPresent(card -> keyed.add(entering(card, k).key("mcp-sign-in")));
    if (s.phase() == Session.Phase.ASKING) {
      var asked = QuestionCard.asked(s);
      if (!asked.isEmpty()) {
        keyed.add(
            entering(QuestionCard.view(asked, h.layout().chat(), h.draft().isEmpty(), k), k)
                .key("questions"));
      }
      if (asked.size() < s.asking().size() || s.asking().isEmpty()) {
        keyed.add(entering(approval(s, k), k).key("asking"));
      }
    } else if (s.phase() == Session.Phase.RUNNING && !lives(s)) {
      keyed.add(
          entering(
                  working(
                      s,
                      h.layout().elapsed(s.id()),
                      h.layout().status(s.id()),
                      m.prefs().options().text(GitAiSettings.SPINNER),
                      k),
                  k)
              .key("working"));
    }
    children.addAll(keyed);
    var transcript =
        ui.column(
                new Node.Box<>(Axis.COLUMN, children, Style.empty(), List.of())
                    .gap(GAP)
                    .maxWidth(COLUMN + 2 * t.space(6))
                    .padding(Insets.symmetric(t.space(6), t.space(6)))
                    .selectable()
                    .windowed())
            .align(Align.CENTER)
            .grow(1)
            .scrollY(ScrollAnchor.END);
    var agent = SessionHeader.shown(m, s);
    Node.Keyed<Pad.Msg> chat =
        agent
            .map(a -> agentColumn(m, s, a, k).key("agent-" + a.id()))
            .orElseGet(() -> transcript.key("transcript-" + s.id()));
    // what went wrong or finished shows as a notification in the corner, not as a line here
    return ui.column(
            header(m, k).key("header"),
            SessionHeader.body(m, s, ui.column(List.of(chat)).grow(1), k).key("reading-" + s.id()),
            agent.isPresent()
                ? readOnly(s, agent.get(), k).key("read-only")
                : composer(m, k).key("composer"))
        .grow(1);
  }

  /**
   * Sub-agent {@code a} of session {@code s} in the session's column (ADR 0124): its task as the
   * request, its own steps drawn as the session's are, and what it does now; the session's approval
   * and question cards when what they ask is its own. Nothing else of it takes input.
   */
  private static Node.Box<Pad.Msg> agentColumn(
      Pad.Model m, Session s, Session.SubAgent a, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var h = m.harness();
    var own = a.session();
    var elapsed = a.seconds() == 0 ? Optional.<Integer>empty() : Optional.of(a.seconds());
    var children = new ArrayList<Node<Pad.Msg>>();
    if (!a.task().isBlank()) {
      children.add(task(a.task().strip(), h.layout().root(s.id(), m.root()), k).key("task"));
    }
    children.add(rows(m, own, elapsed, Optional.empty(), k));
    var keyed = new ArrayList<Node.Keyed<Pad.Msg>>();
    if (own.items().isEmpty() && a.state() == Session.AgentState.RUNNING) {
      keyed.add(k.text("Starting…", Type.SM).color(t.mutedForeground()).key("starting"));
    }
    if (s.phase() == Session.Phase.ASKING && asksFor(s, a)) {
      var asked = QuestionCard.asked(s);
      if (!asked.isEmpty()) {
        keyed.add(
            entering(QuestionCard.view(asked, h.layout().chat(), h.draft().isEmpty(), k), k)
                .key("questions"));
      }
      if (asked.size() < s.asking().size() || s.asking().isEmpty()) {
        keyed.add(entering(approval(s, k), k).key("asking"));
      }
    } else if (SessionHeader.working(a)
        && own.phase() != Session.Phase.ASKING
        && !lives(own)
        && !own.items().isEmpty()) {
      keyed.add(
          entering(working(own, elapsed, m.prefs().options().text(GitAiSettings.SPINNER), k), k)
              .key("working"));
    }
    children.addAll(keyed);
    return ui.column(
            new Node.Box<>(Axis.COLUMN, children, Style.empty(), List.of())
                .gap(GAP)
                .maxWidth(COLUMN + 2 * t.space(6))
                .padding(Insets.symmetric(t.space(6), t.space(6)))
                .selectable()
                .windowed())
        .align(Align.CENTER)
        .grow(1)
        .scrollY(ScrollAnchor.END);
  }

  /** Whether what session {@code s} asks the user is asked by sub-agent {@code a} or its own. */
  private static boolean asksFor(Session s, Session.SubAgent a) {
    for (var tool : s.asking()) {
      var owner = SubAgentsView.owner(s, tool.call());
      if (owner.isPresent() && a.holds(owner.get().id())) {
        return true;
      }
    }
    return false;
  }

  /** A sub-agent's task as a request in its bubble, on the right, as the user's are drawn. */
  private static Node.Box<Pad.Msg> task(String text, Path root, Kit<Pad.Msg> k) {
    var ui = k.ui();
    float share = 2f / 3f;
    return ui.row(
        ui.row().grow(1 - share),
        ui.row(
                ui.spacer(),
                said(text, root, k)
                    .padding(Insets.symmetric(10, 16))
                    .radius(20)
                    .background(ChatLook.of(k.theme()).bubble()))
            .width(0)
            .grow(share));
  }

  /**
   * In the composer's place while a sub-agent is shown: its conversation is read-only, and the way
   * back to the session's.
   */
  private static Node.Box<Pad.Msg> readOnly(Session s, Session.SubAgent a, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    return ui.column(
            ui.row(
                    k.icon(Icons.EYE, 14).color(look.muted()),
                    k.text(a.label() + "'s own conversation, read-only", Type.SM)
                        .color(look.muted())
                        .maxLines(1)
                        .giveUp(1),
                    ui.spacer(),
                    k.button(
                        "Back to the session",
                        new SessionHeader.ShowRoot(s.id()),
                        Kit.Variant.OUTLINE,
                        Kit.Size.SM))
                .gap(t.space(2))
                .align(Align.CENTER)
                .maxWidth(COLUMN)
                .padding(Insets.symmetric(0, t.space(6))))
        .align(Align.CENTER)
        .padding(Insets.of(t.space(2), 0, t.space(4), 0));
  }

  /**
   * The card that asks, under session {@code s}'s conversation, to let its backend's sandbox write
   * the repository's {@code .git}, which a command just failed to: Allow adds the folder to the
   * backend's settings and has the agent try again ({@link Harness#askGit}); Not now leaves it.
   */
  static Node<Pad.Msg> gitAsk(Pad.Model m, Session s, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    return ui.column(
            ui.row(
                    k.icon(Icons.LOCK, 14).color(t.foreground()),
                    k.text("The agent cannot write this repository's .git", Type.SM)
                        .fontWeight(FontWeight.MEDIUM)
                        .color(t.foreground()))
                .gap(t.space(1.5f))
                .align(Align.CENTER)
                .key("title"),
            k.text(
                    "Its sandbox keeps .git read-only, so branches, worktrees and commits fail."
                        + " Allow it from now on? Lotuspad adds the folder to its sandbox's"
                        + " settings and asks it to try again.",
                    Type.SM)
                .color(t.mutedForeground())
                .key("said"),
            ui.row(
                    k.button(
                        "Allow",
                        new Harness.AnswerGit(s.id(), true),
                        Kit.Variant.PRIMARY,
                        Kit.Size.SM),
                    k.button(
                        "Not now",
                        new Harness.AnswerGit(s.id(), false),
                        Kit.Variant.GHOST,
                        Kit.Size.SM))
                .gap(t.space(2))
                .align(Align.CENTER)
                .key("actions"))
        .gap(t.space(2))
        .padding(Insets.all(t.space(3)))
        .radius(CARD_RADIUS)
        .border(HAIRLINE, ChatLook.of(t).hairline());
  }

  /**
   * Where session {@code s}'s summary stands, under its conversation: a quiet line with a spinner
   * while it is made in the background; once made because the context filled, a card that says how
   * full the window is and how much the summary stands for, with Use the summary, Keep the full
   * conversation and the summary's text to read; a line while a chosen summary waits for the turn
   * to end; once the conversation was kept, a quiet card that keeps the summary at hand (use it,
   * read it, or let it go). Nothing otherwise.
   */
  static Optional<Node<Pad.Msg>> summary(Pad.Model m, Session s, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var h = m.harness();
    var state = h.layout().summary(s.id());
    var line =
        (Function<String, Node<Pad.Msg>>)
            text ->
                ui.row(
                        k.spinner(12, t.mutedForeground()),
                        k.text(text, Type.SM).color(t.mutedForeground()))
                    .gap(t.space(2))
                    .align(Align.CENTER);
    return switch (state) {
      case Compaction.Running r ->
          Optional.of(
              line.apply(
                  "Summing up the conversation in the background · the agent goes on meanwhile"));
      case Compaction.Ready r when !Compaction.fits(r.upTo(), r.last(), s) -> Optional.empty();
      case Compaction.Ready r when r.take() ->
          Optional.of(line.apply("The summary goes in when this turn ends."));
      case Compaction.Ready r -> {
        var use = ContextUse.of(s.usage(), h.model(), h.layout().chat().models().entries());
        var at = m.prefs().agent().compactAt();
        boolean open = h.layout().chat().open(Chat.summaryKey(s.id()), false);
        var said =
            use.known()
                ? "The conversation fills "
                    + use.percent()
                    + "% of the window ("
                    + tokens(use.used())
                    + " of "
                    + tokens(use.window())
                    + " tokens); summaries are made at "
                    + at.percent(h.model())
                    + "% for "
                    + h.model()
                    + "."
                : "The conversation holds " + tokens(use.used()) + " tokens.";
        var stands =
            " The summary is about "
                + tokens(r.summary().length() / 4)
                + " tokens and stands for the "
                + r.upTo()
                + " items before it. With it, the model reads the summary and what came after,"
                + " from the next request on; the transcript stays as it is.";
        var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
        parts.add(
            ui.row(
                    k.icon(Icons.HISTORY, 14).color(t.foreground()),
                    k.text("A summary of the conversation is ready", Type.SM)
                        .fontWeight(FontWeight.MEDIUM)
                        .color(t.foreground()))
                .gap(t.space(1.5f))
                .align(Align.CENTER)
                .key("title"));
        parts.add(k.text(said + stands, Type.SM).color(t.mutedForeground()).key("said"));
        if (open) {
          parts.add(
              ui.column(k.text(r.summary().strip(), Type.SM).color(t.mutedForeground()))
                  .padding(Insets.all(t.space(3)))
                  .radius(t.radiusMd())
                  .border(1, t.border())
                  .maxHeight(320)
                  .scrollY(ScrollAnchor.START)
                  .key("text"));
        }
        parts.add(
            ui.row(
                    k.button(
                        "Use the summary",
                        new Harness.UseSummary(s.id()),
                        Kit.Variant.PRIMARY,
                        Kit.Size.SM),
                    k.button(
                        "Keep the full conversation",
                        new Harness.KeepConversation(s.id()),
                        Kit.Variant.GHOST,
                        Kit.Size.SM),
                    quiet(
                        k,
                        open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT,
                        open ? "Hide the summary" : "Read the summary",
                        new Harness.ShowSummary(s.id())))
                .gap(t.space(2))
                .align(Align.CENTER)
                .key("actions"));
        yield Optional.of(
            card(ui.column(parts).gap(t.space(2)).padding(Insets.all(t.space(3))), k));
      }
      case Compaction.Idle i -> Optional.empty();
      case Compaction.Declined d ->
          Compaction.waiting(d, s)
              .map(r -> {
                boolean open = h.layout().chat().open(Chat.summaryKey(s.id()), false);
                var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
                parts.add(
                    ui.row(
                            k.icon(Icons.HISTORY, 14).color(t.mutedForeground()),
                            k.text(
                                    "The full conversation is kept. Its summary stays here if you"
                                        + " change your mind.",
                                    Type.SM)
                                .color(t.mutedForeground())
                                .grow(1),
                            k.iconButton(Icons.X, new Harness.DropSummary(s.id()), Kit.Size.XS))
                        .gap(t.space(1.5f))
                        .align(Align.CENTER)
                        .key("title"));
                if (open) {
                  parts.add(
                      ui.column(k.text(r.summary().strip(), Type.SM).color(t.mutedForeground()))
                          .padding(Insets.all(t.space(3)))
                          .radius(t.radiusMd())
                          .border(1, t.border())
                          .maxHeight(320)
                          .scrollY(ScrollAnchor.START)
                          .key("text"));
                }
                parts.add(
                    ui.row(
                            quiet(
                                k,
                                Icons.HISTORY,
                                "Use the summary",
                                new Harness.UseSummary(s.id())),
                            quiet(
                                k,
                                open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT,
                                open ? "Hide the summary" : "Read the summary",
                                new Harness.ShowSummary(s.id())))
                        .gap(t.space(1))
                        .align(Align.CENTER)
                        .key("actions"));
                return (Node<Pad.Msg>)
                    card(
                        ui.column(parts)
                            .gap(t.space(1))
                            .padding(Insets.symmetric(t.space(2), t.space(3))),
                        k);
              });
    };
  }

  /**
   * Session {@code s}'s conversation as {@link Steps} cuts it, a part each keyed by what it is (the
   * session and its first item, or for a group of steps its first call), in a session's own view or
   * a sub-agent's dialog: requests as bubbles, replies as prose, a group of tool calls as one line
   * that opens to a row per call (the newest group, while the agent works in it, as the live line
   * with the clock {@code elapsed}), thinking, the plan, notices and summaries, the sub-agents it
   * started together as one card, and under each finished turn its end.
   */
  static List<Node.Keyed<Pad.Msg>> transcript(
      Pad.Model m, Session s, Optional<Integer> elapsed, Kit<Pad.Msg> k) {
    return transcript(m, s, elapsed, Optional.empty(), k);
  }

  /**
   * {@link #transcript(Pad.Model, Session, Optional, Kit)} with what the backend says it does
   * ({@code status}) on the live line.
   */
  static List<Node.Keyed<Pad.Msg>> transcript(
      Pad.Model m, Session s, Optional<Integer> elapsed, Optional<String> status, Kit<Pad.Msg> k) {
    var keyed = new ArrayList<Node.Keyed<Pad.Msg>>();
    var chat = m.harness().layout().chat();
    var syntax = m.colours(k.theme());
    var items = s.items();
    var parts = Steps.parts(items);
    var top = Chat.Shows.of(m.prefs().options());
    var shows =
        m.harness().byId(s.id()).isPresent()
            ? top
            : Harness.parentOf(m.harness(), s.id()).map(top::under).orElse(top.under(""));
    var root =
        m.harness()
            .layout()
            .root(shows.parent().filter(x -> !x.isEmpty()).orElse(s.id()), m.root());
    var syntaxKey = new Hashed(syntax);
    var themeKey = new Hashed(k.theme());
    var changes = new Same(lastChanges(s.changes()));
    var context =
        new PartContext(
            s.id(),
            s.phase(),
            s.busy(),
            new Same(chat.flipped()),
            new Same(chat.unclipped()),
            chat.running(),
            changes,
            shows,
            syntaxKey,
            root,
            themeKey,
            new Same(chat.pictures()),
            false);
    var answers = answers(m, s);
    for (int p = 0; p < parts.size(); p++) {
      var part = parts.get(p);
      boolean live = s.phase() == Session.Phase.RUNNING && p == parts.size() - 1;
      if (part instanceof Steps.Agents || (live && part instanceof Steps.Group)) {
        drawPart(part, live, elapsed, status, s, chat, shows, syntax, root, answers, false, k)
            .ifPresent(keyed::add);
      } else if (shows(part)) {
        keyed.add(
            k.ui()
                .bind(
                    new PartKey(
                        part,
                        context,
                        p == parts.size() - 1,
                        GenUi.within(chat.forms(), s.id(), part.first(), part.last()),
                        answers.locks(s.id(), part.first(), part.last())),
                    x ->
                        PARTS
                            .get(
                                x,
                                y ->
                                    drawPart(
                                        part, false, elapsed, status, s, chat, shows, syntax, root,
                                        answers, false, k))
                            .<Node<Pad.Msg>>map(Node.Keyed::node)
                            .orElseGet(() -> k.ui().column()))
                .key(partKey(s, part)));
      }
      int last = part.last();
      boolean ends =
          last == items.size() - 1 ? !s.busy() : items.get(last + 1) instanceof Session.User;
      if (ends) {
        int first = last;
        while (first > 0 && !(items.get(first) instanceof Session.User)) {
          first--;
        }
        int at = last;
        ENDS.get(
                new EndKey(
                    s.id(),
                    first,
                    last,
                    new Same(items.get(first)),
                    new Same(items.get(last)),
                    changes,
                    themeKey),
                x -> turnEnd(s, at, k).map(end -> entering(end, k).key(s.id() + ":end:" + at)))
            .ifPresent(keyed::add);
      }
      if (ends && last == items.size() - 1) {
        turnStats(m, s, k)
            .ifPresent(line -> keyed.add(entering(line, k).key(s.id() + ":took:" + last)));
      }
    }
    return keyed;
  }

  /**
   * Session {@code s}'s conversation as one split over its parts ({@link Node.Split}): a row per
   * part that shows something or ends a turn, the part with the line under its turn and how long
   * the turn took. A part is drawn again only when it is another instance, the frame's {@link
   * RowContext} changed, or it became or stopped being the last; the live group and the sub-agents'
   * card are drawn every frame.
   */
  static Node.Split<Pad.Msg> rows(
      Pad.Model m, Session s, Optional<Integer> elapsed, Optional<String> status, Kit<Pad.Msg> k) {
    var chat = m.harness().layout().chat();
    var syntax = m.colours(k.theme());
    var items = s.items();
    var parts = Steps.parts(items);
    var top = Chat.Shows.of(m.prefs().options());
    var shows =
        m.harness().byId(s.id()).isPresent()
            ? top
            : Harness.parentOf(m.harness(), s.id()).map(top::under).orElse(top.under(""));
    var root =
        m.harness()
            .layout()
            .root(shows.parent().filter(x -> !x.isEmpty()).orElse(s.id()), m.root());
    var themeKey = new Hashed(k.theme());
    var changes = new Same(lastChanges(s.changes()));
    var context =
        new RowContext(
            new PartContext(
                s.id(),
                s.phase(),
                s.busy(),
                new Same(chat.flipped()),
                new Same(chat.unclipped()),
                chat.running(),
                changes,
                shows,
                new Hashed(syntax),
                root,
                themeKey,
                new Same(chat.pictures()),
                m.harness().view() == Harness.View.EDITOR),
            new Same(chat.forms()),
            Optional.ofNullable(chat.took().get(s.id())),
            m.prefs().options().bool(GitAiSettings.TURN_STATS),
            answers(m, s).key());
    var rows = new ArrayList<Steps.Part>(parts.size());
    var newest = parts.isEmpty() ? null : parts.getLast();
    boolean running = s.phase() == Session.Phase.RUNNING;
    boolean anyFlipped = !chat.flipped().isEmpty();
    boolean folded = false;
    for (var part : parts) {
      if (anyFlipped
          && part instanceof Steps.One(var at, var item)
          && item instanceof Session.User) {
        folded = !chat.open(Chat.turn(s.id(), at), true);
      }
      boolean hidden = folded && Steps.process(part) && !(running && part == newest);
      if ((shows(part) && !hidden) || ends(part, s)) {
        rows.add(part);
      }
    }
    return k.ui()
        .split(
            rows,
            part -> partKey(s, part),
            context,
            part ->
                part instanceof Steps.Agents
                    || (running && part == newest && part instanceof Steps.Group),
            (part, c) -> row(m, s, part, part == newest, c, elapsed, status, syntax, k));
  }

  /**
   * What every row of one frame's conversation is drawn from besides its part; {@code answers} is
   * {@link Answers#key}.
   */
  private record RowContext(
      PartContext part, Same forms, Optional<Integer> took, boolean stats, Object answers) {}

  /**
   * Whether the turn {@code part} is in ends with it: the next item is a request, or it is the last
   * and idle.
   */
  private static boolean ends(Steps.Part part, Session s) {
    int last = part.last();
    var items = s.items();
    return last == items.size() - 1 ? !s.busy() : items.get(last + 1) instanceof Session.User;
  }

  /**
   * A row of the conversation: {@code part} (a request with its turn's head under it; nothing for
   * process its closed turn folds away), and under it its turn's end with how long the turn took.
   */
  private static Node<Pad.Msg> row(
      Pad.Model m,
      Session s,
      Steps.Part part,
      boolean newest,
      RowContext c,
      Optional<Integer> elapsed,
      Optional<String> status,
      SyntaxTheme syntax,
      Kit<Pad.Msg> k) {
    var chat = m.harness().layout().chat();
    var shows = c.part().shows();
    var root = c.part().root();
    boolean live = s.phase() == Session.Phase.RUNNING && newest;
    var answers = answers(m, s);
    var stack = new ArrayList<Node<Pad.Msg>>(3);
    boolean hidden =
        !live && !chat.flipped().isEmpty() && Steps.process(part) && folded(s, part.first(), chat);
    if (shows(part) && !hidden) {
      var drawn =
          part instanceof Steps.Agents || (live && part instanceof Steps.Group)
              ? drawPart(
                  part,
                  live,
                  elapsed,
                  status,
                  s,
                  chat,
                  shows,
                  syntax,
                  root,
                  answers,
                  c.part().beside(),
                  k)
              : PARTS.get(
                  new PartKey(
                      part,
                      c.part(),
                      newest,
                      GenUi.within(chat.forms(), s.id(), part.first(), part.last()),
                      answers.locks(s.id(), part.first(), part.last())),
                  y ->
                      drawPart(
                          part,
                          false,
                          elapsed,
                          status,
                          s,
                          chat,
                          shows,
                          syntax,
                          root,
                          answers,
                          c.part().beside(),
                          k));
      drawn.ifPresent(node -> stack.add(node.node()));
      if (part instanceof Steps.One(var at, Session.User _)
          && (at < s.items().size() - 1 || s.busy())) {
        stack.add(turnHead(s, at, chat, k));
      }
    }
    if (ends(part, s)) {
      var items = s.items();
      int last = part.last();
      int first = last;
      while (first > 0 && !(items.get(first) instanceof Session.User)) {
        first--;
      }
      int at = last;
      var end =
          ENDS.get(
              new EndKey(
                  s.id(),
                  first,
                  last,
                  new Same(items.get(first)),
                  new Same(items.get(last)),
                  c.part().changes(),
                  c.part().theme()),
              x -> turnEnd(s, at, k).map(n -> entering(n, k).key(s.id() + ":end:" + at)));
      var stats = last == items.size() - 1 ? turnStats(m, s, k) : Optional.<Node<Pad.Msg>>empty();
      if (end.isPresent() && stats.isPresent()) {
        stack.add(
            k.ui()
                .row(List.of(end.get(), stats.get().key("stats")))
                .wraps()
                .gap(k.theme().space(3))
                .align(Align.CENTER));
      } else {
        end.ifPresent(n -> stack.add(n.node()));
        stats.ifPresent(line -> stack.add(entering(line, k)));
      }
    }
    return stack.size() == 1
        ? stack.getFirst()
        : new Node.Box<>(Axis.COLUMN, stack, Style.empty(), List.of()).gap(GAP);
  }

  /**
   * Whether the turn that item {@code index} of {@code s} is in has been closed, its process folded
   * away ({@link Chat#turn}).
   */
  private static boolean folded(Session s, int index, Chat chat) {
    var items = s.items();
    for (int i = index; i >= 0; i--) {
      if (items.get(i) instanceof Session.User) {
        return !chat.open(Chat.turn(s.id(), i), true);
      }
    }
    return false;
  }

  /**
   * The head of the turn whose request is item {@code at} of {@code s}: muted, what {@link
   * #turnLabel} says with a chevron that folds the turn's process away and back ({@link
   * Chat#turn}), over a hairline.
   */
  private static Node<Pad.Msg> turnHead(Session s, int at, Chat chat, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var key = Chat.turn(s.id(), at);
    boolean open = chat.open(key, true);
    var items = s.items();
    boolean newest = true;
    for (int i = at + 1; i < items.size() && newest; i++) {
      newest = !(items.get(i) instanceof Session.User);
    }
    var label =
        turnLabel(
            newest && s.busy(),
            newest ? Optional.ofNullable(chat.took().get(s.id())) : Optional.empty());
    var head =
        ui.row(
                k.text(label, Type.SM).color(look.muted()).noWrap(),
                k.icon(open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 12).color(look.muted()))
            .gap(t.space(1))
            .align(Align.CENTER)
            .height(24)
            .radius(4)
            .hover(Style.empty().background(k.hover()))
            .active(Style.empty().background(k.pressed()))
            .transition(Kit.COLORS)
            .onPress(new Harness.Flip(key));
    return ui.column(ui.row(head), ui.row().height(1).background(look.hairline()))
        .gap(t.space(2))
        .padding(Insets.of(t.space(2), 0, 0, 0));
  }

  /**
   * What a turn's head says: {@code Working…} while the agent works on it, then {@code Completed in
   * 12s} when how long it took is known ({@link #clock}), else {@code Completed}. Pure.
   */
  static String turnLabel(boolean working, Optional<Integer> took) {
    return working ? "Working…" : took.map(n -> "Completed in " + clock(n)).orElse("Completed");
  }

  /**
   * The key of {@code part} in the transcript: a group's first call, else its first item's place.
   */
  private static String partKey(Session s, Steps.Part part) {
    return part instanceof Steps.Group g
        ? Chat.steps(s.id(), g.key())
        : s.id() + ":" + part.first();
  }

  /**
   * Which of session {@code s}'s UI blocks still take input, counting the requests waiting to steer
   * it or for its next turn as sent after its last item.
   */
  static Answers answers(Pad.Model m, Session s) {
    var layout = m.harness().layout();
    var steers = layout.steers(s.id());
    var queue = layout.queue(s.id());
    if (queue.isEmpty()) {
      return Answers.of(s, steers);
    }
    var waiting = new ArrayList<>(steers);
    waiting.addAll(queue);
    return Answers.of(s, waiting);
  }

  /** {@code part} as drawn, coming in, under its key; nothing for a part that shows nothing. */
  private static Optional<Node.Keyed<Pad.Msg>> drawPart(
      Steps.Part part,
      boolean live,
      Optional<Integer> elapsed,
      Optional<String> status,
      Session s,
      Chat chat,
      Chat.Shows shows,
      SyntaxTheme syntax,
      Path root,
      Answers answers,
      boolean beside,
      Kit<Pad.Msg> k) {
    var shown =
        switch (part) {
          case Steps.One(var at, var item) ->
              one(item, at, s, chat, shows, syntax, root, answers, beside, k);
          case Steps.Group g ->
              Optional.of(group(g, live, elapsed, status, s, chat, shows, syntax, root, k));
          case Steps.Agents a -> Optional.of(SubAgentsView.card(s, a.agents(), k));
        };
    return shown.map(node -> entering(node, k).key(partKey(s, part)));
  }

  /**
   * Whether {@code part} draws anything: a lone checkpoint, sub-agent or silent tool call does not.
   */
  private static boolean shows(Steps.Part part) {
    return !(part instanceof Steps.One(var _, var item))
        || switch (item) {
          case Session.Tool tool -> Steps.role(tool) != Steps.Role.SILENT;
          case Session.Checkpoint _, Session.SubAgent _ -> false;
          default -> true;
        };
  }

  /**
   * What a part of the conversation is drawn from, besides its items: the same values draw the same
   * node, so a long conversation builds, and lays out, only the parts that changed. The live group
   * and the sub-agents' card read more of the session and are drawn every time.
   */
  private record PartKey(
      Steps.Part part,
      PartContext context,
      boolean last,
      Map<String, Json> forms,
      Map<String, Answers.Lock> locks) {}

  /**
   * What every part of one frame's conversation is drawn from besides its own items, made once a
   * frame.
   */
  private record PartContext(
      String session,
      Session.Phase phase,
      boolean busy,
      Same flipped,
      Same unclipped,
      ModelMenu.Backend running,
      Same changes,
      Chat.Shows shows,
      Hashed syntax,
      Path root,
      Hashed theme,
      Same pictures,
      boolean beside) {}

  /**
   * What the line under a finished turn is drawn from: the turn's first and last items (a turn's
   * items never change once it ends; a rewind or a resend puts others in their place), the
   * session's changes and the look.
   */
  private record EndKey(
      String session,
      int first,
      int last,
      Same firstItem,
      Same lastItem,
      Same changes,
      Hashed theme) {}

  /** The lines under the turns drawn lately, as {@link #PARTS}. */
  private static final Memo<EndKey, Optional<Node.Keyed<Pad.Msg>>> ENDS =
      new Memo<>(8192, 8192, e -> 1);

  /** A value whose hash is worked out once: a look is compared on every part of every frame. */
  record Hashed(Object of, int hash) {
    Hashed(Object of) {
      this(of, of.hashCode());
    }

    @Override
    public boolean equals(Object o) {
      return o instanceof Hashed h && h.hash == hash && (h.of == of || h.of.equals(of));
    }

    @Override
    public int hashCode() {
      return hash;
    }
  }

  /**
   * A value compared by identity: a set or map that is replaced, never changed, when it changes.
   */
  record Same(Object of) {
    @Override
    public boolean equals(Object o) {
      return o instanceof Same other && other.of == of;
    }

    @Override
    public int hashCode() {
      return System.identityHashCode(of);
    }
  }

  /**
   * The changes last drawn: a session's map is copied with every event, so equal changes are told
   * by this one.
   */
  private static volatile Map<String, ?> changesDrawn = Map.of();

  /**
   * {@code changes}, or the equal map drawn before it, so equal changes are one instance from frame
   * to frame.
   */
  private static Map<String, ?> lastChanges(Map<String, ?> changes) {
    var known = changesDrawn;
    if (known.equals(changes)) {
      return known;
    }
    changesDrawn = changes;
    return changes;
  }

  /**
   * The parts drawn lately: enough for the longest conversation, so drawing it in order never
   * misses.
   */
  private static final Memo<PartKey, Optional<Node.Keyed<Pad.Msg>>> PARTS =
      new Memo<>(8192, 8192, p -> 1);

  /**
   * What the newest finished turn of {@code s} used, muted at 12 px beside its end: the context's
   * tokens, and how long the turn took when the settings ask for it ({@link
   * GitAiSettings#TURN_STATS}).
   */
  static Optional<Node<Pad.Msg>> turnStats(Pad.Model m, Session s, Kit<Pad.Msg> k) {
    if (s.busy()) {
      return Optional.empty();
    }
    var took = m.harness().layout().chat().took().get(s.id());
    boolean time = took != null && m.prefs().options().bool(GitAiSettings.TURN_STATS);
    int used = s.usage().context();
    if (!time && used == 0) {
      return Optional.empty();
    }
    var muted = ChatLook.of(k.theme()).muted();
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>(2);
    if (used > 0) {
      parts.add(
          k.text("Usage " + tokens(used) + " tok", Type.XS).color(muted).noWrap().key("used"));
    }
    if (time) {
      parts.add(k.text("Took " + clock(took), Type.XS).color(muted).noWrap().key("took"));
    }
    return Optional.of(
        k.ui()
            .row(parts)
            .gap(k.theme().space(3))
            .align(Align.CENTER)
            .padding(Insets.symmetric(0, k.theme().space(1.5f))));
  }

  /**
   * Whether the newest part of {@code s} is a group of steps the agent is working in: its line is
   * the live one.
   */
  static boolean lives(Session s) {
    var parts = Steps.parts(s.items());
    return s.phase() == Session.Phase.RUNNING
        && !parts.isEmpty()
        && parts.getLast() instanceof Steps.Group;
  }

  /**
   * An item that stands alone, as drawn; nothing for what is kept and never shown (a checkpoint,
   * the plan's tool).
   */
  private static Optional<Node<Pad.Msg>> one(
      Session.Item item,
      int at,
      Session s,
      Chat chat,
      Chat.Shows shows,
      SyntaxTheme syntax,
      Path root,
      Answers answers,
      boolean beside,
      Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    return Optional.<Node<Pad.Msg>>ofNullable(
        switch (item) {
          case Session.User(var text) -> request(text, s, at, root, beside, k);
          case Session.Steer steer -> SteerView.steer(steer, root, k);
          case Session.Reply(var _, var text) ->
              reply(
                  text,
                  GenUi.prefix(s.id(), at),
                  chat,
                  GenUi.mayHold(text)
                      ? new GenUi.Shows(
                          GenUi.before(s, at), chat.pictures(), root, answers.locks(s.id(), at, at))
                      : GenUi.Shows.NONE,
                  syntax,
                  root,
                  k);
          case Session.Thought(var _, var text) -> {
            boolean live = s.busy() && at == s.items().size() - 1;
            yield thought(
                text,
                Chat.thought(s.id(), at),
                chat.open(Chat.thought(s.id(), at), shows.thought(live)),
                live,
                k);
          }
          case Session.Tool tool when Steps.role(tool) == Steps.Role.SILENT -> null;
          case Session.Tool tool
              when tool.name().equals(Questions.TOOL)
                  && Questions.parse(tool.input()).isPresent() ->
              QuestionCard.record(tool, k).orElse(null);
          case Session.Tool tool -> toolCard(tool, s, chat, false, shows, syntax, root, k);
          case Session.Notice(var text, var error) ->
              k.text(text, Type.SM).color(error ? t.destructive() : t.mutedForeground());
          case Session.Checkpoint _ -> null;
          case Session.Plan(var todos) -> plan(todos, k);
          case Session.Summary(var text) -> {
            var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
            parts.add(
                ui.row(
                        k.icon(Icons.HISTORY, 14).color(t.mutedForeground()),
                        k.text(
                                "Conversation compacted. The agent goes on from this summary:",
                                Type.XS)
                            .fontWeight(FontWeight.MEDIUM)
                            .color(t.mutedForeground()))
                    .gap(t.space(1.5f))
                    .align(Align.CENTER)
                    .key("title"));
            parts.add(k.text(text.strip(), Type.SM).color(t.mutedForeground()).key("text"));
            if (!s.busy() && Compaction.undo(s, at).isPresent()) {
              parts.add(
                  ui.row(
                          quiet(
                              k,
                              Icons.UNDO,
                              "Go back to the full conversation",
                              new Harness.RestoreConversation(s.id(), at)))
                      .key("restore"));
            }
            yield card(ui.column(parts).gap(t.space(2)).padding(Insets.all(t.space(3))), k);
          }
          case Session.SubAgent _ -> null;
        });
  }

  /**
   * A group of steps: one muted row, the icon of its first call's kind and what the calls did ("Ran
   * 4 commands, read README.md", with how many failed in the error colour), or while the agent
   * works in the group the live line (a spinner, what it does now, the clock); a press opens it to
   * a muted row per call and per thought, and a press on a call's row to its detail. Open while a
   * call waits for an answer or failed, until the user says otherwise ({@link Chat#open}).
   */
  private static Node<Pad.Msg> group(
      Steps.Group g,
      boolean live,
      Optional<Integer> elapsed,
      Optional<String> status,
      Session s,
      Chat chat,
      Chat.Shows shows,
      SyntaxTheme syntax,
      Path root,
      Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var muted = ChatLook.of(t).muted();
    var key = Chat.steps(s.id(), g.key());
    boolean open = chat.open(key, shows.group(g.items(), Steps.openByDefault(g)));
    var line = new ArrayList<Node<Pad.Msg>>();
    if (live) {
      line.addAll(liveLine(s, elapsed, status, shows.spinner(), k));
      line.add(k.icon(open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 12).color(muted));
    } else {
      var sum = Steps.summary(g.tools());
      line.add(
          k.icon(open ? Icons.CHEVRON_DOWN : icon(g.tools().getFirst()), open ? 12 : 14)
              .color(muted));
      line.add(k.text(sum.text(), Type.SM).color(muted).maxLines(1).giveUp(1));
      if (sum.failed() > 0) {
        line.add(k.text(sum.failed() + " failed", Type.XS).color(t.destructive()).noWrap());
      }
      if (sum.denied() > 0) {
        line.add(k.text(sum.denied() + " not run", Type.XS).color(muted).noWrap());
      }
    }
    var head =
        ui.row(
            new Node.Box<>(Axis.ROW, line, Style.empty(), List.of())
                .gap(t.space(1.5f))
                .align(Align.CENTER)
                .height(24)
                .radius(4)
                .hover(Style.empty().background(k.hover()))
                .active(Style.empty().background(k.pressed()))
                .transition(Kit.COLORS)
                .onPress(new Harness.Flip(key)));
    // closed, the group's line offers what its running command's row would
    var moving = g.tools().stream().filter(x -> movable(x, s, chat, shows)).findFirst();
    if (!open) {
      return moving
          .map(x ->
              (Node<Pad.Msg>)
                  ui.row(head, toBackground(x, s, shows, k)).gap(t.space(2)).align(Align.CENTER))
          .orElse(head);
    }
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (int j = 0; j < g.items().size(); j++) {
      switch (g.items().get(j)) {
        case Session.Tool tool when Steps.role(tool) == Steps.Role.CALL ->
            rows.add(toolCard(tool, s, chat, true, shows, syntax, root, k).key(tool.call()));
        case Session.Thought(var _, var text) -> {
          var at = Chat.thought(s.id(), g.first() + j);
          rows.add(
              thought(text, at, chat.open(at, shows.thought(false)), false, k).key("thought-" + j));
        }
        default -> {}
      }
    }
    return ui.column(head.key("head"), ui.column(rows).gap(t.space(0.5f)).key("rows"))
        .gap(t.space(0.5f));
  }

  /** A card's corner radius in the chat. */
  static final float CARD_RADIUS = 12;

  /** The width of the hairline ring round a card and the composer. */
  static final float HAIRLINE = 0.5f;

  /**
   * {@code box} as the chat's one style of card: the plan, sub-agents, approvals, questions,
   * summaries. Radius {@link #CARD_RADIUS}, a {@link #HAIRLINE} ring ({@link ChatLook#hairline}),
   * no fill of its own.
   */
  static Node.Box<Pad.Msg> card(Node.Box<Pad.Msg> box, Kit<Pad.Msg> k) {
    return box.radius(CARD_RADIUS).border(HAIRLINE, ChatLook.of(k.theme()).hairline());
  }

  /** A card's head: 13 px, medium, in the secondary ink ({@link ChatLook#secondary}). */
  static Node.Text<Pad.Msg> cardHead(String text, Kit<Pad.Msg> k) {
    var t = k.theme();
    return k.text(text, Type.SM)
        .fontSize(13 * t.textScale())
        .fontWeight(FontWeight.MEDIUM)
        .color(ChatLook.of(t).secondary());
  }

  /**
   * A card's {@code head} with its tone: a small mark of {@code tone} beside it, in place of a
   * coloured border (an approval waits in the warning colour, a question in the info colour).
   */
  static Node.Box<Pad.Msg> toned(Node<Pad.Msg> head, Color tone, Kit<Pad.Msg> k) {
    var ui = k.ui();
    return ui.row(ui.row().width(6).height(6).radius(3).background(tone), head)
        .gap(k.theme().space(2))
        .align(Align.CENTER);
  }

  // ---- the working status --------------------------------------------------------------------

  /** {@code part} coming into the transcript: it fades in and rises a few pixels into place. */
  private static Node.Box<Pad.Msg> entering(Node<Pad.Msg> part, Kit<Pad.Msg> k) {
    var box = part instanceof Node.Box<Pad.Msg> b ? b : k.ui().column(part);
    return box.enter(Motion.rise());
  }

  /**
   * {@link #working(Session, Optional, Optional, String, Kit)} with nothing from the backend to
   * say.
   */
  static Node<Pad.Msg> working(
      Session s, Optional<Integer> elapsed, String spinner, Kit<Pad.Msg> k) {
    return working(s, elapsed, Optional.empty(), spinner, k);
  }

  /**
   * The line that ends the transcript while the agent works: a spinner, what it is doing now in a
   * shimmering label, and how long ago the request went out (counted in the model by {@link
   * Harness.Second}). A {@code status} the backend gave (a silent process, a request tried again)
   * is the label's text as it is. {@code spinner} is the {@link GitAiSettings#SPINNER} setting's
   * value.
   */
  static Node<Pad.Msg> working(
      Session s,
      Optional<Integer> elapsed,
      Optional<String> status,
      String spinner,
      Kit<Pad.Msg> k) {
    var line = liveLine(s, elapsed, status, spinner, k);
    return k.ui()
        .row(line.get(0), line.get(1), line.get(2))
        .gap(k.theme().space(2))
        .align(Align.CENTER);
  }

  /**
   * The live line's parts: the waiting icon {@code spinner} names in the primary colour (the muted
   * ring for {@link GitAiSettings#RING}), what the session does now in a shimmering label, the
   * clock.
   */
  private static List<Node<Pad.Msg>> liveLine(
      Session s,
      Optional<Integer> elapsed,
      Optional<String> status,
      String spinner,
      Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var label =
        k.shimmer(
                k.text(status.orElseGet(() -> doing(s) + "…"), Type.SM)
                    .color(t.mutedForeground())
                    .maxLines(1))
            .giveUp(1)
            .clip();
    Node<Pad.Msg> time =
        elapsed
            .<Node<Pad.Msg>>map(n ->
                k.text(clock(n), Type.XS)
                    .color(t.mutedForeground())
                    .fontFamily(t.fonts().mono())
                    .noWrap())
            .orElseGet(ui::row);
    var icon =
        GitAiSettings.spinner(spinner, s)
            .<Node<Pad.Msg>>map(kind -> k.spinner(kind, 14, t.primary()))
            .orElseGet(() -> k.spinner(14, t.mutedForeground()));
    return List.of(icon, label, time);
  }

  /**
   * What a working session is doing now, from its transcript: the tool it runs and on what, else
   * thinking, writing the answer, or waiting for the model (after the request, or after a tool's
   * result). Pure.
   */
  static String doing(Session s) {
    var items = s.items();
    for (int i = items.size() - 1; i >= 0; i--) {
      if (items.get(i) instanceof Session.User) {
        break;
      }
      if (items.get(i) instanceof Session.Tool tool && tool.state() == Session.ToolState.RUNNING) {
        return running(tool);
      }
    }
    for (int i = items.size() - 1; i >= 0; i--) {
      switch (items.get(i)) {
        case Session.Checkpoint _, Session.Plan _, Session.Steer _ -> {}
        case Session.Thought _ -> {
          return "Thinking";
        }
        case Session.SubAgent _ -> {
          long n = SubAgentsView.running(s);
          return n > 0 ? SubAgentsView.waiting(n) : "Waiting for the model";
        }
        case Session.Reply _ -> {
          return "Writing the answer";
        }
        default -> {
          return "Waiting for the model";
        }
      }
    }
    return "Waiting for the model";
  }

  /** What a running tool is doing, as the status line says it. */
  static String running(Session.Tool tool) {
    var input = tool.input();
    return switch (tool.name()) {
      case "read_file" -> "Reading " + tool.path();
      case "list_files" -> "Listing " + (tool.path().isEmpty() ? "the folder" : tool.path());
      case "glob_files" -> "Finding files matching " + arg(input, "pattern");
      case "grep_files" -> "Searching for " + arg(input, "pattern");
      case "write_file" -> "Writing " + tool.path();
      case "edit_file", "multi_edit", "notebook_edit" -> "Editing " + tool.path();
      case "execute", "execute_outside_sandbox" ->
          "Running " + cut(shown(input, "command").strip().lines().findFirst().orElse("a command"));
      case "web_fetch" ->
          arg(input, "url").isBlank() ? "Fetching a page" : "Fetching " + host(arg(input, "url"));
      case "web_search" -> "Searching the web for " + cut(arg(input, "query"));
      case "todo_write" -> "Planning";
      default -> "Using " + tool.name();
    };
  }

  private static String cut(String text) {
    return text.length() > 60 ? text.substring(0, 59) + "…" : text;
  }

  /** {@code seconds} as the status line's clock: {@code 9s}, {@code 1m 05s}, {@code 1h 02m}. */
  static String clock(int seconds) {
    if (seconds < 60) {
      return seconds + "s";
    }
    if (seconds < 3600) {
      return seconds / 60 + "m " + String.format(Locale.ROOT, "%02ds", seconds % 60);
    }
    return seconds / 3600 + "h " + String.format(Locale.ROOT, "%02dm", seconds / 60 % 60);
  }

  /**
   * A tool card's state mark, keyed by the state, so a change is a new mark: the old one fades out
   * as the new one grows in (a spinner easing into its check or cross). With {@code quiet}, a call
   * that ended well has no mark.
   */
  private static Node<Pad.Msg> toolState(Session.Tool tool, boolean quiet, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    Node<Pad.Msg> mark =
        switch (tool.state()) {
          case RUNNING -> k.spinner(14, t.info());
          case ASKING -> k.text("Needs your OK", Type.XS).color(t.warning());
          case DONE -> quiet ? ui.row() : k.icon(Icons.CHECK, 14).color(t.success());
          case FAILED -> k.icon(Icons.X, 14).color(t.destructive());
          case DENIED -> k.text("Not run", Type.XS).color(t.mutedForeground());
        };
    return ui.row(
            List.of(
                ui.row(mark)
                    .align(Align.CENTER)
                    .enter(Motion.swap())
                    .exit(Motion.fadeOut())
                    .key(tool.state().name())))
        .align(Align.CENTER);
  }

  /**
   * What a session read back from disk says above its transcript: the model's side is not restored
   * yet.
   */
  static final String REOPENED =
      "The agent does not remember this conversation by itself any more: your next message"
          + " gives it what was said and done so far.";

  /**
   * The conversation's header ({@link SessionHeader}), with how much context the session uses and
   * the button that adds for the agent.
   */
  private static Node<Pad.Msg> header(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var h = m.harness();
    var s = h.session();
    var use = ContextUse.of(h);
    var usage =
        k.item(
                Kit.Size.SM,
                false,
                List.of(
                    ui.stack(
                        k.icon(Icons.ring(1), 14).color(t.border()),
                        k.icon(Icons.ring(use.fraction()), 14)
                            .color(Menus.levelColor(use.level(), t))),
                    k.text(tokens(s.usage().context()), Type.XS).color(t.mutedForeground())))
            .onPress(new Harness.ShowRight());
    var add =
        k.iconMenuButton(
            Icons.PLUS,
            at -> new Menus.ShowMenu(new Menus.AddToAgent(), at),
            Kit.Size.XS,
            "Add an MCP server, skill, command, subagent or plugin");
    return SessionHeader.view(m, k, List.of(usage, add));
  }

  // ---- the right-hand panel ------------------------------------------------------------------

  /**
   * The Agent view's right-hand panel: the session in numbers, its plan and the commands it ran
   * over the session's changes, each a section whose header folds it, the changes below a divider
   * that always drags to share the height.
   */
  static Node.Box<Pad.Msg> right(Pad.Model m, Kit<Pad.Msg> k) {
    return FilePreviewView.panel(m, k, overview(m, k));
  }

  /**
   * At most this many changed files, the Changes section is as tall as its rows until the divider
   * is dragged.
   */
  static final int FITTED_CHANGES = 5;

  /** The panel's overview: the session's facts, plan, sub-agents, commands and changes. */
  private static Node.Box<Pad.Msg> overview(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var h = m.harness();
    var s = h.session();
    var chat = h.layout().chat();
    var upper = new ArrayList<Node.Keyed<Pad.Msg>>();
    upper.add(section(k, chat, Chat.Section.SESSION, "", ui.row(), facts(m, k)).key("session"));
    var root = h.layout().root(s.id(), m.root());
    var branch = h.layout().branch(s.id());
    SessionTrees.repo(root, m.projects())
        .flatMap(git ->
            TREES.get(
                new TreesKey(
                    s.id(),
                    new Same(s.items()),
                    new Same(s.changes()),
                    root,
                    git,
                    branch,
                    new Hashed(k.theme())),
                key -> trees(s, root, git, branch, k)))
        .ifPresent(w ->
            upper.add(
                section(k, chat, Chat.Section.WORKTREES, w.count(), ui.row(), w.rows())
                    .key("worktrees")));
    Crews.section(m, k)
        .ifPresent(b ->
            upper.add(
                section(k, chat, Chat.Section.BOTS, Crews.count(m), ui.row(), b).key("bots")));
    PlanReview.latest(s.items())
        .ifPresent(p ->
            upper.add(
                section(
                        k,
                        chat,
                        Chat.Section.PLAN,
                        planCount(p),
                        ui.row(),
                        planBody(p, s.busy(), k))
                    .key("plan")));
    if (!s.agents().isEmpty()) {
      var all = SubAgentsView.all(s).stream().map(SubAgentsView.Placed::agent).toList();
      upper.add(
          section(
                  k,
                  chat,
                  Chat.Section.AGENTS,
                  SubAgentsView.tally(all),
                  ui.row(),
                  SubAgentsView.panelRows(s, k))
              .key("agents"));
    }
    var background = BackgroundTasks.of(s.items(), h.library().readBack().getOrDefault(s.id(), 0));
    if (!background.isEmpty()) {
      long running =
          background.stream().filter(b -> b.state() == BackgroundTasks.State.RUNNING).count();
      upper.add(
          section(
                  k,
                  chat,
                  Chat.Section.BACKGROUND,
                  running == 0 ? String.valueOf(background.size()) : running + " running",
                  ui.row(),
                  backgroundRows(s.id(), background, k))
              .key("background"));
    }
    upper.add(
        section(
                k,
                chat,
                Chat.Section.CUSTOMIZE,
                chat.setup(Customize.root(m)).count(),
                ui.row(),
                Customize.body(m, k))
            .key("customize"));
    var commands =
        COMMANDS.get(
            new CommandsKey(s.id(), new Same(s.items()), new Hashed(k.theme())),
            key -> commands(s, k));
    commands.ifPresent(c ->
        upper.add(
            section(k, chat, Chat.Section.COMMANDS, String.valueOf(c.count()), ui.row(), c.rows())
                .key("commands")));
    var list = GitPanel.changed(m);
    Node<Pad.Msg> review =
        list.isEmpty()
            ? ui.row()
            : quiet(
                k,
                Icons.FILE_CODE,
                "Review",
                new GitPanel.ReviewAt(list.getFirst().path(), list.getFirst().staged()));
    // a short list of changes is as tall as it is, and the sections above take the rest, until the
    // divider is
    // dragged; a longer one, or one the user sized, shares the height with them at the divider
    boolean fits = list.size() <= FITTED_CHANGES && !chat.placed();
    var changes =
        section(
            k,
            chat,
            Chat.Section.CHANGES,
            list.isEmpty() ? "" : list.size() == 1 ? "1 file" : list.size() + " files",
            review,
            changeList(m, k),
            !fits);
    // each part is a bounded box that scrolls its own content and clips it, on the card's own
    // colour
    var top =
        ui.column(upper).scrollY().grow(chat.split()).height(0).background(t.background()).clip();
    if (chat.folded().contains(Chat.Section.CHANGES)) {
      return ui.column(
              top.grow(1).key("top"),
              k.separator().key("rule"),
              changes.background(t.background()).key("changes"))
          .background(t.background());
    }
    var grip =
        ui.column(ui.spacer(), ui.row().height(1).background(t.border()), ui.spacer())
            .height(Pad.SPLITTER)
            .hover(Style.empty().background(k.hover()))
            .transition(Kit.COLORS)
            .cursor(Cursor.RESIZE_ROW)
            .onDrag(Axis.COLUMN, Harness.SplitPanel::new);
    if (fits) {
      return ui.column(
              top.grow(1).key("top"),
              grip.key("grip"),
              changes.background(t.background()).key("changes"))
          .background(t.background());
    }
    return ui.column(
            top.key("top"),
            grip.key("grip"),
            changes.grow(1 - chat.split()).height(0).key("changes"))
        .background(t.background());
  }

  /**
   * A section of the panel: a header that folds it (a chevron, its title, a count) with its own
   * action, then its body.
   */
  private static Node.Box<Pad.Msg> section(
      Kit<Pad.Msg> k,
      Chat chat,
      Chat.Section which,
      String count,
      Node<Pad.Msg> action,
      Node<Pad.Msg> body) {
    return section(k, chat, which, count, action, body, false);
  }

  /**
   * A section of the panel; with {@code scrolls} its body is the part that scrolls, between a
   * header that stays and the section's own edges, which clip it.
   */
  private static Node.Box<Pad.Msg> section(
      Kit<Pad.Msg> k,
      Chat chat,
      Chat.Section which,
      String count,
      Node<Pad.Msg> action,
      Node<Pad.Msg> body,
      boolean scrolls) {
    var ui = k.ui();
    var t = k.theme();
    boolean folded = chat.folded().contains(which);
    var toggle =
        k.item(
                Kit.Size.SM,
                false,
                List.of(
                    k.icon(folded ? Icons.CHEVRON_RIGHT : Icons.CHEVRON_DOWN, 12)
                        .color(t.mutedForeground()),
                    k.text(which.title, Type.XS)
                        .fontWeight(FontWeight.SEMI_BOLD)
                        .color(t.foreground())
                        .noWrap(),
                    k.text(count, Type.XS).color(t.mutedForeground()).maxLines(1).grow(1)))
            .grow(1)
            .onPress(new Harness.Fold(which));
    var head =
        ui.row(toggle, action)
            .gap(t.space(1))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(1), t.space(2)));
    var inset = Insets.of(0, t.space(4), t.space(3), t.space(4));
    if (folded) {
      return ui.column(head).background(t.background());
    }
    return scrolls
        ? ui.column(head, ui.column(body).padding(inset).grow(1).height(0).scrollY().clip())
            .background(t.background())
            .clip()
        : ui.column(head, ui.column(body).padding(inset)).background(t.background());
  }

  /**
   * The plan section's count: steps done of all, and when the plan was made for an earlier request,
   * so.
   */
  static String planCount(PlanReview.Latest p) {
    int done = p.todos().size() - PlanReview.open(p.todos()).size();
    return done + "/" + p.todos().size() + (p.current() ? "" : "  ·  from an earlier request");
  }

  /**
   * The plan section's steps: faded when the plan was made for an earlier request, and when the
   * newest request's turn ended with steps not done, a line in the warning colour that says how
   * many were left open.
   */
  private static Node<Pad.Msg> planBody(PlanReview.Latest p, boolean busy, Kit<Pad.Msg> k) {
    var t = k.theme();
    var rows = todoRows(p.todos(), k);
    if (!p.current()) {
      return rows.opacity(0.6f);
    }
    int open = PlanReview.open(p.todos()).size();
    if (busy || open == 0) {
      return rows;
    }
    return k.ui()
        .column(
            rows.key("steps"),
            k.ui()
                .row(
                    k.icon(Icons.WARNING, 13).color(t.warning()),
                    k.text(leftOpen(open), Type.XS).color(t.warning()).grow(1))
                .gap(t.space(2))
                .align(Align.CENTER)
                .key("open"))
        .gap(t.space(2.5f));
  }

  /** What the plan section says of the steps a finished turn left not done. */
  static String leftOpen(int open) {
    return open == 1
        ? "1 step left open when the turn ended"
        : open + " steps left open when the turn ended";
  }

  /** The session as label and value, row by row. */
  private static Node<Pad.Msg> facts(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var h = m.harness();
    var s = h.session();
    var chat = h.layout().chat();
    var use = ContextUse.of(h);
    int turns = 0;
    int tools = 0;
    for (var item : s.items()) {
      switch (item) {
        case Session.User _ -> turns++;
        case Session.Tool _ -> tools++;
        default -> {}
      }
    }
    var changed = s.changes().values().stream().toList();
    var time =
        h.layout()
            .elapsed(s.id())
            .map(n -> "Working · " + clock(n))
            .or(() ->
                Optional.ofNullable(chat.took().get(s.id())).map(n -> "Last turn took " + clock(n)))
            .orElse("—");
    var facts = new LinkedHashMap<String, String>();
    facts.put("Model", shownModel(h) + "  ·  " + h.effort().label() + " effort");
    facts.put("Runs on", chat.backend().isEmpty() ? "—" : chat.backend());
    facts.put("Mode", modeName(s.mode()));
    facts.put(
        "Turns",
        turns
            + (turns == 1 ? " request" : " requests")
            + "  ·  "
            + tools
            + (tools == 1 ? " tool call" : " tool calls"));
    facts.put("Time", time);
    facts.put("Output", tokens(s.usage().output()) + " tokens written");
    facts.put(
        "Files",
        changed.isEmpty() ? "None changed" : changed.size() + " changed  ·  " + totals(changed));
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    float used = (float) use.fraction();
    rows.add(
        ui.column(
                ui.row(
                    k.text("Context", Type.XS).color(t.mutedForeground()).grow(1),
                    k.text(
                            Menus.usedLine(use)
                                + (use.known() && use.counted()
                                    ? "  ·  " + use.percent() + "%"
                                    : ""),
                            Type.XS)
                        .color(t.foreground())
                        .noWrap()),
                ui.row(
                        ui.row().width(0).grow(used).background(Menus.levelColor(use.level(), t)),
                        ui.row().width(0).grow(1 - used))
                    .height(4)
                    .radius(2)
                    .background(t.muted())
                    .clip())
            .gap(t.space(1.5f))
            .key("context"));
    rows.add(idRow(k, "Session", s.id(), "Copy the session's id").key("session-id"));
    if (s.backend().known() && !s.backend().id().equals(s.id())) {
      rows.add(
          idRow(
                  k,
                  "Backend",
                  s.backend().id(),
                  "Copy " + s.backend().name() + "'s id for this conversation")
              .key("backend-id"));
    }
    for (var e : facts.entrySet()) {
      rows.add(
          ui.row(
                  k.text(e.getKey(), Type.XS).color(t.mutedForeground()).width(t.space(16)),
                  k.text(e.getValue(), Type.XS).color(t.foreground()).grow(1))
              .align(Align.START)
              .key(e.getKey()));
    }
    return ui.column(rows).gap(t.space(2.5f));
  }

  /**
   * An id in the Overview's facts: its label, the id in the code font, and a button that copies it.
   */
  private static Node.Box<Pad.Msg> idRow(Kit<Pad.Msg> k, String label, String id, String copy) {
    var ui = k.ui();
    var t = k.theme();
    return ui.row(
            k.text(label, Type.XS).color(t.mutedForeground()).width(t.space(16)),
            k.text(id, Type.XS)
                .color(t.foreground())
                .fontFamily(t.fonts().mono())
                .maxLines(1)
                .grow(1),
            k.iconButton(Icons.COPY, new Menus.Copy(id), Kit.Size.XS, copy))
        .align(Align.CENTER);
  }

  /** A plan's steps, each with its mark. */
  private static Node.Box<Pad.Msg> todoRows(List<Todo> todos, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    int i = 0;
    for (var todo : todos) {
      Node<Pad.Msg> mark =
          switch (todo.state()) {
            case DONE -> k.icon(Icons.CHECK, 13).color(t.success());
            case ACTIVE ->
                ui.stack(
                    k.icon(Icons.CIRCLE, 13).color(t.info()),
                    k.icon(Icons.DOT, 13).color(t.info()));
            case PENDING -> k.icon(Icons.CIRCLE, 13).color(t.border());
          };
      rows.add(
          ui.row(
                  mark,
                  k.text(todo.text(), Type.XS)
                      .color(todo.state() == Todo.State.DONE ? t.mutedForeground() : t.foreground())
                      .grow(1))
              .gap(t.space(2))
              .align(Align.START)
              .key(i++));
    }
    return ui.column(rows).gap(t.space(1.5f));
  }

  /** The Worktrees section's rows and what its header counts. */
  private record Trees(String count, Node<Pad.Msg> rows) {}

  /**
   * What the Worktrees section is drawn from: the session's items and changes, its folder, git's
   * checkouts.
   */
  private record TreesKey(
      String session,
      Same items,
      Same changes,
      Path root,
      Projects.Git git,
      Optional<Harness.Branch> branch,
      Hashed theme) {}

  /** The Worktrees sections drawn lately: the same session and checkouts draw the same rows. */
  private static final Memo<TreesKey, Optional<Trees>> TREES = new Memo<>(64, 64, c -> 1);

  /**
   * The checkouts {@code s} works in ({@link SessionTrees}), its own first: each its branch, where
   * it is beside the session's own, and the files the session changed there; a press opens it as
   * the folder.
   */
  private static Optional<Trees> trees(
      Session s, Path root, Projects.Git git, Optional<Harness.Branch> branch, Kit<Pad.Msg> k) {
    var trees = SessionTrees.of(s, root, git);
    if (trees.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var home = trees.getFirst().worktree().path();
    var rows =
        ui.column(
                ui.each(
                    trees,
                    w -> w.worktree().path().toString(),
                    w -> {
                      var started =
                          w.home()
                              ? branch
                                  .filter(Harness.Branch::moved)
                                  .map(b -> "  ·  started on " + b.started())
                                  .orElse("")
                              : "";
                      var where =
                          SessionTrees.shown(w.worktree().path(), home)
                              + (w.home() ? "  ·  this session's folder" : "")
                              + started;
                      var detached = w.worktree().branch().isEmpty();
                      return k.item(
                              Kit.Size.DEFAULT,
                              false,
                              List.of(
                                  k.icon(Icons.GIT_BRANCH, 13)
                                      .color(w.home() ? t.foreground() : t.mutedForeground()),
                                  ui.column(
                                          k.text(
                                                  w.worktree().label()
                                                      + (detached ? " (detached)" : ""),
                                                  Type.XS)
                                              .fontFamily(t.fonts().mono())
                                              .fontWeight(FontWeight.MEDIUM)
                                              .color(t.foreground())
                                              .maxLines(1)
                                              .keepEnd(),
                                          k.text(where, Type.XS)
                                              .color(t.mutedForeground())
                                              .maxLines(1)
                                              .keepEnd())
                                      .width(0)
                                      .grow(1),
                                  k.text(
                                          w.files() == 0
                                              ? ""
                                              : w.files() == 1 ? "1 file" : w.files() + " files",
                                          Type.XS)
                                      .color(t.mutedForeground())
                                      .noWrap()))
                          .height(t.space(10))
                          .onPress(new Projects.Open(w.worktree().path()))
                          .tooltip("Open " + w.worktree().path());
                    }))
            .gap(t.space(0.25f));
    var count =
        trees.size() == 1 ? trees.getFirst().worktree().label() : trees.size() + " worktrees";
    return Optional.of(new Trees(count, rows));
  }

  /** The Commands section's rows and how many commands they show. */
  private record Commands(int count, Node<Pad.Msg> rows) {}

  /**
   * What the Commands section is drawn from: a session's items, replaced, never changed, when they
   * change.
   */
  private record CommandsKey(String session, Same items, Hashed theme) {}

  /**
   * The Commands sections drawn lately: the same items draw the same rows, so a resize lays them
   * out again only.
   */
  private static final Memo<CommandsKey, Optional<Commands>> COMMANDS = new Memo<>(64, 64, c -> 1);

  /** The commands {@code s} ran, as the Commands section shows them; none when it ran none. */
  private static Optional<Commands> commands(Session s, Kit<Pad.Msg> k) {
    var commands =
        s.items().stream()
            .filter(i -> i instanceof Session.Tool tool && tool.name().equals("execute"))
            .map(i -> (Session.Tool) i)
            .toList();
    return commands.isEmpty()
        ? Optional.empty()
        : Optional.of(new Commands(commands.size(), commandRows(s.id(), commands, k)));
  }

  /**
   * The commands the session ran, newest first, each with how it ended; a press opens one in its
   * dialog.
   */
  private static Node<Pad.Msg> commandRows(
      String session, List<Session.Tool> commands, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    return ui.column(
            ui.each(
                commands.reversed(),
                Session.Tool::call,
                c ->
                    k.item(
                            Kit.Size.SM,
                            false,
                            List.of(
                                toolState(c, false, k),
                                k.text(
                                        shown(c.input(), "command")
                                            .strip()
                                            .lines()
                                            .findFirst()
                                            .orElse(""),
                                        Type.XS)
                                    .fontFamily(t.fonts().mono())
                                    .color(t.foreground())
                                    .maxLines(1)
                                    .width(0)
                                    .grow(1)))
                        .onPress(new Harness.OpenCommand(session, c.call()))
                        .tooltip("Show the command and its output")))
        .gap(t.space(0.25f));
  }

  /**
   * The commands the session left running, newest first: a dot in the colour of how each is doing,
   * its name and its command; a press opens the call that started it in the command dialog, and a
   * running one has Stop.
   */
  private static Node<Pad.Msg> backgroundRows(
      String session, List<BackgroundTasks.Task> tasks, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    return ui.column(
            ui.each(
                tasks,
                BackgroundTasks.Task::name,
                b -> {
                  var colour =
                      switch (b.state()) {
                        case RUNNING -> t.success();
                        case ENDED, STOPPED -> t.mutedForeground();
                        case FAILED -> t.destructive();
                      };
                  return k.item(
                          Kit.Size.DEFAULT,
                          false,
                          List.of(
                              ui.row().width(7).height(7).radius(3.5f).background(colour),
                              ui.column(
                                      k.text(b.name(), Type.XS)
                                          .fontWeight(FontWeight.MEDIUM)
                                          .color(t.foreground())
                                          .maxLines(1),
                                      k.text(b.command(), Type.XS)
                                          .fontFamily(t.fonts().mono())
                                          .color(t.mutedForeground())
                                          .maxLines(1))
                                  .width(0)
                                  .grow(1),
                              b.state() == BackgroundTasks.State.RUNNING
                                  ? quiet(
                                          k,
                                          Icons.SQUARE,
                                          "Stop",
                                          new Harness.StopBackground(session, b.name()))
                                      .tooltip("Stop " + b.name())
                                      .key("stop")
                                  : k.text(b.state().label, Type.XS)
                                      .color(t.mutedForeground())
                                      .noWrap()))
                      .height(t.space(10))
                      .onPress(new Harness.OpenCommand(session, b.call()))
                      .tooltip("Show how it started; its state is what the transcript last said");
                }))
        .gap(t.space(0.25f));
  }

  /**
   * What git says is changed in the folder the session works in, as the Git page lists it: a row a
   * file, a press opening the review at it on its side.
   */
  private static Node<Pad.Msg> changeList(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    if (m.projects().changes().repo().isEmpty()) {
      return k.text("Not a git repository", Type.XS).color(t.mutedForeground());
    }
    var list = GitPanel.changed(m);
    if (list.isEmpty()) {
      int made = m.harness().session().changes().size();
      return k.text(
              made == 0
                  ? "No changes: the working tree matches HEAD"
                  : "No uncommitted changes. The session's "
                      + (made == 1 ? "file was" : made + " files were")
                      + " committed or put back; the chips under its replies still open what it"
                      + " changed.",
              Type.XS)
          .color(t.mutedForeground());
    }
    return ui.column(
            ui.each(list, c -> c.path() + (c.staged() ? ":staged" : ""), c -> gitRow(k, c)))
        .gap(t.space(0.25f));
  }

  /**
   * A changed file of git's: its icon, its path, the letter of its change in its tint; a press
   * reviews it.
   */
  private static Node<Pad.Msg> gitRow(Kit<Pad.Msg> k, GitPanel.Changed c) {
    var t = k.theme();
    var name =
        c.path().contains("/") ? c.path().substring(c.path().lastIndexOf('/') + 1) : c.path();
    var tint = Changes.color(c.tint(), t);
    return k.item(
            Kit.Size.DEFAULT,
            false,
            List.of(
                PadView.fileGlyph(k, name, PadView.GLYPH),
                k.text(c.path(), Type.SM).color(tint).maxLines(1).keepEnd().grow(1),
                k.text(c.letter(), Type.XS).fontFamily(t.fonts().mono()).color(tint)))
        .onPress(new GitPanel.ReviewAt(c.path(), c.staged()))
        .tooltip(c.staged() ? "Staged: review" : "Review");
  }

  /**
   * The Editor view's right-hand panel: the open sessions as tabs, which the Agent view keeps in
   * the title bar, with a new session and the history beside them, and a choice between the shown
   * session's conversation and its overview (its facts, plan, sub-agents, commands and changes, as
   * the Agent view's panel shows them).
   */
  static Node.Box<Pad.Msg> beside(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    boolean overview = m.harness().layout().chat().overview();
    var sessions = PadView.sessionTabs(m, k, 24, true).width(0).grow(1).scrollX().clip();
    var views =
        k.segmented(
            k.segment("Chat", !overview, new Harness.ShowBeside(false)),
            k.segment("Overview", overview, new Harness.ShowBeside(true)));
    var tabs =
        ui.row(
                sessions.key("sessions"),
                k.iconButton(Icons.PLUS, new Harness.NewSession(), Kit.Size.SM).key("new"),
                k.iconMenuButton(
                        Icons.HISTORY,
                        at -> new Menus.ShowMenu(new Menus.History(), at),
                        Kit.Size.SM,
                        "History")
                    .key("history"),
                ui.row().width(t.space(1)).key("gap"),
                views.key("views"))
            .gap(t.space(1))
            .align(Align.CENTER)
            .height(t.space(11))
            .padding(Insets.symmetric(0, t.space(2)));
    Node.Box<Pad.Msg> body = overview ? overview(m, k) : (Node.Box<Pad.Msg>) main(m, k);
    return ui.column(
            tabs.key("tabs"),
            k.separator().key("rule"),
            body.grow(1).key(overview ? "overview" : "beside"))
        .grow(1);
  }

  private static Node<Pad.Msg> setup(Harness.State h, Kit<Pad.Msg> k) {
    return k.card(
        k.cardHeader("Connect a model", "The agent needs a model. The editor works without one."),
        k.cardSection(choices(h, k, false)));
  }

  /**
   * The ways to connect a model: an Anthropic API key (its field focused when {@code focus}), or
   * signing in through Anthropic, Codex, Claude Code or OpenCode.
   */
  static Node<Pad.Msg> choices(Harness.State h, Kit<Pad.Msg> k, boolean focus) {
    var ui = k.ui();
    var t = k.theme();
    var or =
        ui.row(
                ui.column(k.separator()).grow(1),
                k.text("or", Type.XS).color(t.mutedForeground()),
                ui.column(k.separator()).grow(1))
            .gap(t.space(3))
            .align(Align.CENTER);
    var key =
        k.input(h.keyDraft(), "sk-ant-…", Harness.KeyDraft::new, focus, Kit.Size.DEFAULT)
            .grow(1)
            .onKey("enter", new Harness.SaveKey());
    return ui.column(
            k.text(
                    "Paste an Anthropic API key. It is saved in ~/.lotuspad/agent.properties,"
                        + " readable by you only.",
                    Type.XS)
                .color(t.mutedForeground()),
            ui.row(
                    key,
                    k.button("Save", new Harness.SaveKey(), Kit.Variant.PRIMARY, Kit.Size.DEFAULT))
                .gap(t.space(2))
                .align(Align.CENTER),
            or,
            way(
                k,
                "Sign in with Anthropic",
                new Harness.SignIn(),
                "Uses your Anthropic Console account (API usage), through the ant command line."),
            way(
                k,
                "Use Codex with ChatGPT",
                new Harness.SignInCodex(),
                "Runs OpenAI's Codex command line on this folder; Codex signs in with your"
                    + " ChatGPT plan."),
            way(
                k,
                "Use Claude Code",
                new Connect.UseClaudeCode(),
                "Runs Anthropic's Claude Code command line, signed in as it is in your terminal."),
            way(
                k,
                "Use OpenCode",
                new Harness.SignInOpenCode(),
                "Runs OpenCode's own server; you sign in to your OpenCode account in the"
                    + " browser."))
        .gap(t.space(3));
  }

  private static Node<Pad.Msg> way(Kit<Pad.Msg> k, String label, Pad.Msg msg, String about) {
    var t = k.theme();
    return k.ui()
        .row(
            k.button(label, msg, Kit.Variant.SECONDARY),
            k.text(about, Type.XS).color(t.mutedForeground()).grow(1))
        .gap(t.space(3))
        .align(Align.CENTER);
  }

  /**
   * A request in its bubble on the right: at most two thirds of the column, or 85 % of the chat
   * beside the editor ({@code beside}), on the bubble's tint ({@link ChatLook#bubble}). The
   * pictures it mentions show in it above its text, which no longer names them; a press opens one.
   * Under it, quiet icon buttons: copy it, and, when the agent is not working, go back to before
   * it.
   */
  private static Node<Pad.Msg> request(
      String text, Session s, int index, Path root, boolean beside, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    float share = beside ? 0.85f : 2f / 3f;
    var bubble =
        ui.row(
            ui.row().grow(1 - share),
            ui.row(
                    ui.spacer(),
                    said(text, GenUi.before(s, index), root, k)
                        .padding(Insets.symmetric(10, 16))
                        .radius(20)
                        .background(ChatLook.of(t).bubble()))
                .width(0)
                .grow(share));
    var actions = new ArrayList<Node.Keyed<Pad.Msg>>(3);
    actions.add(ui.spacer().key("space"));
    actions.add(k.iconButton(Icons.COPY, new Menus.Copy(text), Kit.Size.XS, "Copy").key("copy"));
    if (!s.busy()) {
      actions.add(
          k.iconButton(Icons.UNDO, new Harness.AskRewind(s.id(), index), Kit.Size.XS, REVERT)
              .key("revert"));
    }
    return ui.column(bubble, ui.row(actions).gap(t.space(0.5f)).align(Align.CENTER))
        .gap(t.space(1));
  }

  /** What the button under a request that goes back to before it says. */
  static final String REVERT = "Revert to before this request";

  /**
   * What the user said, as a request's or a steer's bubble holds it: the pictures it mentions above
   * its text, which no longer names them, a press opening one; a file it mentions stays where it
   * was written, drawn as a link that opens it.
   */
  static Node.Box<Pad.Msg> said(String text, Path root, Kit<Pad.Msg> k) {
    return said(text, Map.of(), root, k);
  }

  /**
   * What the user said, with the surfaces before it ({@code before}): an answer to a surface
   * ({@link GenUi#answered}) is shown as what was asked and what was given, not as its message.
   */
  static Node.Box<Pad.Msg> said(
      String text, Map<String, Surface> before, Path root, Kit<Pad.Msg> k) {
    var answer = GenUi.answered(text, before);
    if (answer.isPresent()) {
      return answered(answer.get(), k);
    }
    var ui = k.ui();
    var t = k.theme();
    var inside = new ArrayList<Node.Keyed<Pad.Msg>>();
    var pictures = new ArrayList<Node.Keyed<Pad.Msg>>();
    var said = text;
    for (var mention : Mentions.of(text).reversed()) {
      var file = mentioned(root, mention.path()).filter(f -> held(f) != Held.NONE);
      var image = file.flatMap(HarnessView::picture);
      var written = said.substring(mention.start(), mention.end());
      if (file.isPresent() && image.isEmpty() && written.indexOf('`') < 0) {
        said =
            said.substring(0, mention.start())
                + "`"
                + written
                + "`"
                + said.substring(mention.end());
      }
      if (image.isPresent()) {
        said = withoutImage(said, mention);
        var shown = image.get();
        float scale =
            Math.min(1, Math.min(SHOWN_WIDE / shown.width(), SHOWN_HIGH / shown.height()));
        pictures.addFirst(
            ui.row(ui.picture(shown).size(shown.width() * scale, shown.height() * scale))
                .radius(t.radiusMd())
                .clip()
                .onPress(new Harness.OpenFile(file.get().toString()))
                .cursor(Cursor.HAND)
                .key("picture-" + mention.start()));
      }
    }
    if (!pictures.isEmpty()) {
      inside.add(ui.row(pictures).wraps().gap(t.space(2)).key("pictures"));
    }
    if (!said.isBlank()) {
      inside.add(ui.column(prose(said.strip(), k)).key("text"));
    }
    return ui.column(inside).gap(t.space(2));
  }

  /** An answer to a surface: a check and "Answered", then each question over its answer. */
  private static Node.Box<Pad.Msg> answered(List<GenUi.Given> given, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    rows.add(
        ui.row(
                k.icon(Icons.CHECK, 12).color(t.mutedForeground()),
                k.text("Answered", Type.XS).color(t.mutedForeground()).noWrap())
            .gap(t.space(1))
            .align(Align.CENTER)
            .key("head"));
    for (int i = 0; i < given.size(); i++) {
      var g = given.get(i);
      var lines = new ArrayList<Node.Keyed<Pad.Msg>>();
      lines.add(k.text(g.asked(), Type.XS).color(t.mutedForeground()).key("asked"));
      for (int j = 0; j < g.values().size(); j++) {
        var value = k.text(g.values().get(j), Type.SM).color(t.foreground());
        lines.add(
            (g.values().size() == 1
                    ? ui.row(value)
                    : ui.row(k.text("•", Type.SM).color(t.mutedForeground()), value)
                        .gap(t.space(1.5f)))
                .key(j));
      }
      rows.add(ui.column(lines).gap(t.space(0.5f)).key(i));
    }
    return ui.column(rows).gap(t.space(2));
  }

  /** A quiet text button: an icon and a label in the muted colour, the accent under the pointer. */
  static Node.Box<Pad.Msg> quiet(Kit<Pad.Msg> k, Icon icon, String label, Pad.Msg msg) {
    var t = k.theme();
    return k.item(
            Kit.Size.XS,
            false,
            List.of(
                k.icon(icon, 12).color(t.mutedForeground()),
                k.text(label, Type.XS).color(t.mutedForeground()).noWrap()))
        .onPress(msg);
  }

  /**
   * Under the last item of a finished turn, a row of quiet buttons: copy what the agent answered,
   * and each file the turn changed as a chip that opens its diff, with the turn's totals and
   * Review. Empty when the turn neither answered nor changed anything.
   */
  static Optional<Node<Pad.Msg>> turnEnd(Session s, int last, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var items = s.items();
    int first = last;
    while (first > 0 && !(items.get(first) instanceof Session.User)) {
      first--;
    }
    var answer = new StringBuilder();
    for (int i = first; i <= last; i++) {
      if (items.get(i) instanceof Session.Reply(var _, var text)) {
        answer.append(answer.isEmpty() ? "" : "\n\n").append(text.strip());
      }
    }
    var paths = AgentFiles.made(s, first, last);
    var others = AgentFiles.others(s, first, last);
    if (answer.isEmpty() && paths.isEmpty() && others.isEmpty()) {
      return Optional.empty();
    }
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    if (!answer.isEmpty()) {
      parts.add(
          k.iconButton(Icons.COPY, new Menus.Copy(answer.toString()), Kit.Size.XS, "Copy")
              .key("copy"));
    }
    if (!paths.isEmpty() || !others.isEmpty()) {
      int added = 0;
      int removed = 0;
      for (var p : paths) {
        var n = Diffs.counts(s.changes().get(p));
        added += n[0];
        removed += n[1];
      }
      int files = paths.size() + others.size();
      var count =
          k.text(files == 1 ? "1 file changed" : files + " files changed", Type.XS)
              .color(t.mutedForeground())
              .noWrap();
      var totals =
          paths.isEmpty()
              ? ui.row(count)
              : ui.row(
                  count,
                  k.text("+" + added, Type.XS).color(t.success()).noWrap(),
                  k.text("−" + removed, Type.XS).color(t.destructive()).noWrap());
      parts.add(
          totals
              .gap(t.space(1))
              .align(Align.CENTER)
              .padding(Insets.symmetric(0, t.space(1.5f)))
              .key("totals"));
      int shown = 0;
      for (var p : paths) {
        if (shown++ < CHIPS) {
          parts.add(fileChip(k, p, new Harness.OpenDiff(p)).key("file-" + p));
        }
      }
      for (var p : others) {
        if (shown++ < CHIPS) {
          parts.add(fileChip(k, p, new Harness.OpenFile(p)).key("made-" + p));
        }
      }
      if (!paths.isEmpty()) {
        parts.add(
            quiet(
                    k,
                    Icons.FILE_CODE,
                    shown > CHIPS ? "Review " + (shown - CHIPS) + " more" : "Review",
                    new Review.Show())
                .key("review"));
      }
    }
    return Optional.of(ui.row(parts).wraps().gap(t.space(1)).align(Align.CENTER));
  }

  /** The most file chips a turn's end shows; Review has the rest. */
  static final int CHIPS = 8;

  /** A file of a turn as a chip that opens it. */
  private static Node.Box<Pad.Msg> fileChip(Kit<Pad.Msg> k, String path, Pad.Msg opens) {
    var t = k.theme();
    var name = path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
    return k.item(
            Kit.Size.SM,
            false,
            List.of(
                PadView.fileGlyph(k, name, 14),
                k.text(name, Type.SM).color(t.foreground()).noWrap()))
        .border(1, t.border())
        .onPress(opens)
        .tooltip(path);
  }

  /** The tools that change a file. */
  private static final Set<String> EDITS =
      Set.of("write_file", "edit_file", "multi_edit", "notebook_edit");

  /**
   * The model's thinking as a muted row: its icon, "Thinking" while it is the newest thing a
   * working agent did ({@code live}), else "Thought", and a chevron; a press opens it to its text,
   * muted, under the row, and closes it again.
   */
  private static Node.Box<Pad.Msg> thought(
      String text, String key, boolean open, boolean live, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var muted = ChatLook.of(t).muted();
    var head =
        ui.row(
                k.icon(Icons.SPARKLES, 14).color(muted),
                k.text(live ? "Thinking" : "Thought", Type.SM).color(muted).noWrap(),
                k.icon(open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 12).color(muted))
            .gap(t.space(1.5f))
            .align(Align.CENTER)
            .height(24)
            .radius(4)
            .hover(Style.empty().background(k.hover()))
            .active(Style.empty().background(k.pressed()))
            .transition(Kit.COLORS)
            .onPress(new Harness.Flip(key));
    if (!open) {
      return ui.column(ui.row(head).key("head"));
    }
    return ui.column(
            ui.row(head).key("head"),
            ui.column(k.text(text.strip(), Type.SM).color(muted).lineHeight(LEADING))
                .padding(Insets.of(0, 0, 0, 14 + t.space(1.5f)))
                .key("text"))
        .gap(t.space(1));
  }

  /** The agent's plan: each step with a mark for done, in progress or to do. */
  static Node<Pad.Msg> plan(List<Todo> todos, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    long done = todos.stream().filter(x -> x.state() == Todo.State.DONE).count();
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    int i = 0;
    for (var todo : todos) {
      Node<Pad.Msg> mark =
          switch (todo.state()) {
            case DONE -> k.icon(Icons.CHECK, 14).color(t.success());
            case ACTIVE ->
                ui.stack(
                    k.icon(Icons.CIRCLE, 14).color(t.info()),
                    k.icon(Icons.DOT, 14).color(t.info()));
            case PENDING -> k.icon(Icons.CIRCLE, 14).color(t.border());
          };
      var text =
          k.text(todo.text(), Type.SM)
              .color(todo.state() == Todo.State.DONE ? t.mutedForeground() : t.foreground())
              .grow(1);
      rows.add(
          ui.row(
                  mark,
                  todo.state() == Todo.State.ACTIVE ? text.fontWeight(FontWeight.MEDIUM) : text)
              .gap(t.space(2))
              .align(Align.CENTER)
              .key(i++));
    }
    var secondary = ChatLook.of(t).secondary();
    return card(
        ui.column(
                ui.row(
                        k.icon(Icons.LIST, 14).color(secondary),
                        cardHead("Plan", k).grow(1),
                        k.text(done + " of " + todos.size() + " done", Type.XS)
                            .color(t.mutedForeground()))
                    .gap(t.space(1.5f))
                    .align(Align.CENTER),
                ui.column(rows).gap(t.space(1.5f)))
            .gap(t.space(2.5f))
            .padding(Insets.all(t.space(3.5f))),
        k);
  }

  /**
   * The agent's answer, its Markdown drawn ({@link MarkdownView}); links open in the browser or the
   * editor, the paths it names in {@code root} or the home folder short and linked ({@link
   * PathLinks}), code blocks are coloured as the editor colours their language, and a {@code
   * mermaid} block is drawn as its diagram ({@link Mermaid}) once its fence is closed, as code
   * while it is still being written.
   */
  private static Node<Pad.Msg> reply(
      String text,
      String prefix,
      Chat chat,
      GenUi.Shows shows,
      SyntaxTheme syntax,
      Path root,
      Kit<Pad.Msg> k) {
    var forms = GenUi.mayHold(text) ? GenUi.of(chat.forms(), prefix) : Map.<String, Json>of();
    return REPLIES.get(
        new Drawn(text, k.theme(), syntax, prefix, forms, shows, root),
        d -> {
          var blocks = Markdown.cached(d.text());
          int writing = Markdown.endsInFence(d.text()) ? blocks.size() - 1 : -1;
          var look =
              new MarkdownView.Look(
                      Type.SM,
                      (f, i) ->
                          GenUi.is(f)
                              ? GenUi.block(
                                  f,
                                  d.prefix() + i,
                                  Optional.ofNullable(d.forms().get(d.prefix() + i)),
                                  d.shows(),
                                  k,
                                  () -> codeBlock(f, d.syntax(), k))
                              : f.language().equalsIgnoreCase("mermaid") && i != writing
                                  ? mermaid(f.text(), k)
                                  : codeBlock(f, d.syntax(), k),
                      Harness.OpenChatLink::new,
                      PROSE)
                  .held((address, word) -> new Harness.OpenChatLink(address, word, true));
          return MarkdownView.blocks(
              blocks,
              look,
              k,
              (i, block) ->
                  BLOCKS.get(
                      new DrawnBlock(
                          block,
                          i,
                          i == writing,
                          d.theme(),
                          d.syntax(),
                          d.prefix(),
                          d.forms(),
                          d.shows(),
                          d.root()),
                      x ->
                          MarkdownView.block(PathLinks.linked(block, d.root(), HOME), i, look, k)));
        });
  }

  /** The answer's prose on the chat's 24 px line. */
  private static final Style PROSE = Style.empty().lineHeight(LEADING);

  /**
   * A block of a reply as it is drawn: the block at its place, whether it is a fence still being
   * written, in the reply's looks.
   */
  private record DrawnBlock(
      Markdown.Block block,
      int index,
      boolean writing,
      Theme theme,
      SyntaxTheme syntax,
      String prefix,
      Map<String, Json> forms,
      GenUi.Shows shows,
      Path root) {}

  /**
   * Blocks drawn lately: a reply being written draws again only the block that grows, not the ones
   * written.
   */
  private static final Memo<DrawnBlock, Node<Pad.Msg>> BLOCKS = new Memo<>(4096, 4096, b -> 1);

  /**
   * A reply as it is drawn: its text in a theme and a syntax theme, the key its UI blocks start
   * with, what the user entered on them, and what they continue and show ({@link GenUi.Shows}).
   */
  private record Drawn(
      String text,
      Theme theme,
      SyntaxTheme syntax,
      String prefix,
      Map<String, Json> forms,
      GenUi.Shows shows,
      Path root) {}

  /** The home folder, which a path in a reply is shown short under ({@link PathLinks}). */
  private static final Path HOME = Path.of(System.getProperty("user.home"));

  /** Replies drawn lately: a long conversation builds only the reply that changes each frame. */
  private static final Memo<Drawn, Node<Pad.Msg>> REPLIES =
      new Memo<>(8192, 32_000_000, d -> d.text().length());

  /** The code font's size in the conversation, and its line height. */
  private static final float CODE = 13, CODE_LINE = 1.5f;

  private static final float TOOL_CODE_SCALE = 0.9f;

  /**
   * A fenced {@code mermaid} block: its drawing, or its text as a {@link #codeBlock} in the theme's
   * own syntax colours when it cannot be drawn.
   */
  static Node<Pad.Msg> mermaid(String source, Kit<Pad.Msg> k) {
    return Mermaid.view(source, k, f -> codeBlock(f, SyntaxTheme.of(k.theme()), k));
  }

  /**
   * A fenced code block: its language and a copy button over the code, which is a read-only editor
   * coloured by the editor's highlighter in the syntax theme, as tall as its lines, so it selects,
   * copies and scrolls sideways as code does in the editor.
   */
  static Node<Pad.Msg> codeBlock(Markdown.Fence f, SyntaxTheme syntax, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var language = Languages.ofFence(f.language());
    int lines = Math.max(1, f.text().split("\n", -1).length);
    var editor =
        ui.editor(f.text(), x -> new Harness.Done())
            .label(f.language().isBlank() ? "Code" : f.language() + " code")
            .readOnly(true)
            .lineNumbers(false)
            .highlight(Languages.highlighter(language, syntax))
            .style(
                Style.empty()
                    .fontFamily(t.fonts().mono())
                    .fontSize(CODE)
                    .lineHeight(CODE_LINE)
                    .color(t.foreground())
                    .height(lines * CODE * CODE_LINE + 2));
    var label =
        f.language().isEmpty()
            ? ""
            : language.lexer().equals("none") ? f.language() : language.name();
    var head =
        ui.row(
                k.text(label, Type.XS).color(t.mutedForeground()).maxLines(1).grow(1),
                quiet(k, Icons.COPY, "Copy", new Menus.Copy(f.text())))
            .align(Align.CENTER)
            .padding(Insets.of(t.space(1), t.space(1), 0, t.space(3)));
    return ui.column(
            head, ui.column(editor).padding(Insets.of(0, t.space(3), t.space(2.5f), t.space(3))))
        .radius(t.radiusMd())
        .border(1, t.border())
        .background(t.muted().withAlpha(0.45))
        .clip();
  }

  /**
   * A user's words: plain text, a span between backticks drawn as code, or as a link to its file
   * when it is a file's mention (which a bubble shows where it was written), a line break kept.
   * Text with no backtick, or an odd number of them, is one text.
   */
  private static Node<Pad.Msg> words(String text, Kit<Pad.Msg> k) {
    var parts = text.split("`", -1);
    if (parts.length < 3 || parts.length % 2 == 0) {
      return k.body(text).color(k.theme().foreground());
    }
    var spans = new ArrayList<Markdown.Span>();
    for (int i = 0; i < parts.length; i++) {
      var lines = parts[i].split("\n", -1);
      for (int j = 0; j < lines.length; j++) {
        if (j > 0) {
          spans.add(new Markdown.Break());
        }
        if (lines[j].isEmpty()) {
          continue;
        }
        var mention = i % 2 == 1 ? Mentions.of(lines[j]) : List.<Mentions.Mention>of();
        spans.add(
            mention.size() == 1
                    && mention.getFirst().end() - mention.getFirst().start() == lines[j].length()
                ? new Markdown.Text(
                    lines[j], false, false, false, Optional.of(mention.getFirst().path()))
                : new Markdown.Text(lines[j], false, false, i % 2 == 1, Optional.empty()));
      }
    }
    var look =
        new MarkdownView.Look(
            Type.SM,
            (f, i) -> codeBlock(f, SyntaxTheme.of(k.theme()), k),
            Harness.OpenChatLink::new);
    return MarkdownView.flow(spans, Type.SM, null, look, k);
  }

  private static final Pattern ITEM = Pattern.compile("^(\\s*)([-*\u2022]|\\d+[.)])\\s+(.*)$");

  /**
   * Text as paragraphs and lists: lines that start with {@code - }, {@code * } or {@code 1. } are
   * list items, drawn with a bullet (or their number) and a hanging indent, nested by their leading
   * spaces.
   */
  static Node<Pad.Msg> prose(String text, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var blocks = new ArrayList<Node<Pad.Msg>>();
    var para = new StringBuilder();
    Runnable flush =
        () -> {
          if (!para.toString().isBlank()) {
            blocks.add(words(para.toString().strip(), k));
          }
          para.setLength(0);
        };
    for (var line : text.split("\n", -1)) {
      var m = ITEM.matcher(line);
      if (m.matches()) {
        flush.run();
        var marker = m.group(2).matches("[-*\u2022]") ? "\u2022" : m.group(2);
        int depth = m.group(1).replace("\t", "    ").length() / 2;
        blocks.add(
            ui.row(
                    ui.row(k.body(marker).color(t.mutedForeground())).width(t.space(5)),
                    ui.row(words(m.group(3), k)).grow(1))
                .padding(Insets.of(0, 0, 0, t.space(4) * depth)));
      } else if (line.isBlank()) {
        flush.run();
      } else {
        para.append(line).append('\n');
      }
    }
    flush.run();
    if (blocks.size() == 1) {
      return blocks.getFirst();
    }
    var keyed = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (int i = 0; i < blocks.size(); i++) {
      keyed.add(blocks.get(i).key(i));
    }
    return ui.column(keyed).gap(t.space(1.5f));
  }

  /**
   * A string argument of a tool's JSON input, read as the tool reads it ({@link Diffs#input}:
   * top-level object only, the last duplicate wins, escaped keys unescaped), or {@code ""} when the
   * input is not a JSON object or lacks it.
   */
  static String arg(String json, String name) {
    return Diffs.input(json).flatMap(o -> o.text(name)).orElse("");
  }

  /**
   * What a card shows for argument {@code name}: its value, or the whole raw input when that is not
   * a JSON object.
   */
  static String shown(String json, String name) {
    return Diffs.input(json).isPresent() ? arg(json, name) : json;
  }

  /**
   * How a tool call reads in the conversation: a sentence in the tense of its state ({@link
   * Steps.Tense}), "Ran a command" once it ended, "Running a command" while it runs, "Run a
   * command" while it waits for the user's yes.
   */
  static String summary(Session.Tool tool) {
    var input = tool.input();
    var t = Steps.Tense.of(tool.state());
    return switch (tool.name()) {
      case "read_file" -> t.verb("Read", "Reading", "Read") + " " + tool.path();
      case "list_files" ->
          t.verb("Listed", "Listing", "List")
              + " "
              + (tool.path().isEmpty() ? "the folder" : tool.path());
      case "glob_files" ->
          t.verb("Found", "Finding", "Find") + " files matching " + arg(input, "pattern");
      case "grep_files" ->
          t.verb("Searched", "Searching", "Search") + " for " + arg(input, "pattern");
      case "write_file" -> t.verb("Wrote", "Writing", "Write") + " " + tool.path();
      case "edit_file", "multi_edit", "notebook_edit" ->
          t.verb("Edited", "Editing", "Edit") + " " + tool.path();
      case "execute" -> t.verb("Ran", "Running", "Run") + " a command";
      case "execute_outside_sandbox" ->
          t.verb("Ran", "Running", "Run") + " a command outside the sandbox";
      case "web_fetch" ->
          t.verb("Fetched", "Fetching", "Fetch")
              + " "
              + (arg(input, "url").isBlank() ? "a page" : host(arg(input, "url")));
      case "web_search" ->
          t.verb("Searched", "Searching", "Search") + " the web for " + cut(arg(input, "query"));
      default -> t.verb("Used", "Using", "Use") + " " + tool.name();
    };
  }

  /**
   * How a call reads as a row of an open group: a command by its first line, any other call as
   * {@link #summary}.
   */
  static String stepLabel(Session.Tool tool) {
    return COMMAND_TOOLS.contains(tool.name())
        ? Steps.Tense.of(tool.state()).verb("Ran", "Running", "Run")
            + " "
            + shown(tool.input(), "command").strip().lines().findFirst().orElse("a command")
        : summary(tool);
  }

  /** What {@link #stepLabel} says after its verb: a command's first line, a path, a pattern. */
  static String stepWhat(Session.Tool tool) {
    var label = stepLabel(tool);
    int space = label.indexOf(' ');
    return space < 0 ? "" : label.substring(space + 1);
  }

  /**
   * What a call did, as its row in an open group says it after its tool's name: what the agent said
   * a command does when it said so, else {@link #stepWhat}; nothing for a tool of its own, whose
   * name says it. Pure.
   */
  static String did(Session.Tool tool) {
    if (COMMAND_TOOLS.contains(tool.name())) {
      var description = arg(tool.input(), "description").strip();
      return description.isEmpty() ? stepWhat(tool) : description;
    }
    return Steps.title(tool).equals(tool.name()) ? "" : stepWhat(tool);
  }

  /**
   * Whether what {@link #stepLabel} says after its verb is code: a command, or the path a file call
   * worked on.
   */
  static boolean code(Session.Tool tool) {
    return switch (tool.name()) {
      case "execute", "execute_outside_sandbox" -> true;
      case "read_file", "write_file", "edit_file", "multi_edit", "notebook_edit", "list_files" ->
          !tool.path().isEmpty();
      default -> false;
    };
  }

  /** The host of an address, or the address itself (cut) when it has none. */
  static String host(String url) {
    var text = url.strip();
    try {
      var host = new URI(text).getHost();
      if (host != null && !host.isEmpty()) {
        return host;
      }
    } catch (URISyntaxException e) {
      // not an address: show what the agent wrote
    }
    return text.length() > 60 ? text.substring(0, 60) + "…" : text;
  }

  private static Icon icon(Session.Tool tool) {
    return switch (tool.name()) {
      case "read_file" -> Icons.FILE_TEXT;
      case "list_files" -> Icons.FOLDER_OPEN;
      case "glob_files", "grep_files" -> Icons.SEARCH;
      case "write_file", "edit_file", "multi_edit", "notebook_edit" -> Icons.FILE_CODE;
      case "execute", "execute_outside_sandbox" -> Icons.TERMINAL;
      case "web_fetch" -> Icons.ARROW_RIGHT;
      case "web_search" -> Icons.SEARCH;
      default -> Icons.SETTINGS;
    };
  }

  /** The most files a command's card offers to open. */
  private static final int MADE_SHOWN = 6;

  /** The most lines of a tool's output a card shows before Show more. */
  static final int CLIP = 12;

  /** The most lines a card shows even after Show more: the rest is in the file or the terminal. */
  static final int MOST = 2000;

  /**
   * A tool call as a card: a header that says what it did and opens or closes the card (open while
   * the tool runs, waits for an answer or failed; closed once done, until the user opens it: {@link
   * Chat#open}), and under it what it worked on and what it gave back, in the code font, long
   * output clipped to {@link #CLIP} lines with Show more, each with a copy button at its corner,
   * and quiet buttons to open the file or its diff. Within a group, the call is a row of the
   * group's frame, its detail under it when open.
   */
  private static Node<Pad.Msg> toolCard(
      Session.Tool tool,
      Session s,
      Chat chat,
      boolean grouped,
      Chat.Shows shows,
      SyntaxTheme syntax,
      Path root,
      Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var key = Chat.card(s.id(), tool.call());
    boolean open =
        chat.open(
            key,
            shows.tool(tool, grouped ? Steps.rowOpenByDefault(tool) : Chat.openByDefault(tool)));
    var head =
        toolHead(
            tool,
            open,
            key,
            grouped,
            movable(tool, s, chat, shows)
                ? Optional.of(toBackground(tool, s, shows, k))
                : Optional.empty(),
            k);
    if (!open) {
      return grouped ? head : card(ui.column(head), k).clip();
    }
    var body = new ArrayList<Node.Keyed<Pad.Msg>>();
    body.add(head.key("head"));
    if (grouped) {
      body.addAll(toolParts(tool, s, chat, key, syntax, root, k));
      return ui.column(body).padding(Insets.of(0, 0, t.space(1), 0));
    }
    body.add(k.separator().key("rule"));
    body.addAll(toolParts(tool, s, chat, key, syntax, root, k));
    return card(ui.column(body), k).clip();
  }

  /**
   * Whether {@code tool} is a command session {@code s}'s agent is running that the user may move
   * to the background: Lotuspad's own agent and Claude Code can; Codex runs its commands itself.
   */
  static boolean movable(Session.Tool tool, Session s, Chat chat) {
    return movable(tool, s, chat, Chat.Shows.DEFAULT);
  }

  /**
   * Whether running command {@code tool} of {@code s} offers the background: in a session's own
   * conversation when its backend moves commands (not Codex); in a sub-agent's ({@code
   * shows.parent()}) only on Claude Code, which moves the sub-agent itself, not a command inside
   * it.
   */
  static boolean movable(Session.Tool tool, Session s, Chat chat, Chat.Shows shows) {
    var provider = chat.running().provider();
    return tool.name().equals("execute")
        && tool.state() == Session.ToolState.RUNNING
        && s.phase() == Session.Phase.RUNNING
        && (shows.parent().isEmpty()
            ? provider != AgentSettings.Provider.CODEX
            : !shows.parent().get().isEmpty() && provider == AgentSettings.Provider.CLAUDE_CODE);
  }

  /** The quiet button that moves a running command to the background, shown on its row. */
  static final String TO_BACKGROUND = "Run in background";

  /** In a sub-agent's conversation, the button that moves the whole sub-agent to the background. */
  static final String AGENT_TO_BACKGROUND = "Run subagent in background";

  /** The button that moves {@code tool}, or the sub-agent it runs in, to the background. */
  private static Node.Box<Pad.Msg> toBackground(
      Session.Tool tool, Session s, Chat.Shows shows, Kit<Pad.Msg> k) {
    return shows
        .parent()
        .map(parent ->
            quiet(
                k,
                Icons.ARROW_DOWN,
                AGENT_TO_BACKGROUND,
                new Harness.BackgroundAgent(parent, s.id())))
        .orElseGet(() ->
            quiet(k, Icons.ARROW_DOWN, TO_BACKGROUND, new Harness.Background(s.id(), tool.call())));
  }

  /**
   * A call's header row, which opens or closes its detail. As a row of a group ({@code row}) it is
   * one line: the verb in the quiet colour and what it worked on (a command by what it ran) in the
   * text colour, cut to fit, with a chevron after it while closed and at the row's end while open;
   * a call that ended well has no mark. A {@code movable} command has Run in background before its
   * mark.
   */
  private static Node.Box<Pad.Msg> toolHead(
      Session.Tool tool,
      boolean open,
      String key,
      boolean row,
      Optional<Node.Box<Pad.Msg>> movable,
      Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var chevron =
        k.icon(open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 12).color(t.mutedForeground());
    var glyph = k.icon(icon(tool), 14);
    if (row) {
      var ink = tool.state() == Session.ToolState.FAILED ? t.destructive() : ChatLook.of(t).muted();
      var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
      parts.add(k.icon(icon(tool), 14).color(ink).key("glyph"));
      parts.add(k.text(Steps.title(tool), Type.SM).color(ink).noWrap().key("name"));
      var what = did(tool);
      if (!what.isEmpty()) {
        parts.add(k.text("·", Type.SM).color(ink).noWrap().key("dot"));
        var said = k.text(what, Type.SM);
        if (code(tool) && what.equals(stepWhat(tool))) {
          said = said.fontFamily(t.fonts().mono()).fontSize(t.size(Type.SM) * TOOL_CODE_SCALE);
        }
        parts.add(said.color(ink).maxLines(1).giveUp(1).key("what"));
      }
      if (open) {
        parts.add(chevron.key("open"));
      }
      parts.add(ui.spacer().key("spacer"));
      movable.ifPresent(b -> parts.add(b.key("background")));
      parts.add(badge(tool, k).key("badge"));
      parts.add(toolState(tool, true, k).key("state"));
      return ui.row(parts)
          .gap(t.space(1.5f))
          .align(Align.CENTER)
          .height(32)
          .padding(Insets.of(0, t.space(1), 0, 0))
          .radius(4)
          .hover(Style.empty().background(k.hover()))
          .active(Style.empty().background(k.pressed()))
          .transition(Kit.COLORS)
          .onPress(new Harness.Flip(key));
    }
    var cells =
        new ArrayList<Node.Keyed<Pad.Msg>>(
            List.of(
                chevron.key("chevron"),
                glyph.key("glyph"),
                k.text(summary(tool), Type.SM)
                    .color(t.foreground())
                    .maxLines(1)
                    .grow(1)
                    .key("what")));
    movable.ifPresent(b -> cells.add(b.key("background")));
    cells.add(badge(tool, k).key("badge"));
    cells.add(toolState(tool, false, k).key("state"));
    return ui.row(cells)
        .gap(t.space(2))
        .align(Align.CENTER)
        .height(t.space(9))
        .padding(Insets.symmetric(0, t.space(3)))
        .hover(Style.empty().background(k.hover()))
        .active(Style.empty().background(k.pressed()))
        .transition(Kit.COLORS)
        .onPress(new Harness.Flip(key));
  }

  /**
   * What a call's detail shows: what it worked on (a command framed, after a {@code $}) and what it
   * gave back, each with a button to copy it, and quiet buttons to show more and to open what it
   * touched. A read shows the picture it read, or the file's lines numbered and coloured in the
   * syntax theme; an edit's diff is coloured the same way.
   */
  private static List<Node.Keyed<Pad.Msg>> toolParts(
      Session.Tool tool,
      Session s,
      Chat chat,
      String key,
      SyntaxTheme syntax,
      Path root,
      Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    var actions = new ArrayList<Node.Keyed<Pad.Msg>>();
    var shownOutput =
        OUTPUTS.get(
            tool.output(),
            o -> {
              var text = o.strip();
              return new Output(text, (int) text.lines().count());
            });
    var output = shownOutput.text();
    boolean whole = chat.unclipped().contains(key);
    boolean asking = tool.state() == Session.ToolState.ASKING;
    int shownLines = shownOutput.lines();
    switch (tool.name()) {
      case "execute", "execute_outside_sandbox" -> {
        var command = shown(tool.input(), "command");
        parts.add(
            ui.column(command(command, syntax, k))
                .padding(Insets.symmetric(t.space(1), t.space(3)))
                .key("run"));
        if (!output.isEmpty() && !asking) {
          parts.add(copyable(clip(output, whole, true), output, false, k).key("output"));
        }
      }
      case "edit_file", "multi_edit", "write_file", "notebook_edit" -> {
        var lines =
            switch (tool.name()) {
              case "notebook_edit" -> notebookLines(tool.input());
              case "edit_file" ->
                  Diffs.lines(arg(tool.input(), "old_string"), arg(tool.input(), "new_string"));
              case "multi_edit" ->
                  editPairs(tool.input()).stream()
                      .flatMap(e -> Diffs.lines(e[0], e[1]).stream())
                      .toList();
              default -> Diffs.lines("", arg(tool.input(), "content"));
            };
        if (Diffs.input(tool.input()).isPresent() && !lines.isEmpty()) {
          var code = DiffCode.of(tool.path(), syntax);
          parts.add(
              ui.column(keyed(code.rows(lines, whole ? MOST : CLIP, k)))
                  .background(code.page(k))
                  .key("diff"));
          if (lines.size() > CLIP) {
            actions.add(
                quiet(
                        k,
                        whole ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT,
                        whole ? "Show less" : "Show all " + lines.size() + " lines",
                        new Harness.Unclip(key))
                    .key("more"));
          }
        }
      }
      case "read_file" -> {
        var image =
            tool.state() == Session.ToolState.DONE
                ? kept(tool).or(() -> mentioned(root, tool.path()).flatMap(HarnessView::picture))
                : Optional.<Image>empty();
        var excerpt = EXCERPTS.get(output, Excerpt::parse);
        if (image.isPresent()) {
          var there = mentioned(root, tool.path()).filter(f -> held(f) != Held.NONE).isPresent();
          parts.add(
              thumbnail(
                  image.get(),
                  new Harness.OpenFile(
                      there ? tool.path() : Attachments.shown(tool.call()).toString()),
                  k));
          shownLines = 0;
        } else if (excerpt.isPresent()) {
          var read = excerpt.get();
          var lines = read.lines();
          var code = DiffCode.of(tool.path(), syntax);
          var rows = code.rows(lines.subList(0, Math.min(lines.size(), whole ? MOST : CLIP)), k);
          parts.add(
              ui.row(
                      ui.column(keyed(rows))
                          .padding(Insets.symmetric(t.space(1.5f), 0))
                          .width(0)
                          .grow(1),
                      ui.row(k.iconButton(Icons.COPY, new Menus.Copy(read.text()), Kit.Size.XS))
                          .padding(t.space(1)))
                  .align(Align.START)
                  .background(code.page(k))
                  .key("excerpt"));
          if (!read.rest().isEmpty() && !read.rest().startsWith("<system-reminder>")) {
            parts.add(mono(read.rest(), k).key("rest"));
          }
          shownLines = lines.size();
        } else if (!output.isEmpty()) {
          parts.add(copyable(clip(output, whole, false), output, false, k).key("output"));
        }
      }
      case "web_search" -> {
        var query = shown(tool.input(), "query");
        parts.add(
            ui.column(copyable(query, query, true, k))
                .padding(Insets.symmetric(t.space(1), t.space(3)))
                .key("search"));
        if (!output.isEmpty()) {
          parts.add(copyable(clip(output, whole, false), output, false, k).key("output"));
        }
      }
      case "web_fetch" -> {
        var url = shown(tool.input(), "url");
        parts.add(
            ui.column(copyable(url, url, true, k))
                .padding(Insets.symmetric(t.space(1), t.space(3)))
                .key("fetch"));
        if (!output.isEmpty()) {
          parts.add(copyable(clip(output, whole, false), output, false, k).key("output"));
        }
      }
      default -> {
        var image = tool.state() == Session.ToolState.DONE ? kept(tool) : Optional.<Image>empty();
        if (image.isPresent()) {
          parts.add(
              thumbnail(
                  image.get(), new Harness.OpenFile(Attachments.shown(tool.call()).toString()), k));
        }
        if (!output.isEmpty()) {
          parts.add(copyable(clip(output, whole, false), output, false, k).key("output"));
        }
      }
    }
    if (!output.isEmpty() && !asking && !EDITS.contains(tool.name())) {
      int n = shownLines;
      if (n > CLIP) {
        actions.add(
            quiet(
                    k,
                    whole ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT,
                    whole ? "Show less" : "Show all " + n + " lines",
                    new Harness.Unclip(key))
                .key("more"));
      }
    }
    if (!tool.path().isEmpty() && !tool.name().equals("list_files")) {
      var changed = AgentFiles.changed(s, tool.path());
      actions.add(
          changed.isPresent()
              ? quiet(k, Icons.FILE_CODE, "Open diff", new Harness.OpenDiff(changed.get()))
                  .key("open")
              : quiet(k, Icons.FILE, "Open file", new Harness.OpenFile(tool.path())).key("open"));
    }
    if (tool.name().equals("execute") && !asking) {
      for (var made : AgentFiles.named(tool).stream().limit(MADE_SHOWN).toList()) {
        var name = made.contains("/") ? made.substring(made.lastIndexOf('/') + 1) : made;
        actions.add(
            s.changes().containsKey(made)
                ? quiet(k, Icons.FILE_CODE, "Diff of " + name, new Harness.OpenDiff(made))
                    .key("made-" + made)
                : quiet(k, Icons.FILE, "Open " + name, new Harness.OpenFile(made))
                    .key("made-" + made));
      }
    }
    if (!actions.isEmpty()) {
      parts.add(
          ui.row(actions)
              .gap(t.space(0.5f))
              .align(Align.CENTER)
              .padding(Insets.symmetric(t.space(1), t.space(1.5f)))
              .key("actions"));
    }
    return parts;
  }

  /**
   * {@code text} as a card shows it: its first {@link #CLIP} lines (its last, for a command's
   * output, where the outcome is) with a line that says how many more there are, or with {@code
   * whole} at most {@link #MOST}.
   */
  static String clip(String text, boolean whole, boolean tail) {
    return CLIPS.get(new Clip(text, whole, tail), c -> clipNow(c.text(), c.whole(), c.tail()));
  }

  private record Clip(String text, boolean whole, boolean tail) {}

  /** A tool's output as its card shows it: stripped, and its number of lines. */
  private record Output(String text, int lines) {}

  /**
   * Tools' outputs as cards show them and their clipped text, worked out once: a card drew them
   * from a fresh copy of an output of 20,000 lines on every frame.
   */
  private static final Memo<String, Output> OUTPUTS = new Memo<>(8192, 32_000_000, String::length);

  private static final Memo<Clip, String> CLIPS =
      new Memo<>(8192, 32_000_000, c -> c.text().length());

  /** Reads' outputs as the file's numbered lines, parsed once. */
  private static final Memo<String, Optional<Excerpt>> EXCERPTS =
      new Memo<>(4096, 32_000_000, String::length);

  /**
   * The widest and highest a picture the agent read is shown in its card, scaled down to fit both.
   */
  private static final float READ_WIDE = 480;

  private static final float READ_HIGH = 320;

  private static String clipNow(String text, boolean whole, boolean tail) {
    var lines = text.lines().toList();
    int keep = whole ? MOST : CLIP;
    if (lines.size() <= keep) {
      return text;
    }
    int hidden = lines.size() - keep;
    var more = "… " + hidden + (hidden == 1 ? " more line" : " more lines");
    return tail
        ? more + "\n" + String.join("\n", lines.subList(lines.size() - keep, lines.size()))
        : String.join("\n", lines.subList(0, keep)) + "\n" + more;
  }

  private static List<Node.Keyed<Pad.Msg>> keyed(List<Node.Box<Pad.Msg>> rows) {
    var out = new ArrayList<Node.Keyed<Pad.Msg>>(rows.size());
    for (int i = 0; i < rows.size(); i++) {
      out.add(rows.get(i).key(i));
    }
    return out;
  }

  /** {@code +a −r} from this call's patch or text edit, when it changed lines. */
  private static Node<Pad.Msg> badge(Session.Tool tool, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    if (!EDITS.contains(tool.name())) {
      return ui.row();
    }
    var patch = Diffs.patchCount(tool.input());
    int[] n =
        patch.isPresent()
            ? new int[] {patch.get().added(), patch.get().removed()}
            : switch (tool.name()) {
              case "edit_file" ->
                  Diffs.counts(
                      Diffs.lines(
                          arg(tool.input(), "old_string"), arg(tool.input(), "new_string")));
              case "multi_edit" ->
                  editPairs(tool.input()).stream()
                      .map(e -> Diffs.counts(Diffs.lines(e[0], e[1])))
                      .reduce((a, b) -> new int[] {a[0] + b[0], a[1] + b[1]})
                      .orElse(new int[] {0, 0});
              case "write_file" -> Diffs.counts(Diffs.lines("", arg(tool.input(), "content")));
              case "notebook_edit" -> Diffs.counts(notebookLines(tool.input()));
              default -> null;
            };
    if (n == null || n[0] == 0 && n[1] == 0) {
      return ui.row();
    }
    return ui.row(
            k.text("+" + n[0], Type.XS).color(t.success()),
            k.text("−" + n[1], Type.XS).color(t.destructive()))
        .gap(t.space(1));
  }

  /**
   * {@code shown} in the code font with a button at its top right that copies {@code copied};
   * {@code framed} puts it in a rounded box of its own, as a command is, else it sits on the card
   * as output does.
   */
  private static Node.Box<Pad.Msg> copyable(
      String shown, String copied, boolean framed, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var box =
        ui.row(
                k.text(shown, framed ? Type.SM : Type.XS)
                    .fontFamily(t.fonts().mono())
                    .color(framed ? t.foreground() : t.mutedForeground())
                    .width(0)
                    .grow(1),
                k.iconButton(Icons.COPY, new Menus.Copy(copied), Kit.Size.XS))
            .gap(t.space(2))
            .align(Align.START)
            .padding(Insets.of(t.space(2), t.space(2), t.space(2), t.space(3)));
    return framed ? box.radius(t.radiusMd()).border(1, t.border()) : box;
  }

  /** The most rows a command shows before it scrolls. */
  private static final int COMMAND_ROWS = 24;

  /**
   * A command the agent ran, framed after a {@code $}: a read-only editor coloured as shell in the
   * syntax theme, its long lines wrapped, so it selects and copies as code does; a button copies it
   * whole.
   */
  private static Node.Box<Pad.Msg> command(String command, SyntaxTheme syntax, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    float fontSize = t.size(Type.SM) * TOOL_CODE_SCALE;
    var editor =
        ui.editor(command, x -> new Harness.Done())
            .label("Command")
            .readOnly(true)
            .lineNumbers(false)
            .wrap(true)
            .highlight(Languages.highlighter(Languages.ofFence("sh"), syntax))
            .style(
                Style.empty()
                    .fontFamily(t.fonts().mono())
                    .fontSize(fontSize)
                    .lineHeight(CODE_LINE)
                    .color(t.foreground())
                    .maxHeight(COMMAND_ROWS * fontSize * CODE_LINE)
                    .grow(1));
    return ui.row(
            k.text("$", Type.SM)
                .fontFamily(t.fonts().mono())
                .fontSize(fontSize)
                .lineHeight(CODE_LINE)
                .color(t.mutedForeground()),
            editor,
            k.iconButton(Icons.COPY, new Menus.Copy(command), Kit.Size.XS))
        .gap(t.space(2))
        .align(Align.START)
        .padding(Insets.of(t.space(2), t.space(2), t.space(2), t.space(3)))
        .radius(t.radiusMd())
        .border(1, t.border());
  }

  private static Node<Pad.Msg> mono(String text, Kit<Pad.Msg> k) {
    var t = k.theme();
    return k.ui()
        .column(k.text(text, Type.XS).fontFamily(t.fonts().mono()).color(t.mutedForeground()))
        .padding(Insets.of(t.space(2), t.space(3), t.space(2.5f), t.space(3)))
        .background(t.muted().withAlpha(0.6));
  }

  /**
   * A {@code notebook_edit} call's change as diff lines: the cell's source before against the new
   * one, all of it removed for a delete and added for an insert. The source before is what the
   * agent read from the notebook when the call came ({@link CellEdit#OLD_SOURCE}); without it a
   * replace shows only the new source.
   */
  static List<Diff.Line> notebookLines(String input) {
    var before = arg(input, CellEdit.OLD_SOURCE);
    var after = arg(input, "new_source");
    return CellEdit.named(arg(input, "edit_mode"))
        .map(mode ->
            switch (mode) {
              case REPLACE -> Diffs.lines(before, after);
              case INSERT -> Diffs.lines("", after);
              case DELETE -> Diffs.lines(before, "");
            })
        .orElse(List.of());
  }

  /**
   * The edit a {@code notebook_edit} call makes and its cell, as the agent named it from the
   * notebook ({@link CellEdit#CELL}); else the mode with the cell's id or index.
   */
  static String notebookCell(String input) {
    var shown = arg(input, CellEdit.CELL);
    if (!shown.isBlank()) {
      return shown;
    }
    var id = arg(input, "cell_id");
    var cell = id.isBlank() ? Diffs.number(input, "index") : id;
    return switch (CellEdit.named(arg(input, "edit_mode")).orElse(CellEdit.REPLACE)) {
      case REPLACE -> "Replace cell " + cell;
      case INSERT -> cell.isBlank() ? "Insert a cell first" : "Insert a cell after " + cell;
      case DELETE -> "Delete cell " + cell;
    };
  }

  /**
   * The {old_string, new_string} pairs of a multi_edit call's {@code edits} array, in order; empty
   * when the input is not JSON.
   */
  static List<String[]> editPairs(String json) {
    return Diffs.editPairs(json);
  }

  /**
   * The tools whose approval card previews their input; one whose input is not JSON shows that text
   * as it is.
   */
  private static final Set<String> PREVIEWED =
      Set.of(
          "edit_file",
          "multi_edit",
          "write_file",
          "notebook_edit",
          "execute",
          "execute_outside_sandbox",
          "web_fetch",
          "web_search");

  /** The tools that run a command line: in the sandbox, or outside it with the user's yes. */
  static final Set<String> COMMAND_TOOLS = Set.of("execute", "execute_outside_sandbox");

  /** The card that asks the user to allow what the agent waits on, with a preview of each call. */
  private static Node<Pad.Msg> approval(Session s, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var previews = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var tool : s.asking()) {
      var unread = Diffs.input(tool.input()).isEmpty() && PREVIEWED.contains(tool.name());
      var preview =
          unread
              ? mono(tool.input(), k)
              : switch (tool.name()) {
                case "edit_file" ->
                    diffRows(
                        Diffs.lines(
                            arg(tool.input(), "old_string"), arg(tool.input(), "new_string")),
                        k,
                        14);
                case "multi_edit" -> {
                  var blocks = new ArrayList<Node.Keyed<Pad.Msg>>();
                  var pairs = editPairs(tool.input());
                  for (int i = 0; i < pairs.size(); i++) {
                    blocks.add(
                        diffRows(Diffs.lines(pairs.get(i)[0], pairs.get(i)[1]), k, 14).key(i));
                  }
                  yield ui.column(blocks).gap(t.space(2));
                }
                case "write_file" -> diffRows(Diffs.lines("", arg(tool.input(), "content")), k, 14);
                case "execute" -> mono("$ " + arg(tool.input(), "command"), k);
                case "execute_outside_sandbox" ->
                    mono(
                        "$ "
                            + arg(tool.input(), "command")
                            + "\n\nOutside the sandbox, with your full rights: "
                            + arg(tool.input(), "reason"),
                        k);
                case "web_fetch" -> mono(arg(tool.input(), "url"), k);
                case "web_search" -> mono(arg(tool.input(), "query"), k);
                case "notebook_edit" -> {
                  var lines = notebookLines(tool.input());
                  var cell = mono(notebookCell(tool.input()), k).key("cell");
                  yield lines.isEmpty()
                      ? cell
                      : ui.column(cell, diffRows(lines, k, 14).key("diff")).gap(t.space(1));
                }
                default -> ui.row();
              };
      previews.add(
          ui.column(
                  ui.row(
                          k.icon(icon(tool), 15),
                          k.text(summary(tool), Type.SM)
                              .fontWeight(FontWeight.MEDIUM)
                              .color(t.foreground())
                              .maxLines(1)
                              .grow(1))
                      .gap(t.space(2))
                      .align(Align.CENTER),
                  preview)
              .gap(t.space(2))
              .key(tool.call()));
    }
    var rules =
        s.asking().stream()
            .map(x -> Permissions.ruleFor(Permissions.Call.of(x.name(), x.input())))
            .flatMap(Optional::stream)
            .toList();
    var always =
        rules.isEmpty()
            ? ui.row()
            : k.button("Always allow", new Harness.AnswerAlways(), Kit.Variant.GHOST);
    var buttons =
        ui.row(
                k.button("Allow", new Harness.Answer(true)),
                always,
                k.button("Deny", new Harness.Answer(false), Kit.Variant.GHOST),
                ui.spacer(),
                k.text(
                        rules.isEmpty()
                            ? "“Edits” mode allows file edits without asking"
                            : "Always: " + String.join(", ", rules),
                        Type.XS)
                    .color(t.mutedForeground())
                    .maxLines(1))
            .gap(t.space(2))
            .align(Align.CENTER);
    return card(
            ui.column(
                    toned(cardHead(SubAgentsView.asker(s, s.asking()), k), t.warning(), k),
                    ui.column(previews).gap(t.space(3)),
                    buttons)
                .gap(t.space(3))
                .padding(Insets.all(t.space(4))),
            k)
        .onKey("mod-enter", new Harness.Answer(true));
  }

  // ---- the composer
  // ------------------------------------------------------------------------------

  /** The composer's text size and line height. */
  private static final float TEXT = 14, LINE = 1.5f;

  /**
   * What a request waiting to steer says above the composer: it goes in once the agent runs a
   * command.
   */
  static final String STEER_LABEL = "At the next step";

  /** How many rows the composer grows to, its long lines wrapped, before it scrolls. */
  private static final int MAX_LINES = 10;

  /** The side of an attachment's chip, and of a pasted picture's preview in it. */
  private static final float CHIP = 40;

  /** The widest and highest a picture a request mentions is shown, scaled down to fit both. */
  private static final float SHOWN_WIDE = 320;

  private static final float SHOWN_HIGH = 200;

  /**
   * What a mentioned path holds: nothing to show, a file, or a file whose header says it is a
   * picture.
   */
  private enum Held {
    NONE,
    FILE,
    PICTURE
  }

  /**
   * What the paths mentioned lately hold, looked at once: the conversation and the composer are
   * drawn every frame, and a file a request names does not change under it.
   */
  private static final Memo<Path, Held> HELD = new Memo<>(8192, 8192, f -> 1);

  /**
   * The pictures shown lately, read once: bounded in their bytes, so a long conversation of them
   * does not read again.
   */
  private static final Memo<Path, Optional<Image>> PICTURES =
      new Memo<>(256, 128_000_000, HarnessView::bytes);

  private static int bytes(Path file) {
    try {
      return (int) Math.min(Integer.MAX_VALUE, Files.size(file));
    } catch (IOException e) {
      return 0;
    }
  }

  /**
   * How much of a file its header is read from: enough for any of the formats {@link
   * lotus.api.Image} knows.
   */
  private static final int HEAD = 64 << 10;

  /** What {@code file} holds, through {@link #HELD}. */
  private static Held held(Path file) {
    return HELD.get(
        file,
        f -> {
          if (!Files.isRegularFile(f)) {
            return Held.NONE;
          }
          try {
            byte[] head;
            try (var in = Files.newInputStream(f)) {
              head = in.readNBytes(HEAD);
            }
            return Image.of(head).isPresent() && Files.size(f) <= Disk.MAX_PICTURE_BYTES
                ? Held.PICTURE
                : Held.FILE;
          } catch (IOException e) {
            return Held.FILE;
          }
        });
  }

  /**
   * The picture {@code tool}'s result carried, as the backend kept it ({@link
   * Attachments#shown(String)}).
   */
  private static Optional<Image> kept(Session.Tool tool) {
    return picture(Attachments.shown(tool.call()));
  }

  /**
   * A card's picture, scaled down to {@link #READ_WIDE} by {@link #READ_HIGH}; a press does {@code
   * open}.
   */
  private static Node.Keyed<Pad.Msg> thumbnail(Image shown, Pad.Msg open, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    float scale = Math.min(1, Math.min(READ_WIDE / shown.width(), READ_HIGH / shown.height()));
    return ui.row(
            ui.row(ui.picture(shown).size(shown.width() * scale, shown.height() * scale))
                .radius(t.radiusMd())
                .border(1, t.border())
                .clip()
                .onPress(open)
                .cursor(Cursor.HAND))
        .padding(Insets.symmetric(t.space(2), t.space(3)))
        .key("picture");
  }

  /** The picture in {@code file} when it holds one, read through {@link #PICTURES}. */
  static Optional<Image> picture(Path file) {
    if (held(file) != Held.PICTURE) {
      return Optional.empty();
    }
    return PICTURES.get(
        file,
        f -> {
          try {
            return Image.of(Files.readAllBytes(f));
          } catch (IOException e) {
            return Optional.<Image>empty();
          }
        });
  }

  /**
   * The composer's text, the chips above it and the paints over it, with the picture references the
   * text no longer shows, kept when it is edited.
   */
  private record ComposerAttachments(
      String session, List<Node.Keyed<Pad.Msg>> chips, String text, Paints paints, String refs) {
    Harness.Draft edit(String edited) {
      return new Harness.Draft(
          session, refs.isEmpty() ? edited : edited.isEmpty() ? refs : edited + " " + refs);
    }
  }

  /** Removes a mention and its separator, including the leading space on an appended one. */
  private static String withoutImage(String text, Mentions.Mention mention) {
    int start = mention.start();
    if (mention.end() == text.length() && start > 0 && text.charAt(start - 1) == ' ') {
      return text.substring(0, start - 1);
    }
    return Mentions.without(text, mention);
  }

  /**
   * The files and pictures {@code draft} mentions ({@link Mentions}): a picture is a chip above the
   * text showing itself, whose reference the editor no longer shows, and a file that is there stays
   * where it was written, drawn as a chip in the text (a paint with a background). A press on a
   * picture's chip opens it, its X takes the mention out of the draft.
   */
  private static ComposerAttachments attached(Pad.Model m, String draft, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var chips = new ArrayList<Node.Keyed<Pad.Msg>>();
    var hidden = new ArrayList<Mentions.Mention>();
    var refs = new StringJoiner(" ");
    for (var mention : Mentions.of(draft)) {
      var file = mentioned(m.root(), mention.path());
      if (file.isEmpty() || held(file.get()) == Held.NONE) {
        continue;
      }
      var path = file.get();
      var image = picture(path);
      if (image.isEmpty()) {
        continue;
      }
      hidden.add(mention);
      refs.add(draft.substring(mention.start(), mention.end()));
      chips.add(
          ui.row(
                  ui.picture(image.get())
                      .fit(Node.Picture.Fit.SCALE_DOWN)
                      .size(CHIP, CHIP)
                      .background(t.mutedForeground().withAlpha(0.25f)),
                  k.text(mention.label(), Type.XS).color(t.foreground()).maxLines(1).maxWidth(180),
                  k.iconButton(
                      Icons.X,
                      new Harness.Draft(m.harness().session().id(), withoutImage(draft, mention)),
                      Kit.Size.XS))
              .gap(t.space(1.5f))
              .align(Align.CENTER)
              .padding(t.space(1))
              .radius(t.radiusMd())
              .border(1, t.border())
              .background(t.card())
              .onPress(new Harness.OpenFile(path.toString()))
              .key("mention-" + mention.start()));
    }
    var text = draft;
    for (var mention : hidden.reversed()) {
      text = withoutImage(text, mention);
    }
    var look = Style.empty().color(t.primary()).background(t.primary().withAlpha(0.14f));
    var paints = new ArrayList<Paints.Paint>();
    for (var mention : Mentions.of(text)) {
      if (mentioned(m.root(), mention.path()).filter(f -> held(f) != Held.NONE).isPresent()) {
        paints.add(new Paints.Paint(mention.start(), mention.end(), look));
      }
    }
    return new ComposerAttachments(
        m.harness().session().id(), chips, text, Paints.of(paints), refs.toString());
  }

  /** Where a mention's path leads: itself when absolute, else in the project's folder. */
  private static Optional<Path> mentioned(Path root, String path) {
    try {
      var file = Path.of(path);
      return Optional.of(file.isAbsolute() ? file.normalize() : root.resolve(file).normalize());
    } catch (InvalidPathException e) {
      return Optional.empty();
    }
  }

  /**
   * The composer, as in Claude's apps: a rounded box with the request (many lines; Enter sends,
   * Shift+Enter breaks the line, lists go on by themselves), and under it "+" (add files), the
   * mode, the model and its effort, how full the context window is, and send or stop.
   */
  private static Node<Pad.Msg> composer(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var h = m.harness();
    var s = h.session();
    if (h.layout().gone(s.id())) {
      var line =
          ui.row(
                  k.icon(Icons.LOCK, 14).color(t.mutedForeground()),
                  k.text(Harness.goneLine(h.layout().root(s.id(), m.root())), Type.SM)
                      .color(t.mutedForeground())
                      .grow(1))
              .gap(t.space(2))
              .align(Align.CENTER)
              .padding(Insets.symmetric(t.space(3), t.space(4)))
              .radius(t.radiusLg())
              .border(1, t.border())
              .background(t.muted())
              .access(Access.of(Role.STATUS).label("Read-only session"));
      return ui.column(ui.column(line).maxWidth(COMPOSER_WIDE).key("gone"))
          .align(Align.CENTER)
          .padding(Insets.of(0, t.space(6), t.space(5), t.space(6)));
    }
    var attachments = attached(m, h.draft(), k);
    var options = m.prefs().options();
    int least = Math.min(options.integer(GitAiSettings.MIN_LINES), MAX_LINES);
    boolean modifierSends = options.bool(GitAiSettings.MODIFIER_SENDS);
    var editor =
        ui.editor(attachments.text(), attachments::edit)
            .paints(attachments.paints())
            .label("Message")
            .lineNumbers(false)
            .lists(true)
            .wrap(true)
            .onPasteFiles(Harness.PasteFiles::new);
    var keys = new HashMap<String, Pad.Msg>();
    if (modifierSends) { // Return breaks the line, the command key sends
      keys.put("mod-enter", new Harness.Send(s.id()));
      keys.put("mod-shift-enter", new Harness.Queue(s.id()));
    } else {
      keys.put("mod-enter", new Harness.Queue(s.id()));
      editor = editor.onSubmit(new Harness.Send(s.id()));
    }
    var history = Recall.history(s);
    var suggest = h.suggest();
    var offered = suggest.offersCommands(h.draft()) ? commands(h) : List.<Skills.Command>of();
    boolean files = offered.isEmpty() && suggest.offersFiles(h.draft());
    if (!offered.isEmpty()
        || files) { // the popup takes the arrows, Enter, Tab and Escape while it shows
      keys.put("up", new Harness.SuggestMove(-1));
      keys.put("down", new Harness.SuggestMove(1));
      keys.put("enter", new Harness.SuggestTake(!offered.isEmpty()));
      keys.put("tab", new Harness.SuggestTake(false));
      keys.put("escape", new Harness.SuggestClose());
    } else if (Recall.browsing(
        history, h.draft())) { // the arrows go through the requests sent, as a shell's history
      keys.put("up", new Harness.RecallOlder());
      if (!h.draft().isEmpty()) {
        keys.put("down", new Harness.RecallNewer());
      }
    }
    var asked =
        s.phase() == Session.Phase.ASKING && h.draft().isEmpty()
            ? QuestionCard.asked(s)
            : List.<QuestionCard.Asked>of();
    if (!asked.isEmpty()) {
      keys.putAll(QuestionCard.composerKeys(asked.getFirst().tool().call()));
    }
    editor = editor.captures(Map.copyOf(keys)).onCaret(p -> new Harness.Caret(p.index()));
    if (suggest.at() >= 0) {
      editor =
          editor.select(new TextRange(suggest.at(), suggest.at()), "suggest-" + suggest.placed());
    }
    editor =
        editor
            .document(s.id())
            .autofocus(true)
            .style(
                Style.empty()
                    .fontFamily(t.fonts().sans())
                    .fontSize(TEXT)
                    .lineHeight(LINE)
                    .color(t.foreground())
                    .maxHeight(MAX_LINES * TEXT * LINE + 4));
    // the placeholder lies under the editor, shown while it is empty; the tree keeps its shape
    // either way,
    // so the editor keeps its caret and undo when the first character comes
    var hint =
        !attachments.text().isEmpty()
            ? ""
            : s.busy()
                ? "Message the agent as it works · " + queueKeys(modifierSends) + " to queue"
                : "Ask the agent to do something…";
    Node<Pad.Msg> field =
        ui.stack(
            ui.column(k.text(hint, Type.SM).fontSize(TEXT).color(t.mutedForeground()).maxLines(1))
                .padding(Insets.of(1, 0, 0, TEXT * 0.6f))
                .height(least * TEXT * LINE + 4),
            editor.key("composer-text"));
    var look = ChatLook.of(t);
    var plus =
        k.iconMenuButton(
                Icons.PLUS,
                a -> new Menus.ShowMenu(new Menus.Plus(), a),
                Kit.Size.DEFAULT,
                "Add Files, Commands and More")
            .radius(t.radiusPill())
            .border(HAIRLINE, look.hairline());
    var mode =
        k.item(
                Kit.Size.DEFAULT,
                false,
                List.of(
                    k.icon(modeIcon(s.mode()), 14).color(look.secondary()),
                    chip(modeName(s.mode()), k),
                    k.icon(Icons.CHEVRON_DOWN, 12).color(look.secondary())))
            .onPressAt(a -> new Menus.ShowMenu(new Menus.ModePick(), a));
    var model =
        k.item(
                Kit.Size.DEFAULT,
                false,
                List.of(
                    chip(shownModel(h), k), k.icon(Icons.CHEVRON_DOWN, 12).color(look.secondary())))
            .onPressAt(Harness.ShowModels::new);
    // the effort has a chip of its own beside the model's, for a model that takes more than one
    var effort =
        k.item(
                Kit.Size.DEFAULT,
                false,
                List.of(
                    chip(ModelMenu.effortLabel(h.effort()), k),
                    k.icon(Icons.CHEVRON_DOWN, 12).color(look.secondary())))
            .onPressAt(ModelMenu.ShowEffort::new)
            .giveUp(1)
            .clip();
    var use = ContextUse.of(h);
    // the ring is a square like the buttons beside it, so the row's gaps are even and its centres
    // in line
    float cell = k.metrics(Kit.Size.DEFAULT).height();
    var ring =
        k.quiet(
                ui.row(
                        ui.spacer(),
                        ui.stack(
                            k.icon(Icons.ring(1), 16).color(t.border()),
                            k.icon(Icons.ring(use.fraction()), 16)
                                .color(Menus.levelColor(use.level(), t))),
                        ui.spacer())
                    .align(Align.CENTER)
                    .width(cell)
                    .height(cell)
                    .radius(k.metrics(Kit.Size.DEFAULT).radius()))
            .onPressAt(a -> new Menus.ShowMenu(new Menus.Usage(), a))
            .tooltip("Context: " + Menus.usedLine(use));
    var limits = h.layout().limits(Harness.engine(h.layout().chat().running().provider()));
    var spent = Spending.line(limits, s.usage().spent());
    var spending =
        k.item(
                Kit.Size.DEFAULT,
                false,
                List.of(
                    k.text(spent, Type.XS)
                        .color(
                            switch (Spending.level(limits)) {
                              case NORMAL -> t.mutedForeground();
                              case WARNING -> t.warning();
                              case CRITICAL -> t.destructive();
                            })
                        .maxLines(1)))
            .giveUp(2)
            .clip()
            .onPressAt(a -> new Menus.ShowMenu(new Menus.Usage(), a))
            .tooltip("Usage limits and what this session cost");
    boolean empty = h.draft().isBlank();
    var button =
        s.busy()
            ? send(Icons.SQUARE, new Harness.Stop(), "Stop", false, cell, look, k)
            : send(Icons.ARROW_UP, new Harness.Send(), "Send", empty, cell, look, k);
    // send and stop are two buttons in one place: keyed apart, one grows in as the other fades out
    var send =
        ui.row(
            List.of(
                button
                    .enter(Motion.swap())
                    .exit(Motion.leave(Motion.swap()))
                    .key(s.busy() ? "stop" : "send")));
    var row =
        new ArrayList<Node.Keyed<Pad.Msg>>(
            List.of(
                plus.key("plus"), mode.key("mode"), ui.spacer().key("space"), model.key("model")));
    if (ModelMenu.efforts(m).size() > 1) {
      row.add(effort.key("effort"));
    }
    if (!spent.isEmpty()) {
      row.add(spending.key("spending"));
    }
    row.add(ring.key("ring"));
    row.add(send.key("send"));
    var tools = ui.row(row).gap(t.space(1)).align(Align.CENTER).height(cell);
    float inset = t.space(2.5f);
    var inside = new ArrayList<Node.Keyed<Pad.Msg>>();
    var chips = attachments.chips();
    if (!chips.isEmpty()) {
      inside.add(ui.row(chips).wraps().gap(t.space(1.5f)).key("attachments"));
    }
    inside.add(ui.column(field).padding(Insets.symmetric(0, t.space(1))).key("text"));
    inside.add(tools.key("tools"));
    var box =
        ui.column(inside)
            .gap(t.space(2))
            .maxWidth(COMPOSER_WIDE)
            .padding(Insets.of(t.space(3), inset, inset, inset))
            .radius(COMPOSER_RADIUS)
            .border(HAIRLINE, look.hairline())
            .background(look.composer())
            .shadow(look.shadow());
    // what shows above the box comes and goes; keyed, the box (and the caret in it) stays the same
    // node
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    var composing = new ArrayList<Node.Keyed<Pad.Msg>>();
    if (!offered.isEmpty()) {
      int chosen = Math.clamp(suggest.chosen(), 0, offered.size() - 1);
      var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
      for (int i = 0; i < offered.size(); i++) {
        var c = offered.get(i);
        rows.add(
            k.item(
                    Kit.Size.SM,
                    i == chosen,
                    List.of(
                        k.text("/" + c.name(), Type.SM)
                            .fontFamily(t.fonts().mono())
                            .color(t.foreground())
                            .noWrap(),
                        k.text(c.description(), Type.XS)
                            .color(t.mutedForeground())
                            .maxLines(1)
                            .grow(1)))
                .onPress(new Harness.SuggestPick(i))
                .key("command-" + c.name()));
      }
      composing.add(popup(rows, k).key("commands"));
    } else if (files) {
      composing.add(popup(mentionRows(suggest, k), k).key("mentions"));
    }
    // those waiting to steer go in first, at the agent's next command; then those waiting for the
    // turn's end
    int steers = h.layout().steers(s.id()).size();
    var waiting = new ArrayList<>(h.layout().steers(s.id()));
    waiting.addAll(h.layout().queue(s.id()));
    if (!waiting.isEmpty()) {
      var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
      for (int i = 0; i < waiting.size(); i++) {
        rows.add(
            ui.row(
                    k.icon(Icons.HISTORY, 13).color(t.mutedForeground()),
                    k.text(waiting.get(i).strip().lines().findFirst().orElse(""), Type.XS)
                        .color(t.foreground())
                        .maxLines(1)
                        .grow(1)
                        .giveUp(1),
                    k.text(i < steers ? STEER_LABEL : i == steers ? "Next" : "Queued", Type.XS)
                        .color(t.mutedForeground())
                        .noWrap(),
                    k.iconButton(Icons.PENCIL, new Harness.EditQueued(s.id(), i), Kit.Size.XS),
                    k.iconButton(Icons.X, new Harness.Unqueue(s.id(), i), Kit.Size.XS))
                .gap(t.space(2))
                .align(Align.CENTER)
                .padding(Insets.symmetric(t.space(1), t.space(3)))
                .radius(t.radiusMd())
                .background(t.muted())
                .key("queued-" + i));
      }
      parts.add(ui.column(rows).gap(t.space(1)).maxWidth(COMPOSER_WIDE - 20).key("queue"));
    }
    // the popup stands on the box, as wide as it is
    composing.add(box.key("box"));
    parts.add(ui.column(composing).gap(t.space(2)).maxWidth(COMPOSER_WIDE).key("composing"));
    var stats = sessionStats(s);
    parts.add(
        ui.row(k.text(stats, Type.XS).color(look.muted()).maxLines(1))
            .height(t.space(5))
            .align(Align.CENTER)
            .key("stats"));
    return ui.column(parts)
        .gap(t.space(1.5f))
        .align(Align.CENTER)
        .padding(Insets.of(0, t.space(6), t.space(1), t.space(6)));
  }

  /** The composer's corner radius. */
  private static final float COMPOSER_RADIUS = 28;

  /** A chip of the composer's tool row: 13 px, medium, in the secondary ink. */
  private static Node.Text<Pad.Msg> chip(String text, Kit<Pad.Msg> k) {
    return cardHead(text, k).maxLines(1);
  }

  /**
   * The composer's round button of {@code side} in the accent, its {@code icon} in white: send, or
   * stop while the turn runs; faded while there is nothing to send ({@code faded}).
   */
  private static Node.Box<Pad.Msg> send(
      Icon icon,
      Pad.Msg press,
      String tooltip,
      boolean faded,
      float side,
      ChatLook look,
      Kit<Pad.Msg> k) {
    var ui = k.ui();
    var fill = faded ? look.accent().withAlpha(0.45) : look.accent();
    return ui.row(
            ui.spacer(),
            k.icon(icon, icon == Icons.SQUARE ? 12 : 16).color(look.onAccent()),
            ui.spacer())
        .align(Align.CENTER)
        .width(side)
        .height(side)
        .radius(side / 2)
        .background(fill)
        .hover(Style.empty().background(Colors.mix(fill, look.ink(), 0.12)))
        .active(Style.empty().background(Colors.mix(fill, look.ink(), 0.22)))
        .transition(Kit.COLORS)
        .onPress(press)
        .tooltip(tooltip);
  }

  /**
   * The line under the composer: session {@code s}'s turns, the tokens in its context and the part
   * of them served from the cache; empty before the first request. Pure.
   */
  static String sessionStats(Session s) {
    int turns = 0;
    for (var item : s.items()) {
      if (item instanceof Session.User) {
        turns++;
      }
    }
    if (turns == 0) {
      return "";
    }
    var u = s.usage();
    var line = new StringJoiner(" · ");
    line.add(turns == 1 ? "1 turn" : turns + " turns");
    if (u.context() > 0) {
      line.add(tokens(u.context()) + " tok");
      line.add("Cache hit " + Math.round(100.0 * u.cached() / u.context()) + "%");
    }
    return line.toString();
  }

  /**
   * The keys that queue a request instead of steering with it, as this platform writes them ({@code
   * ⌘↩}).
   */
  static String queueKeys() {
    return queueKeys(false);
  }

  /**
   * {@link #queueKeys()}, or {@code ⌘⇧↩} when the command key sends ({@link
   * GitAiSettings#MODIFIER_SENDS}).
   */
  static String queueKeys(boolean modifierSends) {
    var platform = Platform.current();
    return Keymap.Keys.parse(modifierSends ? "mod-shift-enter" : "mod-enter")
        .resolve(platform)
        .getFirst()
        .label(platform);
  }

  /** The most commands the popup offers at once. */
  static final int SLASH_ROWS = 8;

  /**
   * The commands a draft of {@code /} and a name so far could mean: built-in first, then the
   * user's, the project's and the skills, ranked by {@link #matching}.
   */
  static List<Skills.Command> commands(Harness.State h) {
    var d = h.draft();
    if (!Suggestions.slashing(d)) {
      return List.of();
    }
    return matching(
        Stream.concat(Harness.BUILT_IN.stream(), h.library().commands().stream()).toList(),
        d.substring(1),
        SLASH_ROWS);
  }

  /**
   * The commands of {@code all} whose name holds {@code typed}, ignoring case, at most {@code
   * limit}: first the one it names whole, then a plugin's it names after the plugin's name ({@code
   * review} for {@code acme:review}), then the names that start with it, then those whose part
   * after the plugin's name does, then the rest; in {@code all}'s order within each.
   */
  static List<Skills.Command> matching(List<Skills.Command> all, String typed, int limit) {
    var q = typed.toLowerCase(Locale.ROOT);
    var tiers = new ArrayList<List<Skills.Command>>();
    for (int i = 0; i < 5; i++) {
      tiers.add(new ArrayList<>());
    }
    for (var c : all) {
      var name = c.name().toLowerCase(Locale.ROOT);
      var bare = name.substring(name.lastIndexOf(':') + 1);
      int tier =
          name.equals(q)
              ? 0
              : bare.equals(q)
                  ? 1
                  : name.startsWith(q) ? 2 : bare.startsWith(q) ? 3 : name.contains(q) ? 4 : -1;
      if (tier >= 0) {
        tiers.get(tier).add(c);
      }
    }
    return tiers.stream().flatMap(List::stream).limit(limit).toList();
  }

  /** The popup over the composer, for commands and for files alike: its rows on a card. */
  private static Node.Box<Pad.Msg> popup(List<Node.Keyed<Pad.Msg>> rows, Kit<Pad.Msg> k) {
    var t = k.theme();
    float inset = t.space(1.5f); // corners concentric with the rows': radius = row + inset
    return k.ui()
        .column(rows)
        .gap(t.space(0.5f))
        .padding(Insets.all(inset))
        .radius(k.metrics(Kit.Size.SM).radius() + inset)
        .border(1, t.border())
        .background(t.card())
        .shadow(k.shadowXs());
  }

  /**
   * The files and folders offered for what is typed after an {@code @}, as Go to File draws them:
   * the icon the folder panel shows, the name with what matches marked (a folder's with a {@code
   * /}), and its folder dimmed after it.
   */
  private static List<Node.Keyed<Pad.Msg>> mentionRows(Suggestions.State suggest, Kit<Pad.Msg> k) {
    var t = k.theme();
    var query = suggest.typing().map(Mentions.Typing::query).orElse("");
    var asked = query.substring(query.lastIndexOf('/') + 1);
    var picks = suggest.picks();
    int chosen = Math.clamp(suggest.chosen(), 0, picks.size() - 1);
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>(picks.size());
    for (int i = 0; i < picks.size(); i++) {
      var pick = picks.get(i);
      var label = pick.label();
      var glyph =
          pick.folder()
              ? PadView.folderGlyph(k, label.substring(0, label.length() - 1), false, PadView.GLYPH)
              : PadView.fileGlyph(k, label, PadView.GLYPH);
      rows.add(
          k.item(
                  Kit.Size.SM,
                  i == chosen,
                  List.of(
                      glyph,
                      QuickOpen.named(k, label, QuickOpen.marks(label, asked)),
                      k.text(pick.parent(), Type.XS)
                          .color(t.mutedForeground())
                          .keepEnd()
                          .giveUp(1)))
              .onPress(new Harness.SuggestPick(i))
              .key("mention-" + pick.path() + (pick.folder() ? "/" : "")));
    }
    return rows;
  }

  /** The mode's name in the composer. */
  static String modeName(Session.Mode mode) {
    return switch (mode) {
      case ASK -> "Ask before edits";
      case ACCEPT_EDITS -> "Edit automatically";
      case PLAN -> "Plan mode";
      case AUTO -> "Auto";
    };
  }

  /** What the mode lets the agent do, in a line. */
  static String modeDetail(Session.Mode mode) {
    return switch (mode) {
      case ASK -> "Reads freely; asks before edits and commands";
      case ACCEPT_EDITS -> "Edits files; asks before commands";
      case PLAN -> "Reads and plans; changes nothing";
      case AUTO -> "Edits and runs commands without asking";
    };
  }

  static Icon modeIcon(Session.Mode mode) {
    return switch (mode) {
      case ASK -> Icons.HAND;
      case ACCEPT_EDITS -> Icons.PENCIL;
      case PLAN -> Icons.LIST;
      case AUTO -> Icons.ZAP;
    };
  }

  /**
   * The harness's model as its service names it in its list, else as {@link #modelName} writes it.
   */
  static String shownModel(Harness.State h) {
    return h.layout().chat().models().entries().stream()
        .filter(e -> e.id().equals(h.model()) && !e.name().isBlank())
        .findFirst()
        .map(Catalog.Entry::name)
        .orElseGet(() -> modelName(h.model()));
  }

  /** {@code claude-sonnet-5-5} as "Sonnet 5.5"; other names as they are. */
  static String modelName(String model) {
    if (model.equals(Codex.DEFAULT)) {
      return "Codex";
    }
    if (model.equals(ClaudeCode.DEFAULT)) {
      return "Claude Code";
    }
    var m = Pattern.compile("claude-([a-z]+)-(\\d+)-(\\d+).*").matcher(model);
    if (m.matches()) {
      return Character.toUpperCase(m.group(1).charAt(0))
          + m.group(1).substring(1)
          + " "
          + m.group(2)
          + "."
          + m.group(3);
    }
    return model.isEmpty() ? "No model" : model;
  }

  /**
   * How many tokens {@code model} reads at once by the program's own table, or 0 for a model it
   * does not know: used until a backend reports the window, which Claude Code does only when a turn
   * ends. The current Claude models, and Claude Code's default and aliases, which name them, read a
   * million tokens.
   */
  static int contextWindow(String model) {
    boolean claude =
        model.contains("[1m]")
            || model.startsWith("claude")
            || model.equals(ClaudeCode.DEFAULT)
            || ClaudeCode.ALIASES.contains(model);
    return claude ? 1_000_000 : 0;
  }

  /** {@code 42100} as "42.1K". */
  static String tokens(int n) {
    var shown =
        n >= 1_000_000
            ? String.format(Locale.ROOT, "%.1fM", n / 1e6)
            : n >= 1_000 ? String.format(Locale.ROOT, "%.1fK", n / 1e3) : String.valueOf(n);
    return shown.replace(".0K", "K").replace(".0M", "M");
  }

  // ---- dialogs
  // -----------------------------------------------------------------------------------

  /**
   * The dialog over everything: a dimmed page that closes it, and the panel in the middle. A file
   * or diff dialog opened in the editor view offers no Open in Editor, the file opening in a tab of
   * its own there anyway.
   */
  static Node<Pad.Msg> dialog(Pad.Model m, Harness.Dialog d, Kit<Pad.Msg> k, Theme system) {
    if (d instanceof Settings.Open o) {
      return SettingsView.dialog(m, o, k, system);
    }
    var theme = k.theme();
    if (d instanceof Harness.RewindView r) {
      return rewindDialog(m, r, k, theme);
    }
    if (d instanceof Harness.AgentView v) {
      return SubAgentsView.dialog(m, v, k, theme);
    }
    if (d instanceof Harness.ContextView v) {
      return ContextTable.dialog(m, v, k, theme);
    }
    if (d instanceof GitPanel.Diff g) {
      return GitPanel.dialog(m, g, k, theme);
    }
    if (d instanceof Review.Open r) {
      return Review.dialog(m, r, k, theme);
    }
    if (d instanceof Unsaved.Ask a) {
      return Unsaved.dialog(m, a, k, theme);
    }
    if (d instanceof Trusting.Ask a) {
      return Trusting.dialog(m, a, k, theme);
    }
    if (d instanceof Connect.Open o) {
      return Connect.dialog(m, o, k, theme);
    }
    if (d instanceof Harness.RenameView r) {
      return renameDialog(r, k);
    }
    if (d instanceof Harness.GroupEdit e) {
      return groupEditor(m, e, k);
    }
    if (d instanceof Harness.CommandView c) {
      return commandDialog(m, c, k, theme);
    }
    if (d instanceof Crews.Editing e) {
      return Crews.dialog(m, e, k);
    }
    if (d instanceof Customize.Form f) {
      return Customize.dialog(m, f, k);
    }
    if (d instanceof Customize.Removing r) {
      return Customize.confirm(r, k);
    }
    if (d instanceof McpForm.Open o) {
      return McpForm.view(o, k);
    }
    var ui = k.ui();
    var t = k.theme();
    String path;
    Node<Pad.Msg> body;
    Node<Pad.Msg> badge = ui.row();
    switch (d) {
      case Settings.Open _ -> throw new IllegalStateException("drawn by SettingsView");
      case Harness.RewindView _ -> throw new IllegalStateException("drawn by rewindDialog");
      case Harness.AgentView _ -> throw new IllegalStateException("drawn by SubAgentsView");
      case Harness.ContextView _ -> throw new IllegalStateException("drawn by ContextTable");
      case GitPanel.Diff _ -> throw new IllegalStateException("drawn by GitPanel");
      case Review.Open _ -> throw new IllegalStateException("drawn by Review");
      case Unsaved.Ask _ -> throw new IllegalStateException("drawn by Unsaved");
      case Trusting.Ask _ -> throw new IllegalStateException("drawn by Trusting");
      case Connect.Open _ -> throw new IllegalStateException("drawn by Connect");
      case Harness.RenameView _ -> throw new IllegalStateException("drawn by renameDialog");
      case Harness.GroupEdit _ -> throw new IllegalStateException("drawn by groupEditor");
      case Harness.CommandView _ -> throw new IllegalStateException("drawn by commandDialog");
      case McpForm.Open _ -> throw new IllegalStateException("drawn by McpForm");
      case Customize.Form _, Customize.Removing _ ->
          throw new IllegalStateException("drawn by Customize");
      case Crews.Editing _ -> throw new IllegalStateException("drawn by Crews");
      case Harness.HeadView(var change, var head) -> {
        path = change.path();
        var n = Diffs.counts(change);
        badge =
            ui.row(
                    k.text("+" + n[0], Type.SM).color(t.success()),
                    k.text("−" + n[1], Type.SM).color(t.destructive()))
                .gap(t.space(1.5f));
        var summary =
            ui.row(
                    k.text("HEAD", Type.XS).fontFamily(t.fonts().mono()).color(t.info()),
                    k.text(head.isEmpty() ? "" : FileGit.shortId(head), Type.XS)
                        .fontFamily(t.fonts().mono())
                        .color(t.mutedForeground()),
                    k.text("against the editor's text, saved or not", Type.SM)
                        .color(t.foreground())
                        .maxLines(1)
                        .grow(1))
                .gap(t.space(2))
                .align(Align.CENTER)
                .height(t.space(8))
                .padding(Insets.symmetric(0, t.space(4)));
        body =
            ui.column(
                    summary,
                    k.separator(),
                    change.before().equals(change.after())
                        ? k.muted("The text is as it is in HEAD.")
                        : diffView(change, Optional.empty(), m.colours(t), Style.empty(), k)
                            .grow(1)
                            .scrollY()
                            .key("dialog-head-" + change.path()))
                .grow(1);
      }
      case Harness.CommitView(var commit, var change) -> {
        path = change.path();
        var n = Diffs.counts(change);
        badge =
            ui.row(
                    k.text("+" + n[0], Type.SM).color(t.success()),
                    k.text("−" + n[1], Type.SM).color(t.destructive()))
                .gap(t.space(1.5f));
        var summary =
            ui.row(
                    k.text(FileGit.shortId(commit.oid()), Type.XS)
                        .fontFamily(t.fonts().mono())
                        .color(t.info()),
                    k.text(commit.summary().isEmpty() ? "(no message)" : commit.summary(), Type.SM)
                        .color(t.foreground())
                        .maxLines(1)
                        .grow(1),
                    k.text(commit.author() + " · " + FileGit.date(commit.time()), Type.XS)
                        .color(t.mutedForeground())
                        .maxLines(1))
                .gap(t.space(2))
                .align(Align.CENTER)
                .height(t.space(8))
                .padding(Insets.symmetric(0, t.space(4)));
        body =
            ui.column(
                    summary,
                    k.separator(),
                    change.before().equals(change.after())
                        ? k.muted("This commit did not change the file's text.")
                        : diffView(change, Optional.empty(), m.colours(t), Style.empty(), k)
                            .grow(1)
                            .scrollY()
                            .key("dialog-commit-" + commit.oid()))
                .grow(1);
      }
      case Harness.FileView(var p, var text) -> {
        path = p;
        body =
            ui.editor(text, x -> new Harness.Done())
                .label(p.substring(p.lastIndexOf('/') + 1))
                .grow(1)
                .style(EditorLook.font(m.prefs(), t).color(t.foreground()))
                .lineNumbers(m.prefs().lineNumbers())
                .gutter(
                    Style.empty().background(t.muted().withAlpha(0.5)).color(t.mutedForeground()))
                .highlight(Languages.highlighter(Languages.of(p), m.colours(t)))
                .indent(Indent.detect(text, Indent.spaces(4)).guides(t.border()))
                .key("dialog-file-" + p);
      }
      case Harness.DiffView(var p) -> {
        path = p;
        var s = m.harness().session();
        var change = s.changes().get(p);
        if (change == null) {
          body =
              ui.column(k.muted("No changes to this file in this session."))
                  .padding(Insets.all(t.space(6)));
        } else {
          body = FilePreviewView.diffBody(m, change, k);
        }
      }
    }
    var name = path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
    var editor =
        m.harness().view() == Harness.View.EDITOR
            ? ui.row()
            : k.button(
                "Open in Editor", new Harness.OpenInEditor(path), Kit.Variant.GHOST, Kit.Size.SM);
    var header =
        ui.row(
                k.icon(PadView.fileIcon(name), 16).color(t.foreground()),
                k.text(path, Type.SM)
                    .fontWeight(FontWeight.MEDIUM)
                    .color(t.foreground())
                    .maxLines(1)
                    .grow(1),
                badge,
                editor,
                k.iconButton(Icons.X, new Harness.CloseDialog(), Kit.Size.SM))
            .gap(t.space(2))
            .align(Align.CENTER)
            .height(t.space(12))
            .padding(Insets.symmetric(0, t.space(4)));
    var panel =
        ui.column(header, k.separator(), body)
            .width(1180)
            .height(820)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .clip()
            .onKey("escape", new Harness.CloseDialog());
    var scrim =
        ui.row()
            .background(Color.rgba(0, 0, 0, theme.darkMode() ? 150 : 90))
            .onPress(new Harness.CloseDialog());
    return k.modal(scrim, panel);
  }

  /**
   * Asking whether to rewind: what goes, which files go back, and what happens to the user's own
   * edits.
   */
  private static Node<Pad.Msg> rewindDialog(
      Pad.Model m, Harness.RewindView r, Kit<Pad.Msg> k, Theme theme) {
    var ui = k.ui();
    var t = k.theme();
    var s = m.harness().byId(r.session());
    var files = new ArrayList<Node.Keyed<Pad.Msg>>();
    int later = 0;
    if (s.isPresent()
        && r.index() < s.get().items().size()
        && s.get().items().get(r.index()) instanceof Session.User) {
      var plan = s.get().rewind(r.index());
      later =
          (int)
              s.get().items().subList(r.index(), s.get().items().size()).stream()
                  .filter(i -> i instanceof Session.User)
                  .count();
      for (var f : plan.files()) {
        var what =
            f.before().isEmpty()
                ? "deleted: the agent made it"
                : f.agent().isEmpty() ? "brought back" : "put back";
        var name =
            f.path().contains("/") ? f.path().substring(f.path().lastIndexOf('/') + 1) : f.path();
        files.add(
            ui.row(
                    k.icon(PadView.fileIcon(name), 14),
                    k.text(f.path(), Type.SM).color(t.foreground()).maxLines(1).grow(1),
                    k.text(what, Type.XS).color(t.mutedForeground()))
                .gap(t.space(2))
                .align(Align.CENTER)
                .height(t.space(7))
                .key(f.path()));
      }
    }
    var gone =
        later <= 1
            ? "This request and what followed it are removed from the conversation"
            : "This request and the "
                + (later - 1)
                + (later == 2 ? " request" : " requests")
                + " after it are removed from the conversation";
    var body = new ArrayList<Node<Pad.Msg>>();
    body.add(
        k.text(gone + "; the request goes back to the composer, to edit and send again.", Type.SM)
            .color(t.mutedForeground()));
    if (files.isEmpty()) {
      body.add(
          k.text("The agent changed no files from here on.", Type.SM).color(t.mutedForeground()));
    } else {
      body.add(
          k.text(
                  files.size() == 1
                      ? "This file goes back to how it was before the request:"
                      : "These files go back to how they were before the request:",
                  Type.SM)
              .color(t.foreground()));
      body.add(
          ui.column(files)
              .padding(Insets.symmetric(t.space(1), t.space(3)))
              .radius(t.radiusMd())
              .border(1, t.border()));
      body.add(
          k.text(
                  "Where you changed a file yourself since, your changes stay and only the agent's"
                      + " are undone. A file whose changes overlap the agent's is left as it is.",
                  Type.XS)
              .color(t.mutedForeground()));
    }
    var keyed = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (int i = 0; i < body.size(); i++) {
      keyed.add(body.get(i).key(i));
    }
    var panel =
        ui.column(
                ui.row(
                        k.text("Revert to this request?", Type.LG)
                            .fontWeight(FontWeight.SEMI_BOLD)
                            .color(t.foreground())
                            .grow(1),
                        k.iconButton(Icons.X, new Harness.CloseDialog(), Kit.Size.SM))
                    .align(Align.CENTER),
                ui.column(keyed).gap(t.space(3)).grow(1).scrollY().key("rewind-files"),
                ui.row(
                        ui.spacer(),
                        k.button("Cancel", new Harness.CloseDialog(), Kit.Variant.GHOST),
                        k.button(
                            "Revert",
                            new Harness.Rewind(r.session(), r.index()),
                            Kit.Variant.DESTRUCTIVE))
                    .gap(t.space(2)))
            .gap(t.space(4))
            .padding(Insets.all(t.space(6)))
            .width(560)
            .maxHeight(560)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .clip()
            .onKey("escape", new Harness.CloseDialog());
    var scrim =
        ui.row()
            .background(Color.rgba(0, 0, 0, theme.darkMode() ? 150 : 90))
            .onPress(new Harness.CloseDialog());
    return k.modal(scrim, panel);
  }

  /**
   * The popover under a tab group's chip that names and colours the group: its name, the root
   * session's title as the placeholder, and a row of swatches, the chosen one ringed. Enter and a
   * click outside keep what was done, Escape gives it up.
   */
  private static Node<Pad.Msg> groupEditor(Pad.Model m, Harness.GroupEdit e, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var root = m.harness().byId(e.root()).map(Session::title).orElse("Group");
    var chosen = m.harness().layout().groups().hue(e.root());
    var swatches =
        ui.row(
                ui.each(
                    List.of(Hue.values()),
                    Hue::name,
                    hue ->
                        k.swatch(
                            k.hue(hue),
                            hue.label(),
                            chosen.filter(hue::equals).isPresent(),
                            new Harness.GroupHue(hue))))
            .gap(t.space(1))
            .access(Access.of(Role.RADIO_GROUP).label("Group colour"));
    var field = k.input(e.name(), root, Harness.GroupName::new, true, Kit.Size.SM, "Group name");
    float pad = t.space(3);
    float gap = t.space(2);
    int n = Hue.values().length;
    float width = 2 * pad + n * k.swatchSide() + (n - 1) * t.space(1);
    float height = 2 * pad + gap + k.metrics(Kit.Size.SM).height() + k.swatchSide();
    var panel =
        ui.column(field, swatches)
            .gap(gap)
            .width(width)
            .height(height)
            .padding(Insets.all(pad))
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.card())
            .shadow(k.shadowLg())
            .onKey("enter", new Harness.KeepGroup())
            .onKey("escape", new Harness.CancelGroup())
            .access(Access.of(Role.DIALOG).label("Edit Group"));
    return k.popover(e.at(), width, height, panel, new Harness.KeepGroup());
  }

  /** The session title editor, with Enter to save and Escape to cancel. */
  private static Node<Pad.Msg> renameDialog(Harness.RenameView rename, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var cancel = new Harness.CloseDialog();
    var save = new Harness.SaveTitle();
    var panel =
        ui.column(
                k.text("Rename Session", Type.LG).fontWeight(FontWeight.SEMI_BOLD),
                k.input(
                    rename.title(), "Session title", Harness.RenameTitle::new, true, Kit.Size.SM),
                ui.row(
                        ui.spacer(),
                        k.button("Cancel", cancel, Kit.Variant.GHOST, Kit.Size.SM),
                        k.button(
                            "Rename",
                            save,
                            rename.title().isBlank() ? Kit.Variant.SECONDARY : Kit.Variant.PRIMARY,
                            Kit.Size.SM))
                    .gap(t.space(2)))
            .gap(t.space(4))
            .padding(t.space(6))
            .width(t.space(105))
            .shrinkTo(0)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .onKey("enter", save)
            .onKey("escape", cancel);
    var scrim = ui.row().background(Color.rgba(0, 0, 0, t.darkMode() ? 150 : 90)).onPress(cancel);
    return k.modal(scrim, panel);
  }

  /**
   * A command the session ran, over the window: its state, the command coloured as shell, and its
   * output, the last {@link #MOST} lines of it, to select and copy; it follows the command while it
   * runs.
   */
  private static Node<Pad.Msg> commandDialog(
      Pad.Model m, Harness.CommandView v, Kit<Pad.Msg> k, Theme theme) {
    var ui = k.ui();
    var t = k.theme();
    var close = new Harness.CloseDialog();
    var found =
        m.harness()
            .byId(v.session())
            .flatMap(s ->
                s.items().stream()
                    .filter(i -> i instanceof Session.Tool tool && tool.call().equals(v.call()))
                    .map(i -> (Session.Tool) i)
                    .findFirst());
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    Node<Pad.Msg> state = ui.row();
    if (found.isEmpty()) {
      parts.add(k.muted("This command is no longer in the session.").key("gone"));
    } else {
      var tool = found.get();
      state = toolState(tool, false, k);
      parts.add(command(shown(tool.input(), "command"), m.colours(t), k).key("run"));
      var output =
          OUTPUTS.get(
              tool.output(),
              o -> {
                var text = o.strip();
                return new Output(text, (int) text.lines().count());
              });
      var label =
          output.lines() > MOST
              ? "Output, the last " + MOST + " of " + output.lines() + " lines"
              : output.lines() == 1 ? "Output, 1 line" : "Output, " + output.lines() + " lines";
      parts.add(
          k.text(
                  output.text().isEmpty()
                      ? tool.state() == Session.ToolState.RUNNING ? "Running…" : "No output"
                      : label,
                  Type.XS)
              .fontWeight(FontWeight.MEDIUM)
              .color(t.mutedForeground())
              .key("label"));
      if (!output.text().isEmpty()) {
        parts.add(copyable(clip(output.text(), true, true), output.text(), true, k).key("output"));
      }
    }
    var header =
        ui.row(
                k.icon(Icons.TERMINAL, 16),
                k.text("Command", Type.SM).fontWeight(FontWeight.SEMI_BOLD).color(t.foreground()),
                state,
                ui.spacer(),
                k.iconButton(Icons.X, close, Kit.Size.SM))
            .gap(t.space(2.5f))
            .align(Align.CENTER)
            .height(t.space(14))
            .padding(Insets.symmetric(0, t.space(4)));
    var body =
        ui.column(ui.column(parts).gap(t.space(3)).padding(t.space(5)).selectable())
            .grow(1)
            .height(0)
            .scrollY(ScrollAnchor.END);
    var panel =
        ui.column(header.key("header"), k.separator().key("rule"), body.key("command-" + v.call()))
            .grow(1)
            .maxWidth(1000)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .clip()
            .onKey("escape", close);
    var scrim =
        ui.row().background(Color.rgba(0, 0, 0, theme.darkMode() ? 150 : 90)).onPress(close);
    return ui.stack(
        scrim.enter(Offstage.fade(Motion.ENTER)).exit(Motion.fadeOut()),
        ui.column(panel.enter(Motion.dialog()).exit(Motion.leave(Motion.dialog())))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(8), t.space(12))));
  }

  /**
   * A whole file's changes, hunk by hunk, with review actions when the diff belongs to an agent
   * session.
   */
  static Node.Box<Pad.Msg> diffView(
      FileChange change, Optional<String> session, SyntaxTheme syntax, Style font, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var code = DiffCode.of(change.path(), syntax, font);
    var out = new ArrayList<Node.Keyed<Pad.Msg>>();
    int remaining = Review.MAX_LINES;
    int index = 0;
    for (var hunk : Diffs.hunks(change)) {
      var title =
          k.text("@@ −" + hunk.oldStart() + " +" + hunk.newStart() + " @@", Type.XS)
              .fontFamily(t.fonts().mono())
              .style(font)
              .color(t.info());
      Node<Pad.Msg> action =
          session
              .<Node<Pad.Msg>>map(id ->
                  k.button(
                      "Open in Review",
                      new Review.OpenAt(id, Review.Note.hunk(change.path(), hunk)),
                      Kit.Variant.GHOST,
                      Kit.Size.XS))
              .orElseGet(ui::row);
      out.add(
          ui.row(title, ui.spacer(), action)
              .align(Align.CENTER)
              .padding(Insets.symmetric(t.space(1), t.space(3)))
              .background(t.info().withAlpha(0.10))
              .key("h" + index++));
      var rendered = code.rows(hunk.lines(), remaining, k);
      for (int i = 0; i < rendered.size(); i++) {
        var row = rendered.get(i);
        if (session.isPresent()) {
          var target = Review.Note.line(change.path(), hunk.lines().get(i));
          row =
              ui.row(row.grow(1))
                  .onPress(new Review.OpenAt(session.get(), target))
                  .style(Style.empty().cursor(Cursor.HAND))
                  .hover(Style.empty().background(k.hover()))
                  .transition(Kit.COLORS);
        }
        out.add(row.key("l" + index++));
      }
      remaining -= rendered.size();
      if (rendered.size() < hunk.lines().size()) {
        out.add(k.muted("… more lines").key("more"));
        break;
      }
    }
    return ui.column(out).background(code.page(k));
  }

  /** A few lines of a diff, at most {@code max}, for a preview outside the conversation. */
  static Node<Pad.Msg> diffPreview(List<Diff.Line> lines, Kit<Pad.Msg> k, int max) {
    return diffRows(lines, k, max);
  }

  /** A few lines of a diff, for a preview. */
  private static Node<Pad.Msg> diffRows(List<Diff.Line> lines, Kit<Pad.Msg> k, int max) {
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    int i = 0;
    for (var line : lines) {
      if (i == max) {
        rows.add(
            k.text("… " + (lines.size() - max) + " more lines", Type.XS)
                .color(k.theme().mutedForeground())
                .key("more"));
        break;
      }
      rows.add(diffLine(line, k).key(i++));
    }
    return k.ui().column(rows).radius(k.theme().radiusMd()).border(1, k.theme().border());
  }

  static Node.Box<Pad.Msg> diffLine(Diff.Line line, Kit<Pad.Msg> k) {
    var content =
        k.text(line.text().replace("\t", "    "), Type.XS)
            .fontFamily(k.theme().fonts().mono())
            .color(k.theme().foreground())
            .maxLines(1)
            .grow(1);
    return diffLine(line, content, DiffCode.Layout.UNIFIED, Style.empty(), k);
  }

  /** A diff row whose sign and numbers use the same base font as its code. */
  static Node.Box<Pad.Msg> diffLine(
      Diff.Line line, Node<Pad.Msg> content, DiffCode.Layout layout, Style font, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var mono = t.fonts().mono();
    var tint =
        switch (line.kind()) {
          case ADDED -> t.success().withAlpha(0.13);
          case REMOVED -> t.destructive().withAlpha(0.13);
          case SAME -> Color.TRANSPARENT;
        };
    var sign =
        switch (line.kind()) {
          case ADDED -> "+";
          case REMOVED -> "−";
          case SAME -> " ";
        };
    var ink =
        switch (line.kind()) {
          case ADDED -> t.success();
          case REMOVED -> t.destructive();
          case SAME -> t.mutedForeground();
        };
    var oldNumber = diffNumber(line.oldLine(), font, k);
    var newNumber = diffNumber(line.newLine(), font, k);
    var numbers =
        switch (layout) {
          case UNIFIED -> ui.row(oldNumber, newNumber).gap(t.space(1));
          case BEFORE -> oldNumber;
          case AFTER -> newNumber;
        };
    var signed =
        k.text(sign, Type.XS)
            .fontFamily(mono)
            .style(font)
            .color(ink)
            .width(Math.max(14, (float) font.fontSize().orElse(0)));
    return ui.row(numbers, signed, content)
        .gap(t.space(1))
        .align(Align.CENTER)
        .padding(Insets.symmetric(t.space(0.5f), t.space(3)))
        .background(tint);
  }

  private static Node.Text<Pad.Msg> diffNumber(int line, Style font, Kit<Pad.Msg> k) {
    var t = k.theme();
    float size = (float) font.fontSize().orElse(0);
    return k.text(line > 0 ? String.valueOf(line) : "", Type.XS)
        .fontFamily(t.fonts().mono())
        .style(font)
        .color(t.mutedForeground().withAlpha(0.7))
        .width(size > 0 ? size * 3.4f : 40);
  }
}
