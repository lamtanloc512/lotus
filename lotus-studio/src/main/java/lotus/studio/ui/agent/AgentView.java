package lotus.studio.ui.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.api.Align;
import lotus.api.Cursor;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.ContextUse;
import lotus.studio.domain.agent.QuestionCard;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.markdown.Markdown;
import lotus.studio.domain.markdown.Memo;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.review.ReviewMessage;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.ui.markdown.MarkdownView;

/**
 * The sessions with the coding agent, in a panel beside the editor: whose session it is and the
 * others it may switch to, the transcript (what the user asked, what the agent said, what it did,
 * and what went wrong), and the composer with the mode the next request runs in and Send. Only the
 * rows in view are drawn, so a frame costs the same however long the conversation is. Pure view.
 */
public final class AgentView {

  private AgentView() {}

  /** How wide the panel is, before a splitter sizes it. */
  public static final float WIDTH = 420;

  /** The size a fenced code block is drawn at, and the line height over it. */
  private static final float CODE = 13;

  private static final float CODE_LINE = 1.5f;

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
    var parts = new ArrayList<Node.Keyed<Message>>();
    parts.add(header(s, k).key("agent-header"));
    parts.add(transcript(s, k).grow(1).key("agent-transcript"));
    var asked = QuestionCard.asked(s.agent().session());
    if (!asked.isEmpty()) {
      parts.add(
          QuestionCardView.view(asked, s.agent().cards(), s.agent().draft().isEmpty(), k)
              .key("agent-question"));
    } else {
      s.agent().session().asking().stream()
          .findFirst()
          .ifPresent(call -> parts.add(asking(s, k).key("agent-asking")));
    }
    parts.add(composer(s, k).key("agent-composer"));
    var panel =
        k.ui()
            .column(parts)
            .gap(k.theme().space(2))
            .padding(Insets.symmetric(k.theme().space(2), k.theme().space(2)))
            .width(WIDTH)
            .background(k.theme().background())
            .border(1, k.theme().border());
    return Optional.of(panel.key("agent"));
  }

  /** Whose session it is, a pill per other session, and New Session. */
  private static Node<Message> header(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var a = s.agent();
    var pills = new ArrayList<Node.Keyed<Message>>();
    if (a.sessions().size() > 1) {
      for (var session : a.sessions()) {
        pills.add(
            k.segment(
                    title(session),
                    session.id().equals(a.session().id()),
                    new AgentMessage.Select(session.id()))
                .key(session.id()));
      }
    }
    var first =
        ui.row(
                k.muted("Agent"),
                ui.spacer(),
                k.iconButton(
                    Icons.GIT_PULL_REQUEST,
                    new ReviewMessage.Open(a.session().id()),
                    Kit.Size.XS,
                    "Review the session's changes"),
                k.iconButton(Icons.PLUS, new AgentMessage.NewSession(), Kit.Size.XS, "New session"))
            .gap(t.space(2))
            .align(Align.CENTER);
    return pills.isEmpty()
        ? first
        : ui.column(first, ui.row(pills).gap(t.space(1))).gap(t.space(1));
  }

  /** The session's transcript, its newest line at the end. */
  private static Node.Box<Message> transcript(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var session = s.agent().session();
    if (session.items().isEmpty()) {
      return ui.column(
              k.muted(
                  s.agent().ready()
                      ? "Ask the agent to change something in the folder."
                      : "Choose a model in Settings to start."))
          .padding(Insets.symmetric(t.space(2), 0));
    }
    var rows = new ArrayList<Node.Keyed<Message>>();
    var items = session.items();
    for (int i = 0; i < items.size(); i++) {
      rows.add(item(items.get(i), k).key(session.id() + ":" + i));
    }
    return ui.column(
            ui.column(rows).gap(t.space(2)).padding(Insets.of(0, t.space(2), 0, 0)).windowed())
        .scrollY();
  }

  /** One line of the transcript, drawn by what it is. */
  private static Node<Message> item(Session.Item item, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    return switch (item) {
      case Session.User(var text) ->
          ui.column(k.text(text, Type.SM))
              .background(t.fieldBackground())
              .radius(t.radiusMd())
              .padding(Insets.symmetric(t.space(1.5f), t.space(2)))
              .selectable();
      case Session.Steer(var id, var text, var delivered) ->
          ui.column(k.muted((delivered ? "Sent: " : "Waiting to be read: ") + text)).selectable();
      case Session.Reply(var block, var text) -> reply(text, k);
      case Session.Thought(var block, var text) ->
          ui.column(k.muted(text))
              .background(t.muted())
              .radius(t.radiusMd())
              .padding(Insets.symmetric(t.space(1), t.space(2)));
      case Session.Tool tool when QuestionCardView.record(tool, k).isPresent() ->
          QuestionCardView.record(tool, k).orElseThrow();
      case Session.Tool(var call, var name, var input, var path, var state, var output) ->
          ui.column(
                  ui.row(k.text(name, Type.SM), ui.spacer(), k.muted(state(state))).gap(t.space(1)),
                  k.muted(path.isEmpty() ? input : path))
              .gap(t.space(1))
              .border(1, t.border())
              .radius(t.radiusMd())
              .padding(Insets.symmetric(t.space(1.5f), t.space(2)));
      case Session.Notice(var text, var error) -> ui.column(k.muted(text));
      case Session.Plan(var todos) ->
          ui.column(k.muted("Plan, " + todos.size() + " steps"))
              .border(1, t.border())
              .radius(t.radiusMd())
              .padding(Insets.symmetric(t.space(1.5f), t.space(2)));
      case Session.Summary(var text) -> ui.column(k.muted("Earlier in this session: " + text));
      case Session.Checkpoint checkpoint -> ui.column();
      case Session.Call call -> ui.column();
      case Session.SubAgent sub ->
          ui.column(
                  ui.row(k.text(sub.name(), Type.SM), ui.spacer(), k.muted(sub.state().name()))
                      .gap(t.space(1)),
                  k.muted(sub.task()))
              .gap(t.space(1))
              .border(1, t.border())
              .radius(t.radiusMd())
              .padding(Insets.symmetric(t.space(1.5f), t.space(2)));
    };
  }

  /**
   * What the agent said, read as Markdown: prose that wraps, headings, lists, quotes, code and
   * links, a link opening as the editor's own do.
   */
  private static Node<Message> reply(String text, Kit<Message> k) {
    var ui = k.ui();
    if (text.isBlank()) {
      return ui.column();
    }
    var blocks = BLOCKS.get(text, Markdown::read);
    if (blocks.isEmpty()) {
      return ui.column(k.text(text, Type.SM)).selectable();
    }
    var look =
        new MarkdownView.Look(
            Type.SM,
            (f, i) -> code(f, k),
            target -> (Message) new LspMessage.OpenLink(target),
            Style.empty());
    return ui.column(MarkdownView.blocks(blocks, look, k)).selectable();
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

  private static String state(Session.ToolState state) {
    return switch (state) {
      case RUNNING -> "running";
      case ASKING -> "asks you";
      case DONE -> "done";
      case FAILED -> "failed";
      case DENIED -> "not allowed";
    };
  }

  /** What the run waits for: the calls it asks about, and Allow or Deny for all of them. */
  private static Node<Message> asking(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var caller = s.agent().session().asking();
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (var call : caller) {
      rows.add(
          ui.row(
                  k.text(call.name(), Type.SM),
                  ui.spacer(),
                  k.muted(call.path().isEmpty() ? "" : call.path()))
              .gap(t.space(1))
              .key(call.call()));
    }
    return ui.column(
            ui.row(k.text("May the agent run these?", Type.SM)).gap(t.space(1)).align(Align.CENTER),
            ui.column(rows).gap(t.space(1)),
            ui.row(
                    ui.spacer(),
                    k.button("Deny", (Message) new AgentMessage.Allow(false)),
                    k.button("Allow", (Message) new AgentMessage.Allow(true)))
                .gap(t.space(1)))
        .gap(t.space(1))
        .background(t.muted())
        .radius(t.radiusMd())
        .border(1, t.border())
        .padding(Insets.symmetric(t.space(1.5f), t.space(2)));
  }

  /**
   * What is typed, the mode it will run in, the model and how hard it thinks (pressed: the AI
   * settings, where both are chosen), and Send while it can.
   */
  private static Node<Message> composer(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var a = s.agent();
    var modes = new ArrayList<Node.Keyed<Message>>();
    for (var mode : Session.Mode.values()) {
      modes.add(
          k.segment(label(mode), mode == a.mode(), new AgentMessage.ModePicked(mode))
              .key(mode.name()));
    }
    var model =
        k.button(
                a.model().isBlank() ? "Choose a model" : a.model() + " · " + thinking(a.effort()),
                new SettingsMessage.ShowAt(Setting.Section.MODEL),
                Kit.Variant.GHOST)
            .key("agent-model");
    var busy = a.session().busy();
    var send =
        k.iconButton(
                busy ? Icons.X : Icons.ARROW_UP,
                (Message) (busy ? new AgentMessage.Stop() : new AgentMessage.Send()),
                Kit.Size.SM,
                busy ? "Stop" : "Send")
            .cursor(Cursor.HAND);
    return ui.column(
            ui.row(modes).gap(t.space(1)),
            ui.row(
                    plus(k).key("agent-plus"),
                    model,
                    ui.spacer(),
                    k.text(a.ready() ? "" : "no key yet", Type.XS).color(t.mutedForeground()),
                    ring(s, k).key("agent-ring"))
                .gap(t.space(1))
                .align(Align.CENTER),
            ui.row(
                    ui.editor(a.draft(), x -> (Message) new AgentMessage.Draft(x))
                        .lineNumbers(false)
                        .captures(keys(s))
                        .grow(1),
                    send)
                .gap(t.space(1))
                .align(Align.END))
        .gap(t.space(1))
        .border(1, t.border())
        .radius(t.radiusMd())
        .padding(Insets.symmetric(t.space(1.5f), t.space(2)));
  }

  /** The + button, which opens what may be added to the request ({@link ContextMenu.Plus}). */
  private static Node<Message> plus(Kit<Message> k) {
    return k.iconMenuButton(
        Icons.PLUS,
        at -> (Message) new MenuMessage.Show(new ContextMenu.Plus(), at),
        Kit.Size.SM,
        "Add Files, Commands and More");
  }

  /**
   * How full the model's window is, as a ring coloured by how worried to look, its count in the
   * tooltip; pressed, the usage menu ({@link ContextMenu.Usage}).
   */
  private static Node<Message> ring(Studio s, Kit<Message> k) {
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
    float cell = k.metrics(Kit.Size.SM).height();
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
                .radius(k.metrics(Kit.Size.SM).radius()))
        .onPressAt(at -> (Message) new MenuMessage.Show(new ContextMenu.Usage(), at))
        .tooltip("Context: " + use.line());
  }

  /**
   * The keys the composer hands on: while it is empty and the agent asks questions, the card's
   * ({@link QuestionCardView#composerKeys}).
   */
  private static Map<String, Message> keys(Studio s) {
    var asked = QuestionCard.asked(s.agent().session());
    return asked.isEmpty() || !s.agent().draft().isEmpty()
        ? Map.of()
        : QuestionCardView.composerKeys(asked.getFirst().call());
  }

  /** How the effort reads in the composer. */
  private static String thinking(AgentSettings.Effort effort) {
    return switch (effort) {
      case LOW -> "Low";
      case MEDIUM -> "Medium";
      case HIGH -> "High";
      case EXTRA -> "Extra";
      case MAX -> "Max";
      case ULTRA -> "Ultra";
    };
  }

  private static String label(Session.Mode mode) {
    return switch (mode) {
      case ASK -> "Ask";
      case ACCEPT_EDITS -> "Edits";
      case PLAN -> "Plan";
      case AUTO -> "Auto";
    };
  }

  private static String title(Session session) {
    var title = session.title().strip();
    if (!title.isEmpty()) {
      return title;
    }
    return session.id().toUpperCase(Locale.ROOT);
  }
}
