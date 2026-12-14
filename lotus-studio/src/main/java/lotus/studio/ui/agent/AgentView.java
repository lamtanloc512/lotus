package lotus.studio.ui.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.agent.Diff;
import lotus.agent.Questions;
import lotus.agent.Session;
import lotus.agent.Todo;
import lotus.agent.scope.AgentSettings;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.api.ScrollAnchor;
import lotus.api.Style;
import lotus.kit.ChatLook;
import lotus.kit.Colors;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Motion;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Agent;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.Calls;
import lotus.studio.domain.agent.ChangeCounts;
import lotus.studio.domain.agent.ContextUse;
import lotus.studio.domain.agent.FilePreview;
import lotus.studio.domain.agent.FilePreviewMessage;
import lotus.studio.domain.agent.Panels;
import lotus.studio.domain.agent.QuestionCard;
import lotus.studio.domain.agent.SessionHeader;
import lotus.studio.domain.agent.Steps;
import lotus.studio.domain.agent.Turns;
import lotus.studio.domain.ai.AiMessage;
import lotus.studio.domain.commands.Keymap;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.markdown.Markdown;
import lotus.studio.domain.markdown.Memo;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.review.ReviewMessage;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.ui.markdown.MarkdownView;

/**
 * The sessions with the coding agent, in a panel beside the editor, drawn as one column of text
 * with few boxes (ADR 0114, {@link ChatLook}): whose session it is and the others it may switch to;
 * the conversation, each request a bubble on the right with copy and revert under it, then its
 * turn's head ("Completed", a chevron that folds the turn's thinking and tool calls away), the
 * thinking and each run of tool calls as a muted row that opens ({@link Steps}), the answer as
 * Markdown and the turn's end; the plan, sub-agents, approvals and questions as one style of card;
 * and the composer, a rounded box with a round + and a round send, the mode, model and effort as
 * chips and the context ring, and the session's turns and tokens under it. Only the rows that
 * changed are drawn again, so a frame costs the same however long the conversation is. Pure view.
 */
public final class AgentView {

  private AgentView() {}

  /** How wide the panel is, before a splitter sizes it. */
  public static final float WIDTH = Panels.WIDTH;

  /** The widest the conversation's column is. */
  static final float COLUMN = 880;

  /** The widest the composer is, a little wider than the column it sits under. */
  static final float COMPOSER_WIDE = 912;

  /** The space between the parts of the conversation. */
  private static final float GAP = 12;

  /** The chat's line height for its 14 px text, 24 px, as a multiple of the size. */
  static final float LEADING = 24f / 14f;

  /** A card's corner radius in the chat. */
  static final float CARD_RADIUS = 12;

  /** The width of the hairline ring round a card and the composer. */
  static final float HAIRLINE = 0.5f;

  /** The composer's corner radius. */
  private static final float COMPOSER_RADIUS = 28;

  /** The composer's text size and line height. */
  private static final float TEXT = 14, LINE = 1.5f;

  /** The most lines the composer grows to before it scrolls. */
  private static final int MAX_LINES = 10;

  /** The size a fenced code block is drawn at, and the line height over it. */
  private static final float CODE = 13;

  private static final float CODE_LINE = 1.5f;

  /** How much smaller a call's command or path is drawn than the row's text. */
  private static final float TOOL_CODE_SCALE = 0.9f;

  /** The most lines of a call's output its detail shows. */
  static final int CLIP = 12;

  /** The most file chips a turn's end shows; Review has the rest. */
  static final int CHIPS = 8;

  /** What the button under a request that goes back to before it says. */
  static final String REVERT = "Revert to before this request";

  /** The answer's prose on the chat's 24 px line. */
  private static final Style PROSE = Style.empty().lineHeight(LEADING);

  private static final Pattern ITEM = Pattern.compile("^(\\s*)([-*•]|\\d+[.)])\\s+(.*)$");

  private static final Pattern CLAUDE = Pattern.compile("claude-([a-z]+)-(\\d+)-(\\d+).*");

  /**
   * What each reply reads as, kept by its text: a reply that grows is read again, the others keep
   * their blocks, so a frame costs what the reach of the view holds.
   */
  private static final Memo<String, List<Markdown.Block>> BLOCKS =
      new Memo<>(64, 200_000, String::length);

  /** The agent's panel while it sits beside the editor, or empty. */
  public static Optional<Node<Message>> panel(Studio s, Kit<Message> k) {
    if (!s.agent().beside()) {
      return Optional.empty();
    }
    var t = k.theme();
    var ui = k.ui();
    var id = s.agent().session().id();
    var panel =
        s.agent().panels().overview()
            ? ui.column(
                header(s, k).key("agent-header"),
                k.separator().key("rule"),
                OverviewView.panel(s, k).grow(1).key("overview"))
            : ui.column(
                header(s, k).key("agent-header"),
                k.separator().key("rule"),
                transcript(s, k).key("transcript-" + id),
                composer(s, k).key("composer"));
    panel =
        panel
            .width(s.agent().panels().beside())
            .shrinkTo(Panels.MIN)
            .background(t.background())
            .border(1, t.border());
    return Optional.of(panel.key("agent"));
  }

  /**
   * The Agent view's content: the session's header ({@link SessionHeaderView}, ADR 0124), the tab
   * it shows (the conversation in its centred column, or a sub-agent's own, read-only; Trajectory;
   * Statistics) and the composer under it, across the whole content card (ADR 0114).
   */
  public static Node.Box<Message> main(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var session = s.agent().session();
    var id = session.id();
    var agent = SessionHeader.shown(s.agent(), session);
    Node.Keyed<Message> chat =
        agent
            .map(x -> agentColumn(s, session, x, k).key("agent-" + x.id()))
            .orElseGet(() -> transcript(s, k).key("transcript-" + id));
    return ui.column(
            SessionHeaderView.view(s, k, tools(s, k)).key("header"),
            SessionHeaderView.body(s, session, ui.column(List.of(chat)).grow(1), k)
                .key("reading-" + id),
            agent.isPresent()
                ? SessionHeaderView.readOnly(session, agent.get(), k).key("read-only")
                : composer(s, k).key("composer"))
        .grow(1);
  }

  /**
   * Sub-agent {@code a} of session {@code s} in the session's column (ADR 0124): its task as the
   * request, its own steps drawn as the session's are, and what it does now; the session's approval
   * and question cards when what they ask is its own. Nothing else of it takes input.
   */
  private static Node.Box<Message> agentColumn(
      Studio studio, Session s, Session.SubAgent a, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var agent = studio.agent();
    var own = a.session();
    var children = new ArrayList<Node<Message>>();
    if (!a.task().isBlank()) {
      float share = 2f / 3f;
      children.add(
          ui.row(
                  ui.row().grow(1 - share),
                  ui.row(
                          ui.spacer(),
                          said(a.task().strip(), k)
                              .padding(Insets.symmetric(10, 16))
                              .radius(20)
                              .background(ChatLook.of(t).bubble()))
                      .width(0)
                      .grow(share))
              .key("task"));
    }
    children.add(rows(agent, own, studio.folder().root(), k));
    var keyed = new ArrayList<Node.Keyed<Message>>();
    if (own.items().isEmpty() && a.state() == Session.AgentState.RUNNING) {
      keyed.add(k.text("Starting…", Type.SM).color(t.mutedForeground()).key("starting"));
    }
    if (s.phase() == Session.Phase.ASKING && SessionHeader.asksFor(s, a)) {
      var asked = QuestionCard.asked(s);
      if (!asked.isEmpty()) {
        keyed.add(
            entering(QuestionCardView.view(asked, agent.cards(), agent.draft().isEmpty(), k), k)
                .key("questions"));
      }
      if (asked.size() < s.asking().size() || s.asking().isEmpty()) {
        keyed.add(entering(approval(s, k), k).key("asking"));
      }
    } else if (SessionHeader.working(a)
        && own.phase() != Session.Phase.ASKING
        && !lives(own)
        && !own.items().isEmpty()) {
      keyed.add(entering(working(own, k), k).key("working"));
    }
    children.addAll(keyed);
    return ui.column(
            new Node.Box<>(Axis.COLUMN, children, Style.empty(), List.of())
                .gap(GAP)
                .maxWidth(COLUMN + 2 * t.space(6))
                .padding(Insets.symmetric(t.space(6), t.space(6)))
                .selectable()
                .lazy())
        .align(Align.CENTER)
        .grow(1)
        .scrollY(ScrollAnchor.END);
  }

