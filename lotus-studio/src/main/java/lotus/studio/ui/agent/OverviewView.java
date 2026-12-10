package lotus.studio.ui.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import lotus.agent.Session;
import lotus.agent.Todo;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.ContextUse;
import lotus.studio.domain.window.WindowMessage;

/**
 * The Agent view's right-hand panel, the session's overview: an Overview tab over the session in
 * numbers (how full the model's window is, its id, the model and effort, the mode, its requests and
 * tool calls, what it wrote, the files it changed) and, once it made one, its newest plan with each
 * step's mark. Pure view.
 */
public final class OverviewView {

  private OverviewView() {}

  /** The panel for {@code s}. */
  public static Node.Box<Message> panel(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var session = s.agent().session();
    var sections = new ArrayList<Node.Keyed<Message>>();
    sections.add(section(k, "Session", "", facts(s, k)).key("session"));
    plan(session)
        .ifPresent(
            todos -> sections.add(section(k, "Plan", count(todos), steps(todos, k)).key("plan")));
    var strip =
        ui.row(
                k.tab(
                        k.tabIcon(Icons.LIST, true),
                        "Overview",
                        true,
                        false,
                        ui.row(),
                        (Message) new WindowMessage.ShowRight())
                    .key("overview"))
            .gap(t.space(1))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(2), t.space(2)));
    return ui.column(
            strip.key("strip"),
            k.separator().key("rule"),
            ui.column(sections).scrollY().grow(1).height(0).clip().key("sections"))
        .background(t.background());
  }

  /** A section: its head (a mark, its title and a count), then its body. */
  private static Node.Box<Message> section(
      Kit<Message> k, String title, String count, Node<Message> body) {
    var ui = k.ui();
    var t = k.theme();
    var head =
        ui.row(
                k.icon(Icons.CHEVRON_DOWN, 12).color(t.mutedForeground()),
                k.text(title, Type.XS)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.foreground())
                    .noWrap(),
                k.text(count, Type.XS).color(t.mutedForeground()).maxLines(1).grow(1))
            .gap(t.space(1.5f))
            .align(Align.CENTER)
            .height(k.metrics(Kit.Size.SM).height())
            .padding(Insets.symmetric(t.space(1), t.space(4)));
    return ui.column(
            head, ui.column(body).padding(Insets.of(0, t.space(4), t.space(3), t.space(4))))
        .background(t.background());
  }

  /** The session as label and value, row by row, under the bar of how full its window is. */
  private static Node<Message> facts(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var a = s.agent();
    var session = a.session();
    var use = ContextUse.of(session.usage(), a.model());
    int requests = 0;
    int tools = 0;
    for (var item : session.items()) {
      switch (item) {
        case Session.User _ -> requests++;
        case Session.Tool _ -> tools++;
        default -> {}
      }
    }
    int changed = session.changes().size();
    var facts = new LinkedHashMap<String, String>();
    facts.put(
        "Model",
        AgentView.modelName(a.model()) + "  ·  " + AgentView.effortLabel(a.effort()) + " effort");
    facts.put("Mode", AgentView.modeName(session.mode()));
    facts.put(
        "Turns",
        requests
            + (requests == 1 ? " request" : " requests")
            + "  ·  "
            + tools
            + (tools == 1 ? " tool call" : " tool calls"));
    facts.put("Output", ContextUse.tokens(session.usage().output()) + " tokens written");
    facts.put("Files", changed == 0 ? "None changed" : changed + " changed");
    var rows = new ArrayList<Node.Keyed<Message>>();
    float used = (float) use.fraction();
    var color =
        switch (use.level()) {
          case NORMAL -> t.mutedForeground();
          case WARNING -> t.warning();
          case DANGER -> t.destructive();
        };
    rows.add(
        ui.column(
                ui.row(
                    k.text("Context", Type.XS).color(t.mutedForeground()).grow(1),
                    k.text(
                            use.line()
                                + (use.known() && use.counted()
                                    ? "  ·  " + use.percent() + "%"
                                    : ""),
                            Type.XS)
                        .color(t.foreground())
                        .noWrap()),
                ui.row(
                        ui.row().width(0).grow(used).background(color),
                        ui.row().width(0).grow(1 - used))
                    .height(4)
                    .radius(2)
                    .background(t.muted())
                    .clip())
            .gap(t.space(1.5f))
            .key("context"));
    rows.add(
        ui.row(
                label("Session", k),
                k.text(session.id(), Type.XS)
                    .color(t.foreground())
                    .fontFamily(t.fonts().mono())
                    .maxLines(1)
                    .grow(1),
                k.iconButton(
                    Icons.COPY,
                    new AgentMessage.CopyCode(session.id()),
                    Kit.Size.XS,
                    "Copy the session's id"))
            .align(Align.CENTER)
            .key("session-id"));
    for (var e : facts.entrySet()) {
      rows.add(
          ui.row(label(e.getKey(), k), k.text(e.getValue(), Type.XS).color(t.foreground()).grow(1))
              .align(Align.START)
              .key(e.getKey()));
    }
    return ui.column(rows).gap(t.space(2.5f));
  }

  private static Node<Message> label(String text, Kit<Message> k) {
    var t = k.theme();
    return k.text(text, Type.XS).color(t.mutedForeground()).width(t.space(16));
  }

  /** The steps of the newest plan {@code s} made, or empty while it made none. */
  static Optional<List<Todo>> plan(Session s) {
    var items = s.items();
    for (int i = items.size() - 1; i >= 0; i--) {
      if (items.get(i) instanceof Session.Plan(var todos) && !todos.isEmpty()) {
        return Optional.of(todos);
      }
    }
    return Optional.empty();
  }

  /** The plan's count: steps done of all. */
  static String count(List<Todo> todos) {
    long done = todos.stream().filter(x -> x.state() == Todo.State.DONE).count();
    return done + "/" + todos.size();
  }

  /** A plan's steps, each with its mark. */
  private static Node<Message> steps(List<Todo> todos, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Message>>();
    int i = 0;
    for (var todo : todos) {
      Node<Message> mark =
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
}