  /**
   * What the header holds at its right, before Environment and "…": how much of the model's window
   * the session uses, which opens the overview, and a + menu of what may be added for the agent.
   */
  private static List<Node<Message>> tools(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var a = s.agent();
    var session = a.session();
    var use = ContextUse.of(session.usage(), a.model());
    var usage =
        k.item(
                Kit.Size.SM,
                false,
                List.of(
                    ui.stack(
                        k.icon(Icons.ring(1), 14).color(t.border()),
                        k.icon(Icons.ring(use.fraction()), 14).color(level(use.level(), k))),
                    k.text(ContextUse.tokens(session.usage().context()), Type.XS)
                        .color(t.mutedForeground())))
            .onPress(new WindowMessage.ShowRight())
            .tooltip("Context: " + use.line());
    var add =
        k.iconMenuButton(
            Icons.PLUS,
            at -> (Message) new MenuMessage.Show(new ContextMenu.AddToAgent(), at),
            Kit.Size.XS,
            "Add an MCP server, skill, command, subagent or plugin");
    return List.of(usage, add);
  }

  /** The colour of a context ring that is {@code level} worried. */
  private static Color level(ContextUse.Level level, Kit<Message> k) {
    var t = k.theme();
    return switch (level) {
      case NORMAL -> t.mutedForeground();
      case WARNING -> t.warning();
      case DANGER -> t.destructive();
    };
  }

  /**
   * The Rename Session dialog over the window while it is open: the title in a field, Enter to keep
   * it and Escape to leave it as it was.
   */
  public static Optional<Node<Message>> renameLayer(Studio s, Kit<Message> k) {
    return s.agent().renaming().map(r -> renameDialog(r, k));
  }

  private static Node<Message> renameDialog(Agent.Renaming rename, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    Message cancel = new AgentMessage.CancelRename();
    Message save = new AgentMessage.SaveTitle();
    var panel =
        ui.column(
                k.text("Rename Session", Type.LG).fontWeight(FontWeight.SEMI_BOLD),
                k.input(
                    rename.title(),
                    "Session title",
                    x -> (Message) new AgentMessage.RenameTitle(x),
                    true,
                    Kit.Size.SM),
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

  /** The most characters of a title a session tab shows; the tooltip has it whole. */
  private static final int LONGEST = 24;

  /**
   * The row over the Editor view's agent panel: the open sessions as tabs (what each does now, its
   * title, a close button that puts it away with its file kept), New Session, History, Review, and
   * the choice between the shown session's conversation and its overview.
   */
  private static Node<Message> header(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var a = s.agent();
    boolean several = a.sessions().size() > 1;
    var pills = new ArrayList<Node.Keyed<Message>>();
    for (var session : a.sessions()) {
      boolean shown = session.id().equals(a.session().id());
      var tab = sessionTab(session, shown, several, k);
      pills.add(
          shown
              ? tab.revealed().key("session-tab-" + session.id() + ":shown")
              : tab.key("session-tab-" + session.id()));
    }
    var tabs =
        ui.row(pills)
            .gap(t.space(1))
            .align(Align.CENTER)
            .access(Access.of(Role.TAB_LIST).label("Sessions"))
            .width(0)
            .grow(1)
            .scrollX()
            .clip();
    boolean overview = a.panels().overview();
    var views =
        k.segmented(
            k.segment("Chat", !overview, (Message) new AgentMessage.ShowBeside(false)),
            k.segment("Overview", overview, (Message) new AgentMessage.ShowBeside(true)));
    return ui.row(
            tabs.key("sessions"),
            k.iconButton(Icons.PLUS, new AgentMessage.NewSession(), Kit.Size.SM, "New session")
                .key("new"),
            k.iconMenuButton(
                    Icons.HISTORY,
                    at -> new MenuMessage.Show(new ContextMenu.History(), at),
                    Kit.Size.SM,
                    "History")
                .key("history"),
            k.iconButton(
                    Icons.GIT_PULL_REQUEST,
                    new ReviewMessage.Open(a.session().id()),
                    Kit.Size.SM,
                    "Review the session's changes")
                .key("review"),
            ui.row().width(t.space(1)).key("gap"),
            views.key("views"))
        .gap(t.space(1))
        .align(Align.CENTER)
        .height(t.space(11))
        .padding(Insets.symmetric(0, t.space(2)));
  }

  /**
   * Session {@code s}'s tab: a spinner while it works, a pulsing dot while it waits for the user, a
   * sparkle otherwise; its title cut at {@link #LONGEST}; and, when {@code closable} and it rests,
   * a close button that puts it away, as a middle press does.
   */
  private static Node.Box<Message> sessionTab(
      Session s, boolean shown, boolean closable, Kit<Message> k) {
    var t = k.theme();
    Node<Message> lead =
        switch (s.phase()) {
          case RUNNING -> k.tabSpinner();
          case ASKING -> k.pulse(k.tabDot(t.warning()));
          case IDLE -> k.tabIcon(Icons.SPARKLES, shown);
        };
    var full = title(s);
    var cut =
        full.codePointCount(0, full.length()) > LONGEST
            ? full.substring(0, full.offsetByCodePoints(0, LONGEST - 1)) + "…"
            : full;
    boolean puts = closable && !s.busy();
    Node<Message> trail =
        puts
            ? k.iconButton(Icons.X, new AgentMessage.PutAway(s.id()), Kit.Size.XS, "Close")
            : k.ui().row();
    var tab =
        k.tab(lead, k.tabLabel(cut, shown).noWrap(), shown, trail, new AgentMessage.Select(s.id()))
            .tooltip(full);
    return puts ? tab.onMiddlePress(new AgentMessage.PutAway(s.id())) : tab;
  }

  // ---- the conversation -------------------------------------------------------------------------

  /**
   * The session's conversation, centred in a column at most {@link #COLUMN} wide, its newest line
   * at the end; under it the card of what the agent waits for, its questions or the calls to allow,
   * or the live line while it works.
   */
  private static Node.Box<Message> transcript(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var a = s.agent();
    var session = a.session();
    var children = new ArrayList<Node<Message>>();
    if (session.items().isEmpty()) {
      var folder =
          s.folder()
              .root()
              .map(r -> r.getFileName() == null ? r.toString() : r.getFileName().toString());
      var lines = new ArrayList<Node.Keyed<Message>>();
      lines.add(
          k.heading(
                  folder
                      .map(f -> "What should the agent do in " + f + "?")
                      .orElse("What should the agent do?"),
                  Type.XL)
              .key("heading"));
      lines.add(
          k.muted(
                  "It reads the folder, edits files and runs commands there. You review every"
                      + " change as a diff, and approve edits and commands as the mode below"
                      + " says.")
              .key("about"));
      if (!a.ready()) {
        lines.add(k.muted("Set up a model or a key in Settings › AI to start.").key("ready"));
      }
      children.add(
          ui.column(lines).gap(t.space(2)).padding(Insets.of(t.space(16), 0, 0, 0)).key("empty"));
    }
    children.add(rows(a, session, s.folder().root(), k));
    var asked = QuestionCard.asked(session);
    if (!asked.isEmpty()) {
      children.add(
          entering(QuestionCardView.view(asked, a.cards(), a.draft().isEmpty(), k), k)
              .key("questions"));
    } else if (!session.asking().isEmpty()) {
      children.add(entering(approval(session, k), k).key("asking"));
    } else if (session.phase() == Session.Phase.RUNNING && !lives(session)) {
      children.add(entering(working(session, k), k).key("working"));
    }
    return ui.column(
            new Node.Box<>(Axis.COLUMN, children, Style.empty(), List.of())
                .gap(GAP)
                .maxWidth(COLUMN + 2 * t.space(6))
                .padding(Insets.symmetric(t.space(6), t.space(6)))
                .selectable()
                .lazy())
        .align(Align.CENTER)
        .grow(1)
        .scrollY(ScrollAnchor.END);
  }

  /** A value compared by identity: a look or a set of folds is the same instance frame to frame. */
  private record Same(Object of) {
    @Override
    public boolean equals(Object o) {
      return o instanceof Same(var other) && other == of;
    }

    @Override
    public int hashCode() {
      return System.identityHashCode(of);
    }
  }

  /** What every row of one frame's conversation is drawn from besides its part. */
  private record RowContext(
      String session,
      Session.Phase phase,
      boolean busy,
      Same flipped,
      Same theme,
      Session.Usage usage,
      int size,
      Optional<Path> root) {}

  /**
   * Session {@code s}'s conversation as one split over its parts ({@link Node.Split}), drawn by a
   * lazy column (ADR 0126), so only the rows near the view are drawn and placed: a row per part
   * that shows something or ends a turn; a part its closed turn folds away has none. A part is
   * drawn again only when it is another instance, the {@link RowContext} changed, or it became or
   * stopped being the last; the live group and the sub-agents' card every frame.
   */
  private static Node.Split<Message> rows(Agent a, Session s, Optional<Path> root, Kit<Message> k) {
    var parts = Steps.parts(s.items());
    var newest = parts.isEmpty() ? null : parts.getLast();
    boolean running = s.phase() == Session.Phase.RUNNING;
    boolean anyFlipped = !a.flipped().isEmpty();
    var rows = new ArrayList<Steps.Part>(parts.size());
    boolean folded = false;
    for (var part : parts) {
      if (anyFlipped && part instanceof Steps.One(var at, Session.User _)) {
        folded = !a.open(Agent.turn(s.id(), at), true);
      }
      boolean hidden = folded && Steps.process(part) && !(running && part == newest);
      if ((shows(part) && !hidden) || Turns.ends(s, part.last())) {
        rows.add(part);
      }
    }
    var context =
        new RowContext(
            s.id(),
            s.phase(),
            s.busy(),
            new Same(a.flipped()),
            new Same(k.theme()),
            s.usage(),
            s.items().size(),
            root);
    return k.ui()
        .split(
            rows,
            part -> partKey(s, part),
            context,
            part ->
                part instanceof Steps.Agents
                    || (running && part == newest && part instanceof Steps.Group),
            (part, c) -> row(a, s, part, part == newest, root, k));
  }

  /**
   * A row of the conversation: {@code part} (a request with its turn's head under it), and under
   * the last part of a finished turn its end and what it used.
   */
  private static Node<Message> row(
      Agent a, Session s, Steps.Part part, boolean newest, Optional<Path> root, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    boolean live = s.phase() == Session.Phase.RUNNING && newest;
    var stack = new ArrayList<Node<Message>>(3);
    boolean hidden =
        !live && !a.flipped().isEmpty() && Steps.process(part) && Turns.folded(a, s, part.first());
    if (shows(part) && !hidden) {
      drawPart(part, live, s, a, k).ifPresent(node -> stack.add(node.node()));
      if (part instanceof Steps.One(var at, Session.User _)
          && (at < s.items().size() - 1 || s.busy())) {
        stack.add(turnHead(s, at, a, k));
      }
    }
    if (Turns.ends(s, part.last())) {
      var items = s.items();
      int last = part.last();
      int first = Turns.start(items, last);
      var end =
          turnEnd(s, first, last, root, k).map(n -> entering(n, k).key(s.id() + ":end:" + last));
      var stats = last == items.size() - 1 ? turnStats(s, k) : Optional.<Node<Message>>empty();
      if (end.isPresent() && stats.isPresent()) {
        stack.add(
            ui.row(List.of(end.get(), stats.get().key("stats")))
                .wraps()
                .gap(t.space(3))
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
   * The key of {@code part} in the conversation: a group's first call, else its first item's place.
   */
  private static String partKey(Session s, Steps.Part part) {
    return part instanceof Steps.Group g
        ? Agent.steps(s.id(), g.key())
        : s.id() + ":" + part.first();
  }

  /**
   * Whether {@code part} draws anything: a lone checkpoint, sub-agent or silent tool call does not.
   */
  private static boolean shows(Steps.Part part) {
    return !(part instanceof Steps.One(var _, var item))
        || switch (item) {
          case Session.Tool tool -> Steps.role(tool) != Steps.Role.SILENT;
          case Session.Checkpoint _, Session.Call _, Session.SubAgent _ -> false;
          default -> true;
        };
  }

  /**
   * Whether the newest part of {@code s} is a group of steps the agent is working in: its line is
   * the live one.
   */
  private static boolean lives(Session s) {
    var parts = Steps.parts(s.items());
    return s.phase() == Session.Phase.RUNNING
        && !parts.isEmpty()
        && parts.getLast() instanceof Steps.Group;
  }

  /** {@code part} as drawn, coming in, under its key; nothing for a part that shows nothing. */
  private static Optional<Node.Keyed<Message>> drawPart(
      Steps.Part part, boolean live, Session s, Agent a, Kit<Message> k) {
    var shown =
        switch (part) {
          case Steps.One(var at, var item) -> one(item, at, s, a, k);
          case Steps.Group g -> Optional.of(group(g, live, s, a, k));
          case Steps.Agents agents -> Optional.of(subAgents(agents.agents(), k));
        };
    return shown.map(node -> entering(node, k).key(partKey(s, part)));
  }

  /** {@code part} coming into the conversation: it fades in and rises a few pixels into place. */
  private static Node.Box<Message> entering(Node<Message> part, Kit<Message> k) {
    var box = part instanceof Node.Box<Message> b ? b : k.ui().column(part);
    return box.enter(Motion.rise());
  }

  /** An item that stands alone, as drawn; nothing for what is kept and never shown. */
  private static Optional<Node<Message>> one(
      Session.Item item, int at, Session s, Agent a, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    return Optional.<Node<Message>>ofNullable(
        switch (item) {
          case Session.User(var text) -> request(text, s, at, k);
          case Session.Steer steer -> steer(steer, k);
          case Session.Reply(var _, var text) -> reply(text, k);
          case Session.Thought(var _, var text) -> {
            boolean live = s.busy() && at == s.items().size() - 1;
            var key = Agent.thought(s.id(), at);
            yield thought(text, key, a.open(key, live), live, k);
          }
          case Session.Tool tool when Steps.role(tool) == Steps.Role.SILENT -> null;
          case Session.Tool tool
              when tool.name().equals(Questions.TOOL)
                  && Questions.parse(tool.input()).isPresent() ->
              QuestionCardView.record(tool, k).orElse(null);
          case Session.Tool tool -> toolCard(tool, s, a, false, k);
          case Session.Notice(var text, var error) ->
              k.text(text, Type.SM).color(error ? t.destructive() : t.mutedForeground());
          case Session.Checkpoint _, Session.Call _ -> null;
          case Session.Plan(var todos) -> plan(todos, k);
          case Session.Summary(var text) ->
              card(
                  ui.column(
                          ui.row(
                                  k.icon(Icons.HISTORY, 14).color(t.mutedForeground()),
                                  k.text(
                                          "Conversation compacted. The agent goes on from this"
                                              + " summary:",
                                          Type.XS)
                                      .fontWeight(FontWeight.MEDIUM)
                                      .color(t.mutedForeground()))
                              .gap(t.space(1.5f))
                              .align(Align.CENTER),
                          k.text(text.strip(), Type.SM).color(t.mutedForeground()))
                      .gap(t.space(2))
                      .padding(Insets.all(t.space(3))),
                  k);
          case Session.SubAgent _ -> null;
        });
  }

  /**
   * A request in its bubble on the right, at most 85 % of the column, on the bubble's tint ({@link
   * ChatLook#bubble}); under it quiet icon buttons: copy it, and, when the agent is not working, go
   * back to before it.
   */
  private static Node<Message> request(String text, Session s, int index, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    float share = 0.85f;
    var bubble =
        ui.row(
            ui.row().grow(1 - share),
            ui.row(
                    ui.spacer(),
                    said(text, k)
                        .padding(Insets.symmetric(10, 16))
                        .radius(20)
                        .background(ChatLook.of(t).bubble()))
                .width(0)
                .grow(share));
    var actions = new ArrayList<Node.Keyed<Message>>(3);
    actions.add(ui.spacer().key("space"));
    actions.add(
        k.iconButton(Icons.COPY, new AgentMessage.CopyCode(text), Kit.Size.XS, "Copy").key("copy"));
    if (!s.busy()) {
      actions.add(
          k.iconButton(Icons.UNDO, new AgentMessage.Revert(s.id(), index), Kit.Size.XS, REVERT)
              .key("revert"));
    }
    return ui.column(bubble, ui.row(actions).gap(t.space(0.5f)).align(Align.CENTER))
        .gap(t.space(1));
  }

  /** What the user said, as a request's or a steer's bubble holds it. */
  private static Node.Box<Message> said(String text, Kit<Message> k) {
    var inside = new ArrayList<Node.Keyed<Message>>();
    if (!text.isBlank()) {
      inside.add(k.ui().column(prose(text.strip(), k)).key("text"));
    }
    return k.ui().column(inside).gap(k.theme().space(2));
  }

  /** A steer in its bubble; while the model has not read it, a muted line under it says so. */
  private static Node<Message> steer(Session.Steer steer, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var bubble =
        ui.row(
            ui.spacer(),
            said(steer.text(), k)
                .padding(Insets.symmetric(10, 16))
                .radius(20)
                .background(ChatLook.of(t).bubble())
                .maxWidth(COLUMN * 2 / 3));
    if (steer.delivered()) {
      return bubble;
    }
    var note =
        ui.row(
                ui.spacer(),
                k.pulse(k.icon(Icons.HISTORY, 12).color(t.mutedForeground())),
                k.text("Sending at the next step", Type.XS).color(t.mutedForeground()).noWrap())
            .gap(t.space(1.5f))
            .align(Align.CENTER);
    return ui.column(bubble, note).gap(t.space(1));
  }

  /**
   * Text as paragraphs and lists: lines that start with {@code - }, {@code * } or {@code 1. } are
   * list items, drawn with a bullet (or their number) and a hanging indent, nested by their leading
   * spaces.
   */
  private static Node<Message> prose(String text, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var blocks = new ArrayList<Node<Message>>();
    var para = new StringBuilder();
    for (var line : text.split("\n", -1)) {
      var m = ITEM.matcher(line);
      if (m.matches()) {
        flush(para, blocks, k);
        var marker = m.group(2).matches("[-*•]") ? "•" : m.group(2);
        int depth = m.group(1).replace("\t", "    ").length() / 2;
        blocks.add(
            ui.row(
                    ui.row(k.body(marker).color(t.mutedForeground())).width(t.space(5)),
                    ui.row(words(m.group(3), k)).grow(1))
                .padding(Insets.of(0, 0, 0, t.space(4) * depth)));
      } else if (line.isBlank()) {
        flush(para, blocks, k);
      } else {
        para.append(line).append('\n');
      }
    }
    flush(para, blocks, k);
    if (blocks.size() == 1) {
      return blocks.getFirst();
    }
    var keyed = new ArrayList<Node.Keyed<Message>>();
    for (int i = 0; i < blocks.size(); i++) {
      keyed.add(blocks.get(i).key(i));
    }
    return ui.column(keyed).gap(t.space(1.5f));
  }

  private static void flush(StringBuilder para, List<Node<Message>> blocks, Kit<Message> k) {
    if (!para.toString().isBlank()) {
      blocks.add(words(para.toString().strip(), k));
    }
    para.setLength(0);
  }

  /**
   * A user's words: plain text, or a span between backticks drawn as code, a line break kept. Text
   * with no backtick, or an odd number of them, is one text.
   */
  private static Node<Message> words(String text, Kit<Message> k) {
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
        if (!lines[j].isEmpty()) {
          spans.add(new Markdown.Text(lines[j], false, false, i % 2 == 1, Optional.empty()));
        }
      }
    }
    return MarkdownView.flow(spans, Type.SM, null, look(k), k);
  }

  /**
   * The head of the turn whose request is item {@code at} of {@code s}: muted, what {@link
   * Turns#label} says with a chevron that folds the turn's process away and back ({@link
   * Agent#turn}), over a hairline.
   */
  private static Node<Message> turnHead(Session s, int at, Agent a, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var key = Agent.turn(s.id(), at);
    boolean open = a.open(key, true);
    var label = Turns.label(Turns.newest(s.items(), at) && s.busy(), Optional.empty());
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
            .onPress(new AgentMessage.Flip(key));
    return ui.column(ui.row(head), ui.row().height(1).background(look.hairline()))
        .gap(t.space(2))
        .padding(Insets.of(t.space(2), 0, 0, 0));
  }

  /**
   * Under the last item of a finished turn, a row of quiet buttons: copy what the agent answered,
   * and each file the turn changed as a chip that opens it, with the turn's totals and Review.
   * Empty when the turn neither answered nor changed anything.
   */
  private static Optional<Node<Message>> turnEnd(
      Session s, int first, int last, Optional<Path> root, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var answer = Turns.answer(s.items(), first, last);
    var paths = Turns.changed(s, first, last);
    if (answer.isEmpty() && paths.isEmpty()) {
      return Optional.empty();
    }
    var parts = new ArrayList<Node.Keyed<Message>>();
    if (!answer.isEmpty()) {
      parts.add(
          k.iconButton(Icons.COPY, new AgentMessage.CopyCode(answer), Kit.Size.XS, "Copy")
              .key("copy"));
    }
    if (!paths.isEmpty()) {
      int added = 0;
      int removed = 0;
      for (var p : paths) {
        var n = ChangeCounts.of(s.changes().get(p));
        added += n.added();
        removed += n.removed();
      }
      parts.add(
          ui.row(
                  k.text(
                          paths.size() == 1 ? "1 file changed" : paths.size() + " files changed",
                          Type.XS)
                      .color(t.mutedForeground())
                      .noWrap(),
                  k.text("+" + added, Type.XS).color(t.success()).noWrap(),
                  k.text("−" + removed, Type.XS).color(t.destructive()).noWrap())
              .gap(t.space(1))
              .align(Align.CENTER)
              .padding(Insets.symmetric(0, t.space(1.5f)))
              .key("totals"));
      for (int i = 0; i < Math.min(paths.size(), CHIPS); i++) {
        parts.add(fileChip(paths.get(i), root, k).key("file-" + paths.get(i)));
      }
      parts.add(
          quiet(
                  k,
                  Icons.FILE_CODE,
                  paths.size() > CHIPS ? "Review " + (paths.size() - CHIPS) + " more" : "Review",
                  new ReviewMessage.Open(s.id()))
              .key("review"));
    }
    return Optional.of(ui.row(parts).wraps().gap(t.space(1)).align(Align.CENTER));
  }

  /**
   * A file of a turn as a chip that opens its diff beside the chat in the Agent view, or the file
   * in the editor (ADR 0140).
   */
  private static Node.Box<Message> fileChip(String path, Optional<Path> root, Kit<Message> k) {
    var t = k.theme();
    var name = path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
    var chip =
        k.item(
                Kit.Size.SM,
                false,
                List.of(
                    k.icon(Icons.FILE_CODE, 14).color(t.mutedForeground()),
                    k.text(name, Type.SM).color(t.foreground()).noWrap()))
            .border(1, t.border())
            .tooltip(path);
    return root.isPresent()
        ? chip.onPress(new FilePreviewMessage.Open(path, FilePreview.Mode.DIFF))
        : chip;
  }

  /** A quiet text button: an icon and a label in the muted colour. */
  private static Node.Box<Message> quiet(Kit<Message> k, Icon icon, String label, Message msg) {
    var t = k.theme();
    return k.item(
            Kit.Size.XS,
            false,
            List.of(
                k.icon(icon, 12).color(t.mutedForeground()),
                k.text(label, Type.XS).color(t.mutedForeground()).noWrap()))
        .onPress(msg);
  }

  /** What the newest finished turn of {@code s} used, muted at 12 px beside its end. */
  private static Optional<Node<Message>> turnStats(Session s, Kit<Message> k) {
    int used = s.usage().context();
    if (s.busy() || used == 0) {
      return Optional.empty();
    }
    var muted = ChatLook.of(k.theme()).muted();
    return Optional.of(
        k.ui()
            .row(
                List.of(
                    k.text("Usage " + ContextUse.tokens(used) + " tok", Type.XS)
                        .color(muted)
                        .noWrap()
                        .key("used")))
            .gap(k.theme().space(3))
            .align(Align.CENTER)
            .padding(Insets.symmetric(0, k.theme().space(1.5f))));
  }

  /**
   * The model's thinking as a muted row: its icon, "Thinking" while it is the newest thing a
   * working agent did ({@code live}), else "Thought", and a chevron; a press opens it to its text,
   * muted, under the row.
   */
  private static Node.Box<Message> thought(
      String text, String key, boolean open, boolean live, Kit<Message> k) {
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
            .onPress(new AgentMessage.Flip(key));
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

  /**
   * A group of steps: one muted row, the icon of its first call's kind and what the calls did ("Ran
   * 4 commands, read README.md", with how many failed in the error colour), or while the agent
   * works in the group the live line; a press opens it to a muted row per call and per thought.
   * Open while a call waits for an answer or failed, until the user says otherwise.
   */
  private static Node<Message> group(
      Steps.Group g, boolean live, Session s, Agent a, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var muted = ChatLook.of(t).muted();
    var key = Agent.steps(s.id(), g.key());
    boolean open = a.open(key, Steps.openByDefault(g));
    var line = new ArrayList<Node<Message>>();
    if (live) {
      line.addAll(liveLine(s, k));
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
                .onPress(new AgentMessage.Flip(key)));
    if (!open) {
      return head;
    }
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (int j = 0; j < g.items().size(); j++) {
      switch (g.items().get(j)) {
        case Session.Tool tool when Steps.role(tool) == Steps.Role.CALL ->
            rows.add(toolCard(tool, s, a, true, k).key(tool.call()));
        case Session.Thought(var _, var text) -> {
          var at = Agent.thought(s.id(), g.first() + j);
          rows.add(thought(text, at, a.open(at, false), false, k).key("thought-" + j));
        }
        default -> {}
      }
    }
    return ui.column(head.key("head"), ui.column(rows).gap(t.space(0.5f)).key("rows"))
        .gap(t.space(0.5f));
  }

  /**
   * The line that ends the conversation while the agent works and no group is live: a spinner and
   * what it is doing now in a shimmering label.
   */
  private static Node<Message> working(Session s, Kit<Message> k) {
    var line = liveLine(s, k);
    return k.ui().row(line.get(0), line.get(1)).gap(k.theme().space(2)).align(Align.CENTER);
  }

  /** The live line's parts: a spinner, and what the session does now in a shimmering label. */
  private static List<Node<Message>> liveLine(Session s, Kit<Message> k) {
    var t = k.theme();
    var label =
        k.shimmer(k.text(Turns.doing(s) + "…", Type.SM).color(t.mutedForeground()).maxLines(1))
            .giveUp(1)
            .clip();
    return List.of(k.spinner(14, t.mutedForeground()), label);
  }

  /**
   * A tool call: within a group a muted row (its icon, its tool's name, " · ", what it did; a call
   * that failed in the destructive colour) that opens to its detail; standing alone, a card whose
   * header opens it.
   */
  private static Node<Message> toolCard(
      Session.Tool tool, Session s, Agent a, boolean grouped, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var key = Agent.call(s.id(), tool.call());
    boolean open = a.open(key, grouped ? Steps.rowOpenByDefault(tool) : openByDefault(tool));
    var head = toolHead(tool, open, key, grouped, k);
    if (!open) {
      return grouped ? head : card(ui.column(head), k).clip();
    }
    var body = new ArrayList<Node.Keyed<Message>>();
    body.add(head.key("head"));
    if (grouped) {
      body.addAll(toolParts(tool, k));
      return ui.column(body).padding(Insets.of(0, 0, t.space(1), 0));
    }
    body.add(k.separator().key("rule"));
    body.addAll(toolParts(tool, k));
    return card(ui.column(body), k).clip();
  }

  /**
   * The button of a call on a file that opens it beside the chat in the Agent view, or in the
   * editor (ADR 0140); nothing for a call on no file.
   */
  private static Node<Message> opens(Session.Tool tool, Kit<Message> k) {
    if (Calls.COMMANDS.contains(tool.name()) || tool.path().isBlank()) {
      return k.ui().row();
    }
    return k.iconButton(
        Icons.FILE,
        (Message) new FilePreviewMessage.Open(tool.path(), FilePreview.Mode.FILE),
        Kit.Size.XS,
        "Open file");
  }

  /** Whether a lone call's card shows its detail untouched: while it runs, waits or failed. */
  private static boolean openByDefault(Session.Tool tool) {
    return switch (tool.state()) {
      case RUNNING, ASKING, FAILED -> true;
      case DONE, DENIED -> false;
    };
  }

  /** A call's header row, which opens or closes its detail. */
  private static Node.Box<Message> toolHead(
      Session.Tool tool, boolean open, String key, boolean row, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var chevron =
        k.icon(open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 12).color(t.mutedForeground());
    if (row) {
      var ink = tool.state() == Session.ToolState.FAILED ? t.destructive() : ChatLook.of(t).muted();
      var parts = new ArrayList<Node.Keyed<Message>>();
      parts.add(k.icon(icon(tool), 14).color(ink).key("glyph"));
      parts.add(k.text(Steps.title(tool), Type.SM).color(ink).noWrap().key("name"));
      var what = Calls.did(tool);
      if (!what.isEmpty()) {
        parts.add(k.text("·", Type.SM).color(ink).noWrap().key("dot"));
        var said = k.text(what, Type.SM);
        if (Calls.code(tool) && what.equals(Calls.what(tool))) {
          said = said.fontFamily(t.fonts().mono()).fontSize(t.size(Type.SM) * TOOL_CODE_SCALE);
        }
        parts.add(said.color(ink).maxLines(1).giveUp(1).key("what"));
      }
      if (open) {
        parts.add(chevron.key("open"));
      }
      parts.add(ui.spacer().key("spacer"));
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
          .onPress(new AgentMessage.Flip(key));
    }
    return ui.row(
            List.of(
                chevron.key("chevron"),
                k.icon(icon(tool), 14).key("glyph"),
                k.text(Calls.summary(tool), Type.SM)
                    .color(t.foreground())
                    .maxLines(1)
                    .grow(1)
                    .key("what"),
                badge(tool, k).key("badge"),
                toolState(tool, false, k).key("state")))
        .gap(t.space(2))
        .align(Align.CENTER)
        .height(t.space(9))
        .padding(Insets.symmetric(0, t.space(3)))
        .hover(Style.empty().background(k.hover()))
        .active(Style.empty().background(k.pressed()))
        .transition(Kit.COLORS)
        .onPress(new AgentMessage.Flip(key));
  }

  /**
   * What a call's detail shows: what it worked on (a command after a {@code $}, a path) and the
   * first {@link #CLIP} lines of what it gave back, in the code font.
   */
  private static List<Node.Keyed<Message>> toolParts(Session.Tool tool, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var parts = new ArrayList<Node.Keyed<Message>>();
    var input =
        Calls.COMMANDS.contains(tool.name())
            ? "$ " + Calls.shown(tool.input(), "command").strip()
            : tool.path().isEmpty() ? tool.input() : tool.path();
    if (!input.isBlank()) {
      parts.add(
          ui.row(
                  k.text(input, Type.SM)
                      .fontFamily(t.fonts().mono())
                      .color(t.foreground())
                      .width(0)
                      .grow(1),
                  opens(tool, k),
                  k.iconButton(Icons.COPY, new AgentMessage.CopyCode(input), Kit.Size.XS))
              .gap(t.space(2))
              .align(Align.START)
              .padding(Insets.of(t.space(2), t.space(2), t.space(2), t.space(3)))
              .radius(t.radiusMd())
              .border(1, t.border())
              .key("input"));
    }
    var output = tool.output().strip();
    if (!output.isEmpty()) {
      var lines = output.lines().toList();
      var shown =
          lines.size() <= CLIP
              ? output
              : String.join("\n", lines.subList(0, CLIP))
                  + "\n… "
                  + (lines.size() - CLIP)
                  + " more";
      parts.add(
          ui.row(
                  k.text(shown, Type.XS)
                      .fontFamily(t.fonts().mono())
                      .color(t.mutedForeground())
                      .width(0)
                      .grow(1),
                  k.iconButton(Icons.COPY, new AgentMessage.CopyCode(output), Kit.Size.XS))
              .gap(t.space(2))
              .align(Align.START)
              .padding(Insets.of(t.space(2), t.space(2), t.space(2), t.space(3)))
              .key("output"));
    }
    return parts;
  }

  /** {@code +a −r} from this call's text edit, when it changed lines. */
  private static Node<Message> badge(Session.Tool tool, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var lines =
        switch (tool.name()) {
          case "edit_file" ->
              Diff.lines(
                  Calls.arg(tool.input(), "old_string"), Calls.arg(tool.input(), "new_string"));
          case "write_file" -> Diff.lines("", Calls.arg(tool.input(), "content"));
          default -> List.<Diff.Line>of();
        };
    int added = 0;
    int removed = 0;
    for (var l : lines) {
      switch (l.kind()) {
        case ADDED -> added++;
        case REMOVED -> removed++;
        default -> {}
      }
    }
    if (added == 0 && removed == 0) {
      return ui.row();
    }
    return ui.row(
            k.text("+" + added, Type.XS).color(t.success()),
            k.text("−" + removed, Type.XS).color(t.destructive()))
        .gap(t.space(1));
  }

  /**
   * A call's state mark, keyed by the state, so a change is a new mark. With {@code quiet}, a call
   * that ended well has no mark.
   */
  private static Node<Message> toolState(Session.Tool tool, boolean quiet, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    Node<Message> mark =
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

  /** The icon of a call's kind. */
  static Icon icon(Session.Tool tool) {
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

  /** Sub-agents started one after another, as one card: each with its name, state and task. */
  private static Node<Message> subAgents(List<Session.SubAgent> agents, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var head =
        ui.row(
                k.icon(Icons.BOT, 14).color(ChatLook.of(t).secondary()),
                cardHead("Subagents", k).grow(1),
                k.text(agents.size() == 1 ? "1 subagent" : agents.size() + " subagents", Type.XS)
                    .color(t.mutedForeground())
                    .noWrap())
            .gap(t.space(1.5f))
            .align(Align.CENTER)
            .padding(Insets.symmetric(0, t.space(1.5f)));
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (var agent : agents) {
      rows.add(
          ui.column(
                  ui.row(
                          k.text(agent.label(), Type.SM).color(t.foreground()).grow(1),
                          k.text(agent.state().name().toLowerCase(Locale.ROOT), Type.XS)
                              .color(t.mutedForeground())
                              .noWrap())
                      .gap(t.space(1))
                      .align(Align.CENTER),
                  k.text(agent.task(), Type.XS).color(t.mutedForeground()).maxLines(2))
              .gap(t.space(0.5f))
              .padding(Insets.symmetric(t.space(1), t.space(1.5f)))
              .key(agent.id()));
    }
    return card(
        ui.column(head, ui.column(rows).gap(t.space(0.5f)))
            .gap(t.space(2))
            .padding(Insets.all(t.space(2))),
        k);
  }

  /** The agent's plan: each step with a mark for done, in progress or to do. */
  private static Node<Message> plan(List<Todo> todos, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    long done = todos.stream().filter(x -> x.state() == Todo.State.DONE).count();
    var rows = new ArrayList<Node.Keyed<Message>>();
    int i = 0;
    for (var todo : todos) {
      Node<Message> mark =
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
    return card(
        ui.column(
                ui.row(
                        k.icon(Icons.LIST, 14).color(ChatLook.of(t).secondary()),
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

  /** What the run waits for: the calls it asks about, and Allow or Deny for all of them. */
  private static Node<Message> approval(Session s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var previews = new ArrayList<Node.Keyed<Message>>();
    for (var tool : s.asking()) {
      var input =
          Calls.COMMANDS.contains(tool.name())
              ? "$ " + Calls.shown(tool.input(), "command")
              : tool.path();
      var parts = new ArrayList<Node.Keyed<Message>>();
      parts.add(
          ui.row(
                  k.icon(icon(tool), 15),
                  k.text(Calls.summary(tool), Type.SM)
                      .fontWeight(FontWeight.MEDIUM)
                      .color(t.foreground())
                      .maxLines(1)
                      .grow(1))
              .gap(t.space(2))
              .align(Align.CENTER)
              .key("head"));
      if (!input.isBlank()) {
        parts.add(
            k.text(input, Type.XS)
                .fontFamily(t.fonts().mono())
                .color(t.mutedForeground())
                .maxLines(6)
                .key("input"));
      }
      previews.add(ui.column(parts).gap(t.space(2)).key(tool.call()));
    }
    var buttons =
        ui.row(
                k.button("Allow", (Message) new AgentMessage.Allow(true)),
                k.button("Deny", (Message) new AgentMessage.Allow(false), Kit.Variant.GHOST),
                ui.spacer())
            .gap(t.space(2))
            .align(Align.CENTER);
    return card(
        ui.column(
                toned(cardHead("The agent wants to:", k), t.warning(), k),
                ui.column(previews).gap(t.space(3)),
                buttons)
            .gap(t.space(3))
            .padding(Insets.all(t.space(4))),
        k);
  }

  // ---- the chat's one card ----------------------------------------------------------------------

  /**
   * {@code box} as the chat's one style of card: the plan, sub-agents, approvals, questions,
   * summaries. Radius {@link #CARD_RADIUS}, a {@link #HAIRLINE} ring ({@link ChatLook#hairline}),
   * no fill of its own.
   */
  static Node.Box<Message> card(Node.Box<Message> box, Kit<Message> k) {
    return box.radius(CARD_RADIUS).border(HAIRLINE, ChatLook.of(k.theme()).hairline());
  }

  /** A card's head: 13 px, medium, in the secondary ink ({@link ChatLook#secondary}). */
  static Node.Text<Message> cardHead(String text, Kit<Message> k) {
    var t = k.theme();
    return k.text(text, Type.SM)
        .fontSize(13 * t.textScale())
        .fontWeight(FontWeight.MEDIUM)
        .color(ChatLook.of(t).secondary());
  }

  /**
   * A card's {@code head} with its tone: a small mark of {@code tone} beside it, in place of a
   * coloured border.
   */
  static Node.Box<Message> toned(Node<Message> head, Color tone, Kit<Message> k) {
    var ui = k.ui();
    return ui.row(ui.row().width(6).height(6).radius(3).background(tone), head)
        .gap(k.theme().space(2))
        .align(Align.CENTER);
  }

  // ---- the answer -------------------------------------------------------------------------------

  /**
   * What the agent said, read as Markdown on the chat's 24 px line: prose that wraps, headings,
   * lists, quotes, code and links, a link opening as the editor's own do.
   */
  public static Node<Message> reply(String text, Kit<Message> k) {
    var ui = k.ui();
    if (text.isBlank()) {
      return ui.column();
    }
    var blocks = BLOCKS.get(text, Markdown::read);
    if (blocks.isEmpty()) {
      return ui.column(k.text(text, Type.SM).lineHeight(LEADING)).selectable();
    }
    return MarkdownView.blocks(blocks, look(k), k);
  }

  /** How the chat draws Markdown: 14 px on its 24 px line, code blocks that copy when pressed. */
  private static MarkdownView.Look look(Kit<Message> k) {
    return new MarkdownView.Look(
        Type.SM, (f, i) -> code(f, k), target -> (Message) new LspMessage.OpenLink(target), PROSE);
  }

  /**
   * A fenced block of a reply, in the code font on a ground of its own; pressing it copies it, as a
   * copy button would.
   */
  private static Node<Message> code(Markdown.Fence f, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    int lines = Math.max(1, f.text().split("\n", -1).length);
    var editor =
        ui.editor(f.text(), x -> (Message) new AgentMessage.CopyCode(f.text()))
            .label(
                f.language().isBlank() ? "Code, press to copy" : f.language() + ", press to copy")
            .readOnly(true)
            .lineNumbers(false)
            .style(
                Style.empty()
                    .fontFamily(t.fonts().mono())
                    .fontSize(CODE)
                    .lineHeight(CODE_LINE)
                    .height(lines * CODE * CODE_LINE + 2));
    var head =
        f.language().isBlank()
            ? ui.column()
            : ui.row(k.text(f.language(), Type.XS).color(t.mutedForeground()))
                .align(Align.CENTER)
                .padding(Insets.of(t.space(1.5f), t.space(3), 0, t.space(3)));
    return ui.column(
            head,
            ui.column(editor).padding(Insets.of(t.space(1), t.space(2), t.space(1), t.space(2))))
        .radius(t.radiusMd())
        .border(1, t.border())
        .background(t.muted().withAlpha(0.45f))
        .clip();
  }

  // ---- the composer -----------------------------------------------------------------------------

  /**
   * The composer: a rounded box on the page with a hairline ring and a soft shadow, holding what is
   * typed (its placeholder muted under it) and one row: a round +, the mode as a chip, then the
   * model and effort chips, the context ring and a round send in the accent, Stop while the turn
   * runs. Under the box, centred and muted, the session's turns, tokens and cache hits.
   */
  private static Node<Message> composer(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var a = s.agent();
    var session = a.session();
    var look = ChatLook.of(t);
    var editor =
        ui.editor(a.draft(), x -> (Message) new AgentMessage.Draft(x))
            .label("Message")
            .lineNumbers(false)
            .lists(true)
            .wrap(true)
            .onSubmit(new AgentMessage.Send())
            .captures(keys(s))
            .style(
                Style.empty()
                    .fontFamily(t.fonts().sans())
                    .fontSize(TEXT)
                    .lineHeight(LINE)
                    .color(t.foreground())
                    .maxHeight(MAX_LINES * TEXT * LINE + 4));
    var hint =
        !a.draft().isEmpty()
            ? ""
            : session.busy()
                ? "Message the agent as it works · " + queueKeys(s) + " to queue"
                : "Ask the agent to do something…";
    Node<Message> field =
        ui.stack(
            ui.column(k.text(hint, Type.SM).fontSize(TEXT).color(t.mutedForeground()).maxLines(1))
                .padding(Insets.of(1, 0, 0, TEXT * 0.6f))
                .height(TEXT * LINE + 4),
            editor.key("composer-text"));
    var plus =
        k.iconMenuButton(
                Icons.PLUS,
                at -> (Message) new MenuMessage.Show(new ContextMenu.Plus(), at),
                Kit.Size.DEFAULT,
                "Add Files, Commands and More")
            .radius(t.radiusPill())
            .border(HAIRLINE, look.hairline());
    var mode =
        k.item(
                Kit.Size.DEFAULT,
                false,
                List.of(
                    k.icon(modeIcon(session.mode()), 14).color(look.secondary()),
                    chip(modeName(session.mode()), k),
                    k.icon(Icons.CHEVRON_DOWN, 12).color(look.secondary())))
            .onPressAt(at -> (Message) new MenuMessage.Show(new ContextMenu.ModePick(), at));
    var model =
        k.item(
                Kit.Size.DEFAULT,
                false,
                List.of(
                    chip(modelName(a.model()), k),
                    k.icon(Icons.CHEVRON_DOWN, 12).color(look.secondary())))
            .onPressAt(at -> (Message) new AiMessage.PickModel(at));
    var effort =
        k.item(
                Kit.Size.DEFAULT,
                false,
                List.of(
                    chip(effortLabel(a.effort()), k),
                    k.icon(Icons.CHEVRON_DOWN, 12).color(look.secondary())))
            .onPressAt(at -> (Message) new MenuMessage.Show(new ContextMenu.ComposerEffort(), at))
            .giveUp(1)
            .clip();
    float cell = k.metrics(Kit.Size.DEFAULT).height();
    boolean empty = a.draft().isBlank();
    var button =
        session.busy()
            ? send(Icons.SQUARE, new AgentMessage.Stop(), "Stop", false, cell, look, k)
            : send(Icons.ARROW_UP, new AgentMessage.Send(), "Send", empty, cell, look, k);
    var send =
        ui.row(
            List.of(
                button
                    .enter(Motion.swap())
                    .exit(Motion.leave(Motion.swap()))
                    .key(session.busy() ? "stop" : "send")));
    var tools =
        ui.row(
                List.of(
                    plus.key("plus"),
                    mode.key("mode"),
                    ui.spacer().key("space"),
                    model.key("model"),
                    effort.key("effort"),
                    ring(s, cell, k).key("ring"),
                    send.key("send")))
            .gap(t.space(1))
            .align(Align.CENTER)
            .height(cell);
    float inset = t.space(2.5f);
    var box =
        ui.column(
                ui.column(field).padding(Insets.symmetric(0, t.space(1))).key("text"),
                tools.key("tools"))
            .gap(t.space(2))
            .maxWidth(COMPOSER_WIDE)
            .padding(Insets.of(t.space(3), inset, inset, inset))
            .radius(COMPOSER_RADIUS)
            .border(HAIRLINE, look.hairline())
            .background(look.composer())
            .shadow(look.shadow());
    var parts = new ArrayList<Node.Keyed<Message>>(4);
    TimelineView.pill(s, k).ifPresent(pill -> parts.add(pill.key("plan-pill")));
    waiting(s, k).ifPresent(line -> parts.add(line.key("queue")));
    parts.add(
        ui.column(List.of(box.key("box")))
            .gap(t.space(2))
            .maxWidth(COMPOSER_WIDE)
            .key("composing"));
    parts.add(
        ui.row(k.text(Turns.stats(session), Type.XS).color(look.muted()).maxLines(1))
            .height(t.space(5))
            .align(Align.CENTER)
            .key("stats"));
    return ui.column(parts)
        .gap(t.space(1.5f))
        .align(Align.CENTER)
        .padding(Insets.of(0, t.space(6), t.space(1), t.space(6)));
  }

  /**
   * What waits above the composer in the session shown, one row each: those waiting to steer first,
   * marked {@link #STEER_LABEL}, then those waiting for the turn's end, the first "Next", the rest
   * "Queued"; each with a pencil that takes it into the composer and an X that takes it back. Empty
   * when nothing waits.
   */
  private static Optional<Node.Box<Message>> waiting(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var a = s.agent();
    var id = a.session().id();
    int steers = a.waiting().steers(id).size();
    var waiting = new ArrayList<>(a.waiting().steers(id));
    waiting.addAll(a.waiting().queue(id));
    if (waiting.isEmpty()) {
      return Optional.empty();
    }
    var rows = new ArrayList<Node.Keyed<Message>>();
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
                  k.iconButton(Icons.PENCIL, new AgentMessage.EditQueued(id, i), Kit.Size.XS),
                  k.iconButton(Icons.X, new AgentMessage.Unqueue(id, i), Kit.Size.XS))
              .gap(t.space(2))
              .align(Align.CENTER)
              .padding(Insets.symmetric(t.space(1), t.space(3)))
              .radius(t.radiusMd())
              .background(t.muted())
              .key("queued-" + i));
    }
    return Optional.of(ui.column(rows).gap(t.space(1)).maxWidth(COMPOSER_WIDE - 20));
  }

  /** A chip of the composer's tool row: 13 px, medium, in the secondary ink. */
  private static Node.Text<Message> chip(String text, Kit<Message> k) {
    return cardHead(text, k).maxLines(1);
  }

  /**
   * The composer's round button of {@code side} in the accent, its {@code icon} in white: send, or
   * stop while the turn runs; faded while there is nothing to send ({@code faded}).
   */
  private static Node.Box<Message> send(
      Icon icon,
      Message press,
      String tooltip,
      boolean faded,
      float side,
      ChatLook look,
      Kit<Message> k) {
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
   * How full the model's window is, as a ring coloured by how worried to look, its count in the
   * tooltip; pressed, the usage menu ({@link ContextMenu.Usage}). A square like the buttons beside
   * it, {@code cell} on a side.
   */
  private static Node<Message> ring(Studio s, float cell, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var a = s.agent();
    var use = ContextUse.of(a.session().usage(), a.model());
    var color =
        switch (use.level()) {
          case NORMAL -> t.mutedForeground();
          case WARNING -> t.warning();
          case DANGER -> t.destructive();
        };
    return k.quiet(
            ui.row(
                    ui.spacer(),
                    ui.stack(
                        k.icon(Icons.ring(1), 16).color(t.border()),
                        k.icon(Icons.ring(use.fraction()), 16).color(color)),
                    ui.spacer())
                .align(Align.CENTER)
                .width(cell)
                .height(cell)
                .radius(k.metrics(Kit.Size.DEFAULT).radius()))
        .onPressAt(at -> (Message) new MenuMessage.Show(new ContextMenu.Usage(), at))
        .tooltip("Context: " + use.line());
  }

  /**
   * The keys the composer takes: ⌘↩ queues the request for the turn's end ({@link
   * AgentMessage.Queue}); while it is empty and the agent asks questions, the card's ({@link
   * QuestionCardView#composerKeys}) instead.
   */
  private static Map<String, Message> keys(Studio s) {
    var keys = new HashMap<String, Message>();
    keys.put("mod-enter", new AgentMessage.Queue());
    var asked = QuestionCard.asked(s.agent().session());
    if (!asked.isEmpty() && s.agent().draft().isEmpty()) {
      keys.putAll(QuestionCardView.composerKeys(asked.getFirst().call()));
    }
    return Map.copyOf(keys);
  }

  /**
   * What a request waiting to steer says above the composer: it goes in once the agent waits on a
   * call.
   */
  public static final String STEER_LABEL = "At the next step";

  /**
   * The keys that queue a request instead of steering with it, as the platform writes them ({@code
   * ⌘↩}).
   */
  static String queueKeys(Studio s) {
    return Keymap.Keys.parse("mod-enter").label(s.commands().platform());
  }

  /** What the mode chip and its menu call {@code mode}. */
  public static String modeName(Session.Mode mode) {
    return switch (mode) {
      case ASK -> "Ask before edits";
      case ACCEPT_EDITS -> "Edit automatically";
      case PLAN -> "Plan mode";
      case AUTO -> "Auto";
    };
  }

  /** What the mode lets the agent do, in a line. */
  public static String modeDetail(Session.Mode mode) {
    return switch (mode) {
      case ASK -> "Reads freely; asks before edits and commands";
      case ACCEPT_EDITS -> "Edits files; asks before commands";
      case PLAN -> "Reads and plans; changes nothing";
      case AUTO -> "Edits and runs commands without asking";
    };
  }

  /** The mode's icon. */
  public static Icon modeIcon(Session.Mode mode) {
    return switch (mode) {
      case ASK -> Icons.HAND;
      case ACCEPT_EDITS -> Icons.PENCIL;
      case PLAN -> Icons.LIST;
      case AUTO -> Icons.ZAP;
    };
  }

  /** {@code claude-sonnet-5-5} as "Sonnet 5.5"; other names as they are; none as "No model". */
  static String modelName(String model) {
    var m = CLAUDE.matcher(model);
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

  /** What the effort chip calls {@code e}, in a word. */
  public static String effortLabel(AgentSettings.Effort e) {
    return e == AgentSettings.Effort.EXTRA ? "X-High" : e.label();
  }

  private static String title(Session session) {
    var title = session.title().strip();
    if (!title.isEmpty()) {
      return title;
    }
    return session.id().toUpperCase(Locale.ROOT);
  }
}
